(()=>{
  // Keep the large WAVs on each side of the process boundary. A change to a
  // counter, name or set should cross it as a few kilobytes of metadata.
  const b=window.bridge;
  if(!b)return;
  const media=['audio','image','defaultImage'];
  let previous=new Map(), images=new Map();
  function remember(lib){
    previous=new Map(lib.clips.map(c=>[c.id,{audio:c.audio,image:c.image,defaultImage:c.defaultImage}]));
    return lib;
  }
  window.desk={...b,
    load:async()=>remember(await b.load()),
    restore:async()=>{const result=await b.restore();return result&&remember(result)},
    save:async(lib,checkpoint=false)=>{
      const copy={...lib,clips:lib.clips.map(c=>({...c}))};
      const patch={...copy,clips:copy.clips.map(c=>{
        const old=previous.get(c.id), fields={...c};
        for(const key of media)if(old&&old[key]===c[key])delete fields[key];
        return fields;
      })};
      await b.save(patch,checkpoint);
      remember(copy);
    },
    sync:p=>{
      if(!p.clips)return b.sync(p);
      const next=new Map(p.clips.map(c=>[c.id,c.image]));
      const clips=p.clips.map(c=>{
        if(!images.has(c.id)||images.get(c.id)!==c.image)return c;
        const {image,...rest}=c;return rest;
      });
      images=next;return b.sync({...p,clips});
    }
  };
})();
