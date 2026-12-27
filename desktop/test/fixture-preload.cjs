{

  const clip = (id, name, hotkey) => ({id, name, hotkey, category:'', section:'server',
    pinned:false, favorite:false, labelColor:0, count:0, audio:'', image:'', defaultImage:''});
  const lib = {clips:[clip('a','Первый','KeyA'),clip('b','Второй','')],categories:[],history:[],
    quickSlots:['a','b'],soundSets:[],slotSet:'',localVolume:.7};
  const saves=[];
  require("electron").contextBridge.exposeInMainWorld("bridge", {load:async()=>lib,sync:()=>{},settings:async()=>({}),
    onCommand:()=>{},save:async l=>saves.push(l),history:()=>saves,warning:async()=>''});
}
