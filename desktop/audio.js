(() => {
  'use strict';
  const media = navigator.mediaDevices;
  const voices = new Set();
  const cache = new Map();
  let library = {}, context, effects, monitor, personal, channel, voiceMeter;
  let sendMeter, mixMeter, mixInput, localMeter;
  let probe, probeToken = 0, probeTimeout;
  let localSink, remoteSink, microphone, micSource, previewSource;
  let mode = 'local', blocked = false, applying = false;
  let revision = 0, previewRevision = 0, scanRevision = 0, meterTimer;
  let dialog, fields, activeProfile, activeInput, lastRemote;
  const api = window.audio = {
    play, stop, state, setLibrary, preview, stopPreview, openSettings, disableTransmission,
    isPreviewing: () => !!previewSource,
    mode: () => mode, isMicOn: () => !!microphone, isTransmitting: () => mode !== 'local',
    onChange() {}, onMixChange() {}, onStart() {}, report(message) { console.warn(message); }
  };

  function init() {
    if (!context) {
      context = new AudioContext({latencyHint: 'interactive'});
      effects = context.createGain();
      voiceMeter = context.createAnalyser();
      personal = context.createGain();
      channel = context.createGain();
      monitor = context.createGain();
      effects.connect(monitor).connect(personal);
      // Independent send. Neither the personal volume nor an editor preview enters it.
      localMeter = context.createAnalyser();
      sendMeter = context.createAnalyser();
      mixInput = context.createGain();
      mixMeter = context.createAnalyser();
      // Scale before the waveshaper to preserve headroom above full scale. Unity
      // until 0.72, then a soft knee to 0.97, with no automatic gain or gating.
      mixInput.gain.value = 1 / 8;
      const ceiling = context.createWaveShaper();
      ceiling.curve = Float32Array.from({length:32769}, (_, i) => {
        const x = (i - 16384) / 2048;
        return Math.abs(x) <= .72 ? x : Math.sign(x) * (.72 + .25 * Math.tanh((Math.abs(x) - .72) / .25));
      });
      channel.connect(sendMeter).connect(mixInput).connect(ceiling).connect(mixMeter);
      for (const meter of [localMeter, sendMeter, mixMeter, voiceMeter]) meter.fftSize = 4096;
      personal.connect(localMeter);
      if (!blocked) localMeter.connect(context.destination);
      setLibrary(library);
    }
    return context.resume();
  }

  function volume(value, fallback = 1) {
    return Number.isFinite(value) ? Math.min(1, Math.max(0, value)) : fallback;
  }

  function setLibrary(next) {
    library = next;
    if (!context) return;
    personal.gain.value = volume(next.localVolume);
    channel.gain.value = volume(next.remoteVolume, .7);
    for (const v of voices) {
      const current = next.clips.find(c => c.id === v.id);
      if (!current || current.audio !== v.clip.audio) stop(v.id);
      else {
        v.clip = current;
        if (v.source) updateVoice(v);
      }
    }
  }

  function normalization(buffer) {
    const n = Math.min(buffer.length, 8192);
    let sum = 0, peak = 0;
    for (let i = 0; i < buffer.numberOfChannels; i++) {
      const samples = buffer.getChannelData(i);
      for (let j = 0; j < n; j++) {
        const sample = samples[Math.floor(j * buffer.length / n)];
        peak = Math.max(peak, Math.abs(sample));
        sum += sample * sample;
      }
    }
    const rms = Math.sqrt(sum / (n * buffer.numberOfChannels));
    // Target about -18 dBFS RMS. Cap the gain of quiet material and avoid
    // using long silences to drive isolated transients into heavy saturation.
    return {
      factor: peak ? Math.min(4, .946 / peak, .126 / rms) : 1,
      sendFactor: peak ? Math.min(6, 1.24 / peak, .126 / rms) : 1
    };
  }

  async function decode(data) {
    const bytes = typeof Uint8Array.fromBase64 === 'function'
      ? Uint8Array.fromBase64(data) : Uint8Array.from(atob(data), c => c.charCodeAt(0));
    return context.decodeAudioData(bytes.buffer);
  }

  function load(clip) {
    const old = cache.get(clip.id);
    if (old?.data === clip.audio) return old.ready;
    const ready = decode(clip.audio).then(buffer => ({buffer, ...normalization(buffer)}));
    cache.set(clip.id, {data: clip.audio, ready});
    if (cache.size > 8) cache.delete(cache.keys().next().value);
    return ready;
  }

  function elapsed(v) {
    return v.offset + (context.currentTime - v.started) * v.rate;
  }

  function updateVoice(v) {
    v.offset = elapsed(v) % v.source.buffer.duration;
    v.started = context.currentTime;
    v.rate = Math.max(.5, Math.min(2, Number(v.clip.speed) || 1));
    v.source.playbackRate.value = v.rate;
    v.source.loop = !!v.clip.loop;
    const localFactor = library.normalize ? v.factor : 1;
    v.gain.gain.value = volume(v.clip.volume) * localFactor;
    v.send.gain.value = volume(v.clip.volume) * (library.levelSend === false ? localFactor : v.sendFactor);
  }

  function state() {
    const entries = new Map();
    for (const v of voices) {
      const row = entries.get(v.id) || {id: v.id, count: 0, progress: 0};
      row.count++;
      if (v.source) {
        const ratio = elapsed(v) / v.source.buffer.duration;
        row.progress = v.source.loop ? ratio % 1 : Math.min(1, ratio);
      }
      entries.set(v.id, row);
    }
    return [...entries.values()];
  }

  function remove(v) {
    if (!voices.delete(v)) return;
    if (v.source) {
      v.source.onended = null;
      v.source.disconnect();
      v.gain.disconnect();
      v.send.disconnect();
      try { v.source.stop(); } catch {}
    }
  }

  function stop(id) {
    const initial = voices.size;
    for (const v of voices) if (id === undefined || v.id === id) remove(v);
    if (id === undefined) stopPreview();
    if (initial !== voices.size) api.onChange();
  }

  async function play(clip, stack = false) {
    if (blocked || applying) return notify('Проверьте выход и примените настройки звука.');
    const count = [...voices].filter(v => v.id === clip.id).length;
    if (count && !stack) return stop(clip.id);
    // Single-sound mode still permits an explicit copy of the current sound.
    if (!count && library.multi === false) stop();
    if (count >= 16) return notify('Уже играют 16 копий этого звука.');
    const v = {clip, id: clip.id, offset: 0, rate: 1};
    voices.add(v);
    api.onChange();
    try {
      const [, {buffer, factor, sendFactor}] = await Promise.all([init(), load(clip)]);
      if (!voices.has(v)) return;
      v.factor = factor;
      v.sendFactor = sendFactor;
      v.started = context.currentTime;
      v.source = context.createBufferSource();
      v.source.buffer = buffer;
      v.gain = context.createGain();
      v.send = context.createGain();
      updateVoice(v);
      v.source.connect(v.gain).connect(effects);
      v.source.connect(v.send).connect(channel);
      v.source.onended = () => { remove(v); api.onChange(); };
      v.source.start();
    } catch {
      if (!voices.has(v)) return;
      remove(v);
      api.onChange();
      return notify('Не удалось запустить звук. Проверьте WAV и устройство вывода.');
    }
    api.onStart(v.clip);
  }

  function stopPreview() {
    previewRevision++;
    if (previewSource) {
      previewSource.stop();
      previewSource.disconnect();
      previewSource = null;
      api.onChange();
    }
  }

  function virtualOutput(label) {
    return /cable (?:input|in 16ch)|voicemeeter|ctrl[_ -]?ra.*(?:sink|mix|virtual|bus)/i.test(label);
  }

  async function preview(data) {
    stopPreview();
    if (blocked || applying || (lastRemote && (!localSink || localSink.id === lastRemote))) {
      return notify('Для предпрослушивания выберите отдельный личный выход.');
    }
    const token = previewRevision;
    try {
      if (media?.enumerateDevices) {
        const devices = await media.enumerateDevices();
        if (token !== previewRevision) return;
        const output = devices.find(d => d.kind === 'audiooutput' && d.deviceId === (localSink?.id || 'default'));
        if ((localSink && !output) || virtualOutput(output?.label || '')) {
          return notify('Для предпрослушивания укажите наушники в настройках звука.');
        }
      }
      const [, buffer] = await Promise.all([init(), decode(data)]);
      if (token !== previewRevision) return;
      const source = context.createBufferSource();
      source.buffer = buffer;
      source.connect(personal);
      source.onended = () => {
        if (previewSource !== source) return;
        previewSource = null;
        api.onChange();
      };
      source.start();
      previewSource = source;
      api.onChange();
    } catch {
      if (token === previewRevision) notify('Не удалось прослушать фрагмент.');
    }
  }

  // Never attach a live bus until the OS has selected the exact device.
  async function sink(id, token) {
    if (!id) return null;
    const player = new Audio();
    if (!player.setSinkId) throw new Error('Выбор отдельного выхода не поддерживается.');
    const node = context.createMediaStreamDestination();
    let closed = false;
    function close() {
      closed = true;
      player.onerror = null;
      player.pause();
      player.srcObject = null;
      release(node.stream);
    }
    try {
      await player.setSinkId(id);
      if (player.sinkId !== id || token !== revision) throw new Error('Выход недоступен.');
      player.srcObject = node.stream;
      await player.play();
      player.onerror = () => { if (!closed) lost(); };
      return {id, node, close};
    } catch (e) {
      close();
      throw e;
    }
  }

  function release(stream) {
    stream?.getTracks().forEach(track => track.stop());
  }

  function disableTransmission() {
    revision++;
    applying = false;
    mode = 'local';
    stopProbe();
    mixMeter?.disconnect();
    micSource?.disconnect();
    voiceMeter?.disconnect();
    release(microphone);
    micSource = microphone = null;
    remoteSink?.close();
    remoteSink = null;
    if (context && !blocked) {
      monitor.gain.value = 1;
    }
    if (fields) {
      clearError();
      fields.voice.checked = false;
      fields.mode.value = 'local';
      updateForm();
    }
    api.onChange();
  }

  function lost() {
    blocked = true;
    localMeter?.disconnect();
    localSink?.close();
    localSink = null;
    disableTransmission();
    stop();
    notify('Аудиоустройство недоступно. Звук остановлен. Выберите устройства заново.');
  }

  function describe(e) {
    if (['NotFoundError', 'OverconstrainedError'].includes(e.name)) return 'Устройство не найдено.';
    if (e.name === 'NotAllowedError') return 'Доступ запрещён. Проверьте разрешения ОС.';
    if (e.name === 'NotReadableError') return 'Устройство занято или отключено.';
    return e.message || 'Не удалось настроить звук.';
  }

  function explicit(id) {
    return id && !['default', 'communications'].includes(id);
  }

  async function apply() {
    const selected = fields.mode.value;
    const send = selected !== 'local';
    const local = fields.personal.value;
    const remote = send ? fields.channel.value : '';
    const profile = fields.profile.value;
    const capture = send && profile !== 'banana' && fields.voice.checked;
    const input = fields.input.value;
    clearError();
    const guide = guides[profile];
    if (send && !explicit(local)) {
      return invalid(fields.personal, 'В «Наушники» выберите модель, например «Наушники (Realtek Audio)». «Системный выход» может переключиться на канал.');
    }
    if (virtualOutput(fields.personal.selectedOptions[0]?.textContent || '')) {
      return invalid(fields.personal, 'В «Наушники» выберите физическую гарнитуру. Виртуальный выход нужен в поле «В канал».');
    }
    if (send && !explicit(remote)) {
      return invalid(fields.channel, 'В поле «В канал» выберите ' + guide.output + '. ' + fields.missing.textContent);
    }
    if (send && remote === local) {
      return invalid(fields.channel, 'Наушники уже выбраны для себя. В поле «В канал» нужен другой выход — ' + guide.output + '.');
    }
    const output = fields.channel.selectedOptions[0]?.textContent || '';
    if (send && !guide.match.test(output) && Object.values(guides).some(g => g.match.test(output))) {
      return invalid(fields.channel, 'Этот выход относится к другому маршруту. Выберите ' + guide.output + ' или смените маршрут.');
    }
    if (capture && (!explicit(input) || !media?.getUserMedia)) {
      return invalid(fields.input, 'Выберите микрофон гарнитуры по имени или снимите «Добавить голос в канал».');
    }
    const label = fields.input.selectedOptions[0]?.textContent || '';
    if (capture && /cable output|voicemeeter|stereo mix|ctrl[_ -]?ra.*mic|стерео микшер|monitor of|монитор источника/i.test(label)) {
      return invalid(fields.input, 'Этот вход может вернуть звук в канал и вызвать эхо. Выберите микрофон гарнитуры.');
    }

    stop();
    blocked = true;
    localMeter?.disconnect();
    localSink?.close();
    localSink = null;
    disableTransmission();
    const token = revision;
    fields.mode.value = selected;
    fields.voice.checked = capture;
    applying = true;
    updateForm();
    let nextLocal, nextRemote, stream;
    try {
      await init();
      if (token !== revision) return;
      nextLocal = await sink(local, token);
      if (token !== revision) return;
      nextRemote = await sink(remote, token);
      if (token !== revision) return;
      if (capture) {
        stream = await media.getUserMedia({audio: {deviceId: {exact: input}}, video: false});
        if (token !== revision) return;
        const track = stream.getAudioTracks()[0];
        if (!track || track.readyState !== 'live') throw new Error('Нет сигнала микрофона.');
        track.onended = () => { if (microphone === stream) lost(); };
        micSource = context.createMediaStreamSource(stream);
        micSource.connect(voiceMeter);
        voiceMeter.connect(mixInput);
      }
      if (nextRemote) mixMeter.connect(nextRemote.node);
      monitor.gain.value = selected === 'channel' ? 0 : 1;
      localMeter.connect(nextLocal?.node || context.destination);
      localSink = nextLocal;
      remoteSink = nextRemote;
      microphone = stream;
      activeInput = capture ? input : '';
      activeProfile = profile;
      if (send) lastRemote = remote;
      mode = selected;
      blocked = false;
      applying = false;
      fields.notice.textContent = send ? 'Настройки применены. Проверьте сигнал на входе Discord.'
        : 'Настройки применены. Проверьте эффект в наушниках.';
    } catch (e) {
      if (token === revision) {
        disableTransmission();
        notify(describe(e) + ' Примените настройки заново.');
      }
    } finally {
      if (blocked || token !== revision) {
        nextLocal?.close();
        nextRemote?.close();
        release(stream);
      }
      updateForm();
      if (dialog.open && token === revision) {
        fields.check.open = !blocked;
        dialog.scrollTop = 0;
      }
      api.onChange();
    }
  }

  function notify(message) {
    if (dialog?.open) { fields.notice.textContent = message; dialog.scrollTop = 0; }
    else api.report(message);
  }

  async function scan() {
    if (!media?.enumerateDevices) return notify('Список устройств недоступен. Возможен только системный выход.');
    const scanId = ++scanRevision;
    try {
      const devices = await media.enumerateDevices();
      if (scanId !== scanRevision) return;
      const outputs = devices.filter(d => d.kind === 'audiooutput' && explicit(d.deviceId));
      const inputs = devices.filter(d => d.kind === 'audioinput' && explicit(d.deviceId));
      fields.channel.dataset.namesHidden = devices.some(d => d.kind === 'audiooutput' && !d.label) ? 'yes' : 'no';
      const defaultLabel = devices.find(d => d.kind === 'audiooutput' && d.deviceId === 'default')?.label;
      for (const [select, list, placeholder] of [
        [fields.personal, outputs, defaultLabel ? 'Системный выход · ' + defaultLabel : 'Системный выход'],
        [fields.channel, outputs, 'Выберите виртуальный выход'],
        [fields.input, inputs, 'Выберите микрофон']
      ]) {
        const previous = select.value;
        select.replaceChildren(new Option(placeholder, ''));
        list.forEach((device, i) => select.add(new Option(device.label || 'Устройство ' + (i + 1), device.deviceId)));
        if (list.some(d => d.deviceId === previous)) select.value = previous;
      }
      clearError();
      updateForm();
      if (!outputs.length || (fields.voice.checked && !inputs.length)) {
        fields.notice.textContent = devices.some(d => !d.deviceId)
          ? 'Список скрыт. Разрешите краткий доступ к микрофону, чтобы увидеть устройства.'
          : outputs.length ? 'Микрофон не найден. Подключите микрофон и нажмите «Обновить».'
            : 'В списке только системный выход. Подключите наушники и нажмите «Обновить».';
      }
    } catch (e) { if (scanId === scanRevision) notify(describe(e)); }
  }

  media?.addEventListener('devicechange', async () => {
    // The OS alias may silently move to another device. Pause active default
    // playback before asynchronous enumeration can observe the replacement.
    if (!localSink && !applying && (voices.size || previewSource)) {
      lost();
      if (dialog?.open) scan();
      return;
    }
    const token = revision;
    try {
      const devices = await media.enumerateDevices();
      if (token !== revision) return;
      const active = [localSink?.id, remoteSink?.id, microphone && activeInput];
      if (applying || active.some(id => id && !devices.some(d => d.deviceId === id))) lost();
    } catch {
      if (token === revision && (applying || localSink || remoteSink)) lost();
    }
    if (dialog?.open) scan();
  });

  const guides = {
    cable: {
      url: 'https://vb-audio.com/Cable/', site: 'Скачать VB-CABLE',
      output: 'CABLE Input', input: 'CABLE Output', match: /cable (input|in 16ch)/i,
      setup: 'В Windows установите VB-CABLE от VB-Audio и перезагрузите компьютер. Панель не устанавливает драйвер.',
      step: 'Звук входит в кабель через Input, а Discord забирает его с другого конца — Output.'
    },
    banana: {
      url: 'https://vb-audio.com/Voicemeeter/banana.htm', site: 'Скачать Voicemeeter Banana',
      output: 'Voicemeeter AUX Input', input: 'Voicemeeter Out B1 (ранее Voicemeeter Output)', match: /voicemeeter aux input/i,
      setup: 'В Windows установите Voicemeeter Banana, перезагрузите компьютер и откройте Banana. VB-CABLE не нужен.',
      step: 'В Banana назначьте A1 на наушники. На полосе AUX включите B1 и выключите A1, чтобы избежать дубля. Для голоса подключите микрофон к аппаратному входу и включите только B1 на его полосе. Отключайте голос в Banana отдельно.'
    },
    pipe: {
      url: 'https://docs.pipewire.org/page_man_pw-loopback_1.html', site: 'Справка по pw-loopback',
      output: 'CTRL_RA Bus', input: 'CTRL_RA Mic', match: /ctrl[_ -]?ra[_ -]bus/i,
      setup: 'В Linux с PipeWire и pw-loopback запустите AppImage с параметром --pipewire в отдельном терминале или выполните ./ctrl-ra-pipewire.sh из папки исходников.',
      step: 'Оставьте терминал открытым. Запустите панель отдельно обычным способом. После звонка остановите мост в терминале клавишами Ctrl+C.'
    }
  };

  function clearError() {
    fields.controls.querySelector('[aria-invalid]')?.removeAttribute('aria-invalid');
    fields.error.textContent = '';
  }

  function invalid(field, message) {
    field.setAttribute('aria-invalid', 'true');
    field.setAttribute('aria-errormessage', 'aud-error');
    field.closest('label').after(fields.error);
    fields.error.textContent = message;
    fields.notice.textContent = api.isTransmitting() ? 'Прежняя передача продолжается.' : '';
    field.focus({preventScroll: true});
    field.scrollIntoView({block: 'center'});
  }

  function updateForm() {
    const selected = fields.mode.value;
    const send = selected !== 'local';
    const allowMic = send && fields.profile.value !== 'banana';
    fields.routing.hidden = !send;
    fields.capture.hidden = !allowMic;
    fields.expect.textContent = {
      local: 'Эффекты слышите только вы. Для первого теста выберите наушники и нажмите «Применить настройки».',
      channel: 'Эффекты услышат собеседники. В ваших наушниках эффектов не будет. Отдельные наушники нужны для личного предпрослушивания.',
      both: 'Эффекты услышите и вы в наушниках, и собеседники в канале.'
    }[selected];
    const guide = guides[fields.profile.value];
    const output = fields.channel.selectedOptions[0];
    fields.output.textContent = output?.value && !guide.match.test(output.text)
      ? 'Проверьте выход. Для этого маршрута обычно нужен ' + guide.output + '. На динамики может попасть и голос.'
      : 'В поле «В канал» выберите ' + guide.output + '.';
    const matches = [...fields.channel.options].filter(o => o.value && guide.match.test(o.text));
    fields.pick.hidden = matches.length !== 1 || matches[0].value === fields.channel.value;
    fields.pick.textContent = 'Выбрать ' + guide.output;
    fields.site.textContent = guide.site + ' ↗';
    fields.site.title = guide.url;
    const hiddenNames = fields.channel.dataset.namesHidden === 'yes';
    const pipe = fields.profile.value === 'pipe';
    fields.site.hidden = pipe && (!!matches.length || hiddenNames);
    fields.krisp.hidden = fields.profile.value !== 'cable';
    fields.missing.textContent = matches.length
      ? '' : hiddenNames ? 'Названия устройств скрыты. Ниже нажмите «Разрешить доступ к микрофону». После проверки список обновится.'
        : 'Не видно ' + guide.output + '? ' + guide.setup + ' Затем нажмите «Обновить».';
    fields.setup.textContent = guide.step;
    fields.discord.textContent = 'В Discord → «Голос и видео» выберите устройство ввода ' + guide.input + ', а для вывода — свои наушники.';
    fields.output.hidden = !fields.pick.hidden && !output?.value;
    fields.guide.hidden = fields.call.hidden = !send;
    fields.manual.hidden = !send || pipe;
    fields.manual.textContent = fields.profile.value === 'banana' ? 'Banana · инструкция со скриншотами' : 'Инструкция по VB-CABLE';
    fields.tune.hidden = !send;
    fields.tune.querySelector('small').textContent = library.normalize && library.levelSend === false
      ? 'Без отдельного выравнивания канал использует выравнивание наушников.'
      : 'Меняется сразу. Громкость голоса и наушников остаётся прежней.';
    fields.balance.checked = library.levelSend !== false;
    fields.volume.value = Math.round(volume(library.remoteVolume, .7) * 100);
    fields.percent.textContent = fields.volume.value + '%';
    const dirty = selected !== mode || fields.personal.value !== (localSink?.id || '') ||
      (send && (fields.channel.value !== remoteSink?.id || fields.profile.value !== activeProfile ||
        fields.voice.checked !== !!microphone || (microphone && fields.input.value !== activeInput)));
    fields.tests.hidden = !!(dirty || blocked || applying);
    fields.check.hidden = fields.tests.hidden;
    if (fields.tests.hidden) stopProbe();
    fields.probeBox.hidden = fields.tests.hidden || !send || activeProfile !== 'cable' ||
      !guides.cable.match.test(output?.text || '');
    fields.testHint.textContent = fields.tests.hidden ? 'Сначала примените настройки.'
      : !fields.tests.childElementCount ? 'Запустите короткий эффект из библиотеки.'
      : send ? 'Кнопки ниже отправляют эффект в канал.' : 'Убавьте громкость и нажмите кнопку эффекта.';
    fields.input.disabled = !fields.voice.checked;
    fields.access.hidden = !!microphone;
    fields.accessHint.hidden = fields.access.hidden;
    fields.off.disabled = !api.isTransmitting() && !applying;
    fields.controls.disabled = applying;
    fields.apply.disabled = applying;
    fields.live.textContent = applying ? 'Подключение…' : blocked ? 'Звук остановлен'
      : ({local: 'Для себя', channel: 'В канал', both: 'Для всех'})[mode]
        + (microphone ? ' · Микрофон включён' : ' · Микрофон приложения выключен');
    fields.live.classList.toggle('aud-active', api.isTransmitting());
    fields.remote.hidden = !api.isTransmitting();
    fields.micBox.hidden = !api.isMicOn();
    fields.fxName.textContent = api.isTransmitting() ? 'Эффекты' : 'Наушники';
    fields.route.textContent = 'Выход недоступен';
    fields.route.hidden = false;
    if (api.isTransmitting()) {
      const label = (field, id) => [...field.options].find(option => option.value === id)?.text || 'Недоступно';
      const sources = microphone ? label(fields.input, activeInput) + ' + эффекты' : 'Эффекты';
      fields.route.textContent = sources + ' → ' + label(fields.channel, remoteSink.id)
        + (mode === 'both' ? '\nТолько эффекты → ' + label(fields.personal, localSink.id) : '');
    } else if (localSink && !blocked) {
      fields.route.textContent = 'Эффекты → ' + ([...fields.personal.options].find(o => o.value === localSink.id)?.text || 'Недоступно');
    } else if (!blocked) fields.route.textContent = 'Эффекты → Системный выход';
    fields.route.title = fields.route.textContent;
    resetMeters();
  }

  function buildDialog() {
    dialog = document.createElement('dialog');
    dialog.className = 'aud-dialog';
    dialog.setAttribute('aria-label', 'Настройка вывода звука и проверка');
    dialog.innerHTML = `
      <header>
        <div class="aud-title"><strong>Настройка вывода звука и проверка</strong><button data-a="close" aria-label="Закрыть">×</button></div>
        <b data-a="live"></b><p data-a="route"></p>
        <div class="aud-meters">
          <label><span data-a="fxName">Эффекты</span><output data-a="fxDb"></output><meter data-a="fx"></meter></label>
          <label data-a="micBox">Голос<output data-a="micDb"></output><meter data-a="mic"></meter></label>
          <label data-a="remote">В канал<output data-a="mixDb"></output><meter data-a="mix"></meter></label>
        </div>
      </header>
      <section>
        <div class="aud-row"><button data-a="stop">Стоп эффектов</button>
          <button data-a="off">Отключить передачу</button></div>
        <p data-a="notice" role="status"></p>
        <details data-a="check" open><summary>Проверить звук</summary>
          <p data-a="testHint"></p>
          <div class="aud-row" data-a="tests"></div>
          <div data-a="probeBox" hidden>
            <button type="button" class="aud-link" data-a="probe">Проверить CABLE Output · 15 с</button>
            <label data-a="returnBox" hidden>Из кабеля <output data-a="backDb"></output><meter data-a="back"></meter></label>
            <p data-a="result" role="status">Измеряет уровень на выходе кабеля без записи и прослушивания. Затем нажмите «Гонг» и «Ква».</p>
          </div>
        </details>
        <div data-a="tune" hidden>
          <label class="aud-volume">Эффекты в канал<input type="range" min="0" max="100" data-a="volume"><output data-a="percent"></output></label>
          <label class="aud-check"><input type="checkbox" data-a="balance"> Выравнивать эффекты для канала</label>
          <small>Меняется сразу. Громкость голоса и наушников остаётся прежней.</small>
        </div>
        <details data-a="call"><summary>Звук тихий или обрывается в Discord?</summary>
          <p>Пики показаны в дБ относительно цифрового максимума и удерживаются секунду. «В канал» — сигнал приложения перед виртуальным выходом. В Banana голос добавляет сам микшер.</p>
          <ol><li>Проверьте «Гонг» и «Ква» без речи. Если «Эффекты» едва движутся, проверьте громкость записи и регулятор передачи. Попробуйте 90–100% с выравниванием.</li>
          <li>Для VB-CABLE запустите проверку CABLE Output и повторите тест. Сильный сигнал «В канал» и слабый «Из кабеля» — повод проверить устройство и его уровень в Windows.</li>
          <li>Если из кабеля сигнал приходит, в Discord откройте «Голос и видео». Выберите CABLE Output или для Banana — Voicemeeter Out B1. Вывод — наушники.</li>
          <li>В Discord замените Krisp на «Стандартное» или отключите шумоподавление. В наушниках для сравнения временно выключите эхоподавление и автоматическое усиление. В звонке удерживайте Push-to-Talk от начала до конца эффекта. Если обрывы исчезли, возвращайте настройки по одной и проверьте порог активации голосом.</li></ol>
          <p>Показания уровня не подтверждают качество звука у собеседника.</p>
        </details>
        <fieldset data-a="controls">
          <label>Режим<select data-a="mode"><option value="local">Для себя</option>
            <option value="channel">В канал</option><option value="both">Для всех</option></select></label>
          <p data-a="expect"></p>
          <label>Наушники<select data-a="personal"><option value="">Системный выход</option></select></label>
          <div data-a="routing">
            <p>Выберите наушники по имени, например «Наушники (Realtek Audio)». «Системный выход», «По умолчанию» и «Для связи» могут меняться. Для канала нужен второй, виртуальный выход.</p>
            <label>Маршрут<select data-a="profile"><option value="cable">VB-CABLE</option>
              <option value="banana">Voicemeeter Banana</option><option value="pipe">PipeWire</option></select></label>
            <button data-a="manual" type="button" class="aud-link" hidden>Banana · инструкция со скриншотами</button>
            <details class="aud-help"><summary>Какой маршрут выбрать?</summary>
              <p><b>Windows без микшера.</b> Начните с VB-CABLE. Панель смешивает голос и эффекты, а виртуальный кабель передаёт их в Discord.</p>
              <p><b>Windows с Voicemeeter Banana.</b> Выберите этот маршрут, если вы управляете микрофоном в Banana. В панели захват голоса будет выключен.</p>
              <p><b>Linux.</b> Выберите PipeWire. Временный мост соединит панель со входом Discord.</p>
              <p>Если ничего из этого не настроено, используйте «Для себя». Для прослушивания эффекта одновременно с собеседниками выберите «Для всех» после настройки маршрута.</p>
            </details>
            <p data-a="missing"></p>
            <button type="button" class="aud-link" data-a="site" hidden></button>
            <label>В канал<select data-a="channel"></select></label>
            <p data-a="output"></p>
            <button type="button" class="aud-link" data-a="pick" hidden></button>
            <div data-a="capture">
              <label class="aud-check"><input type="checkbox" data-a="voice"> Добавить голос в канал</label>
              <label>Микрофон<select data-a="input"></select></label>
              <p>Без галочки в канал идут только эффекты. Для голоса выберите микрофон гарнитуры. Себя в наушниках вы не услышите.</p>
            </div>
          </div>
          <p data-a="error" id="aud-error" role="alert"></p>
          <div class="aud-row"><button data-a="scan">Обновить</button>
            <button data-a="access">Разрешить доступ к микрофону</button></div>
          <p data-a="accessHint">Если имена скрыты, разрешите краткий доступ к микрофону. Список обновится автоматически, голос в канал не пойдёт.</p>
          <ol data-a="guide">
            <li data-a="setup"></li>
            <li data-a="discord"></li>
            <li data-a="krisp"><b>Шумоподавление Krisp.</b> В Discord откройте «Голос и видео» → «Шумоподавление». Вместо Krisp выберите «Стандартное». Если эффекты всё ещё обрываются, отключите шумоподавление полностью.</li>
            <li>Нажмите «Применить настройки». Передача начнётся сразу и продолжится после закрытия окна. Для остановки нажмите «Отключить передачу».</li>
          </ol>
        </fieldset>
      </section>
      <footer><button data-a="apply">Применить настройки</button></footer>`;
    document.body.append(dialog);
    fields = Object.fromEntries([...dialog.querySelectorAll('[data-a]')].map(e => [e.dataset.a, e]));
    if (/Linux/.test(navigator.platform)) fields.profile.value = 'pipe';
    dialog.onkeydown = event => event.stopPropagation();
    fields.controls.onchange = event => {
      clearError();
      if (event.target === fields.profile) {
        fields.channel.value = '';
        fields.voice.checked = false;
      }
      fields.notice.textContent = api.isTransmitting() ? 'До применения продолжает работать прежний маршрут.' : '';
      updateForm();
    };
    fields.site.onclick = () => window.desk?.openLink(guides[fields.profile.value].url);
    fields.pick.onclick = () => {
      const match = guides[fields.profile.value].match;
      const candidates = [...fields.channel.options].filter(o => o.value && match.test(o.text));
      if (candidates.length !== 1) return;
      fields.channel.value = candidates[0].value;
      fields.channel.dispatchEvent(new Event('change', {bubbles:true}));
      fields.channel.focus();
    };
    fields.manual.onclick = () => {
      const help = document.createElement('dialog');
      help.className = 'banana-window';
      const profile = fields.profile.value;
      if (!['cable','banana'].includes(profile)) return;
      const name = profile === 'banana' ? 'Voicemeeter Banana' : 'VB-CABLE';
      help.setAttribute('aria-label','Инструкция по '+name);
      help.innerHTML = '<nav><button type="button">← Назад</button><button type="button" data-download="cable">VB-CABLE ↗</button><button type="button" data-download="banana">Voicemeeter Banana ↗</button></nav><iframe title="Настройка звука" sandbox></iframe>';
      help.querySelector('iframe').src = 'banana.html#app-' + profile;
      document.body.append(help);
      help.querySelector('button').onclick = () => help.close();
      for (const link of help.querySelectorAll('[data-download]')) {
        const guide = guides[link.dataset.download];
        link.title = guide.site + ' · ' + guide.url;
        link.setAttribute('aria-label', guide.site);
        link.onclick = () => window.desk?.openLink(guide.url);
      }
      help.onclose = () => help.remove();
      help.showModal();
    };
    fields.volume.oninput = () => {
      library.remoteVolume = Number(fields.volume.value) / 100;
      fields.percent.textContent = fields.volume.value + '%';
      if (channel) channel.gain.setTargetAtTime(library.remoteVolume, context.currentTime, .008);
    };
    fields.volume.onchange = () => api.onMixChange();
    fields.balance.onchange = () => {
      library.levelSend = fields.balance.checked;
      setLibrary(library);
      updateForm();
      api.onMixChange();
    };
    fields.probe.onclick = toggleProbe;
    fields.apply.onclick = apply;
    fields.close.onclick = () => dialog.close();
    fields.stop.onclick = () => stop();
    fields.off.onclick = () => {
      disableTransmission();
      notify('Передача из приложения отключена. Внешний микшер управляется отдельно.');
    };
    fields.scan.onclick = () => { fields.notice.textContent = ''; return scan(); };
    fields.access.onclick = async () => {
      if (!media?.getUserMedia) return notify('Захват микрофона не поддерживается.');
      fields.access.disabled = true;
      try {
        release(await media.getUserMedia({audio: true, video: false}));
        fields.notice.textContent = 'Список обновлён. Проверочный захват завершён.';
        await scan();
      } catch (e) { notify(describe(e)); }
      finally { fields.access.disabled = false; }
    };
    dialog.onclose = () => {
      clearInterval(meterTimer);
      stopProbe();
      if (applying) disableTransmission();
    };
  }

  // Only measure CABLE Output after an explicit request. This graph has no
  // path to an output, recorder, microphone bus or transmission destination.
  function stopProbe(message) {
    ++probeToken;
    clearTimeout(probeTimeout);
    if (!probe) return;
    const {source, stream, peak} = probe;
    probe = null;
    source?.disconnect();
    release(stream);
    fields.probe.textContent = 'Проверить CABLE Output · 15 с';
    fields.returnBox.hidden = true;
    fields.result.textContent = message || (peak > .0001 ?
      'Пик на CABLE Output ' + decibels(peak) + ' дБ. Сравните с «В канал» без речи. Проверка завершена.' :
      'Сигнала не обнаружено. При повторной проверке запустите эффект и проверьте уровни кабеля в Windows.');
  }

  async function toggleProbe() {
    if (probe) return stopProbe('Проверка остановлена.');
    if (fields.probeBox.hidden || !dialog.open || !remoteSink || activeProfile !== 'cable') return;
    const token = ++probeToken;
    probe = {peak:0};
    fields.probe.textContent = 'Остановить проверку';
    fields.result.textContent = 'Поиск CABLE Output…';
    try {
      const devices = await media.enumerateDevices();
      if (token !== probeToken) return;
      const candidates = devices.filter(d => d.kind === 'audioinput' && explicit(d.deviceId)
        && /\bCABLE Output\b/i.test(d.label));
      if (candidates.length !== 1) return stopProbe('Нужен один вход CABLE Output. Проверьте драйвер, разрешение на доступ и обновите список.');
      const id = candidates[0].deviceId;
      const stream = await media.getUserMedia({audio:{deviceId:{exact:id}, echoCancellation:false,
        noiseSuppression:false, autoGainControl:false},video:false});
      if (token !== probeToken) return release(stream);
      probe.stream = stream;
      const track = stream.getAudioTracks()[0];
      if (!track || track.readyState !== 'live' || (track.getSettings().deviceId && track.getSettings().deviceId !== id))
        return stopProbe('Не удалось открыть выбранный CABLE Output.');
      track.onended = () => { if (token === probeToken) stopProbe('Кабель отключён.'); };
      probe.source = context.createMediaStreamSource(stream);
      probe.meter = context.createAnalyser();
      probe.meter.fftSize = 4096;
      probe.source.connect(probe.meter);
      fields.returnBox.hidden = false;
      fields.result.textContent = 'Сейчас запустите «Гонг» и «Ква» без речи. Сравните «В канал» и «Из кабеля».';
      resetMeters();
      probeTimeout = setTimeout(() => stopProbe(), 15000);
    } catch (e) {
      if (token === probeToken) stopProbe(describe(e) + ' Проверка кабеля недоступна.');
    }
  }

  const samples = new Float32Array(4096);
  const holds = new Map();
  function decibels(peak) { return Math.round(20 * Math.log10(peak)); }
  function showMeter(key, analyser) {
    let peak = 0;
    if (analyser) {
      analyser.getFloatTimeDomainData(samples);
      for (const sample of samples) peak = Math.max(peak, Math.abs(sample));
    }
    const now = performance.now();
    const held = holds.get(key);
    if (!held || peak >= held.peak || now > held.until) holds.set(key,{peak,until:now+1000});
    const value = holds.get(key).peak;
    const db = value > .001 ? decibels(value) : -60;
    fields[key].value = Math.max(0, Math.min(1, (60 + db) / 60));
    const label = db > -60 ? db + ' дБ' : '—';
    if (fields[key+'Db'].textContent !== label) fields[key+'Db'].textContent = label;
    if (key === 'back' && probe) probe.peak = Math.max(probe.peak, peak);
  }
  function resetMeters() {
    holds.clear();
    for (const key of ['fx','mic','mix','back']) showMeter(key, null);
  }
  function drawMeters() {
    showMeter('fx', blocked ? null : remoteSink ? sendMeter : localMeter);
    if (microphone) showMeter('mic', voiceMeter);
    if (remoteSink) showMeter('mix', mixMeter);
    if (probe?.meter) showMeter('back', probe.meter);
  }

  function openSettings() {
    if (!dialog) buildDialog();
    if (dialog.open) return;
    clearError();
    fields.notice.textContent = 'Применение настроек остановит эффекты.';
    fields.tests.replaceChildren();
    for (const name of ['Ква', 'Гонг', 'Hallelujah', 'Потрачено', 'Тяжело', 'Расстрелять!']) {
      const clip = library.clips?.find(c => c.name?.toLowerCase() === name.toLowerCase());
      if (!clip) continue;
      const button = document.createElement('button');
      button.textContent = name;
      button.onclick = () => play(clip);
      fields.tests.append(button);
    }
    fields.mode.value = mode;
    fields.personal.value = localSink?.id || '';
    if (remoteSink) fields.channel.value = remoteSink.id;
    if (activeProfile) fields.profile.value = activeProfile;
    if (microphone) fields.input.value = activeInput;
    fields.voice.checked = !!microphone;
    updateForm();
    dialog.showModal();
    dialog.scrollTop = 0;
    scan();
    fields.check.open = true;
    meterTimer = setInterval(drawMeters, 40);
  }

  window.addEventListener('pagehide', () => {
    stop();
    disableTransmission();
    localSink?.close();
    context?.close();
  });
})();
