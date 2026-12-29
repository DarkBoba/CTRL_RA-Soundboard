// Runs the production shell against a private temporary profile. Does not use real input devices.
const {app,dialog,BrowserWindow,powerMonitor,clipboard}=require('electron');
const fs=require('node:fs'),path=require('node:path'),os=require('node:os'),assert=require('node:assert/strict');
const root=fs.mkdtempSync(path.join(os.tmpdir(),'soundboard-qa-'));
app.setPath('userData',root);
app.commandLine.appendSwitch('mute-audio');
if(process.env.QA_NO_UNIX_SOCKET==='1'){
  // Locked-down runners disallow even local singleton sockets.
  app.requestSingleInstanceLock=()=>true;
}
const libFile=path.join(__dirname,'fixtures/android-0.20.1-edited.json');
const target=path.join(root,'export.json');
let confirm=0;
dialog.showErrorBox=(title,error)=>{console.error('FAIL',title,error);app.exit(1)};
dialog.showMessageBox=async()=>({response:confirm});
dialog.showOpenDialog=async()=>({canceled:false,filePaths:[libFile]});
dialog.showSaveDialog=async()=>({canceled:false,filePath:target});
const errors=[];
app.on('web-contents-created',(_,w)=>{
  w.on('console-message',d=>{if(d.level==='error'&&!d.message?.includes('favicon'))errors.push(d.message?.slice(0,200))});
  w.on('preload-error',(_,p,e)=>errors.push(String(e)));
});
const delay=t=>new Promise(r=>setTimeout(r,t));
async function until(test,timeout=9000){
  const limit=Date.now()+timeout;
  do{if(await test())return;await delay(60)}while(Date.now()<limit);
  throw Error('Timed out: '+test+' '+JSON.stringify(errors))
}
async function shot(w,name){
  if(process.env.CAPTURE_DIR)fs.writeFileSync(path.join(process.env.CAPTURE_DIR,name+'.png'),(await w.webContents.capturePage()).toPNG())
}
function pass(text){console.log('PASS',text)}
const t0=Date.now();
app.once('browser-window-created',(_,w)=>{
  w.webContents.once('did-finish-load',async()=>{
    try{
      const js=code=>w.webContents.executeJavaScript(code,true);
      w.setBounds({x:0,y:0,width:1020,height:740});
      await until(()=>js("document.querySelectorAll('.clip').length===65"));
      pass('65 cards on cold launch · '+(Date.now()-t0)+' ms');
      await delay(400);
      assert(await js(`(async()=>{
        for(const [selector,asset] of [['#settings','settings'],['#mini','panels'],['.repeat','plus-one']]){
          const image=document.querySelector(selector+' img');
          await image.decode();
          if(!image.src.endsWith('/icons/'+asset+'.webp') || image.naturalWidth!==512 || !image.getBoundingClientRect().width) return false;
        }
        return document.querySelector('#transmission-settings').textContent==='Настройка вывода';
      })()`));
      pass('Settings, panel and +1 assets decoded and transmission label verified');
      await shot(w,'home');
      const startup=await js('!audio.isMicOn()&&!audio.isTransmitting()');assert(startup);
      const wallets=['TREtSobmu6zjQEmEJPHuqCp1upZLcK9mLK','UQDD4aCbMQTfxRa8vE5xpVOT9jAXjWPiVR-_nz0SoD0ID9L7'];
      const copied=[];
      clipboard.writeText=value=>copied.push(value); // never overwrite the real clipboard in QA
      await js(`document.querySelector('#brand').click();[...document.querySelectorAll('#popover button')].find(x=>x.textContent.includes('поддержать')).click()`);
      for(let i=0;i<2;i++){
        assert.equal(await js(`document.querySelector('[data-wallet="${i}"]').parentElement.querySelector('p').textContent`),wallets[i]);
        await js(`document.querySelector('[data-wallet="${i}"]').click()`);
        await until(()=>copied[i]===wallets[i]);
      }
      await js(`document.querySelector('.modal-head button').click()`);
      pass('both displayed addresses match the strings passed to the clipboard API');
      const n=await js(`(async()=>{
        const l=await desk.load(),ctx=new OfflineAudioContext(2,1,44100);
        for(const c of l.clips){
          const b=await ctx.decodeAudioData(Uint8Array.fromBase64(c.audio).buffer);
          if(!b.length||!b.getChannelData(0).some(x=>x))throw Error(c.name);
        }
        return l.clips.length
      })()`);assert.equal(n,65);pass('65 audible PCM tracks decoded');
      // Voices are registered synchronously before decoding, so this exercises the real
      // audio engine and stop counter without depending on clip length or device timing.
      assert.equal(await js(`(async()=>{
        const clip=(await desk.load()).clips[0];
        const stop=document.querySelector('#stop'),badge=document.querySelector('#stop-count');
        const check=n=>{
          if(stop.dataset.count!==String(n)||stop.classList.contains('active')!==(n>0)||
             badge.hidden!==(n===0)||(n&&badge.textContent.trim()!==String(n)))
            throw Error('Stop count mismatch at '+n);
        };
        check(0);
        const plus=document.querySelector('.repeat');
        for(let n=1;n<=16;n++){plus.click();check(n)}
        plus.click();check(16);
        if(audio.state()[0]?.count!==16)throw Error('Voice stacking failed');
        document.querySelector('[data-tab=favorites]').click();check(16);
        document.querySelector('[data-tab=all]').click();check(16);
        stop.click();check(0);
        if(audio.state().length)throw Error('Stop left voices playing');
        return true;
      })()`),true);
      pass('stop counter tracks 16 stacked voices across tabs and resets');
      await js('document.querySelector("[data-view=list]").click();document.querySelector(".clip-name").click()');
      await until(()=>js('document.querySelector("#stop").dataset.count==="1"'));
      await delay(120);await shot(w,'list');
      await js('document.querySelector("[data-view=grid]").click()');
      await until(()=>fs.existsSync(path.join(root,'library','index.json')));
      await until(()=>js('desk.load().then(l=>l.history[0]==="s01"&&l.clips[0].count===1)'));
      await js('audio.stop()');pass('play from card and read saved history');
      await js(`(async()=>{const l=await desk.load();window.__edit=editClip(l.clips[0],l);})()`);
      await until(()=>js('document.querySelector("#edSave")?.disabled===false'));
      await js(`const endInput=document.querySelector('#edEnd');endInput.value='0.1';endInput.dispatchEvent(new Event('change'));document.querySelector('#edName').value='Проверка 100 мс'`);
      await delay(180);await shot(w,'editor');
      const bytes=await js(`(async()=>{
        document.querySelector('#edSave').click();const edited=await window.__edit;
        const l=await desk.load();l.clips[0]=edited;await desk.save(l,true);
        return Uint8Array.fromBase64((await desk.load()).clips[0].audio).length
      })()`);assert.equal(bytes,17684);pass('trim existing clip to 100 ms / 4410 stereo frames');
      confirm=1;assert.equal(await js('desk.restore().then(l=>l.clips[0].name)'),'Расстрелять!');
      pass('rollback restores original');
      await js('desk.configure({slots:8,opacity:1,top:false})');
      for(let i=0;i<Number(process.env.PANEL_CYCLES||3);i++){
        const type=['ring','mini','standard'][i%3];
        await js('desk.mini("'+type+'")');
        await until(()=>BrowserWindow.getAllWindows().length===2);
        const child=BrowserWindow.getAllWindows().find(c=>c!==w);
        const cmd=s=>child.webContents.executeJavaScript(s,true);
        await until(()=>cmd('document.querySelectorAll(".pad").length==='+[6,8,65][i%3]));
        if(i<3){
          await delay(150);await shot(child,type);
          assert.equal(await cmd('document.querySelectorAll(".pad img").length'),[6,8,65][i]);
          assert(await cmd(`(async()=>{
            const icons=document.querySelectorAll('#mode img,.pad-repeat img');
            await Promise.all([...icons].map(i=>i.decode()));
            return icons.length===document.querySelectorAll('.pad:not(:disabled)').length+1 &&
              [...icons].every(i=>i.naturalWidth===512 && i.src.endsWith(i.closest('#mode')?'panels.webp':'plus-one.webp'));
          })()`));
        }
        if(i<3){
          assert(await cmd(`document.querySelector('.pad-repeat').getBoundingClientRect().width <= 20`));
          await cmd('document.querySelector(".pad").click()');
          await until(()=>js('audio.state().length>0'));
          await until(()=>cmd('document.querySelector("#stop").dataset.count==="1"'));
          await cmd('document.querySelector(".pad-repeat").click()');
          await until(()=>cmd('document.querySelector("#stop").dataset.count==="2"'));
          await cmd('document.querySelector("#stop").click()');
          await until(()=>cmd('document.querySelector("#stop").dataset.count==="0"'));
          await until(()=>js('audio.state().length===0'));
        }
        await cmd('document.querySelector("#close").click()').catch(()=>{});
        await until(()=>BrowserWindow.getAllWindows().length===1);
      }
      pass('mini, radial and standard views · '+(process.env.PANEL_CYCLES||3)+' open/close cycles');
      await js('document.querySelector("#settings").click()');
      await until(()=>js('!!document.querySelector(".modal-actions button")'));
      assert.equal(await js('document.querySelector(".modal-actions button").textContent'),'Настройка вывода звука и проверка');
      await js('document.querySelector(".modal-actions button").click()');await delay(180);
      assert(await js('document.querySelector(".aud-dialog").open'));
      await shot(w,'sound');
      await js(`for(const [field,value] of [['mode','both'],['profile','cable']]){
        const el=document.querySelector('[data-a='+field+']');el.value=value;el.dispatchEvent(new Event('change',{bubbles:true}))
      }`);
      await delay(100);await shot(w,'route');
      assert(await js('!audio.isTransmitting()&&!audio.isMicOn()'));
      await js('document.querySelector("[data-a=manual]").click()');
      await until(()=>w.webContents.mainFrame.frames.some(f=>f.url.endsWith('banana.html#app-cable')));
      await delay(240);await shot(w,'cable');
      await js('document.querySelector(".banana-window button").click()');
      await js(`const prof=document.querySelector('[data-a=profile]');prof.value='banana';prof.dispatchEvent(new Event('change',{bubbles:true}));document.querySelector('[data-a=manual]').click()`);
      await until(()=>w.webContents.mainFrame.frames.some(f=>f.url.endsWith('banana.html#app-banana')));
      await delay(350);await shot(w,'banana');
      await js('document.querySelector(".banana-window button").click()');
      await js('document.querySelector("[data-a=close]").click()');
      await delay(50);
      await js(`navigator.mediaDevices.enumerateDevices=async()=>['Headphones','CABLE Input','Test mic'].map((label,i)=>({label,kind:i===2?'audioinput':'audiooutput',deviceId:'dev'+i}));
        const fakeMic = new AudioContext();
        navigator.mediaDevices.getUserMedia = async () => fakeMic.createMediaStreamDestination().stream;
        window.Audio=class {async setSinkId(id){this.sinkId=id}async play(){}pause(){}};
        document.querySelector('#sound-check').click()`);
      await until(()=>js("document.querySelector('[data-a=personal]').options.length===3"));
      await js(`const field=k=>document.querySelector('[data-a='+k+']');
        field('mode').value='both';field('personal').value='dev0';field('channel').value='dev1';field('profile').value='cable';field('apply').onclick()`);
      assert(await js("audio.isTransmitting() && !audio.isMicOn()"));
      await js("field('close').click()");await delay(120);
      await shot(w,'transmission');
      await js("document.querySelector('#transmission-settings').click()");
      assert(await js("document.querySelector('.aud-dialog').open && audio.isTransmitting() && field('channel').value==='dev1'"));
      await js("field('close').click()");await delay(50);
      assert(await js("audio.isTransmitting()"));
      await js("document.querySelector('#disable-transmission').click()");
      assert(await js("!audio.isTransmitting() && document.querySelector('#transmission').hidden"));
      await js("document.querySelector('#sound-check').click()");
      await until(()=>js("field('input').options.length===2"));
      await js(`field('mode').value='both';field('personal').value='dev0';field('channel').value='dev1';
        field('profile').value='cable';field('voice').checked=true;field('input').value='dev2';field('apply').onclick()`);
      assert(await js("audio.isMicOn() && audio.isTransmitting()"));
      await js("field('close').click()");await delay(200);
      assert(await js(`document.querySelector('#transmission-text').textContent.includes('микрофон активен') &&
        document.querySelector('#transmission-settings').textContent==='Настройка вывода'`));
      if(process.env.CAPTURE_DIR) fs.writeFileSync(path.join(process.env.CAPTURE_DIR,'mic.png'),
        (await w.webContents.capturePage({x:0,y:0,width:1000,height:410})).toPNG());
      await js("document.querySelector('#disable-transmission').click();fakeMic.close()");
      assert(await js("!audio.isMicOn() && !audio.isTransmitting()"));
      pass('Both guides, active transmission with and without mic, and independent disable');
      confirm=0;assert.equal(await js('desk.importFile()'),null);pass('cancel import');
      confirm=1;
      assert.equal(await js(`(async()=>{const l=await desk.importFile();await desk.save(l,true);await desk.exportFile();return l.clips.length})()`),2);
      assert.deepEqual(JSON.parse(fs.readFileSync(target)),JSON.parse(fs.readFileSync(libFile)));
      pass('Android JSON via Electron IPC, clipboard-independent export');
      await js('desk.restore().then(l=>l.clips.length)').then(n=>assert.equal(n,65));
      powerMonitor.emit('suspend');await delay(100);
      assert(await js('!audio.isMicOn()&&!audio.isTransmitting()&&!audio.state().length'));
      assert.deepEqual(errors,[]);pass('power suspend and zero console errors');
      app.quit()
    }catch(e){console.error(e,errors);app.exit(1)}
  })
});
app.on('quit',()=>{try{fs.rmSync(root,{recursive:true,force:true})}catch{}});
require(path.resolve(process.env.QA_BUNDLE||path.resolve(__dirname,'..'),'main.cjs'));
