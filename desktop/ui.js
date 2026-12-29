(() => {
  'use strict';
  const $ = s => document.querySelector(s), esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  let lib, tab = 'all', view = localStorage.getItem('view') || 'grid', sort = localStorage.getItem('sort') || 'manual', locked = localStorage.getItem('locked') === 'true', query = '', category = '', lastSync = '', saveChain = Promise.resolve(), settings = {};
  const colors = ['', ' #ff686e', '#ffa361', '#ffd766', '#51d59b', '#61caff', '#ad98ff', '#ff86c4'];
  const titles = { all: 'Все звуки', frequent: 'Частые звуки', server: 'Сервер', custom: 'Мои звуки', favorites: 'Избранное' };
  function toast(s) {
    const t = $('#toast');
    t.textContent = s;
    t.classList.add('show');
    clearTimeout(toast.timer);
    toast.timer = setTimeout(() => t.classList.remove('show'), 3000);
  }
  let saveError = false, writes = 0, exchanging = false;
  function snapshot() {
    return { ...lib, clips: lib.clips.map(c => ({ ...c })), history: [...lib.history],
      categories: [...lib.categories], quickSlots: [...lib.quickSlots],
      soundSets: lib.soundSets.map(s => ({ ...s, ids: [...s.ids] })) };
  }
  function save(checkpoint = false, full = true) {
    audio.setLibrary(lib);
    const version = snapshot();
    if(++writes===1)desk.writeState?.('saving');
    saveChain = saveChain.then(() => desk.save(version, checkpoint)).then(() => {
      saveError = false;
      $('#save-status').textContent = '';
    }, error => {
      saveError = true;
      $('#save-status').textContent = 'Изменения не сохранены · Экспорт в меню «Ещё»';
      toast(error.message);
    }).finally(()=>{
      if(--writes===0)desk.writeState?.(saveError?'failed':'ready');
    });
    sync(full);
    return saveChain;
  }
  function changed(checkpoint = true) {
    save(checkpoint);
    render();
  }
  function editable() {
    if (locked) {
      toast('Снимите защиту от изменений');
      return false;
    }
    return true;
  }
  function find(id) {
    return lib.clips.find(c => c.id === id);
  }
  function visible() {
    let items = lib.clips.filter(c => (!query || [c.name, c.category].some(x => (x || '').toLowerCase().includes(query))) && (!category || c.category === category) && (tab === 'all' || tab === 'frequent' || tab === 'favorites' && c.favorite || tab === 'server' && c.section === 'server' || tab === 'custom' && c.section === 'custom'));
    if (tab === 'frequent')
      items = items.sort((a, b) => (b.count || 0) - (a.count || 0)).slice(0, 6);
    else if (sort === 'name')
      items.sort((a, b) => a.name.localeCompare(b.name, 'ru'));
    else if (sort === 'count')
      items.sort((a, b) => (b.count || 0) - (a.count || 0));
    return items.sort((a, b) => Number(!!b.pinned) - Number(!!a.pinned));
  }
  function image(c) {
    if (!c.image)
      return '<span class="fallback">♫</span>';
    let src = c.image.startsWith('data:') ? c.image : 'data:image/png;base64,' + c.image;
    return `<img draggable="false" loading="lazy" src="${esc(src)}" alt="">`;
  }
  const playOverlay = `<span class="play-overlay" aria-hidden="true">
    <svg class="clip-play-icon" width="18" height="18" viewBox="0 0 24 24"><path fill="currentColor" d="M8 5a1 1 0 0 1 1.5-.9l11 7a1 1 0 0 1 0 1.8l-11 7A1 1 0 0 1 8 19Z"/></svg>
    <svg class="clip-stop-icon" width="16" height="16" viewBox="0 0 24 24"><rect x="5" y="5" width="14" height="14" rx="2" fill="currentColor"/></svg>
    <span class="clip-play-count"></span>
  </span>`;
  function clipCard(c) {
    const name = esc(c.name);
    const label = `aria-label="Воспроизвести ${name}"`;
    const art = `${image(c)}${playOverlay}`;
    const repeat = `<button class="repeat" data-action="repeat" aria-label="Ещё раз — ${name}" title="Запустить ещё одну копию · Shift + нажатие">
      <img class="control-icon" draggable="false" alt="" src="icons/plus-one.webp"></button>`;
    const title = `<span class="clip-name" title="${name}">${name}</span>`;
    const badge = c.pinned || c.favorite ? `<span class="badge" title="${c.pinned ? 'Закреплено ' : ''}${c.favorite ? 'Избранное' : ''}">${c.pinned ? '◆ ' : ''}${c.favorite ? '★' : ''}</span>` : '';
    const menu = `<button class="dots" data-action="menu" aria-label="Действия: ${name}"><svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><circle cx="5" cy="12" r="1.7"/><circle cx="12" cy="12" r="1.7"/><circle cx="19" cy="12" r="1.7"/></svg></button>`;
    const meta = `<span class="clip-meta">${c.labelColor ? `<span class="color-dot" style="background:${colors[c.labelColor] || colors[1]}"></span>` : ''}${esc(c.category || (c.section === 'custom' ? 'Мои звуки' : 'Сервер'))}${c.hotkey ? ' · ' + esc(c.hotkey.replace(/Key|Digit/g, '')) : ''}</span>`;
    const contents = view === 'list'
      ? `<button class="list-play" data-action="play" ${label}><span class="art">${art}</span>${title}${meta}</button>${badge}${menu}`
      : `<div class="art" data-action="play" role="button" tabindex="0" ${label}>${art}</div>${badge}<div class="clip-info">${title}${menu}</div>${meta}`;
    return `<article class="clip" data-id="${esc(c.id)}" draggable="${!locked && sort === 'manual' && tab !== 'frequent'}">${contents}${repeat}<div class="progress"></div></article>`;
  }
  function render() {
    if (!lib)
      return;
    $('#lock').classList.toggle('locked', locked);
    $('#lock').setAttribute('aria-pressed', String(locked));
    $('#lock span').textContent = locked ? 'Защита включена' : 'Защита выключена';
    $('#section-title').textContent = titles[tab];
    const items = visible();
    $('#section-count').textContent = items.length;
    document.querySelectorAll('[data-tab]').forEach(x => x.classList.toggle('active', x.dataset.tab === tab));
    document.querySelectorAll('[data-view]').forEach(x => x.classList.toggle('active', x.dataset.view === view));
    $('#sort').value = sort;
    $('#volume').value = Math.round((lib.localVolume ?? .7) * 100);
    $('#volume-value').textContent = $('#volume').value + '%';
    $('#category').innerHTML = '<option value="">Все категории</option>' + lib.categories.map(c => `<option value="${esc(c)}" ${category === c ? 'selected' : ''}>${esc(c)}</option>`).join('');
    const box = $('#clips');
    box.className = 'clips ' + view;
    box.innerHTML = items.map(clipCard).join('');
    $('#empty').hidden = items.length > 0;
    updatePlaying();
  }
  function updatePlaying() {
    if (!lib)
      return;
    const states = audio.state() || [];
    updateStopButton(states, audio.isPreviewing?.());
    document.querySelectorAll('.clip').forEach(el => {
      const s = states.find(x => x.id === el.dataset.id);
      if (el.classList.contains('playing') !== !!s) {
        el.classList.toggle('playing', !!s);
        const label = (s ? 'Остановить ' : 'Воспроизвести ') + el.querySelector('.clip-name').textContent;
        el.querySelector('[data-action=play]').setAttribute('aria-label', label);
      }
      el.querySelector('.progress').style.width = ((s?.progress || 0) * 100) + '%';
      el.querySelector('.clip-play-count').textContent = s?.count > 1 ? '×' + s.count : '';
    });
    const on = audio.isTransmitting();
    $('#transmission').hidden = !on;
    $('#transmission-text').textContent = audio.isMicOn() ? 'Передача включена · микрофон активен' : 'Передача эффектов включена';
    sync(false);
  }
  function sync(full) {
    if (!lib || !window.desk?.sync)
      return;
    let source = lib.soundSets.find(s => s.name === lib.slotSet);
    const payload = { slots: source ? source.ids.slice(0, 8) : lib.quickSlots, slotSet: lib.slotSet, playing: audio.state(), preview: !!audio.isPreviewing?.(), transmitting: audio.isTransmitting(), mic: audio.isMicOn(), volume: lib.localVolume };
    if (full) {
      payload.clips = lib.clips.map(({ id, name, image, favorite, count, pinned }) => ({ id, name, image, favorite, count, pinned }));
      payload.sets = lib.soundSets;
    }
    const key = full ? '' : JSON.stringify(payload);
    if (full || key !== lastSync) {
      lastSync = key;
      desk.sync(payload);
    }
  }
  function play(c, stack = false) {
    if (c && !exchanging)
      audio.play(c, stack);
  }
  function closePopover() {
    $('#popover').hidden = true;
  }
  function menu(anchor, items) {
    const p = $('#popover');
    p.innerHTML = items.map((x, i) => x === null ? '<hr>' : `<button data-i="${i}" ${x.disabled ? 'disabled' : ''}>${x.html || esc(x.text)}</button>`).join('');
    p.hidden = false;
    const r = anchor.getBoundingClientRect();
    p.style.left = Math.max(8, Math.min(innerWidth - p.offsetWidth - 8, r.left)) + 'px';
    p.style.top = Math.max(8, Math.min(innerHeight - p.offsetHeight - 8, r.bottom + 6)) + 'px';
    p.onclick = e => {
      e.stopPropagation();
      const b = e.target.closest('button');
      if (!b)
        return;
      const fn = items[+b.dataset.i]?.run;
      closePopover();
      fn?.();
    };
  }
  function modal(title, body, actions = []) {
    const root = $('#modal-root');
    root.innerHTML = `<div class="modal-backdrop"><div class="modal" role="dialog" aria-modal="true"><div class="modal-head"><h2>${esc(title)}</h2><button aria-label="Закрыть"><svg class="ui-icon" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg></button></div><div class="modal-body">${body}</div><div class="modal-actions">${actions.map((x, i) => `<button class="${x.primary ? 'primary' : 'soft'}" data-action="${i}">${esc(x.text)}</button>`).join('')}</div></div></div>`;
    const backdrop = root.firstElementChild, box = backdrop.firstElementChild;
    const app = $('.app');
    const previous = document.activeElement;
    app.inert = true;
    const close = () => {
      if (!backdrop.isConnected)
        return;
      backdrop.remove();
      app.inert = false;
      if (previous?.isConnected)
        previous.focus();
    };
    box.querySelector('.modal-head button').focus();
    box.querySelector('.modal-head button').onclick = close;
    backdrop.onclick = e => {
      if (e.target === backdrop)
        close();
    };
    box.querySelectorAll('[data-action]').forEach(b => b.onclick = () => actions[+b.dataset.action].run(close, box));
    return { box, close };
  }
  function promptName(title, value, done) {
    const m = modal(title, `<p>Название · до 40 символов</p><input type="text" maxlength="40" value="${esc(value || '')}">`, [{ text: 'Отмена', run: c => c() }, { text: 'Сохранить', primary: true, run: (close, box) => {
          const n = box.querySelector('input').value.trim();
          if (!n) {
            toast('Введите название');
            return;
          }
          if (done(n) !== false)
            close();
        } }]);
    const input = m.box.querySelector('input');
    input.focus();
    input.select();
    input.onkeydown = e => {
      if (e.key === 'Enter') {
        e.preventDefault();
        m.box.querySelector('.modal-actions .primary').click();
      }
    };
  }
  function confirmAction(title, text, done) {
    modal(title, `<p>${esc(text)}</p>`, [{ text: 'Отмена', run: c => c() }, { text: 'Продолжить', primary: true, run: c => {
          c();
          done();
        } }]);
  }
  function moveClip(c, step) {
    if (!editable())
      return;
    const group = visible().filter(x => !!x.pinned === !!c.pinned);
    const target = group[group.indexOf(c) + step];
    if (!target)
      return;
    const from = lib.clips.indexOf(c), to = lib.clips.indexOf(target);
    lib.clips.splice(to, 0, lib.clips.splice(from, 1)[0]);
    changed();
  }
  function clipMenu(c, anchor) {
    menu(anchor, [
      { text: '▶ Воспроизвести', run: () => play(c) },
      { text: '＋ Воспроизвести ещё раз', run: () => play(c, true) },
      null,
      { text: 'Изменить звук', run: () => edit(c) },
      { text: c.pinned ? 'Открепить' : 'Закрепить вверху', run: () => {
          if (editable()) {
            c.pinned = !c.pinned;
            changed();
          }
        } },
      { text: c.favorite ? 'Убрать из избранного' : 'В избранное', run: () => {
          if (editable()) {
            c.favorite = !c.favorite;
            changed();
          }
        } },
      { text: 'Категория звука', run: () => clipCategory(c, anchor) },
      { text: 'Цвет метки', run: () => colorMenu(c, anchor) },
      ...(sort === 'manual' && tab !== 'frequent' ? [{ text: 'Выше в списке', run: () => moveClip(c, -1) }, { text: 'Ниже в списке', run: () => moveClip(c, 1) }] : []),
      { text: 'Добавить в наборы', run: () => membership(c) },
      { text: 'Назначить в слот', run: () => slots(c) },
      null,
      { text: 'Удалить звук', run: () => {
          if (editable())
            confirmAction('Удалить звук?', `«${c.name}» будет удалён из библиотеки и наборов.`, () => {
              lib.clips = lib.clips.filter(x => x.id !== c.id);
              lib.quickSlots = lib.quickSlots.map(x => x === c.id ? '' : x);
              lib.soundSets.forEach(s => s.ids = s.ids.filter(x => x !== c.id));
              lib.history = lib.history.filter(x => x !== c.id);
              audio.stop(c.id);
              changed();
            });
        } }
    ]);
  }
  function colorMenu(c, anchor) {
    menu(anchor, ['Без метки', 'Красная', 'Оранжевая', 'Жёлтая', 'Зелёная', 'Голубая', 'Фиолетовая', 'Розовая'].map((name, i) => ({ html: `<span class="color-dot" style="background:${colors[i] || '#777'}"></span>${name}${c.labelColor === i ? ' ✓' : ''}`, run: () => {
        if (editable()) {
          c.labelColor = i;
          changed();
        }
      } })));
  }
  async function edit(c) {
    if (!editable())
      return;
    if (!c && lib.clips.length >= 500) {
      toast('Уже добавлено 500 звуков');
      return;
    }
    try {
      const result = await window.editClip(c || null, lib);
      if (result) {
        if (c) {
          const i = lib.clips.findIndex(x => x.id === c.id);
          if (i < 0)
            return;
          lib.clips[i] = { ...result, count: lib.clips[i].count };
        }
        else
          lib.clips.push(result);
        changed();
      }
    }
    catch (e) {
      toast('Ошибка редактора: ' + e.message);
    }
  }
  function membership(c) {
    if (!editable())
      return;
    const body = lib.soundSets.length ? lib.soundSets.map((s, i) => `<div class="modal-row"><label><input type="checkbox" data-set="${i}" ${s.ids.includes(c.id) ? 'checked' : ''}> ${esc(s.name)}</label></div>`).join('') : '<p>Создайте набор в меню «Ещё».</p>';
    modal('Наборы · ' + c.name, body, [{ text: 'Готово', primary: true, run: (close, box) => {
          box.querySelectorAll('[data-set]').forEach(ch => {
            const s = lib.soundSets[+ch.dataset.set], has = s.ids.includes(c.id);
            if (ch.checked && !has)
              s.ids.push(c.id);
            if (!ch.checked && has)
              s.ids = s.ids.filter(id => id !== c.id);
          });
          changed();
          close();
        } }]);
  }
  function sets() {
    const rows = lib.soundSets.map((s, i) => `<div class="modal-row"><div class="grow"><strong>${esc(s.name)}</strong><div class="muted">${s.ids.length} звуков</div></div><button data-set-open="${i}">Открыть</button><button data-set-rename="${i}" aria-label="Переименовать">✎</button><button data-set-delete="${i}" class="danger" aria-label="Удалить">×</button></div>`).join('');
    const m = modal('Наборы', `<p>До 50 наборов. Один звук может входить в несколько наборов.</p>${rows || '<p>Наборов пока нет.</p>'}`, [{ text: 'Закрыть', run: c => c() }, { text: '＋ Создать', primary: true, run: c => {
          if (!editable())
            return;
          if (lib.soundSets.length >= 50) {
            toast('Достигнут предел: 50 наборов');
            return;
          }
          c();
          promptName('Новый набор', '', n => {
            if (lib.soundSets.some(s => s.name.toLowerCase() === n.toLowerCase())) {
              toast('Такой набор уже существует');
              return false;
            }
            lib.soundSets.push({ name: n, ids: [] });
            changed();
            sets();
          });
        } }]);
    m.box.querySelectorAll('[data-set-open]').forEach(b => b.onclick = () => {
      m.close();
      setDetail(lib.soundSets[+b.dataset.setOpen]);
    });
    m.box.querySelectorAll('[data-set-rename]').forEach(b => b.onclick = () => {
      if (!editable())
        return;
      let s = lib.soundSets[+b.dataset.setRename];
      m.close();
      promptName('Переименовать набор', s.name, n => {
        if (lib.soundSets.some(x => x !== s && x.name.toLowerCase() === n.toLowerCase())) {
          toast('Такой набор уже существует');
          return false;
        }
        if (lib.slotSet === s.name)
          lib.slotSet = n;
        s.name = n;
        changed();
        sets();
      });
    });
    m.box.querySelectorAll('[data-set-delete]').forEach(b => b.onclick = () => {
      if (!editable())
        return;
      const s = lib.soundSets[+b.dataset.setDelete];
      m.close();
      confirmAction('Удалить набор?', `Звуки из «${s.name}» останутся в библиотеке.`, () => {
        lib.soundSets = lib.soundSets.filter(x => x !== s);
        if (lib.slotSet === s.name)
          lib.slotSet = '';
        changed();
        sets();
      });
    });
  }
  function setDetail(s) {
    const rows = s.ids.map((id, i) => {
      const c = find(id);
      return c ? `<div class="modal-row"><div class="grow">${esc(c.name)}</div><button data-up="${i}" title="Выше">↑</button><button data-down="${i}" title="Ниже">↓</button><button data-remove="${i}" title="Убрать">×</button></div>` : '';
    }).join('');
    const m = modal(s.name, rows || '<p>Добавьте звуки через меню карточки.</p>', [{ text: 'Назад', run: c => {
          c();
          sets();
        } }, { text: 'Использовать в мини-панели', primary: true, run: c => {
          if (editable()) {
            lib.slotSet = s.name;
            changed();
            c();
            toast('Источник мини-панели: ' + s.name);
          }
        } }]);
    ['up', 'down', 'remove'].forEach(action => m.box.querySelectorAll(`[data-${action}]`).forEach(b => b.onclick = () => {
      if (!editable())
        return;
      const i = +b.dataset[action];
      if (action === 'remove')
        s.ids.splice(i, 1);
      else {
        const j = i + (action === 'up' ? -1 : 1);
        if (j >= 0 && j < s.ids.length)
          [s.ids[i], s.ids[j]] = [s.ids[j], s.ids[i]];
      }
      changed();
      m.close();
      setDetail(s);
    }));
  }
  function slots(assignClip) {
    if (assignClip && !editable())
      return;
    const opts = '<option value="">Пусто</option>' + lib.clips.map(c => `<option value="${esc(c.id)}">${esc(c.name)}</option>`).join('');
    const rows = Array.from({ length: 8 }, (_, i) => `<div class="modal-row"><strong>${i + 1}</strong><select data-slot="${i}" style="max-width:none;flex:1">${opts}</select>${assignClip ? `<button data-assign="${i}">Назначить</button>` : ''}</div>`).join('');
    const source = `<select id="source" style="max-width:none;width:100%"><option value="">Мои слоты</option>${lib.soundSets.map(s => `<option value="${esc(s.name)}">Набор · ${esc(s.name)}</option>`).join('')}</select>`;
    const m = modal('Слоты мини-панели', `<p>Источник для мини-панели и радиального выбора</p>${source}<p>Ручные назначения</p>${rows}`, [{ text: 'Готово', primary: true, run: c => c() }]);
    m.box.querySelector('#source').value = lib.slotSet;
    m.box.querySelector('#source').onchange = e => {
      if (!editable()) {
        e.target.value = lib.slotSet;
        return;
      }
      lib.slotSet = e.target.value;
      changed();
    };
    m.box.querySelectorAll('[data-slot]').forEach(el => {
      const i = +el.dataset.slot;
      el.value = lib.quickSlots[i] || '';
      el.onchange = () => {
        if (!editable()) {
          el.value = lib.quickSlots[i] || '';
          return;
        }
        assign(i, el.value);
        m.close();
        slots(assignClip);
      };
    });
    m.box.querySelectorAll('[data-assign]').forEach(el => el.onclick = () => {
      assign(+el.dataset.assign, assignClip.id);
      m.close();
      toast('Слот назначен');
    });
  }
  function assign(i, id) {
    while (lib.quickSlots.length < 8)
      lib.quickSlots.push('');
    const old = lib.quickSlots.indexOf(id);
    if (id && old >= 0)
      [lib.quickSlots[i], lib.quickSlots[old]] = [lib.quickSlots[old], lib.quickSlots[i]];
    else
      lib.quickSlots[i] = id;
    changed();
  }
  function history() {
    const rows = lib.history.map(id => find(id)).filter(Boolean).map(c => `<div class="modal-row"><span class="grow">${esc(c.name)}</span><button data-id="${esc(c.id)}">▶</button></div>`).join('');
    const m = modal('История · сначала новые', rows || '<p>История запусков пуста.</p>', [{ text: 'Очистить', run: c => {
          if (editable()) {
            lib.history = [];
            changed(false);
            c();
          }
        } }, { text: 'Закрыть', primary: true, run: c => c() }]);
    m.box.querySelectorAll('[data-id]').forEach(b => b.onclick = () => play(find(b.dataset.id)));
  }
  function clipCategory(c, anchor) {
    if (!editable())
      return;
    menu(anchor, ['', ...lib.categories].map(name => ({ text: (name || 'Без категории') + (c.category === name ? ' ✓' : ''), run: () => {
        c.category = name;
        changed();
      } })));
  }
  function categories() {
    if (!editable())
      return;
    const rows = lib.categories.map((c, i) => `<div class="modal-row"><span class="grow">${esc(c)}</span><button data-rename="${i}">✎</button><button data-delete="${i}">×</button></div>`).join('');
    const m = modal('Категории', rows || '<p>Категорий пока нет.</p>', [{ text: 'Закрыть', run: c => c() }, { text: '＋ Создать', primary: true, run: c => {
          if (lib.categories.length >= 50) {
            toast('Уже создано 50 категорий');
            return;
          }
          c();
          promptName('Новая категория', '', n => {
            if (lib.categories.some(v => v.toLowerCase() === n.toLowerCase())) {
              toast('Категория уже существует');
              return false;
            }
            lib.categories.push(n);
            changed();
            categories();
          });
        } }]);
    m.box.querySelectorAll('[data-rename]').forEach(b => b.onclick = () => {
      const old = lib.categories[+b.dataset.rename];
      m.close();
      promptName('Переименовать категорию', old, n => {
        if (lib.categories.some(v => v !== old && v.toLowerCase() === n.toLowerCase())) {
          toast('Категория уже существует');
          return false;
        }
        lib.categories[lib.categories.indexOf(old)] = n;
        lib.clips.forEach(c => {
          if (c.category === old)
            c.category = n;
        });
        if (category === old)
          category = n;
        changed();
        categories();
      });
    });
    m.box.querySelectorAll('[data-delete]').forEach(b => b.onclick = () => {
      const name = lib.categories[+b.dataset.delete];
      m.close();
      confirmAction('Удалить категорию?', `Звуки из «${name}» останутся в библиотеке.`, () => {
        lib.categories = lib.categories.filter(c => c !== name);
        lib.clips.forEach(c => {
          if (c.category === name)
            c.category = '';
        });
        if (category === name)
          category = '';
        changed();
        categories();
      });
    });
  }
  function more(anchor) {
    menu(anchor, [
      { text: '↻ Повторить последний', run: () => play(find(lib.history[0])) },
      { text: '⤨ Случайный звук', run: () => {
          const v = visible();
          const pool = v.length > 1 ? v.filter(c => c.id !== lib.history[0]) : v;
          if (pool.length)
            play(pool[Math.floor(Math.random() * pool.length)]);
          else
            toast('Нет подходящих звуков');
        } },
      { text: '◷ История', run: history },
      { text: '▤ Наборы', run: sets },
      { text: '▦ Слоты мини-панели', run: () => slots() },
      { text: 'Категории', run: categories },
      null,
      { text: 'Импорт библиотеки…', run: async () => {
          if (!editable())
            return;
          try {
            exchanging=true;
            audio.stop();
            audio.disableTransmission();
            await flushVolume();
            await saveChain;
            const next = await desk.importFile();
            if (next) {
              await desk.save(next, true);
              audio.disableTransmission();
              audio.stop();
              lib = next;
              category = '';
              saveError = false;
              desk.writeState?.('ready');
              $('#save-status').textContent = '';
              audio.setLibrary(lib);
              render();
              sync(true);
              toast('Библиотека импортирована');
            }
          }
          catch (e) {
            toast('Ошибка импорта: ' + e.message);
          }finally{exchanging=false;}
        } },
      { text: 'Экспорт библиотеки…', run: async () => {
          try {
            await saveChain;
            if (await (saveError ? desk.exportFile(snapshot()) : desk.exportFile()))
              toast('Библиотека экспортирована');
          }
          catch (e) {
            toast('Ошибка экспорта: ' + e.message);
          }
        } },
      { text: 'Восстановить предыдущую', run: async () => {
          if (!editable())
            return;
          try {
            exchanging=true;
            audio.stop();
            audio.disableTransmission();
            await flushVolume();
            await saveChain;
            const next = await desk.restore();
            if (next) {
              audio.disableTransmission();
              audio.stop();
              lib = next;
              category = '';
              saveError = false;
              desk.writeState?.('ready');
              $('#save-status').textContent = '';
              audio.setLibrary(lib);
              render();
              sync(true);
              toast('Предыдущая библиотека восстановлена');
            }
          }
          catch (e) {
            toast('Ошибка восстановления: ' + e.message);
          }finally{exchanging=false;}
        } }
    ]);
  }
  function support() {
    modal('Как поддержать канал', '<p>Выберите адрес для копирования. Проверьте сеть перед переводом.</p><div class="modal-row"><div class="grow"><strong>USDT · TRC20</strong><p>TREtSobmu6zjQEmEJPHuqCp1upZLcK9mLK</p></div><button data-wallet="0">Копировать</button></div><div class="modal-row"><div class="grow"><strong>Gram · TON network</strong><p style="overflow-wrap:anywhere">UQDD4aCbMQTfxRa8vE5xpVOT9jAXjWPiVR-_nz0SoD0ID9L7</p></div><button data-wallet="1">Копировать</button></div>', [{ text: 'Закрыть', primary: true, run: c => c() }]).box.querySelectorAll('[data-wallet]').forEach(b => b.onclick = async () => {
      try {
        await desk.copyWallet(+b.dataset.wallet);
        toast('Адрес скопирован');
      }
      catch {
        toast('Не удалось скопировать адрес');
      }
    });
  }
  async function appSettings() {
    try {
      settings = await desk.settings();
    }
    catch (e) {
      toast(e.message);
    }
    const m = modal('Настройки', `<div class="modal-row"><label class="grow">Масштаб панели <select id="scale">${[75, 90, 100, 110, 125, 150].map(n => `<option value="${n}">${n}%</option>`).join('')}</select></label></div><div class="modal-row"><label class="grow"><input id="multi" type="checkbox" ${lib.multi ? 'checked' : ''}> Наложение разных звуков</label></div><div class="modal-row"><label class="grow"><input id="normalize" type="checkbox" ${lib.normalize ? 'checked' : ''}> Выравнивание в наушниках</label></div><div class="modal-row"><label class="grow">Эффекты в канал <input id="remote-volume" type="range" min="0" max="100" value="${Math.round((lib.remoteVolume ?? .7) * 100)}"></label></div><div class="modal-row"><label class="grow"><input id="global" type="checkbox" ${settings.globalKeys ? 'checked' : ''}> Глобальные сочетания клавиш</label></div><div class="modal-row"><label class="grow"><input id="tray" type="checkbox" ${settings.tray ? 'checked' : ''}> Сворачивать в системный трей</label></div><div class="modal-row"><label class="grow"><input id="top" type="checkbox" ${settings.top ? 'checked' : ''}> Мини-панель поверх окон</label></div><div class="modal-row"><label class="grow">Количество слотов <select id="slot-count">${[4, 5, 6, 7, 8].map(n => `<option ${settings.slots === n ? 'selected' : ''}>${n}</option>`).join('')}</select></label></div><div class="modal-row"><label class="grow">Прозрачность при простое <input id="opacity" type="range" min="40" max="100" value="${Math.round((settings.opacity ?? 1) * 100)}"></label></div><p id="failed"></p>`, [{ text: 'Настройка вывода звука и проверка', run: c => {
          c();
          audio.openSettings();
        } }, { text: 'Готово', primary: true, run: c => c() }]);
    const box = m.box;
    box.querySelector('#scale').value = scale;
    box.querySelector('#scale').onchange = e => applyScale(+e.target.value);
    box.querySelector('#failed').textContent = settings.failed?.length ? 'Не зарегистрированы: ' + settings.failed.join(', ') : '';
    ['multi', 'normalize'].forEach(k => box.querySelector('#' + k).onchange = e => {
      lib[k] = e.target.checked;
      changed();
    });
    box.querySelector('#remote-volume').onchange = e => {
      lib.remoteVolume = +e.target.value / 100;
      changed();
    };
    async function configure() {
      try {
        settings = await desk.configure({ globalKeys: box.querySelector('#global').checked, tray: box.querySelector('#tray').checked, top: box.querySelector('#top').checked, slots: +box.querySelector('#slot-count').value, opacity: +box.querySelector('#opacity').value / 100 });
        box.querySelector('#failed').textContent = settings.failed?.length ? 'Не зарегистрированы: ' + settings.failed.join(', ') : '';
      }
      catch (e) {
        toast('Ошибка настройки: ' + e.message);
      }
    }
    ['global', 'tray', 'top', 'slot-count', 'opacity'].forEach(k => box.querySelector('#' + k).onchange = configure);
  }
  function brandMenu(anchor) {
    menu(anchor, [
      { text: 'Сайт CTRL_RA ↗', run: () => desk.openLink('https://www.ctrl-ra.org/') },
      { text: 'Telegram ↗', run: () => desk.openLink('https://t.me/ctrl_ra') },
      { text: 'ВКонтакте ↗', run: () => desk.openLink('https://vk.ru/ctrl_ra') },
      null,
      { text: 'Как поддержать канал', run: support }
    ]);
  }
  function miniMenu(anchor) {
    menu(anchor, [
      { text: 'Стандартная панель', run: () => desk.mini('standard') },
      { text: 'Мини-панель', run: () => desk.mini('mini') },
      { text: 'Радиальный выбор', run: () => desk.mini('ring') },
      { text: 'Настроить слоты', run: () => slots() }
    ]);
  }
  let scale = Number(localStorage.getItem('scale')) || 100;
  function applyScale(value) {
    scale = [75, 90, 100, 110, 125, 150].includes(value) ? value : 100;
    localStorage.setItem('scale', scale);
    document.querySelector('.app').style.zoom = scale / 100;
  }
  let volumeTimer;
  function flushVolume(){
    if(!volumeTimer)return;
    clearTimeout(volumeTimer);volumeTimer=null;
    return save(false,false);
  }
  function setup() {
    applyScale(scale);
    document.addEventListener('click', e => {
      if (!e.target.closest('#popover') && !e.target.closest('#more,#brand,#mini,.dots'))
        closePopover();
    });
    $('#brand').onclick = e => brandMenu(e.currentTarget);
    $('#more').onclick = e => more(e.currentTarget);
    $('#mini').onclick = e => miniMenu(e.currentTarget);
    $('#settings').onclick = appSettings;
    $('#sound-check').onclick = audio.openSettings;
    $('#transmission-settings').onclick = audio.openSettings;
    $('#add').onclick = $('#empty-add').onclick = () => edit(null);
    $('#stop').onclick = () => audio.stop();
    $('#disable-transmission').onclick = () => audio.disableTransmission();
    $('#lock').onclick = () => {
      locked = !locked;
      localStorage.setItem('locked', locked);
      render();
    };
    $('#search').oninput = e => {
      query = e.target.value.trim().toLowerCase();
      render();
    };
    $('#category').onchange = e => {
      category = e.target.value;
      render();
    };
    $('#volume').oninput = e => {
      lib.localVolume = +e.target.value / 100;
      $('#volume-value').textContent = e.target.value + '%';
      audio.setLibrary(lib);
    };
    $('#volume').onchange = () => save(false, false);
    $('#sort').onchange = e => {
      sort = e.target.value;
      localStorage.setItem('sort', sort);
      render();
    };
    document.querySelectorAll('[data-tab]').forEach(b => b.onclick = () => {
      tab = b.dataset.tab;
      render();
    });
    document.querySelectorAll('[data-view]').forEach(b => b.onclick = () => {
      view = b.dataset.view;
      localStorage.setItem('view', view);
      render();
    });
    $('#clips').onclick = e => {
      const el = e.target.closest('.clip');
      if (!el)
        return;
      const c = find(el.dataset.id);
      if (e.target.closest('[data-action=menu]'))
        clipMenu(c, e.target.closest('button'));
      else if (e.target.closest('[data-action=repeat]'))
        play(c, true);
      else if (e.target.closest('[data-action=play]'))
        play(c, e.shiftKey);
    };
    $('#clips').oncontextmenu = e => {
      const el = e.target.closest('.clip');
      if (el) {
        e.preventDefault();
        clipMenu(find(el.dataset.id), el);
      }
    };
    $('#clips').onkeydown = e => {
      if ((e.key === 'Enter' || e.key === ' ') && e.target.matches('.art[role=button]')) {
        e.preventDefault();
        play(find(e.target.closest('.clip').dataset.id), e.shiftKey);
      }
    };
    let drag;
    $('#clips').ondragstart = e => {
      const card = e.target.closest('.clip');
      drag = card?.draggable ? card.dataset.id : null;
      if (!drag)
        e.preventDefault();
    };
    $('#clips').ondragend = () => {
      drag = null;
    };
    $('#clips').ondragover = e => {
      if (drag)
        e.preventDefault();
    };
    $('#clips').ondrop = e => {
      e.preventDefault();
      const dest = e.target.closest('.clip')?.dataset.id;
      if (!drag || !dest || drag === dest || !editable())
        return;
      let a = lib.clips.findIndex(c => c.id === drag), b = lib.clips.findIndex(c => c.id === dest);
      const from = lib.clips[a], to = lib.clips[b];
      if (from.pinned !== to.pinned) {
        toast('Перетаскивайте звуки внутри одной группы закрепления');
        return;
      }
      lib.clips.splice(b, 0, lib.clips.splice(a, 1)[0]);
      drag = null;
      changed();
    };
    document.addEventListener('keydown', e => {
      if (e.defaultPrevented || e.isComposing || document.querySelector('dialog[open]'))
        return;
      if (e.key === 'Escape') {
        if(!$('#modal-root').children.length&&$('#popover').hidden)audio.stop();
        closePopover();
        $('#modal-root .modal-head button')?.click();
        return;
      }
      if ($('#modal-root').children.length)
        return;
      if ((e.ctrlKey || e.metaKey) && e.code === 'KeyK') {
        e.preventDefault();
        $('#search').focus();
        return;
      }
      if (/INPUT|TEXTAREA|SELECT/.test(document.activeElement.tagName) || e.ctrlKey || e.altKey || e.metaKey || e.repeat)
        return;
      if (e.key === 'ContextMenu' || (e.shiftKey && e.code === 'F10')) {
        const card = e.target.closest('.clip');
        if (card) {
          e.preventDefault();
          clipMenu(find(card.dataset.id), card.querySelector('.dots'));
          return;
        }
      }
      const key = (e.shiftKey ? 'Shift+' : '') + e.code;
      const c = lib.clips.find(c => c.hotkey === key);
      if (c) {
        e.preventDefault();
        play(c);
      }
    });
    audio.onStart = c => {
      c.count = Math.min(2147483647, (c.count || 0) + 1);
      lib.history.unshift(c.id);
      lib.history = lib.history.slice(0, 50);
      save(false, false);
      desk.sync?.({stat:{id:c.id,count:c.count}});
      if (tab === 'frequent' || sort === 'count')
        render();
      else
        updatePlaying();
    };
    audio.onChange = updatePlaying;
    audio.onMixChange = () => save(false, false);
    audio.report = toast;
    desk.onCommand((cmd, arg) => {
      if (cmd === 'play' || cmd === 'repeat')
        play(find(arg), cmd === 'repeat');
      else if (cmd === 'stop')
        audio.stop();
      else if (cmd === 'disable' || cmd === 'mute') {
        audio.disableTransmission();
        audio.stopPreview();
      }
      else if (cmd === 'volume' && !exchanging) {
        lib.localVolume = Math.max(0, Math.min(1, +arg));
        audio.setLibrary(lib);
        $('#volume').value = Math.round(lib.localVolume * 100);
        $('#volume-value').textContent = $('#volume').value + '%';
        clearTimeout(volumeTimer);
        volumeTimer = setTimeout(flushVolume, 100);
        sync(false);
      }
      else if (cmd === 'slotSet') {
        if (editable() && (arg === '' || lib.soundSets.some(s => s.name === arg))) {
          lib.slotSet = arg;
          changed();
        }
      }
      else if (cmd === 'settings')
        appSettings();
    });
    setInterval(() => {
      if (audio.state().length)
        updatePlaying();
    }, 200);
  }
  (async () => {
    try {
      lib = await desk.load();
      lib.history = lib.history || [];
      lib.quickSlots = lib.quickSlots || [];
      lib.soundSets = lib.soundSets || [];
      lib.categories = lib.categories || [];
      settings = await desk.settings();
      audio.setLibrary(lib);
      setup();
      render();
      sync(true);
      const warning = await desk.warning?.();
      if (warning)
        toast(warning);
    }
    catch (e) {
      document.body.innerHTML = '<div style="padding:40px;color:#ffb1b8">Не удалось загрузить библиотеку: ' + esc(e.message) + '</div>';
    }
  })();
})();
