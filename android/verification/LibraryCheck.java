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
    private static void quickSources(){
        List<Clip> clips=new ArrayList<>();
        for(int i=0;i<20;i++)clips.add(clip("q"+i));
        SoundLibrary lib=new SoundLibrary();
        lib.defaults(clips);
        ArrayList<String> manual=new ArrayList<>(lib.slots);
        expect(lib.quickAt(clips,0)==clips.get(0),"initially use manual quick slots");
        for(int length:new int[]{0,1,6,8,20}){
            SoundSet set=new SoundSet("Набор "+length);
            lib.sets.add(set);
            for(int i=0;i<length;i++)set.include(clips.get(19-i),true);
            expect(lib.selectSource(set.name)&&lib.sourceSet()==set,"select set of "+length+" sounds");
            for(int i=0;i<SoundLibrary.CAPACITY;i++){
                Clip expected=i<length?clips.get(19-i):null;
                if(lib.quickAt(clips,i)!=expected)throw new AssertionError("slot "+i+" in set length "+length);
            }
            expect(lib.quickAt(clips,-1)==null&&lib.quickAt(clips,8)==null,"quick slot bounds, set length "+length);
        }
        SoundSet set=lib.sourceSet();
        lib.renameSet(set,"Реакции");
        SoundLibrary copy=new SoundLibrary();lib.copyTo(copy);
        expect(lib.slotSet.equals("Реакции")&&copy.quickAt(clips,7)==clips.get(12),"rename and copy active set");
        expect(!lib.selectSource("Отсутствует")&&lib.sourceSet()==set,"reject stale picker choice");
        lib.removeSet(set);
        expect(lib.slotSet.isEmpty()&&lib.quickAt(clips,0)==clips.get(0)&&lib.slots.equals(manual),"remove selected set without changing manual slots");
        lib.slotSet="Удалённый набор";
        expect(lib.sourceLabel().equals("Мои слоты")&&lib.quickAt(clips,0)==clips.get(0),"missing source falls back to manual");
        expect(lib.random(Arrays.asList(null,null))==null&&lib.random(Arrays.asList(null,clips.get(0)))==clips.get(0),"random ignores empty slots");
    }
    public static void main(String[] args) throws Exception {
        quickSources();
        Board b=new Board();
        SoundLibrary lib=b.library;
        Clip a=clip("a"),c=clip("c"),d=clip("d"),e=clip("e");
        e.section="server";
        Collections.addAll(b.clips,a,c,d,e);
        lib.defaults(b.clips);
        expect(lib.at(b.clips,0)==a&&lib.at(b.clips,4)==null&&lib.at(b.clips,-1)==null,"initial slots and unused positions");
        lib.assign(1,a);
        expect(lib.at(b.clips,1)==a&&lib.at(b.clips,0)==c,"slots swap rather than duplicate");
        lib.assign(7,e);lib.assign(2,null);
        expect(lib.at(b.clips,7)==e&&lib.at(b.clips,3)==null&&lib.at(b.clips,2)==null,"clear slot and move to eighth position");
        lib.slots.set(6,"a");
        Set<String> all=new HashSet<>(Arrays.asList("a","c","d","e"));
        expect(!lib.valid(all),"reject duplicate slot");
        lib.slots.set(6,"absent");expect(!lib.valid(all),"reject unknown slot");lib.assign(6,null);
        expect(TouchControls.next(0,5,2,4,1)==5&&TouchControls.next(0,5,2,0,-1)==6,"swipe across tabs and sets");
        expect(TouchControls.next(1,5,2,4,1)==0&&TouchControls.next(2,5,2,5,-1)==6,"restricted swipe wraps");
        expect(TouchControls.next(3,5,2,1,-1)==1&&TouchControls.next(2,5,0,1,1)==1,"disabled swipe and missing sets");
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
        expect(lib.at(b.clips,1)==null&&lib.at(b.clips,7)==e&&snapshot.library.at(snapshot.clips,1)==snapshot.clips.get(0),"delete clears one slot, preserves snapshot");
        expect(lib.last(b.clips)==c&&two.ids.isEmpty()&&lib.history.size()==1,"deletion cleans sets and history");
        b.validate();
        one.ids.add("missing");
        expect(!lib.valid(new HashSet<>(Arrays.asList("c","d","e"))),"reject unknown IDs");
        one.ids.remove("missing");one.ids.add("c");
        expect(!lib.valid(new HashSet<>(Arrays.asList("c","d","e"))),"reject duplicate entries");
    }
}
