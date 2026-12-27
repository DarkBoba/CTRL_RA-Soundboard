(() => {
  'use strict';
  const media = navigator.mediaDevices;
  const voices = new Set();
  const cache = new Map();
  let library = {}, context, effects, monitor, personal, channel, voiceMeter;
  let localSink, remoteSink, microphone, micSource, previewSource;
  let mode = 'local', blocked = false, applying = false;
  let revision = 0, previewRevision = 0, scanRevision = 0, meterTimer;
  let dialog, fields, activeProfile, activeInput, lastRemote;
  const api = window.audio = {
    play, stop, state, setLibrary, preview, stopPreview, openSettings, disableTransmission,
    mode: () => mode, isMicOn: () => !!microphone, isTransmitting: () => mode !== 'local',
    onChange() {}, onStart() {}, report(message) { console.warn(message); }
  };

  function init() {
    if (!context) {
      context = new AudioContext({latencyHint: 'interactive'});
      effects = context.createAnalyser();
      voiceMeter = context.createAnalyser();
      personal = context.createGain();
      channel = context.createGain();
      monitor = context.createGain();
      effects.connect(monitor).connect(personal);
      effects.connect(channel);
      if (!blocked) personal.connect(context.destination);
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
    return peak ? Math.min(4, .946 / peak, .126 / Math.sqrt(sum / (n * buffer.numberOfChannels))) : 1;
  }

  async function decode(data) {
    const bytes = typeof Uint8Array.fromBase64 === 'function'
      ? Uint8Array.fromBase64(data) : Uint8Array.from(atob(data), c => c.charCodeAt(0));
    return context.decodeAudioData(bytes.buffer);
  }

  function load(clip) {
    const old = cache.get(clip.id);
    if (old?.data === clip.audio) return old.ready;
    const ready = decode(clip.audio).then(buffer => ({buffer, factor: normalization(buffer)}));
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
    v.gain.gain.value = volume(v.clip.volume) * (library.normalize ? v.factor : 1);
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
    if (library.multi === false) stop();
    else if (count >= 16) return notify('Уже играют 16 копий этого звука.');
    const v = {clip, id: clip.id, offset: 0, rate: 1};
    voices.add(v);
    api.onChange();
    try {
      const [, {buffer, factor}] = await Promise.all([init(), load(clip)]);
      if (!voices.has(v)) return;
      v.factor = factor;
      v.started = context.currentTime;
      v.source = context.createBufferSource();
      v.source.buffer = buffer;
      v.gain = context.createGain();
      updateVoice(v);
      v.source.connect(v.gain).connect(effects);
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
      source.onended = () => { if (previewSource === source) previewSource = null; };
      source.start();
      previewSource = source;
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
    channel?.disconnect();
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
      fields.voice.checked = false;
      fields.mode.value = 'local';
      updateForm();
    }
    api.onChange();
  }

  function lost() {
    blocked = true;
    personal?.disconnect();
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
    if (virtualOutput(fields.personal.selectedOptions[0]?.textContent || '')) {
      return notify('Укажите наушники вместо виртуального входа микшера.');
    }
    if (send && (!explicit(local) || !explicit(remote) || remote === local)) {
      return notify('Выберите два разных устройства без системных псевдонимов.');
    }
    if (capture && (!explicit(input) || !media?.getUserMedia)) {
      return notify('Укажите физический микрофон. При необходимости откройте доступ к устройствам.');
    }
    const label = fields.input.selectedOptions[0]?.textContent || '';
    if (capture && /cable output|voicemeeter|stereo mix|ctrl[_ -]?ra.*mic|стерео микшер|monitor of|монитор источника/i.test(label)) {
      return notify('Вместо возврата микшера выберите физический микрофон.');
    }

    stop();
    blocked = true;
    personal?.disconnect();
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
        voiceMeter.connect(nextRemote.node);
      }
      if (nextRemote) channel.connect(nextRemote.node);
      monitor.gain.value = selected === 'channel' ? 0 : 1;
      personal.connect(nextLocal?.node || context.destination);
      localSink = nextLocal;
      remoteSink = nextRemote;
      microphone = stream;
      activeInput = capture ? input : '';
      activeProfile = profile;
      if (send) lastRemote = remote;
      mode = selected;
      blocked = false;
      applying = false;
      fields.notice.textContent = 'Настройки применены. Проверьте звук в наушниках и на стороне собеседника.';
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
      api.onChange();
    }
  }

  function notify(message) {
    if (dialog?.open) fields.notice.textContent = message;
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
      for (const [select, list, placeholder] of [
        [fields.personal, outputs, 'Системный выход'],
        [fields.channel, outputs, 'Выберите виртуальный выход'],
        [fields.input, inputs, 'Выберите микрофон']
      ]) {
        const previous = select.value;
        select.replaceChildren(new Option(placeholder, ''));
        list.forEach((device, i) => select.add(new Option(device.label || 'Устройство ' + (i + 1), device.deviceId)));
        if (list.some(d => d.deviceId === previous)) select.value = previous;
      }
      if (!outputs.length || !inputs.length) {
        fields.notice.textContent = devices.some(d => !d.deviceId)
          ? 'Список скрыт. Разрешите краткий доступ к микрофону, чтобы увидеть устройства.'
          : 'Нет доступных устройств ' + (outputs.length ? 'ввода.' : 'вывода с отдельным адресом.');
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
    cable: 'Выход в канал — CABLE Input. В Discord выберите вход CABLE Output и вывод в наушники.',
    banana: 'Направьте эффекты на Voicemeeter AUX Input, а физический микрофон подключите в Banana. В Discord выберите выход шины B1. Микрофон Banana отключается отдельно.',
    pipe: 'Для моста CTRL_RA выберите шину CTRL_RA Bus. В Discord укажите вход CTRL_RA Mic и вывод в наушники.'
  };

  function updateForm() {
    const send = fields.mode.value !== 'local';
    const allowMic = send && fields.profile.value !== 'banana';
    fields.routing.hidden = !send;
    fields.capture.hidden = !allowMic;
    fields.guide.textContent = guides[fields.profile.value];
    fields.input.disabled = !fields.voice.checked;
    fields.access.hidden = !!microphone || (send && fields.profile.value === 'banana');
    fields.controls.disabled = applying;
    fields.apply.disabled = applying;
    fields.live.textContent = applying ? 'Подключение…' : blocked ? 'Звук остановлен'
      : ({local: 'Для себя', channel: 'В канал', both: 'Для всех'})[mode]
        + (microphone ? ' · Микрофон включён' : ' · Микрофон приложения выключен');
    fields.live.classList.toggle('aud-active', api.isTransmitting());
    fields.route.hidden = !api.isTransmitting();
    if (api.isTransmitting()) {
      const label = (field, id) => [...field.options].find(option => option.value === id)?.text || 'Недоступно';
      fields.route.textContent = [
        'Наушники — ' + label(fields.personal, localSink.id),
        'В канал — ' + label(fields.channel, remoteSink.id),
        microphone ? 'Микрофон — ' + label(fields.input, activeInput) : ''
      ].filter(Boolean).join(' · ');
    }
  }

  function buildDialog() {
    dialog = document.createElement('dialog');
    dialog.className = 'aud-dialog';
    dialog.setAttribute('aria-label', 'Проверка звука');
    dialog.innerHTML = `
      <header><strong>Проверка звука</strong><button data-a="close" aria-label="Закрыть">×</button></header>
      <section>
        <b data-a="live"></b><p data-a="route" hidden></p>
        <div class="aud-meters"><label>Эффекты<meter data-a="fx"></meter></label>
          <label>Микрофон<meter data-a="mic"></meter></label></div>
        <div class="aud-row"><button data-a="stop">Стоп эффектов</button>
          <button data-a="off">Отключить передачу</button></div>
        <fieldset data-a="controls">
          <label>Режим<select data-a="mode"><option value="local">Для себя</option>
            <option value="channel">В канал</option><option value="both">Для всех</option></select></label>
          <label>Наушники<select data-a="personal"><option value="">Системный выход</option></select></label>
          <div data-a="routing">
            <label>Маршрут<select data-a="profile"><option value="cable">VB-CABLE</option>
              <option value="banana">Voicemeeter Banana</option><option value="pipe">PipeWire</option></select></label>
            <p data-a="guide"></p>
            <label>В канал<select data-a="channel"></select></label>
            <div data-a="capture">
              <label class="aud-check"><input type="checkbox" data-a="voice"> Добавить голос в канал</label>
              <label>Микрофон<select data-a="input"></select></label>
              <p>Выберите физический микрофон. Не используйте монитор или возврат микшера. Голос в наушники не подаётся.</p>
            </div>
          </div>
          <div class="aud-row"><button data-a="scan">Обновить</button>
            <button data-a="access">Разрешить доступ к микрофону</button></div>
        </fieldset>
        <p data-a="notice" role="status"></p>
        <details><summary>Проверить в звонке</summary>
          <p>Примените настройки и запустите эффект. Проверьте начало и конец при одновременной речи с голосовой активацией и Push-to-Talk. Сравните наушники, сигнал микшера и ответ собеседника. Индикаторы показывают уровень до выходных регуляторов.</p>
          <div class="aud-row" data-a="tests"></div>
        </details>
      </section>
      <footer><button data-a="apply">Применить настройки</button></footer>`;
    document.body.append(dialog);
    fields = Object.fromEntries([...dialog.querySelectorAll('[data-a]')].map(e => [e.dataset.a, e]));
    if (/Linux/.test(navigator.platform)) fields.profile.value = 'pipe';
    dialog.onkeydown = event => event.stopPropagation();
    fields.controls.onchange = updateForm;
    fields.apply.onclick = apply;
    fields.close.onclick = () => dialog.close();
    fields.stop.onclick = () => stop();
    fields.off.onclick = () => {
      disableTransmission();
      notify('Передача из приложения отключена. Внешний микшер управляется отдельно.');
    };
    fields.scan.onclick = () => { fields.notice.textContent = ''; scan(); };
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
      if (applying) disableTransmission();
    };
  }

  const samples = new Float32Array(2048);
  function level(analyser) {
    if (!analyser) return 0;
    analyser.getFloatTimeDomainData(samples);
    let peak = 0;
    for (const sample of samples) peak = Math.max(peak, Math.abs(sample));
    return Math.sqrt(peak);
  }

  function openSettings() {
    if (!dialog) buildDialog();
    if (dialog.open) return;
    fields.notice.textContent = 'Доступ к микрофону для списка устройств кратковременный. Применение настроек остановит эффекты.';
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
    scan();
    meterTimer = setInterval(() => {
      fields.fx.value = level(effects);
      fields.mic.value = microphone ? level(voiceMeter) : 0;
    }, 75);
  }

  window.addEventListener('pagehide', () => {
    stop();
    disableTransmission();
    localSink?.close();
    context?.close();
  });
})();
