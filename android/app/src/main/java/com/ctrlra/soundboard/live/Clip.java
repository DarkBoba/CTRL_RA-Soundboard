package com.ctrlra.soundboard.live;

final class Clip {
    String id="",name="",section="custom",category="",hotkey="";
    boolean favorite,loop,pinned;
    int count,color;
    float volume=1f,speed=1f;
    byte[] wav,image,defaultImage;

    // Bundled PCM is backed by the read-only, uncompressed WAV entry in the APK.
    java.nio.ByteBuffer mapped;
    String asset;
    int audioSize(){return wav!=null?wav.length:mapped==null?0:mapped.capacity();}
    java.nio.ByteBuffer pcm(){
        return (wav!=null?java.nio.ByteBuffer.wrap(wav):mapped.duplicate()).order(java.nio.ByteOrder.LITTLE_ENDIAN);
    }
    byte[] exportWav(){
        if(wav!=null)return wav;
        byte[] bytes=new byte[audioSize()];
        pcm().get(bytes);return bytes;
    }
    Clip copy(){
        Clip c=new Clip();
        c.id=id;c.name=name;c.section=section;c.category=category;c.hotkey=hotkey;
        c.color=color;c.pinned=pinned;c.favorite=favorite;c.loop=loop;c.count=count;c.volume=volume;c.speed=speed;
        c.wav=wav;c.mapped=mapped;c.asset=asset;c.image=image;c.defaultImage=defaultImage;
        return c;
    }
}
