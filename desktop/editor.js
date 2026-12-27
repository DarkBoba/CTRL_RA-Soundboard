(()=>{
'use strict';
const rate=44100;
function wav(buffer,start,end){
  const n=end-start;
  if(!Number.isInteger(n)||n<=0||n>rate*30)throw Error('Выберите фрагмент длительностью до 30 секунд.');
  const bytes=new Uint8Array(44+n*4), view=new DataView(bytes.buffer);
  bytes.set(new TextEncoder().encode('RIFF....WAVEfmt '));
  bytes.set(new TextEncoder().encode('data'),36);
  for(const [offset,value] of [[4,bytes.length-8],[16,16],[24,rate],[28,rate*4],[40,n*4]])view.setUint32(offset,value,true);
  for(const [offset,value] of [[20,1],[22,2],[32,4],[34,16]])view.setUint16(offset,value,true);
  for(let ch=0;ch<2;ch++){
    const a=buffer.getChannelData(Math.min(ch,buffer.numberOfChannels-1));
    for(let i=0;i<n;i++)view.setInt16(44+4*i+2*ch,Math.max(-32768,Math.min(32767,Math.round(a[start+i]*32768))),true);
  }
  let binary='';
  for(let i=0;i<bytes.length;i+=32768)binary+=String.fromCharCode(...bytes.subarray(i,i+32768));
  return btoa(binary);
}
const keyPattern=/^(Key[A-Z]|Digit[0-9]|Numpad([0-9]|Add|Subtract|Multiply|Divide|Decimal)|F([2-46-9]|10))$/;
window.editClip=(original,library)=>new Promise(resolve=>{
  const c=original?{...original}:{id:crypto.randomUUID(),section:'custom',name:'',audio:'',image:'',defaultImage:'',category:'',volume:1,speed:1,loop:false,hotkey:'',favorite:false,count:0,pinned:false,labelColor:0};
  const d=document.createElement('dialog');d.id='clipEditor';
  d.innerHTML=`<form>
  <div class="ed-row"><h2>${original?'Изменить звук':'Добавить звук'}</h2><button class="ed-end" type="button" id="edCancel" aria-label="Закрыть">✕</button></div>
  <div class="ed-row"><img alt=""><label>Название<input id="edName" maxlength="80" required placeholder="Как назвать звук?"></label></div>
  <div class="ed-row"><button type="button" id="edPicture">Обложка…</button><button type="button" id="edReset">Вернуть исходную</button>
  <input hidden type="file" id="edImage" accept="image/png,image/jpeg,image/webp"></div>
  <div class="ed-row"><label>Раздел<select id="edGroup"><option value="custom">Мои</option><option value="server">Сервер</option></select></label>
  <label>Категория<select id="edCategory"><option value="">Без категории</option></select></label></div>
  <div class="ed-row"><button type="button" id="edSource">${original?'Заменить аудио…':'Выбрать аудио…'}</button>
  <input type="file" hidden id="edFile" accept="audio/*,.wav,.mp3,.ogg,.flac,.m4a,.opus"><small id="edHint">До 32 МБ и 2 минут</small></div>
  <canvas width="920" height="132" aria-label="Волна и выбранный фрагмент"></canvas>
  <div class="ed-row"><label>Начало, с<input type="number" step="any" min="0" id="edStart"></label><label>Конец, с<input type="number" step="any" min="0" id="edEnd"></label>
  <button type="button" id="edPlay" title="Прослушать только на личном выходе">▶ Проба</button><button type="button" id="edStop" aria-label="Остановить пробу">■</button></div>
  <div class="ed-row"><label><span id="edVolText"></span><input id="edVol" type="range" min="0" max="100" step="0.1"></label>
  <label><span id="edSpeedText"></span><input id="edSpeed" type="range" min=".5" max="2" step=".01"></label>
  <label class="ed-check"><input id="edLoop" type="checkbox"> Цикл</label></div>
  <div class="ed-row"><button type="button" id="edKey"></button><button type="button" id="edClear" title="Снять назначение">×</button>
  <button class="ed-end" type="submit" id="edSave">Сохранить</button></div>
  <output role="alert"></output></form>`;
  document.body.append(d);
  const el=id=>d.querySelector('#ed'+id), canvas=d.querySelector('canvas'),ctx=canvas.getContext('2d');
  const error=text=>{d.querySelector('output').textContent=text||''};
  let buffer,peaks=[],a=0,b=0,sourceChanged=false,generation=0,photo=0,result=null,listening=false;
  el('Group').value=c.section;el('Name').value=c.name;el('Loop').checked=c.loop;
  for(const group of library.categories)el('Category').add(new Option(group,group));
  el('Category').value=c.category;
  const levels=()=>{
    el('VolText').textContent='Громкость '+Math.round(c.volume*100)+'%';
    el('SpeedText').textContent='Скорость ×'+Number(c.speed.toFixed(2));
  };
  el('Vol').value=c.volume*100;el('Speed').value=c.speed;
  el('Vol').oninput=e=>{c.volume=e.target.value/100;levels()};
  el('Speed').oninput=e=>{c.speed=Number(e.target.value);levels()};levels();
  function draw(){
    const n=buffer?.length||1,start=a/n*920,end=b/n*920;
    ctx.fillStyle='#15161e';ctx.fillRect(0,0,920,132);
    ctx.fillStyle='#333660';ctx.fillRect(start,0,end-start,132);
    peaks.forEach((v,i)=>{const h=Math.max(2,v*126);ctx.fillStyle=i*4>=start&&i*4<end?'#aab2ff':'#606577';ctx.fillRect(i*4,66-h/2,2,h)});
    if(!buffer)return;
    for(const x of [start,end]){ctx.fillStyle='#ffae71';ctx.fillRect(Math.min(916,x),0,4,132)}
    el('Hint').textContent=((b-a)/rate).toFixed(2)+' с из '+(n/rate).toFixed(2)+' с · до 30 с';
  }
  function update(){el('Start').value=+(a/rate).toFixed(5);el('End').value=+(b/rate).toFixed(5);draw()}
  function bounds(start,value){
    if(!buffer||!Number.isFinite(value))return;
    if(start){a=Math.max(0,Math.min(buffer.length-1,value));b=Math.max(a+1,Math.min(a+rate*30,b))}
    else{b=Math.max(1,Math.min(buffer.length,value));a=Math.max(b-rate*30,Math.min(a,b-1))}
    audio.stopPreview();update()
  }
  for(const k of ['Start','End'])el(k).onchange=e=>bounds(k==='Start',Math.round(e.target.valueAsNumber*rate));
  const frame=e=>Math.round((e.clientX-canvas.getBoundingClientRect().left)/canvas.clientWidth*buffer.length);
  let moveA;
  canvas.onpointerdown=e=>{if(!buffer)return;canvas.setPointerCapture(e.pointerId);const f=frame(e);moveA=Math.abs(f-a)<Math.abs(f-b);bounds(moveA,f)};
  canvas.onpointermove=e=>{if(buffer&&canvas.hasPointerCapture(e.pointerId))bounds(moveA,frame(e))};
  async function decode(file){
    const token=++generation;
    audio.stopPreview();el('Save').disabled=el('Play').disabled=true;error('');
    try{
      if(file&&file.size>32*1024*1024)throw Error('Максимальный размер файла — 32 МБ.');
      const bytes=file?await file.arrayBuffer():Uint8Array.fromBase64(c.audio).buffer;
      const decoded=await new OfflineAudioContext(2,1,rate).decodeAudioData(bytes);
      if(token!==generation)return;
      if(decoded.duration>120||!decoded.length)throw Error('Выберите запись длиной до двух минут.');
      buffer=decoded;sourceChanged=!!file;
      if(file&&!el('Name').value.trim())el('Name').value=file.name.replace(/\.[^.]+$/,'').slice(0,80);
      a=0;b=Math.min(rate*30,buffer.length);
      const left=decoded.getChannelData(0),right=decoded.getChannelData(decoded.numberOfChannels-1);
      peaks=Array.from({length:230},(_,i)=>{
        let max=0;for(let j=Math.floor(i*buffer.length/230);j<(i+1)*buffer.length/230;j+=2)max=Math.max(max,Math.abs(left[j]),Math.abs(right[j]));
        return max
      });
      update()
    }catch(e){if(token===generation)error('Не удалось открыть запись. '+e.message)}
    finally{if(token===generation)el('Save').disabled=el('Play').disabled=!buffer}
  }
  const picked=()=>!sourceChanged&&a===0&&b===buffer.length?c.audio:wav(buffer,a,b);
  el('Source').onclick=()=>el('File').click();
  el('File').onchange=e=>{const f=e.target.files[0];if(f)decode(f);e.target.value=''};
  el('Play').onclick=()=>{try{audio.preview(picked())}catch(e){error(e.message)}};
  el('Stop').onclick=()=>audio.stopPreview();
  const cover=()=>{d.querySelector('img').src=c.image?'data:image/png;base64,'+c.image:'logo.png'};
  el('Picture').onclick=()=>el('Image').click();el('Reset').onclick=()=>{photo++;c.image=c.defaultImage;cover()};
  el('Image').onchange=async e=>{
    const f=e.target.files[0];if(!f)return;
    e.target.value='';const id=++photo;
    try{
      if(f.size>12*1024*1024||!/^image\/(png|jpeg|webp)$/.test(f.type))throw Error('Выберите PNG, JPEG или WebP до 12 МБ.');
      const img=await createImageBitmap(f);
      if(id!==photo){img.close();return}
      const cn=document.createElement('canvas'),scale=Math.min(1,384/Math.max(img.height,img.width));
      cn.width=Math.max(1,Math.round(img.width*scale));cn.height=Math.max(1,Math.round(img.height*scale));
      cn.getContext('2d').drawImage(img,0,0,cn.width,cn.height);img.close();
      c.image=cn.toDataURL('image/png').split(',')[1];cover();error('');
    }catch(e){error(e.message)}
  };
  function keyLabel(){el('Key').textContent=listening?'Нажмите клавишу…':c.hotkey?c.hotkey.replace('Key','').replace('Digit',''):'Назначить клавишу'}
  el('Key').onclick=()=>{listening=true;keyLabel()};
  el('Clear').onclick=()=>{c.hotkey='';listening=false;keyLabel()};
  d.addEventListener('keydown',e=>{
    e.stopPropagation();
    if(!listening)return;
    e.preventDefault();
    if(e.key==='Escape'){listening=false;keyLabel();return}
    if(e.key==='Shift')return;
    if(e.altKey||e.ctrlKey||e.metaKey||!keyPattern.test(e.code))return error('Буква, цифра или F2–F4, F6–F10, можно с Shift.');
    const k=(e.shiftKey?'Shift+':'')+e.code;
    const dup=library.clips.find(x=>x.id!==c.id&&x.hotkey===k);if(dup)return error('Уже назначено для «'+dup.name+'».');
    c.hotkey=k;listening=false;keyLabel();error('')
  });
  el('Cancel').onclick=()=>d.close();
  d.onclose=()=>{generation++;photo++;audio.stopPreview();d.remove();resolve(result)};
  d.querySelector('form').onsubmit=e=>{
    e.preventDefault();
    if(!buffer)return error('Выберите аудиофайл.');
    const name=el('Name').value.trim();if(!name)return error('Введите название.');
    try{
      if(!original&&library.clips.length>=500)throw Error('В библиотеке уже 500 записей.');
      result={...c,name,section:el('Group').value,loop:el('Loop').checked,category:el('Category').value,audio:picked(),defaultImage:original?c.defaultImage:c.image};
      d.close()
    }catch(e2){error(e2.message)}
  };
  keyLabel();cover();draw();d.showModal();el('Save').disabled=el('Play').disabled=true;
  if(c.audio)decode(null);
});
})();
