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
   String old=write(b).replace("\"quickSlots\":[],","").replace("\"soundSets\":[],","").replace("\"labelColor\":0,","");
   Board a=read(old);
   test(a.master==.43f&&a.clips.get(0).favorite&&a.clips.get(0).pinned&&a.clips.get(0).count==7&&a.clips.get(0).color==0&&a.library.sets.isEmpty()&&a.library.history.isEmpty()&&Arrays.equals(a.clips.get(0).wav,wav),"legacy JSON + custom WAV");
   test(!old.contains("quickSlots")&&a.library.at(a.clips,0)==a.clips.get(0),"old library gets initial slots");
   b.library.assign(4,c);
   b.clips.get(0).color=4;
   b.library.started(c);SoundLibrary.SoundSet group=new SoundLibrary.SoundSet("Диалоги");group.include(c,true);b.library.sets.add(group);
   String j=write(b);a=read(j);
   test(a.library.history.isEmpty()&&!j.contains("\"history\"")&&a.clips.get(0).color==4&&a.library.sets.get(0).ids.get(0).equals("phone")&&a.library.sets.get(0).name.equals("Диалоги"),"JSON sets and color without history");
   test(a.library.at(a.clips,4)==a.clips.get(0)&&a.library.at(a.clips,0)==null,"JSON preserves empty slots and order");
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
   } finally {
      try(java.util.stream.Stream<Path> paths=Files.walk(tmp.toPath())){
         for(Path path:paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(path);
      }
   }
 }
}
