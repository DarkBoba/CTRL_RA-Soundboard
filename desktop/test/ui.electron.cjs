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
        const stop=document.querySelector('#stop').getBoundingClientRect();
        return [document.documentElement.scrollWidth,stop.right,innerWidth];
      })()`);
      assert(measurement[0]<=width&&measurement[1]<=width,'Overflow at '+width+' and '+zoom+'%: '+measurement);
    }
    console.log('Library interactions, physical hotkeys and nine layout combinations passed.');
    app.exit(0);
  }catch(error){console.error(error);app.exit(1)}
});
