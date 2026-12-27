const {contextBridge,ipcRenderer}=require('electron');
const listen=(event,callback)=>ipcRenderer.on(event,(_, ...args)=>callback(...args));
if(location.pathname.endsWith('/mini.html')){
  contextBridge.exposeInMainWorld('pad',{
    send:(cmd,arg)=>ipcRenderer.send('pad',cmd,arg),
    listen:fn=>{listen('panel-state',fn)}
  });
}else{
  const bridge={writeState:status=>ipcRenderer.send('write-state',status),onCommand:fn=>{listen('command',fn)}};
  for(const name of ['load','save','importFile','restore','exportFile','settings','configure','warning','copyWallet','openLink','mini','sync']){
    bridge[name]=(...args)=>ipcRenderer.invoke('desktop',name,...args);
  }
  contextBridge.exposeInMainWorld('bridge',bridge);
}
