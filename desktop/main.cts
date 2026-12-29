import {app,clipboard,BrowserWindow,dialog,globalShortcut,ipcMain,Menu,nativeImage,powerMonitor,screen,session,shell,Tray} from 'electron';
import {join,dirname,resolve} from 'node:path';
import {pathToFileURL} from 'node:url';
import {existsSync,mkdirSync,readFileSync,writeFileSync,renameSync,statSync,unlinkSync} from 'node:fs';
import {randomUUID} from 'node:crypto';

type Clip={id:string,name:string,audio:string,image:string,defaultImage:string,hotkey:string};
type Library={clips:Clip[],soundSets:unknown[],history:string[]};
type Mode='mini'|'ring'|'standard';
type Prefs={globalKeys:boolean,top:boolean,tray:boolean,slots:number,opacity:number,failed:string[]};
type Position={x:number,y:number};
const label='CTRL_RA Soundboard';
app.setName(label);
if(process.platform==='linux')app.setDesktopName('org.ctrl_ra.Soundboard.desktop');
const win=process.platform==='win32';
const storagePath=win&&app.isPackaged?join(dirname(process.execPath),'Data'):app.getPath('userData');
let warning='';
let folder=storagePath;
try {
  mkdirSync(folder,{recursive:true});
  if(win&&app.isPackaged)app.setPath('userData',folder);
  const probe=join(folder,'.write-'+randomUUID());
  writeFileSync(probe,'',{flag:'wx'});unlinkSync(probe);
} catch {
  // Never silently switch away from existing personal data.
  if(existsSync(join(folder,'library'))){
    dialog.showErrorBox(label,'Папка библиотеки недоступна для записи. Перенесите приложение вместе с папкой Data в доступную папку.');
    app.exit(1);
  }
  folder=join(app.getPath('appData'),label);
  mkdirSync(folder,{recursive:true});app.setPath('userData',folder);
  warning='Папка приложения недоступна для записи. Библиотека сохранится в '+folder;
}
const file=(s:string)=>join(__dirname,s);
const prefsFile=join(folder,'window.json');
let prefs:Prefs={globalKeys:false,top:true,tray:false,opacity:1,slots:6,failed:[]};
let positions:Partial<Record<Mode,Position>>={};
let main:BrowserWindow, mini:BrowserWindow|null=null, tray:Tray|null=null, mode:Mode='mini',quitting=false;
let state:any={},store:any, lastKeys='';
let writeState='ready', exitAfterSave=false;
const icon=nativeImage.createFromPath(file('logo.png'));
const allowed=new Set(['https://www.ctrl-ra.org/','https://t.me/ctrl_ra','https://vk.ru/ctrl_ra',
  'https://vb-audio.com/Cable/','https://vb-audio.com/Voicemeeter/banana.htm','https://docs.pipewire.org/page_man_pw-loopback_1.html']);
const options={contextIsolation:true,nodeIntegration:false,sandbox:true,webSecurity:true,backgroundThrottling:false,preload:file('preload.cjs')};
const url=(name:string)=>pathToFileURL(file(name)).href;
function stock(){
  const root=existsSync(file('assets/stock.json'))?file('assets'):resolve(__dirname,'../android/app/src/main/assets');
  const clips=JSON.parse(readFileSync(join(root,'stock.json'),'utf8')).map((c:Clip)=>{
    const get=(ext:string)=>readFileSync(join(root,'stock',c.id+'.'+ext),'base64');
    const image=get('png');
    return {...c,image,defaultImage:image,audio:get('wav'),favorite:false,count:0,volume:1,speed:1,loop:false,hotkey:'',category:'',labelColor:0,pinned:false};
  });
  return {clips,catalogRevision:9,local:-1,remote:-2,localVolume:.7,remoteVolume:.7,multi:true,normalize:false,categories:[],soundSets:[],quickSlots:clips.slice(0,8).map((c:Clip)=>c.id),slotSet:'',history:[]};
}
function writeAtomic(path:string,data:string) {
  const temp=path+'.'+randomUUID()+'.tmp';
  try{writeFileSync(temp,data,{flag:'wx',flush:true,mode:0o600});renameSync(temp,path)}
  finally{try{unlinkSync(temp)}catch{}}
}
function persist(){writeAtomic(prefsFile,JSON.stringify({prefs,positions}))}
function applyPrefs(p:Partial<Prefs>){
  for(const key of ['globalKeys','tray','top'] as const)if(typeof p[key]==='boolean')prefs[key]=p[key]!;
  if(Number.isFinite(p.opacity))prefs.opacity=Math.min(1,Math.max(.4,p.opacity!));
  if(Number.isInteger(p.slots))prefs.slots=Math.max(4,Math.min(8,p.slots!));
}
function command(cmd:string,arg?:unknown){if(main&&!main.isDestroyed())main.webContents.send('command',cmd,arg)}
function show(){if(main.isMinimized())main.restore();main.show();main.focus()}
function shortcuts(lib:Library){
  const keys=lib.clips.filter(c=>c.hotkey&&/^(Shift\+|F\d)/.test(c.hotkey)).map(c=>[c.id,c.hotkey]);
  const key=JSON.stringify([prefs.globalKeys,keys]);if(key===lastKeys)return;
  lastKeys=key;globalShortcut.unregisterAll();prefs.failed=[];
  if(!prefs.globalKeys)return;
  for(const [id,code] of keys){
    const acc=code.replace('Digit','').replace('Key','').replace('Numpad','num').replace('Add','add').replace('Subtract','sub').replace('Multiply','mult').replace('Divide','div').replace('Decimal','dec');
    try{if(globalShortcut.register(acc,()=>{if(!main.isFocused()&&!mini?.isFocused()&&!quitting)command('play',id)}))continue}catch{}
    prefs.failed.push(code);
  }
}
function refreshTray(){
  if(!tray)return;
  tray.setToolTip(label+(state.mic?' · Микрофон включён':state.transmitting?' · Передача эффектов':''));
  tray.setContextMenu(Menu.buildFromTemplate([
    {label:'Открыть CTRL_RA',click:show},{label:'Мини-панель',click:()=>panel('mini')},
    {label:'Стоп эффектов',click:()=>command('stop')},
    {label:state.mic?'Микрофон включён · отключить передачу':'Отключить передачу',click:()=>command('disable')},
    {type:'separator'},{label:'Выход',click:()=>app.quit()}
  ]));
}
function updateTray(){
  if(prefs.tray&&!tray){
    try{tray=new Tray(icon.resize({width:24,height:24}));tray.on('click',show);refreshTray()}
    catch{prefs.tray=false;warning='Системный трей недоступен.'}
  }else if(!prefs.tray&&tray){tray.destroy();tray=null}
}
function dimensions(){
  return mode==='ring'?[336,348]:mode==='standard'?[386,480]:[Math.max(300,prefs.slots*54+18),126]
}
function fit(){
  if(!mini)return;
  const [w,h]=dimensions(),pos=positions[mode];
  const a=(pos?screen.getDisplayNearestPoint(pos):screen.getPrimaryDisplay()).workArea;
  mini.setBounds({width:w,height:h,x:Math.round(Math.max(a.x,Math.min(a.x+a.width-w,pos?.x??a.x+a.width-w-24))),
    y:Math.round(Math.max(a.y,Math.min(a.y+a.height-h,pos?.y??a.y+55)))});
  mini.setOpacity(1);mini.setAlwaysOnTop(prefs.top,'floating');
}
function sendPanel(patch:any=state){if(mini&&!mini.isDestroyed())mini.webContents.send('panel-state',{...patch,mode,limit:prefs.slots})}
function panel(m:Mode){
  if(!['mini','ring','standard'].includes(m))return;
  if(mini&&mode!==m){const [x,y]=mini.getPosition();positions[mode]={x,y}}
  mode=m;
  if(mini){fit();sendPanel();mini.show();return}
  mini=new BrowserWindow({title:label+' · Панель',frame:false,show:false,skipTaskbar:true,resizable:false,backgroundColor:'#191a20',icon,webPreferences:options});
  fit();
  const child=mini;
  child.on('moved',()=>{const [x,y]=child.getPosition();positions[mode]={x,y}});
  child.on('close',()=>{const [x,y]=child.getPosition();positions[mode]={x,y};try{persist()}catch{}});
  child.on('closed',()=>{mini=null});
  child.webContents.on('did-finish-load',()=>{sendPanel();child.showInactive()});
  void child.loadFile(file('mini.html'));
}
function ipc(){
  const methods:Record<string,(...a:any[])=>any>={
    load:()=>store.load(),warning:()=>[warning,store.warning].filter(Boolean).join(' · '),
    save:(lib:Library,checkpoint:boolean)=>{
      const cache=new Map<string,Clip>(store.current.clips.map((c:Clip)=>[c.id,c]));
      for(const c of lib.clips)for(const k of ['audio','image','defaultImage'] as const){
        if(c[k]===undefined&&cache.has(c.id))c[k]=cache.get(c.id)![k];
      }
      store.save(lib,checkpoint===true);shortcuts(lib);
    },
    settings:()=>prefs,configure:(p:Partial<Prefs>)=>{applyPrefs(p);updateTray();shortcuts(store.current);persist();fit();sendPanel();return prefs},
    copyWallet:(i:0|1)=>{if(i!==0&&i!==1)throw Error('Неизвестный адрес');clipboard.writeText(['TREtSobmu6zjQEmEJPHuqCp1upZLcK9mLK','UQDD4aCbMQTfxRa8vE5xpVOT9jAXjWPiVR-_nz0SoD0ID9L7'][i])},
    mini:panel,openLink:(u:string)=>{if(allowed.has(u))return shell.openExternal(u)},
    sync:(patch:any)=>{
      const before=[state.mic,state.transmitting].join();
      if(patch.stat){
        const c=state.clips?.find((x:Clip)=>x.id===patch.stat.id);
        if(c)c.count=patch.stat.count;
        sendPanel(patch);return;
      }
      if(patch.clips){
        const prev=new Map<string,string>((state.clips||[]).map((c:Clip)=>[c.id,c.image]));
        for(const c of patch.clips)if(c.image===undefined)c.image=prev.get(c.id)||'';
      }
      Object.assign(state,patch);sendPanel(patch);
      if(before!==[state.mic,state.transmitting].join())refreshTray();
    },
    importFile:async()=>{
      const {filePaths,canceled}=await dialog.showOpenDialog(main,{title:'Загрузить библиотеку',properties:['openFile'],filters:[{name:'JSON',extensions:['json']}]});
      if(canceled)return null;
      const path=filePaths[0];
      if(statSync(path).size>150*1024*1024)throw Error('Файл больше 150 МБ');
      const next=store.inspect(readFileSync(path,'utf8')), now=store.current;
      const res=await dialog.showMessageBox(main,{type:'question',title:label,message:'Заменить текущую библиотеку?',
        detail:['Звуки   '+now.clips.length+' → '+next.clips.length,'Наборы   '+now.soundSets.length+' → '+next.soundSets.length,
          'История будет очищена. Текущую библиотеку можно будет вернуть.',...(store.importWarnings||[])].join('\n'),
        buttons:['Отмена','Заменить'],cancelId:0,defaultId:0});
      if(res.response!==1)return null;
      if(prefs.globalKeys){
        prefs.globalKeys=false;
        shortcuts(store.current);
        persist();
      }
      command('disable');command('stop');
      return next;
    },
    restore:async()=>{
      if(!store.hasBackup())throw Error('Предыдущей копии пока нет');
      const r=await dialog.showMessageBox(main,{type:'question',message:'Вернуть предыдущую библиотеку?',detail:'Текущая версия займёт место предыдущей копии.',buttons:['Отмена','Вернуть'],cancelId:0,defaultId:0});
      if(r.response!==1)return null;
      command('disable');command('stop');
      const lib=store.restore();shortcuts(lib);return lib;
    },
    exportFile:async(lib?:Library)=>{
      const res=await dialog.showSaveDialog(main,{title:'Сохранить библиотеку',defaultPath:'CTRL_RA_'+new Date().toISOString().slice(0,10)+'.json',filters:[{name:'JSON',extensions:['json']}]});
      if(res.canceled||!res.filePath)return false;
      writeAtomic(res.filePath,store.exportJSON(lib));return true;
    }
  };
  ipcMain.handle('desktop',(e,method,...args)=>{
    if(e.sender!==main.webContents||e.senderFrame?.url!==url('index.html')||!Object.hasOwn(methods,method))throw Error('Недоступная команда');
    return methods[method](...args)
  });
  ipcMain.on('write-state',(e,status)=>{
    if(e.sender!==main.webContents||!['ready','saving','failed'].includes(status))return;
    writeState=status;
    if(exitAfterSave&&writeState!=='saving'){
      exitAfterSave=false;
      if(quitting)app.quit();else main.close();
    }
  });
  ipcMain.on('pad',(e,cmd,arg)=>{
    if(e.sender!==mini?.webContents||e.senderFrame?.url!==url('mini.html'))return;
    if(cmd==='idle')mini.setOpacity(arg===true?prefs.opacity:1);else if(cmd==='show')show();else if(cmd==='close')mini.close();else if(cmd==='mini')panel(arg);
    else if(['play','repeat','stop','volume','slotSet','disable'].includes(cmd))command(cmd,arg);
  });
}
function launch(){
  try{const saved=JSON.parse(readFileSync(prefsFile,'utf8'));applyPrefs(saved.prefs);positions=saved.positions||{}}catch{}
  Menu.setApplicationMenu(null);
  store=require('./storage.cjs').createStore(join(folder,'library'),stock());
  const ses=session.defaultSession;
  ses.setPermissionRequestHandler((web,p,cb,d)=>cb(web===main?.webContents&&web.getURL()===url('index.html')&&
    ((p==='media'&&'mediaTypes' in d&&d.mediaTypes?.length===1&&d.mediaTypes[0]==='audio')||String(p)==='speaker-selection')));
  ses.setPermissionCheckHandler((web,p,_o,d)=>web===main?.webContents&&web?.getURL()===url('index.html')&&
    ((p==='media'&&d.mediaType!=='video')||String(p)==='speaker-selection'));
  app.on('web-contents-created',(_e,w)=>{
    w.setWindowOpenHandler(()=>({action:'deny'}));w.on('will-navigate',e=>e.preventDefault());
  });
  main=new BrowserWindow({title:label,width:1020,height:740,minWidth:350,minHeight:380,icon,backgroundColor:'#191a20',webPreferences:options});
  ipc();updateTray();shortcuts(store.load());
  main.on('close',e=>{
    if(!quitting&&prefs.tray&&tray){e.preventDefault();main.hide();return}
    if(writeState==='saving'&&!main.webContents.isCrashed()){
      e.preventDefault();exitAfterSave=true;command('stop');command('disable');return;
    }
    if(writeState==='failed'&&!main.webContents.isCrashed()){
      const choice=dialog.showMessageBoxSync(main,{type:'warning',message:'Остались несохранённые изменения',
        detail:'Вернитесь в библиотеку и сохраните JSON через меню «Ещё».',buttons:['Вернуться','Выйти без сохранения'],cancelId:0,defaultId:0});
      if(choice!==1){quitting=false;e.preventDefault();show();return}
    }
    if(mini)mini.close()
  });
  main.webContents.on('render-process-gone',()=>{quitting=true;app.quit()});
  screen.on('display-removed',fit);
  powerMonitor.on('suspend',()=>{command('stop');command('disable')});
  void main.loadFile(file('index.html'));
}
if(!app.requestSingleInstanceLock())app.quit();
else{
  app.on('second-instance',()=>{if(main)show()});
  app.on('before-quit',()=>{quitting=true;command('disable')});
  app.on('will-quit',()=>globalShortcut.unregisterAll());
  app.on('window-all-closed',()=>app.quit());
  app.whenReady().then(launch).catch(e=>{dialog.showErrorBox(label,String(e));app.exit(1)});
}
