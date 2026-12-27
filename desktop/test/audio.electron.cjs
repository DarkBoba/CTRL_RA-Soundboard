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
  const wav = new Uint8Array(44 + 22050);
  const bytes = new DataView(wav.buffer);
  wav.set(new TextEncoder().encode('RIFF....WAVEfmt '));
  wav.set(new TextEncoder().encode('data'), 36);
  for (const [i, x] of [[4, wav.length - 8], [16,16], [24,44100], [28,88200], [40,wav.length - 44]]) bytes.setUint32(i,x,true);
  for (const [i, x] of [[20,1],[22,1],[32,2],[34,16]]) bytes.setUint16(i,x,true);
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
  clip.loop = false;
  clip.speed = 2;
  await audio.play(clip);
  await wait(350);
  assert(!audio.state().length, 'Natural end');

  const md = navigator.mediaDevices;
  let devices = ['headphones', 'virtual', 'voice'].map(deviceId => ({
    deviceId, kind: deviceId === 'voice' ? 'audioinput' : 'audiooutput', label:deviceId
  }));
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
  audio.openSettings();
  await wait(20);
  const field = key => document.querySelector('[data-a="' + key + '"]');
  field('mode').value = 'channel';
  field('mode').dispatchEvent(new Event('change', {bubbles:true}));
  const dialog = field('mode').closest('dialog');
  assert(innerWidth === 360 && dialog.scrollWidth <= dialog.clientWidth, 'No horizontal clipping at 360');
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
  await audio.preview(clip.audio);
  const preview = [...edges.keys()].find(n => n instanceof AudioBufferSourceNode);
  assert(destinations(preview).length === 1 && destinations(preview)[0] === sinks[0].srcObject, 'Private preview');
  audio.stop();
  assert(audio.isMicOn(), 'Stop effects independently');
  audio.disableTransmission();
  assert(!audio.isMicOn() && !audio.isTransmitting() && !captured.active, 'Release microphone');
  field('mode').value = 'both';
  field('profile').value = 'banana';
  field('voice').checked = true;
  await field('apply').onclick();
  assert(audio.isTransmitting() && !audio.isMicOn(), 'Banana never captures');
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
  const file = name => path.resolve(__dirname, '..', name);
  await win.loadFile(file('audio.css'));
  win.webContents.debugger.attach();
  await win.webContents.debugger.sendCommand('Emulation.setDeviceMetricsOverride',{width:360,height:720,deviceScaleFactor:1,mobile:false});
  await win.webContents.executeJavaScript('document.body.replaceChildren()');
  for (const name of ['ui.css','audio.css']) await win.webContents.insertCSS(fs.readFileSync(file(name), 'utf8'));
  await win.webContents.executeJavaScript(fs.readFileSync(file('audio.js'), 'utf8'));
  console.log(await win.webContents.executeJavaScript('(' + checks + ')()', true));
  app.quit();
}).catch(e => { console.error(e); app.exit(1); });
