package com.ctrlra.soundboard.live;
import java.io.*;
import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;

/** Optional JVM check using the Android framework JSON implementation. */
public final class BackupCheck {
 static Board read(String json)throws Exception{
    return Board.readBackup(null,new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
 }
 static String write(Board b)throws Exception{
    ByteArrayOutputStream o=new ByteArrayOutputStream();
    b.writeBackup(o);return o.toString("UTF-8");
 }
 static void test(boolean ok,String name){if(!ok)throw new AssertionError(name);System.out.println("PASS "+name);}
 public static void main(String[] args)throws Exception{
   byte[] wav=Files.readAllBytes(Paths.get("app/src/main/assets/stock/c01.wav"));
   Board b=new Board();b.master=.43f;
   Clip c=new Clip();c.wav=wav;c.id="phone";c.name="Моя запись";c.favorite=true;c.count=7;c.pinned=true;b.clips.add(c);
   String old=write(b).replace("\"slotSet\":\"\",","").replace("\"quickSlots\":[],","").replace("\"soundSets\":[],","").replace("\"labelColor\":0,","");
   Board a=read(old);
   test(a.master==.43f&&a.clips.get(0).favorite&&a.clips.get(0).pinned&&a.clips.get(0).count==7&&a.clips.get(0).color==0&&a.library.sets.isEmpty()&&a.library.history.isEmpty()&&Arrays.equals(a.clips.get(0).wav,wav),"legacy JSON + custom WAV");
   test(!old.contains("quickSlots")&&a.library.at(a.clips,0)==a.clips.get(0),"old library gets initial slots");
   b.library.assign(4,c);
   b.clips.get(0).color=4;
   b.library.started(c);SoundLibrary.SoundSet group=new SoundLibrary.SoundSet("Диалоги");group.include(c,true);b.library.sets.add(group);b.library.slotSet=group.name;
   String j=write(b);a=read(j);
   test(a.library.history.isEmpty()&&!j.contains("\"history\"")&&a.clips.get(0).color==4&&a.library.sets.get(0).ids.get(0).equals("phone")&&a.library.sets.get(0).name.equals("Диалоги"),"JSON sets and color without history");
   test(a.library.at(a.clips,4)==a.clips.get(0)&&a.library.at(a.clips,0)==null,"JSON preserves empty slots and order");
   test(a.library.slotSet.equals(group.name)&&a.library.quickAt(a.clips,0)==a.clips.get(0),"JSON restores selected set and preserves manual slots");
   test(read(j.replace(group.name,"Пусто").replaceFirst("Пусто","Удалён")).library.slotSet.isEmpty(),"unknown source falls back to manual slots");
   b.library.slotSet="";
   b.library.slots.clear();b.clips.clear();b.library.sets.clear();b.library.history.clear();
   for(int i=0;i<500;i++){
      Clip d=new Clip();d.id="id"+i;d.name="Звук "+i;d.color=i%8;
      d.wav=Arrays.copyOf(wav,48);d.pcm().putInt(4,40).putInt(40,4);
      b.clips.add(d); b.library.started(d);
   }
   for (int i=0;i<50;i++){
      SoundLibrary.SoundSet s=new SoundLibrary.SoundSet("Выбор "+i);b.library.sets.add(s);
      for(int k=0;k<500;k++)s.include(b.clips.get((i+k)%500),true);
   }
   b.library.defaults(b.clips);b.library.assign(7,b.clips.get(499));
   a=read(write(b));
   test(a.clips.size()==500&&a.library.sets.size()==50&&a.library.sets.get(49).ids.equals(b.library.sets.get(49).ids)&&a.clips.get(7).color==7,"500 clips and 50 independently ordered sets with 25000 references");
   File tmp=Files.createTempDirectory("soundboard-test-").toFile();
   android.content.Context ctx=new android.content.ContextWrapper(null){
      @Override public File getFilesDir(){return tmp;}
   };
   try {
      b.save(ctx);
      a=Board.load(ctx);
      test(a.library.at(a.clips,7)==a.clips.get(499),"disk restores eighth slot by ID");
      test(a.library.history.size()==50&&a.library.history.equals(b.library.history)
          &&a.clips.size()==500&&a.library.sets.get(49).ids.equals(b.library.sets.get(49).ids),
          "disk persistence with 50 recent plays");
      recovery(ctx,tmp);
   } finally {
      try(java.util.stream.Stream<Path> paths=Files.walk(tmp.toPath())){
         for(Path path:paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(path);
      }
   }
 }
 interface IO {void run()throws IOException;}
 static void fails(IO io,String message)throws Exception{
    try{io.run();}catch(IOException expected){test(true,message);return;}
    throw new AssertionError(message);
 }
 static void recovery(android.content.Context ctx,File root)throws Exception{
    Path dir=root.toPath().resolve("board"),index=dir.resolve("index.json"),stage=dir.resolve("index.tmp");
    Board initial=Board.load(ctx);
    Clip c=initial.clips.get(0);
    File[] waves=dir.toFile().listFiles((folder,name)->name.endsWith(".wav"));
    test(waves!=null&&waves.length==1,"500 identical sound payloads share one file");
    String oldName=waves[0].getName();
    Path legacy=dir.resolve(UUID.randomUUID().toString()+".wav");
    String json=new String(Files.readAllBytes(index),StandardCharsets.UTF_8);
    Files.move(waves[0].toPath(),legacy);
    Files.write(index,json.replace(oldName,legacy.getFileName().toString()).getBytes(StandardCharsets.UTF_8));
    waves[0]=legacy.toFile();
    initial=Board.load(ctx);
    test(initial.clips.size()==500&&Arrays.equals(c.wav,initial.clips.get(499).wav),"0.16 index with UUID media opens unchanged");
    Board imported=read(write(initial));
    imported.saveCheckpoint(ctx);
    test(dir.toFile().listFiles((folder,name)->name.endsWith(".wav")).length==1&&Files.exists(legacy),"new JSON import reuses existing 0.16 file across generations");
    Board small=new Board();Clip single=c.copy();single.id="my";single.name="Личный";single.wav=single.wav.clone();
    single.wav[44]^=32;small.clips.add(single);
    small.saveCheckpoint(ctx);
    Board previous=Board.previous(ctx);
    test(previous.clips.size()==500&&Board.load(ctx).clips.size()==1&&Board.previousBytes(ctx)>0&&Board.previousTime(ctx)>0,"destructive save keeps previous collection and media");
    byte[] checkpoint=Files.readAllBytes(dir.resolve("previous.json"));
    small.library.started(single);small.save(ctx);small.save(ctx);
    test(Arrays.equals(checkpoint,Files.readAllBytes(dir.resolve("previous.json")))&&Board.previous(ctx).clips.size()==500,"ordinary saves preserve checkpoint");
    Files.write(stage,new byte[]{'{'});test(Board.load(ctx).clips.size()==1,"interrupted staging leaves active index unchanged");
    Files.delete(stage);
    if(Files.exists(Paths.get("/dev/full"))){
        Files.createSymbolicLink(stage,Paths.get("/dev/full"));
        fails(()->previous.saveCheckpoint(ctx),"storage-full write rejected");
        test(Board.load(ctx).clips.size()==1&&Arrays.equals(checkpoint,Files.readAllBytes(dir.resolve("previous.json"))),"failed write preserves current and rollback");
    }
    Path pending=dir.resolve("previous.pending");
    Files.copy(index,pending);Files.write(stage,checkpoint);
    test(Board.load(ctx).clips.size()==1&&Board.previous(ctx).clips.size()==500&&!Files.exists(pending),"kill before index replacement leaves both versions intact");
    Files.copy(index,pending);Files.move(stage,index,StandardCopyOption.REPLACE_EXISTING);
    test(Board.load(ctx).clips.size()==500&&Board.previous(ctx).clips.size()==1&&!Files.exists(pending),"kill after index replacement completes rollback rotation");
    small.saveCheckpoint(ctx);
    byte[] goodIndex=Files.readAllBytes(index);
    Files.write(index,new byte[]{'{'});
    fails(()->Board.load(ctx),"damaged active index reported");
    fails(()->Board.clearPrevious(ctx),"rollback cannot be discarded while current is damaged");
    fails(()->previous.saveCheckpoint(ctx),"damaged primary never replaces intact checkpoint");
    Files.delete(index);
    fails(()->Board.load(ctx),"missing primary cannot silently reset existing collection");
    Files.write(index,goodIndex);
    Path custom;
    try(java.util.stream.Stream<Path> paths=Files.list(dir)){
        custom=paths.filter(path->path.toString().endsWith(".wav")&&!path.equals(waves[0].toPath())).findFirst().get();
    }
    byte[] wrong=single.wav.clone();wrong[44]^=1;Files.write(custom,wrong);
    fails(()->Board.load(ctx),"same-length corrupted personal WAV detected");
    Files.delete(custom);
    fails(()->Board.load(ctx),"missing WAV reported before publication");
    Files.write(custom,wrong);
    Board recovered=Board.previous(ctx);
    recovered.saveRecovered(ctx);
    test(Board.load(ctx).clips.size()==500&&Arrays.equals(Board.load(ctx).clips.get(0).wav,c.wav),"recovered original WAV and 500 clips");
    File[] rescued=dir.toFile().listFiles(f->f.isDirectory()&&f.getName().startsWith("damaged-"));
    test(rescued!=null&&rescued.length==1&&Files.exists(rescued[0].toPath().resolve("index.json"))&&Arrays.equals(wrong,Files.readAllBytes(rescued[0].toPath().resolve(custom.getFileName()))),"recovery preserves damaged original material");
    small.saveCheckpoint(ctx);Board.clearPrevious(ctx);
    test(Board.previousTime(ctx)==0&&Board.previousBytes(ctx)==0&&Board.savedTime(ctx)>0&&Board.load(ctx).clips.size()==1,"explicit cleanup preserves current collection");
    Files.delete(index);fails(()->Board.load(ctx),"missing both indexes cannot erase personal recordings");
 }

}
