// Run with Electron from desktop/. Uses Chromium's simulated capture, never real hardware.
const {app, BrowserWindow} = require('electron');
const path = require('node:path');
const fs = require('node:fs');
app.commandLine.appendSwitch('use-fake-device-for-media-stream');
app.commandLine.appendSwitch('use-fake-ui-for-media-stream');
app.commandLine.appendSwitch('mute-audio');

async function checks() {
  const assert = (ok, message) => { if (!ok) throw new Error(message); };
  const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
  const edges = new Map();
  const connect = AudioNode.prototype.connect;
  AudioNode.prototype.connect = function(target) {
    if (!edges.has(this)) edges.set(this,[]);
    edges.get(this).push(target);
    return connect.call(this,target);
  };
  function destinations(node) {
    return node.stream && node instanceof MediaStreamAudioDestinationNode
      ? [node.stream] : (edges.get(node) || []).flatMap(destinations);
  }
  const disconnect = AudioNode.prototype.disconnect;
  AudioNode.prototype.disconnect = function(...args) {
    if (!args.length) edges.delete(this);
    return disconnect.apply(this,args);
  };
  const wav = new Uint8Array(44 + 22050);
  const bytes = new DataView(wav.buffer);
  wav.set(new TextEncoder().encode('RIFF....WAVEfmt '));
  wav.set(new TextEncoder().encode('data'), 36);
  for (const [i, x] of [[4, wav.length - 8], [16,16], [24,44100], [28,88200], [40,wav.length - 44]]) bytes.setUint32(i,x,true);
  for (const [i, x] of [[20,1],[22,1],[32,2],[34,16]]) bytes.setUint16(i,x,true);
  for(let i=0;i<11025;i++) bytes.setInt16(44+2*i, Math.round(900*Math.sin(2*Math.PI*440*i/44100)), true);
  const clip = {audio: btoa(String.fromCharCode(...wav)), id:'a', name:'Ква', loop:true, speed:.5};
  const library = {clips:[clip], normalize:true};
  let starts = 0;
  audio.onStart = () => starts++;
  audio.setLibrary(library);
  const pending = audio.play(clip);
  audio.stop();
  await pending;
  assert(starts === 0, 'Stop during decode');
  await Promise.all(Array.from({length:17}, () => audio.play(clip, true)));
  await wait(100);
  assert(starts === 16 && audio.state()[0]?.count === 16 && audio.state()[0].progress > 0, 'Stack / progress');
  await audio.play(clip);
  assert(!audio.state().length, 'Toggle');
  for (let i=0; i<100; i++) {
    await audio.play(clip);
    audio.stop();
  }
  assert(starts === 116 && !audio.state().length, '100 starts and stops');
  library.multi = false;
  await audio.play(clip);
  await audio.play(clip,true);
  assert(audio.state()[0]?.count===2,'Explicit repeat in single-sound mode');
  await audio.play({...clip,id:'b'});
  assert(audio.state().length===1 && audio.state()[0].id==='b','Different sound replaces copies in single-sound mode');
  audio.stop();library.multi=true;
  clip.loop = false;
  clip.speed = 2;
  await audio.play(clip);
  await wait(350);
  assert(!audio.state().length, 'Natural end');

  const md = navigator.mediaDevices;
  let devices = ['headphones', 'virtual', 'voice'].map(deviceId => ({
    deviceId, kind: deviceId === 'voice' ? 'audioinput' : 'audiooutput', label:deviceId
  }));
  devices.push({deviceId:'default', kind:'audiooutput', label:'По умолчанию'},
    {deviceId:'communications', kind:'audiooutput', label:'Для связи'},
    {deviceId:'loop', kind:'audioinput', label:'CABLE Output'});
  md.enumerateDevices = async () => devices;
  let captured;
  const ctx = new AudioContext();
  md.getUserMedia = async () => (captured = ctx.createMediaStreamDestination().stream);
  const sinks = [];
  window.Audio = class {
    async setSinkId(id) { this.sinkId = id; sinks.push(this); }
    async play() {}
    pause() {}
  };
  const links=[];
  window.desk={openLink:url=>links.push(url)};
  audio.openSettings();
  await wait(20);
  const field = key => document.querySelector('[data-a="' + key + '"]');
  const choose = (key, value) => {
    field(key).value = value;
    field(key).dispatchEvent(new Event('change', {bubbles:true}));
  };
  assert(field('guide').hidden && field('expect').textContent.includes('только вы'), 'Private listening guide');
  assert(field('personal').options.length === 3, 'Exclude moving aliases');
  field('mode').value = 'channel';
  field('mode').dispatchEvent(new Event('change', {bubbles:true}));
  const dialog = field('mode').closest('dialog');
  assert(innerWidth === 360 && dialog.scrollWidth <= dialog.clientWidth, 'No horizontal clipping at 360');
  for (const [profile, output, input, setup] of [
    ['banana','Voicemeeter AUX Input','Out B1','Banana'],
    ['pipe','CTRL_RA Bus','CTRL_RA Mic','--pipewire'],
    ['cable','CABLE Input','CABLE Output','VB-CABLE']
  ]) {
    choose('profile', profile);
    assert(field('output').textContent.includes(output) && field('discord').textContent.includes(input)
      && field('missing').textContent.includes(setup), 'Guide for ' + profile);
    assert(field('krisp').hidden===(profile!=='cable'),'Krisp only on cable route');
    if(profile==='cable')assert(field('krisp').textContent.includes('Стандартное')&&field('krisp').textContent.includes('отключите'),'Krisp instructions');
    if(profile!=='pipe'){
      assert(!field('site').hidden && !field('manual').hidden,'Windows guide links');
      field('site').click();
      assert(links.at(-1)===(profile==='cable'?'https://vb-audio.com/Cable/':'https://vb-audio.com/Voicemeeter/banana.htm'),'Official download page');
    }
    assert(field('capture').hidden === (profile === 'banana'), 'Capture for ' + profile);
    assert(dialog.scrollWidth <= dialog.clientWidth, 'Narrow guide for ' + profile);
  }
  await field('apply').onclick();
  assert(document.activeElement === field('personal') && field('error').textContent.includes('Realtek'), 'Explain system default');
  const personalRect = field('personal').getBoundingClientRect();
  assert(personalRect.top >= dialog.querySelector('header').getBoundingClientRect().bottom
    && field('error').getBoundingClientRect().bottom <= dialog.querySelector('footer').getBoundingClientRect().top,
    'Personal field and explanation visible between sticky bars');
  choose('personal', 'headphones');
  await field('apply').onclick();
  assert(document.activeElement === field('channel') && field('error').textContent.includes('CABLE Input'), 'Missing channel');
  choose('channel','virtual');
  choose('profile','pipe');
  assert(!field('channel').value && !audio.isTransmitting() && !captured && field('tests').hidden, 'No stale sink after profile change');
  devices.find(d => d.deviceId === 'virtual').label = '';
  await field('scan').onclick();
  assert(field('missing').textContent.includes('скрыты') && field('site').hidden, 'Show access help before suggesting drivers');
  devices.find(d => d.deviceId === 'virtual').label = 'CTRL_RA Bus';
  await field('scan').onclick();
  assert(!field('missing').textContent && !field('pick').hidden && field('site').hidden, 'Detected bridge');
  field('pick').click();
  assert(field('channel').value === 'virtual' && !audio.isTransmitting() && !captured,
    'Selecting a suggested output never captures or transmits');
  choose('personal','virtual');
  await field('apply').onclick();
  assert(document.activeElement === field('personal') && !audio.isTransmitting(), 'Reject virtual private sink');
  choose('personal','headphones');
  choose('channel','virtual');
  field('voice').click();
  choose('input','loop');
  await field('apply').onclick();
  assert(document.activeElement === field('input') && !captured, 'Block feedback');
  field('voice').checked = true;
  field('input').value = 'voice';
  field('personal').value = 'headphones';
  field('channel').value = 'headphones';
  await field('apply').onclick();
  assert(!audio.isTransmitting() && !captured, 'Block same sink');
  field('channel').value = 'virtual';
  await field('apply').onclick();
  assert(audio.isTransmitting() && audio.isMicOn(), 'Activate explicit channel');
  const mic = [...edges.keys()].find(n => n instanceof MediaStreamAudioSourceNode);
  assert(destinations(mic).length === 1 && destinations(mic)[0] === sinks[1].srcObject, 'Voice only to channel');
  const previews = [];
  audio.onChange = () => previews.push(audio.isPreviewing());
  await audio.preview(clip.audio);
  const preview = [...edges.keys()].find(n => n instanceof AudioBufferSourceNode);
  assert(destinations(preview).length === 1 && destinations(preview)[0] === sinks[0].srcObject, 'Private preview');
  audio.stop();
  assert(audio.isMicOn(), 'Stop effects independently');
  assert(previews.join() === 'true,false', 'Preview stop updates counter');
  await audio.preview(clip.audio);
  await wait(500);
  assert(previews.join() === 'true,false,true,false', 'Preview completion updates counter');
  audio.disableTransmission();
  assert(!audio.isMicOn() && !audio.isTransmitting() && !captured.active, 'Release microphone');
  field('mode').value = 'both';
  choose('profile','banana');
  choose('channel','virtual');
  await field('apply').onclick();
  assert(!audio.isTransmitting() && field('error').textContent.includes('другому маршруту'), 'Wrong known profile');
  devices.find(d => d.deviceId === 'virtual').label = 'Voicemeeter AUX Input';
  await field('scan').onclick();
  field('voice').checked = true;
  await field('apply').onclick();
  assert(audio.isTransmitting() && !audio.isMicOn(), 'Banana never captures');
  assert(field('probeBox').hidden,'No VB-CABLE capture on Banana');
  devices = devices.filter(d => d.deviceId !== 'virtual');
  md.dispatchEvent(new Event('devicechange'));
  await wait(10);
  await audio.play(clip);
  assert(!audio.isTransmitting() && !audio.state().length, 'Missing output blocks playback');
  devices.push({deviceId:'virtual',kind:'audiooutput',label:'CABLE Input'});
  await field('scan').onclick();
  field('mode').value = 'both';
  field('profile').value = 'cable';
  field('voice').checked = true;
  field('channel').value = 'virtual';
  field('voice').checked = false;
  await field('apply').onclick();
  assert(audio.isTransmitting() && !field('probeBox').hidden, 'VB-CABLE test ready');
  assert(!field('site').hidden && field('site').title==='https://vb-audio.com/Cable/','Download remains available after detection');
  assert(field('balance').checked,'Send levelling on by default');
  const buttons = field('tests').getBoundingClientRect();
  const header = dialog.querySelector('header');
  assert(buttons.top >= header.getBoundingClientRect().bottom && buttons.bottom < dialog.querySelector('footer').getBoundingClientRect().top, 'Controls in view');
  const top = header.getBoundingClientRect().top;
  dialog.scrollTop = dialog.scrollHeight;
  assert(Math.abs(header.getBoundingClientRect().top-top)<1, 'Meters stay in view when scrolled');
  dialog.scrollTop=0;
  let probeStream,request;
  md.getUserMedia = async conf => {
    request = conf;
    probeStream = sinks.at(-1).srcObject.clone();
    probeStream.getAudioTracks()[0].getSettings=()=>({deviceId:'loop'});
    return probeStream;
  };
  await field('probe').onclick();
  assert(request.audio.deviceId.exact==='loop' && !request.audio.noiseSuppression && !field('returnBox').hidden, 'Only the requested cable return '+field('result').textContent);
  const probeNode = [...edges.keys()].find(n=>n instanceof MediaStreamAudioSourceNode && n.mediaStream===probeStream);
  assert(probeNode && destinations(probeNode).length===0,'No return path to headphones or channel');
  clip.loop = true;clip.speed=1;
  library.normalize=false;
  await audio.play(clip);
  await wait(300);
  const boosted=field('mix').value;
  assert(field('back').value>.6, 'Live signal made it through simulated CABLE Output '+field('back').value);
  console.log('Return measured',field('backDb').textContent);
  assert(boosted>.6 && field('fx').value>.6, 'Real post-gain signal '+boosted);
  field('balance').click();
  await wait(1300);
  assert(field('mix').value < boosted-.1, 'Quiet effect boosted only when enabled');
  field('volume').value='0';field('volume').dispatchEvent(new Event('input'));
  await wait(1300);
  assert(!field('mix').value && !field('fx').value && audio.state().length,'Send volume independent mute');
  field('volume').value='70';field('volume').dispatchEvent(new Event('input'));
  field('balance').click();audio.stop();
  await field('probe').onclick();
  assert(!probeStream.active && audio.isTransmitting(), 'Probe releases only return stream');
  let grant;
  md.getUserMedia=()=>new Promise(resolve=>{grant=resolve});
  const pendingProbe=field('probe').onclick();
  await wait(10);
  const stale=ctx.createMediaStreamDestination().stream;
  dialog.close();await wait(30);
  grant(stale);await pendingProbe;
  assert(!stale.active && audio.isTransmitting(), 'Closing settings cancels late probe without muting send');
  audio.openSettings();await wait(30);
  field('voice').checked=true; field('input').value='voice';
  let accept;
  const lateStream = ctx.createMediaStreamDestination().stream;
  md.getUserMedia = () => new Promise(resolve => { accept = resolve; });
  const applying = field('apply').onclick();
  await wait(50);
  assert(accept, 'Microphone request queued');
  audio.disableTransmission();
  accept(lateStream);
  await applying;
  assert(!lateStream.active && !audio.isTransmitting() && !audio.isMicOn(), 'Cancelled microphone request');
  md.getUserMedia = async () => { throw new DOMException('Denied', 'NotAllowedError'); };
  field('mode').value = 'both';
  field('voice').checked = true;
  await field('apply').onclick();
  assert(!audio.isTransmitting() && field('notice').textContent.includes('Доступ запрещён'), 'Permission denial');
  field('mode').value = 'local';
  await field('apply').onclick();
  await audio.play(clip);
  assert(audio.state().length === 1 && !audio.isMicOn(), 'Manual local recovery');
  audio.stop();
  await ctx.close();
  return 'Audio tests passed';
}

app.whenReady().then(async () => {
  const win = new BrowserWindow({show:false, width:360, height:720, webPreferences:{backgroundThrottling:false}});
  const file = name => path.resolve(process.env.QA_BUNDLE||path.resolve(__dirname, '..'), name);
  await win.loadFile(file('audio.css'));
  win.webContents.debugger.attach();
  await win.webContents.debugger.sendCommand('Emulation.setDeviceMetricsOverride',{width:360,height:720,deviceScaleFactor:1,mobile:false});
  await win.webContents.executeJavaScript('document.body.replaceChildren()');
  for (const name of ['ui.css','audio.css']) await win.webContents.insertCSS(fs.readFileSync(file(name), 'utf8'));
  await win.webContents.executeJavaScript(fs.readFileSync(file('audio.js'), 'utf8'));
  console.log(await win.webContents.executeJavaScript('(' + checks + ')()', true));
  app.quit();
}).catch(e => { console.error(e); app.exit(1); });
