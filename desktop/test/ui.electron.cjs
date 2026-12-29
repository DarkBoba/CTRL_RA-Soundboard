// Run with Electron. The renderer uses its actual HTML, client, editor and CSS.
// This in-memory bridge avoids changing the user's library, clipboard or device settings.
const {app, BrowserWindow} = require('electron');
const path = require('node:path');
const assert = require('node:assert/strict');

async function exerciseLibrary() {
  const wait = () => new Promise(resolve=>setTimeout(resolve,30));
  const assert = (ok,msg) => {if(!ok)throw Error(msg)};
  const click = selector => document.querySelector(selector).click();
  const action = text => {
    const button=[...document.querySelectorAll('.popover:not([hidden]) button,.modal button')]
      .find(b=>b.textContent.trim()===text);
    assert(button,'Missing action '+text);
    button.click();
  };
  const key = (key,code,repeat=false) => document.dispatchEvent(
    new KeyboardEvent('keydown',{key,code,repeat,bubbles:true}));
  const create = (menu,name) => {
    click('#more');action(menu);action('＋ Создать');
    const input=document.querySelector('.modal input');
    input.value=name;
    input.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));
    assert(document.querySelector('.modal-row .grow')?.textContent.includes(name),'Name dialog return');
    key('Escape','Escape');
  };
  await wait();
  assert(!bridge.history().length,'No write before first edit');
  const played=[];
  window.audio.play=c=>played.push(c.id);
  key('ф','KeyA');key('ф','KeyA',true);
  assert(played.join()==='a','Mapped key follows physical code and ignores repeat');
  // Drive the real renderer with a deterministic playback state, avoiding audio timing.
  const voices=new Map();
  window.audio.state=()=>[...voices].map(([id,count])=>({id,count,progress:0}));
  window.audio.play=(clip,stack=false)=>{
    const count=voices.get(clip.id)||0;
    if(count&&!stack)voices.delete(clip.id);
    else voices.set(clip.id,Math.min(16,count+1));
    audio.onChange();
  };
  window.audio.stop=()=>{voices.clear();audio.onChange()};
  const countIs=n=>{
    const stop=document.querySelector('#stop'),badge=document.querySelector('#stop-count');
    assert(badge,'Stop count exists');
    assert(stop.dataset.count===String(n),'Stop data count '+n);
    assert(stop.classList.contains('active')===(n>0),'Stop active state '+n);
    assert((badge.hidden || getComputedStyle(badge).display==='none')===(n===0),'Stop count visibility '+n);
    if(n)assert(badge.textContent.trim()===String(n),'Stop count text '+n);
  };
  assert(document.querySelector('.volume svg'),'Volume uses an SVG icon');
  countIs(0);
  for(const view of ['grid','dense','list']){
    click('[data-view='+view+']');
    const plus=document.querySelector('.repeat'),primary=document.querySelector('[data-action=play]');
    const a=plus.getBoundingClientRect(),b=primary.getBoundingClientRect();
    assert(a.width<=26&&a.height<=24&&a.width>0&&a.width*a.height<b.width*b.height/3,'Small hit target '+view);
    const center=document.elementFromPoint(a.left+a.width/2,a.top+a.height/2);
    assert(center.closest('.repeat')===plus,'Repeat above primary '+view);
    primary.click();countIs(1);center.dispatchEvent(new MouseEvent('click',{bubbles:true}));countIs(2);
    plus.click();countIs(3);primary.click();countIs(0);
  }
  click('[data-view=list]');
  click('.clip-name');countIs(1);
  // A point in the unused trailing row area must also activate playback.
  const row=document.querySelector('.clip'),rect=row.getBoundingClientRect();
  assert(row.querySelector('.list-play').getAttribute('aria-label').startsWith('Остановить'), 'Active row action');
  row.querySelector('.progress').style.width='100%';
  assert(document.elementFromPoint(rect.left+80,rect.bottom-2).closest('.list-play'),'Progress allows click through');
  const target=document.elementFromPoint(rect.right-5,rect.top+rect.height/2);
  assert(target && target.closest('.clip')===row,'Free row point belongs to clip');
  target.click();countIs(0);
  click('.clip-name');
  for(let i=1;i<16;i++)document.querySelector('.clip-name').dispatchEvent(new MouseEvent('click',{bubbles:true,shiftKey:true}));
  countIs(16);
  click('[data-tab=favorites]');countIs(16);
  click('[data-tab=all]');countIs(16);
  document.querySelectorAll('.clip-name')[1].click();countIs(17);
  document.querySelectorAll('.clip-name')[1].click();countIs(16);
  click('.dots');countIs(16);
  assert(!document.querySelector('#popover').hidden,'Menu button opens its own menu');
  key('Escape','Escape');
  click('#stop');countIs(0);
  click('[data-view=grid]');
  create('Категории','Реплики');
  create('▤ Наборы','Вызов');
  click('.dots');action('Категория звука');action('Реплики');
  click('.dots');action('Добавить в наборы');click('.modal input');action('Готово');
  click('#more');action('▤ Наборы');action('Открыть');action('Использовать в мини-панели');
  click('.dots');action('Ниже в списке');
  assert(document.querySelector('.clip').dataset.id==='b','Manual reorder');
  click('#lock');click('.dots');action('В избранное');
  assert(!document.querySelector('.clip .badge'),'Protection blocks favorite changes');
  click('#lock');click('#more');action('▤ Наборы');click('[data-set-delete]');action('Продолжить');
  key('Escape','Escape');
  await wait();
  const saved=bridge.history().at(-1);
  assert(saved.clips.length===2 && saved.clips.find(c=>c.id==='a').category==='Реплики','Clip membership and count');
  assert(saved.slotSet==='' && saved.quickSlots.join()==='a,b','Deleting active set restores manual slots');
  assert(saved.clips[0].id==='b' && saved.soundSets.length===0,'Changes persisted');
}

app.whenReady().then(async()=>{
  const win=new BrowserWindow({show:false,webPreferences:{partition:'ui-check',backgroundThrottling:false,preload:path.join(__dirname,'fixture-preload.cjs')}});
  try {
    const web=win.webContents;
    await win.loadFile(path.join(__dirname,'../index.html'));
    web.debugger.attach('1.3');
    const message=await web.executeJavaScript('('+exerciseLibrary.toString()+')().then(()=>null,e=>String(e))',true);
    assert.equal(message,null);
    for(const width of [360,768,1366])for(const zoom of [100,125,150]){
      await web.debugger.sendCommand('Emulation.setDeviceMetricsOverride',{width,height:600,deviceScaleFactor:1,mobile:false});
      const measurement=await web.executeJavaScript(`(async()=>{
        document.querySelector('#settings').click();await new Promise(r=>setTimeout(r,10));
        const el=document.querySelector('#scale');el.value='${zoom}';el.dispatchEvent(new Event('change'));
        document.querySelector('.modal-head button').click();
        document.querySelector('#transmission').hidden=false;
        for(const view of ['grid','dense','list']){
          document.querySelector('[data-view='+view+']').click();
          const clip=document.querySelector('.clip'),plus=clip.querySelector('.repeat').getBoundingClientRect();
          const bounds=clip.getBoundingClientRect(),menu=clip.querySelector('.dots').getBoundingClientRect();
          if(plus.right>bounds.right||plus.left<bounds.left||plus.bottom>bounds.bottom||(view==='list'&&plus.right>=menu.left))throw Error('Repeat bounds '+view);
        }
        document.querySelector('#transmission').hidden=false;
        updateStopButton([{count:16}]);
        const stop=document.querySelector('#stop').getBoundingClientRect();
        const badge=document.querySelector('#stop-count').getBoundingClientRect();
        if (!badge.width || badge.left < stop.left || badge.right > stop.right) throw Error('Stop count clipped');
        updateStopButton([]);
        return [document.documentElement.scrollWidth,stop.right,innerWidth];
      })()`);
      assert(measurement[0]<=width&&measurement[1]<=width,'Overflow at '+width+' and '+zoom+'%: '+measurement);
    }
    console.log('Library interactions, physical hotkeys and nine layout combinations passed.');
    app.exit(0);
  }catch(error){console.error(error);app.exit(1)}
});
