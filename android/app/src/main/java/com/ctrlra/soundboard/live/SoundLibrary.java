package com.ctrlra.soundboard.live;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** ID references keep memberships and history independent of media and edits. */
final class SoundLibrary {
    static final int MAX_SETS=50, MAX_HISTORY=50;
    static final String[] colorNames={"Без метки","Красная","Оранжевая","Жёлтая","Зелёная","Голубая","Фиолетовая","Розовая"};
    static final int[] colors={0,0xffff686e,0xffffa361,0xffffd766,0xff51d59b,0xff61caff,0xffad98ff,0xffff86c4};
    static final class SoundSet {
        String name;
        final ArrayList<String> ids=new ArrayList<>();
        SoundSet(String name){this.name=name;}
        void include(Clip clip,boolean add){
            if(!add)ids.remove(clip.id);
            else if(!ids.contains(clip.id))ids.add(clip.id);
        }
    }

    final ArrayList<SoundSet> sets=new ArrayList<>();
    final ArrayList<String> history=new ArrayList<>();

    // Six shared positions and two optional positions for the extended strip.
    static final int QUICK=6, CAPACITY=8;
    final ArrayList<String> slots=new ArrayList<>();
    String slotSet="";

    SoundSet sourceSet(){
        return findSet(slotSet);
    }

    private SoundSet findSet(String name){
        if(name.isEmpty())return null;
        for(SoundSet set:sets)if(set.name.equals(name))return set;
        return null;
    }

    ArrayList<String> sources(){
        ArrayList<String> names=new ArrayList<>();
        names.add("");
        for(SoundSet set:sets)names.add(set.name);
        return names;
    }

    static String sourceLabel(String name){
        return name.isEmpty()?"Мои слоты":"Набор · "+name;
    }

    String sourceLabel(){
        SoundSet set=sourceSet();
        return sourceLabel(set==null?"":set.name);
    }

    boolean selectSource(String name){
        if(!name.isEmpty()&&findSet(name)==null)return false;
        slotSet=name;
        return true;
    }

    void renameSet(SoundSet set,String name){
        if(set.name.equals(slotSet))slotSet=name;
        set.name=name;
    }

    void removeSet(SoundSet set){
        if(set.name.equals(slotSet))slotSet="";
        sets.remove(set);
    }

    Clip quickAt(List<Clip> clips,int index){
        if(index<0||index>=CAPACITY)return null;
        SoundSet set=sourceSet();
        return set==null?at(clips,index):findClip(clips,set.ids,index);
    }

    void defaults(List<Clip> clips){
        slots.clear();
        for(int i=0;i<CAPACITY;i++)slots.add(i<clips.size()?clips.get(i).id:"");
    }
    Clip at(List<Clip> clips,int index){
        return findClip(clips,slots,index);
    }
    private static Clip findClip(List<Clip> clips,List<String> ids,int index){
        if(index<0||index>=ids.size())return null;
        String id=ids.get(index);
        if(id.isEmpty())return null;
        for(Clip c:clips)if(c.id.equals(id))return c;
        return null;
    }
    void assign(int index,Clip clip){
        if(index<0||index>=CAPACITY)throw new IllegalArgumentException();
        while(slots.size()<CAPACITY)slots.add("");
        String id=clip==null?"":clip.id;
        int previous=slots.indexOf(id);
        if(!id.isEmpty()&&previous>=0)Collections.swap(slots,index,previous);
        else slots.set(index,id);
    }

    void copyTo(SoundLibrary other){
        for(SoundSet set:sets){
            SoundSet copy=new SoundSet(set.name);
            copy.ids.addAll(set.ids);
            other.sets.add(copy);
        }
        other.history.addAll(history);
        other.slots.addAll(slots);
        other.slotSet=slotSet;
    }
    boolean validName(String name,SoundSet except){
        if(name.isEmpty()||name.length()>40||!name.trim().equals(name))return false;
        for(SoundSet set:sets)if(set!=except&&name.equalsIgnoreCase(set.name))return false;
        return true;
    }
    boolean valid(Set<String> ids){
        if(slots.size()>CAPACITY)return false;
        Set<String> assigned=new HashSet<>();
        for(String id:slots)if(!id.isEmpty()&&(!ids.contains(id)||!assigned.add(id)))return false;
        if(history.size()>MAX_HISTORY||sets.size()>MAX_SETS||!ids.containsAll(history))return false;
        for(SoundSet set:sets){
            if(!validName(set.name,set)||!ids.containsAll(set.ids)||
                    new HashSet<>(set.ids).size()!=set.ids.size())return false;
        }
        return true;
    }
    void remove(Clip clip){
        Collections.replaceAll(slots,clip.id,"");
        history.removeAll(Collections.singleton(clip.id));
        for(SoundSet set:sets)set.include(clip,false);
    }
    void started(Clip clip){
        history.add(0,clip.id);
        if(history.size()>MAX_HISTORY)history.remove(history.size()-1);
    }
    static ArrayList<Clip> resolve(List<Clip> clips,List<String> ids){
        Map<String,Clip> byId=new HashMap<>();
        for(Clip c:clips)byId.put(c.id,c);
        ArrayList<Clip> result=new ArrayList<>();
        for(String id:ids){
            Clip c=byId.get(id);
            if(c!=null)result.add(c);
        }
        return result;
    }
    Clip last(List<Clip> clips){
        if(!history.isEmpty())for(Clip c:clips)if(c.id.equals(history.get(0)))return c;
        return null;
    }
    Clip random(List<Clip> clips){
        ArrayList<Clip> options=new ArrayList<>(new LinkedHashSet<>(clips));
        options.remove(null);
        if(options.isEmpty())return null;
        if(options.size()>1)options.remove(last(options));
        return options.get(ThreadLocalRandom.current().nextInt(options.size()));
    }
    static boolean move(List<Clip> clips,SoundSet set,Clip from,Clip to){
        if(from==null||to==null||from==to)return false;
        if(set!=null)return insert(set.ids,from.id,to.id);
        if(from.pinned!=to.pinned||(!from.pinned&&!from.section.equals(to.section)))return false;
        return insert(clips,from,to);
    }
    private static <T> boolean insert(List<T> list,T from,T to){
        int a=list.indexOf(from),b=list.indexOf(to);
        if(a<0||b<0||a==b)return false;
        list.add(b,list.remove(a));
        return true;
    }
}
