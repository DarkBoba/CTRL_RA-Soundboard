package com.ctrlra.soundboard.live;

import java.lang.reflect.*;
import java.util.Arrays;
import java.util.ArrayList;

/** Exercise the real PCM mixer on a host JVM, without opening an Android audio device. */
public final class StereoCheck {
    private static void expect(float[] block, int left, int right) {
        for(int i=0;i<block.length;i+=2)
            if(block[i]!=left||block[i+1]!=right)
                throw new AssertionError("Unexpected stereo pair at "+i/2);
    }
    private static void require(boolean valid,String message){
        if(!valid)throw new AssertionError(message);
        System.out.println("PASS "+message);
    }
    private static void commands(Clip clip,Class<?> voice) throws Exception {
        ArrayList<Runnable> main=new ArrayList<>();
        ArrayList<String> errors=new ArrayList<>();
        ArrayList<Clip> starts=new ArrayList<>();
        Mixer mixer=new Mixer(()->{},errors::add,starts::add,main::add);
        for(int i=0;i<100;i++){
            mixer.play(clip,false);
            if(mixer.total()!=1)throw new AssertionError("Play "+i);
            mixer.stopAll();
            if(mixer.total()!=0)throw new AssertionError("Stop "+i);
        }
        require(mixer.progress(clip)<0&&errors.isEmpty(),"100 immediate starts and stops");
        for(int i=0;i<17;i++)mixer.play(clip,true);
        require(mixer.copies(clip)==16&&errors.size()==1,"16 layers, reject layer 17");
        Clip other=clip.copy();
        mixer.play(other,true);mixer.stop(clip);
        require(mixer.total()==1&&mixer.copies(other)==1,"stop one clip without stopping another");

        Field generation=Mixer.class.getDeclaredField("generation"), voices=Mixer.class.getDeclaredField("voices");
        generation.setAccessible(true);voices.setAccessible(true);
        Method started=Mixer.class.getDeclaredMethod("postStarted",voice,int.class);
        Method failed=Mixer.class.getDeclaredMethod("fail",int.class,RuntimeException.class);
        started.setAccessible(true);failed.setAccessible(true);
        int old=generation.getInt(mixer);
        ArrayList<?> playing=(ArrayList<?>)voices.get(mixer);
        started.invoke(mixer,playing.get(0),old);
        mixer.stopAll();
        mixer.play(clip,false);
        failed.invoke(mixer,old,new IllegalStateException());
        main.forEach(Runnable::run);main.clear();
        require(starts.isEmpty()&&other.count==0&&mixer.copies(clip)==1&&errors.size()==1,
                "late start and failure cannot affect the next session");
        failed.invoke(mixer,generation.getInt(mixer),new IllegalStateException());
        main.forEach(Runnable::run);main.clear();
        require(mixer.total()==0&&errors.size()==2,"output failure clears queued voices");
        mixer.play(clip,false);
        started.invoke(mixer,playing.get(0),generation.getInt(mixer));
        main.forEach(Runnable::run);main.clear();
        require(starts.size()==1&&clip.count==1&&mixer.total()==1,"manual retry after output failure");
        mixer.level(1,false,false);
        mixer.play(other,true);
        require(mixer.total()==1&&mixer.copies(other)==1,"single-play replaces current clip");
        mixer.close();mixer.play(clip,true);
        require(mixer.total()==0,"closed mixer cannot replay");
    }
    public static void main(String[] args) throws Exception {
        Clip clip=new Clip();
        clip.wav=new byte[48];
        clip.pcm().putShort(44,(short)16384).putShort(46,(short)8192);
        Class<?> voice=Class.forName("com.ctrlra.soundboard.live.Mixer$Voice");
        Constructor<?> create=voice.getDeclaredConstructor(Clip.class);
        create.setAccessible(true);
        Object v=create.newInstance(clip);
        Method mix=voice.getDeclaredMethod("mix",float[].class,int.class);
        mix.setAccessible(true);
        Field volume=voice.getDeclaredField("volume");
        volume.setAccessible(true);
        volume.setFloat(v,1f);
        Field speed=voice.getDeclaredField("speed");
        speed.setAccessible(true);
        speed.setFloat(v,1f);
        Field loop=voice.getDeclaredField("loop");
        loop.setAccessible(true);
        loop.setBoolean(v,true);
        float[] block=new float[512];
        mix.invoke(v,block,512);
        expect(block,16384,8192);
        volume.setFloat(v,.5f);
        mix.invoke(v,block,512);
        expect(block,24576,12288);
        Arrays.fill(block,0);
        mix.invoke(v,block,512);
        expect(block,8192,4096);
        loop.setBoolean(v,false);
        Arrays.fill(block,0);
        mix.invoke(v,block,512);
        if(block[0]!=8192||block[1]!=4096)throw new AssertionError("Last sample");
        expect(Arrays.copyOfRange(block,2,512),0,0);
        System.out.println("PASS stereo, loop, gain, layering, end of clip");
        commands(clip,voice);
    }
}
