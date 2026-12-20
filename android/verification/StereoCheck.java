package com.ctrlra.soundboard.live;

import java.lang.reflect.*;
import java.util.Arrays;

/** Exercise the real PCM mixer on a host JVM, without opening an Android audio device. */
public final class StereoCheck {
    private static void expect(float[] block, int left, int right) {
        for(int i=0;i<block.length;i+=2)
            if(block[i]!=left||block[i+1]!=right)
                throw new AssertionError("Unexpected stereo pair at "+i/2);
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
    }
}
