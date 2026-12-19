(() => {
  'use strict';
  const bar = document.createElement('section');
  bar.id = 'remoteBar';
  bar.style.cssText = 'background:#202125;border-radius:10px;padding:12px;display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-bottom:16px';
  bar.innerHTML = '<strong>Пульт</strong><span style="flex:1 1 270px;line-height:1.55;overflow-wrap:anywhere" role="status"></span><button hidden style="background:#316c55">Разрешить</button><button>Включить пульт</button>';
  document.querySelector('.main').prepend(bar);
  const info = bar.querySelector('span'), [allow, power] = bar.querySelectorAll('button');
  info.textContent = 'Только доверенная сеть Wi-Fi. HTTP без шифрования.';
  let session;

  async function send(s, op, extra = {}) {
    const r = await fetch('/api', {method:'POST', headers:{'Content-Type':'application/json'},
      keepalive:op==='disable', body:JSON.stringify({op,key:s.key,...extra})});
    if (!r.ok) throw Error();
    return r.json();
  }

  function end(s, msg) {
    if (session !== s) return;
    session = null;
    clearTimeout(s.timer);
    if (s.key) send(s,'disable').catch(()=>{});
    info.textContent = msg;
    allow.hidden = true;
    power.textContent = 'Включить пульт';
  }

  function unchanged(s) {
    return s.list.length === data.clips.length && s.list.every((item,i) => {
      const c = data.clips[i];
      return c.id === item.id && c.name === item.name && c.audio === item.audio;
    });
  }

  async function poll(s) {
    if (session !== s) return;
    try {
      const started = Date.now();
      const p = await send(s,'poll');
      if (session !== s) return;
      if (Date.now() - started > 2000) throw Error();
      if (s.list && !unchanged(s))
        return end(s,'Библиотека изменилась. Подключите телефон заново.');
      if (p.check && !s.list && p.check !== s.check) {
        s.check = p.check;
        info.textContent = 'Телефон '+p.ip+' · Сверьте число '+p.check+' на телефоне. Разрешить доступ к названиям и управлению звуками?';
        allow.hidden = false;
      }
      if (!p.check && p.ip && s.list) {
        const text = 'Подключён телефон '+p.ip;
        if (info.textContent !== text) info.textContent = text;
        for (const [op,i] of p.commands) {
          const c = data.clips[i];
          if (op==='halt') halt('Пульт · Все звуки остановлены');
          if (op==='stop' && c) stopOne(c.id);
          if (op==='play' && c && c.audio) toggle(c,true);
        }
      }
      s.timer = setTimeout(()=>poll(s), 175);
    } catch {end(s,'Сеанс завершён. Проверьте сервер и подключите телефон заново.')}
  }

  allow.onclick = async () => {
    const s = session;
    if (!s?.check || s.list) return;
    allow.hidden = true;
    s.list = data.clips.map(({id,name,audio})=>({id,name,audio}));
    info.textContent = 'Подключение…';
    try {await send(s,'approve',{check:s.check,names:s.list.map(c=>c.name)})}
    catch {end(s,'Не удалось подтвердить подключение.')}
  };
  power.onclick = async () => {
    if (session) return end(session,'Пульт выключен.');
    const s = session = {};
    power.textContent = 'Отключить';
    info.textContent = 'Запуск…';
    try {
      const reply = await send(s,'enable');
      s.key = reply.key;
      if (session !== s) return send(s,'disable').catch(()=>{});
      info.textContent = 'Откройте на телефоне PHONE_URL · Код на 3 минуты — '+reply.code;
      poll(s);
    } catch {end(s,'Проверьте сервер и отключите пульт в других вкладках.')}
  };
  window.addEventListener('pagehide',()=>{if(session) end(session,'Пульт выключен.')});
})();
