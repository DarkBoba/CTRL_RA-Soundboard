(()=>{
  const $=s=>document.querySelector(s), data={clips:[],playing:[],sets:[],slots:[]},send=window.pad.send;
  let timer, idle=false;
  function active(){
    if(idle){send('idle',false);idle=false}
    clearTimeout(timer);
    timer=setTimeout(()=>{idle=true;send('idle',true)},3000);
  }
  for(const event of ['pointermove','pointerdown','keydown','focus'])window.addEventListener(event,active);
  active();
  const grid=$('#pads'),filter=$('select'),search=$('input[type=search]');
  let dragging=false,hover;
  for(const id of ['show','close','stop','disable'])$('#'+id).onclick=()=>send(id);
  $('#level').oninput=e=>send('volume',Number(e.target.value)/100);
  $('#mode').onclick=()=>send('mini',({mini:'ring',ring:'standard',standard:'mini'})[data.mode]);
  document.onkeydown=e=>{if(e.key==='Escape'){if(dragging){dragging=false;mark(null)}else send('stop')}};
  search.oninput=render;filter.onchange=render;
  function mark(b){hover?.classList.remove('hover');hover=b;hover?.classList.add('hover')}
  function render(){
    const {clips,slots,limit,mode,sets}=data, ring=mode==='ring';
    document.body.className=mode;grid.replaceChildren();
    const byId=new Map(clips.map(c=>[c.id,c]));
    const prev=filter.value;
    filter.replaceChildren(new Option('Все','all'),new Option('Частые','freq'),new Option('Избранное','fav'),new Option('Слоты','slots'));
    for(const s of sets)filter.add(new Option(s.name,'set:'+s.name));
    filter.value=prev;if(!filter.value)filter.value='all';
    let selected=clips;
    if(filter.value==='freq')selected=[...clips].sort((a,b)=>b.count-a.count).slice(0,6);
    if(filter.value==='fav')selected=clips.filter(x=>x.favorite);
    if(filter.value.startsWith('set:'))selected=sets.find(x=>x.name===filter.value.slice(4)).ids.map(id=>byId.get(id));
    if(mode!=='standard'||filter.value==='slots'){
      selected=Array.from({length:ring?6:limit},(_,i)=>byId.get(slots[i]));
    }
    if(mode==='standard')selected=selected.filter(c=>c?.name.toLowerCase().includes(search.value.toLowerCase()));
    grid.style.setProperty('--n',limit);
    selected.forEach((c,i)=>{
      const b=document.createElement('button');b.className='pad';b.disabled=!c;b.title=c?.name||'Свободно';
      if(c){
        b.dataset.id=c.id;b.onclick=()=>send('play',c.id);
        const pic=document.createElement(c.image?'img':'i');if(c.image){pic.src='data:image/png;base64,'+c.image;pic.draggable=false}else pic.textContent='♪';
        const s=document.createElement('span');s.textContent=c.name;b.append(pic,s);b.setAttribute('aria-label',c.name);
      }else b.textContent='·';
      const slot=document.createElement('div');slot.className='pad-slot';
      slot.append(b);
      if(c){
        const plus=document.createElement('button');
        plus.className='pad-repeat';
        const icon=document.createElement('img');
        icon.src='icons/plus-one.webp';icon.alt='';icon.draggable=false;
        plus.append(icon);
        plus.setAttribute('aria-label','Ещё раз — '+c.name);
        plus.title='Запустить ещё одну копию · '+c.name;
        plus.onclick=()=>send('repeat',c.id);
        slot.append(plus);
      }
      if(ring){const angle=i*Math.PI/3;slot.style.left=50+34*Math.sin(angle)+'%';slot.style.top=50-36*Math.cos(angle)+'%'}
      grid.append(slot)
    });
    if(ring){
      const hub=document.createElement('button');hub.id='hub';hub.textContent='Ведите к звуку';grid.append(hub);
      hub.onpointerdown=e=>{dragging=true;hub.setPointerCapture(e.pointerId)};
      hub.onpointermove=e=>{if(dragging)mark(document.elementFromPoint(e.clientX,e.clientY)?.closest('.pad-slot')?.querySelector('.pad:not(:disabled)'))};
      hub.onpointerup=()=>{if(dragging&&hover)send('play',hover.dataset.id);dragging=false;mark(null)};
      hub.onpointercancel=()=>{dragging=false;mark(null)}
    }
    update()
  }
  function update(){
    updateStopButton(data.playing, data.preview);
    $('#level').value=Math.round(data.volume*100);
    $('#disable').hidden=!data.transmitting;$('#disable').textContent=data.mic?'Микр. ×':'В эфире ×';
    for(const b of grid.querySelectorAll('.pad')){
      const s=data.playing.find(x=>x.id===b.dataset.id);b.classList.toggle('active',!!s);b.dataset.count=s?'×'+s.count:''
    }
  }
  window.pad.listen(p=>{
    if(p.stat){
      const c=data.clips.find(x=>x.id===p.stat.id);
      if(c)c.count=p.stat.count;
      if(filter.value==='freq'&&data.mode==='standard')render();
      return;
    }
    const redraw=p.clips||p.mode!==data.mode||p.limit!==data.limit||JSON.stringify(p.slots)!==JSON.stringify(data.slots);
    Object.assign(data,p);if(redraw&&!dragging)render();else update()
  })
})();
