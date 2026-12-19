package com.ctrlra.soundboard.plus;

final class Clip {
    String id="",name="",section="custom",category="",hotkey="";
    boolean favorite,loop;
    int count;
    float volume=1f,speed=1f;
    byte[] wav,image,defaultImage;

    Clip copy(){
        Clip c=new Clip();
        c.id=id;c.name=name;c.section=section;c.category=category;c.hotkey=hotkey;
        c.favorite=favorite;c.loop=loop;c.count=count;c.volume=volume;c.speed=speed;
        c.wav=wav;c.image=image;c.defaultImage=defaultImage;
        return c;
    }
}
