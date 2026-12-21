package com.ctrlra.soundboard.live;

import java.util.*;
import com.ctrlra.soundboard.live.SoundLibrary.SoundSet;

public final class LibraryCheck {
    private static void expect(boolean ok,String name){
        if(!ok)throw new AssertionError(name);
        System.out.println("PASS "+name);
    }
    private static Clip clip(String id){
        Clip c=new Clip();
        c.id=c.name=id;
        c.wav=new byte[48];
        return c;
    }
    public static void main(String[] args) throws Exception {
        Board b=new Board();
        SoundLibrary lib=b.library;
        Clip a=clip("a"),c=clip("c"),d=clip("d"),e=clip("e");
        e.section="server";
        Collections.addAll(b.clips,a,c,d,e);
        expect(lib.last(b.clips)==null&&lib.random(Collections.emptyList())==null,"empty history and selection");
        for(int i=0;i<60;i++)lib.started(i%2==0?c:a);
        expect(lib.history.size()==50&&lib.last(b.clips)==a&&lib.history.get(49).equals(c.id),"bounded newest-first history");
        expect(lib.random(Collections.singletonList(a))==a,"single sound");
        for(int i=0;i<100;i++)if(lib.random(Arrays.asList(a,c,a))!=c)throw new AssertionError();
        expect(true,"random respects selection and avoids immediate repetition");
        SoundSet one=new SoundSet("Фразы"),two=new SoundSet("Игры");
        Collections.addAll(lib.sets,one,two);
        one.include(a,true);one.include(a,true);one.include(c,true);one.include(e,true);two.include(a,true);
        expect(one.ids.size()==3&&two.ids.size()==1,"shared membership without duplicates");
        expect(!lib.validName("фРАЗЫ",null)&&lib.validName("Фразы",one),"unique names");
        expect(SoundLibrary.move(b.clips,one,a,e)&&one.ids.equals(Arrays.asList("c","e","a"))&&b.clips.get(0)==a,"independent set order");
        expect(!SoundLibrary.move(b.clips,null,a,e),"cannot accidentally change section");
        expect(SoundLibrary.move(b.clips,null,d,a)&&b.clips.equals(Arrays.asList(d,a,c,e)),"insertion earlier");
        expect(SoundLibrary.move(b.clips,null,d,c)&&b.clips.equals(Arrays.asList(a,c,d,e)),"insertion later");
        a.color=4;
        b.validate();
        Board snapshot=b.snapshot();
        one.include(a,false);a.color=1;lib.history.clear();
        expect(snapshot.library.sets.get(0).ids.contains("a")&&snapshot.clips.get(0).color==4&&snapshot.library.history.size()==50,"isolated snapshot");
        expect(snapshot.library.last(snapshot.clips)==snapshot.clips.get(0),"resolve by ID after edit");
        lib.started(a);lib.started(c);lib.started(a);lib.remove(a);b.clips.remove(a);
        expect(lib.last(b.clips)==c&&two.ids.isEmpty()&&lib.history.size()==1,"deletion cleans sets and history");
        b.validate();
        one.ids.add("missing");
        expect(!lib.valid(new HashSet<>(Arrays.asList("c","d","e"))),"reject unknown IDs");
        one.ids.remove("missing");one.ids.add("c");
        expect(!lib.valid(new HashSet<>(Arrays.asList("c","d","e"))),"reject duplicate entries");
    }
}
