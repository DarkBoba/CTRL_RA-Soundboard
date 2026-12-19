package com.ctrlra.soundboard.plus;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** SAF input is copied once, since a cloud provider may return a non-seekable pipe. */
public final class Importer {
    private static final int RATE=44100, MAX=120*RATE, CLIP=30*RATE, BLUE=0xff656ff4;
    private final Activity host;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private AlertDialog dialog;
    private File pcm;
    private Button preview;
    private volatile int generation, playback;
    private boolean closed;

    public Importer(Activity activity) { host=activity; }
    public void audio(Uri uri, Consumer<byte[]> done) { load(uri,true,done); }
    public void image(Uri uri, Consumer<byte[]> done) { load(uri,false,done); }
    public void pause() {
        playback++;
        if(preview!=null) preview.setText("Прослушать");
    }
    public void close() {
        closed=true;
        reset();
        worker.shutdownNow();
    }
    private void reset() {
        generation++;
        pause();
        preview=null;
        if(dialog!=null) { dialog.dismiss(); dialog=null; }
        if(pcm!=null) { pcm.delete(); pcm=null; }
    }
    private boolean active(int id) {
        return generation==id && !closed && !host.isFinishing() && !host.isDestroyed();
    }
    private void warn(String message) { Toast.makeText(host,message,Toast.LENGTH_LONG).show(); }
    private static final class Problem extends IOException {
        Problem(String text) { super(text); }
    }
    private void load(Uri uri,boolean audio,Consumer<byte[]> done) {
        if(closed || uri==null) return;
        if(!"content".equals(uri.getScheme())) { warn("Откройте файл через системное меню выбора."); return; }
        reset();
        int id=generation;
        dialog=new AlertDialog.Builder(host).setMessage(audio?"Читаем звук…":"Читаем изображение…")
                .setNegativeButton("Отмена",(d,w)->reset()).setOnCancelListener(d->reset()).show();
        worker.execute(()->{
            File source=null, raw=null;
            try {
                source=File.createTempFile("import-", ".tmp", host.getCacheDir());
                try(InputStream in=host.getContentResolver().openInputStream(uri);
                    OutputStream out=new FileOutputStream(source)) {
                    if(in==null) throw new Problem("Нет доступа к файлу.");
                    byte[] buf=new byte[65536];
                    int total=0;
                    for(int n;(n=in.read(buf))!=-1;) {
                        if(id!=generation) return;
                        total+=n;
                        if(total>32*1024*1024) throw new Problem("Выберите файл размером до 32 МБ.");
                        out.write(buf,0,n);
                    }
                    if(total==0) throw new Problem("Файл пуст.");
                }
                if(id!=generation) return;
                if(audio) {
                    raw=File.createTempFile("trim-", ".pcm", host.getCacheDir());
                    final File data=raw;
                    final Pcm sound=decode(source,data,id);
                    host.runOnUiThread(()->{
                        if(!active(id)) { data.delete(); return; }
                        dialog.dismiss();
                        pcm=data;
                        trim(sound,done);
                    });
                    raw=null; // ownership passed to the UI
                } else {
                    byte[] png=picture(source);
                    host.runOnUiThread(()->{
                        if(active(id)) { reset(); done.accept(png); }
                    });
                }
            } catch(Exception | OutOfMemoryError error) {
                String message=error instanceof Problem ? error.getMessage() :
                        error instanceof OutOfMemoryError ? "Недостаточно памяти. Выберите меньший файл." :
                        audio?"Не удалось прочитать звук. Попробуйте WAV, MP3 или M4A.":"Не удалось открыть изображение. Попробуйте PNG или JPEG.";
                host.runOnUiThread(()->{ if(active(id)) { reset(); warn(message); } });
            } finally {
                if(source!=null) source.delete();
                if(raw!=null) raw.delete();
            }
        });
    }

    private static byte[] picture(File file) throws IOException {
        Bitmap bitmap=ImageDecoder.decodeBitmap(ImageDecoder.createSource(file),(decoder,info,source)->{
            int w=info.getSize().getWidth(), h=info.getSize().getHeight();
            double scale=Math.min(1,256.0/Math.max(w,h));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            decoder.setTargetSize(Math.max(1,(int)Math.round(w*scale)),Math.max(1,(int)Math.round(h*scale)));
        });
        try {
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,out)) throw new IOException();
            return out.toByteArray();
        } finally { bitmap.recycle(); }
    }

    private static Problem tooLong() { return new Problem("Длина исходной записи не должна превышать 120 секунд."); }

    // Only the envelope and a small write buffer stay on the Java heap while decoding.
    static final class Pcm {
        final short[] peaks=new short[MAX/441];
        final OutputStream target;
        final ByteBuffer block=ByteBuffer.allocate(32768).order(ByteOrder.LITTLE_ENDIAN);
        int rate, channels, encoding, frames, left, right;
        long samples;
        Pcm(OutputStream target) { this.target=target; }
        void format(MediaFormat f) throws IOException {
            int hz=f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            channels=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            encoding=f.getInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT);
            if((rate!=0 && rate!=hz) || hz<4000 || hz>384000 || channels<1 || channels>8)
                throw new Problem("Неподдерживаемая частота или число каналов.");
            rate=hz;
        }
        int sample(ByteBuffer b) {
            switch(encoding) {
                case AudioFormat.ENCODING_PCM_8BIT: return ((b.get()&255)-128)<<8;
                case AudioFormat.ENCODING_PCM_FLOAT:
                    return Math.max(-32768,Math.min(32767,Math.round(b.getFloat()*32768)));
                case AudioFormat.ENCODING_PCM_24BIT_PACKED: b.get(); return b.getShort();
                case AudioFormat.ENCODING_PCM_32BIT: return b.getInt()>>16;
                default: return b.getShort();
            }
        }
        void append(ByteBuffer b) throws IOException {
            b.order(ByteOrder.LITTLE_ENDIAN);
            int bytes;
            switch(encoding) {
                case AudioFormat.ENCODING_PCM_8BIT: bytes=1; break;
                case AudioFormat.ENCODING_PCM_16BIT: bytes=2; break;
                case AudioFormat.ENCODING_PCM_24BIT_PACKED: bytes=3; break;
                case AudioFormat.ENCODING_PCM_32BIT:
                case AudioFormat.ENCODING_PCM_FLOAT: bytes=4; break;
                default: throw new Problem("Формат PCM не поддерживается.");
            }
            while(b.remaining()>=channels*bytes) {
                int l=sample(b), r=channels==1?l:sample(b);
                if(channels>2) b.position(b.position()+(channels-2)*bytes);
                if(samples>=rate*120L) throw tooLong();
                // Integer timebase keeps the interpolation phase across codec buffers.
                long delta;
                while((delta=samples*RATE-(long)frames*rate)>=0) {
                    emit(l+(int)((left-l)*delta/RATE), r+(int)((right-r)*delta/RATE));
                }
                samples++;
                left=l; right=r;
            }
        }
        void emit(int l,int r) throws IOException {
            if(frames>=MAX) throw tooLong();
            if(!block.hasRemaining()) flush();
            block.putShort((short)l).putShort((short)r);
            int i=frames++/441;
            peaks[i]=(short)Math.min(32767,Math.max(peaks[i],Math.max(Math.abs(l),Math.abs(r))));
        }
        void flush() throws IOException {
            target.write(block.array(),0,block.position());
            block.clear();
        }
        void finish() throws IOException {
            if(samples==0) throw new Problem("В файле нет звуковых данных.");
            while((long)frames*rate<samples*RATE) emit(left,right);
            flush();
        }
    }

    private Pcm decode(File source,File data,int id) throws IOException {
        MediaExtractor extractor=new MediaExtractor();
        MediaCodec codec=null;
        try(OutputStream out=new FileOutputStream(data)) {
            extractor.setDataSource(source.getPath());
            MediaFormat track=null;
            for(int i=0;i<extractor.getTrackCount();i++) {
                MediaFormat f=extractor.getTrackFormat(i);
                if(f.getString(MediaFormat.KEY_MIME).startsWith("audio/")) {
                    track=f; extractor.selectTrack(i); break;
                }
            }
            if(track==null) throw new Problem("Аудиодорожка не найдена.");
            if(track.containsKey(MediaFormat.KEY_DURATION) && track.getLong(MediaFormat.KEY_DURATION)>120000000L)
                throw tooLong();
            Pcm sound=new Pcm(out);
            String mime=track.getString(MediaFormat.KEY_MIME);
            if("audio/raw".equals(mime)) {
                sound.format(track);
                ByteBuffer b=ByteBuffer.allocateDirect(1024*1024);
                while(id==generation) {
                    b.clear();
                    int size=extractor.readSampleData(b,0);
                    if(size<0) break;
                    b.position(0); b.limit(size);
                    sound.append(b);
                    if(!extractor.advance()) break;
                }
            } else {
                codec=MediaCodec.createDecoderByType(mime);
                codec.configure(track,null,null,0);
                codec.start();
                MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
                boolean end=false;
                long last=SystemClock.elapsedRealtime();
                while(id==generation) {
                    if(!end) {
                        int index=codec.dequeueInputBuffer(5000);
                        if(index>=0) {
                            int n=extractor.readSampleData(codec.getInputBuffer(index),0);
                            end=n<0;
                            codec.queueInputBuffer(index,0,Math.max(0,n),end?0:extractor.getSampleTime(),
                                    end?MediaCodec.BUFFER_FLAG_END_OF_STREAM:0);
                            if(!end) extractor.advance();
                        }
                    }
                    int index=codec.dequeueOutputBuffer(info,5000);
                    if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) sound.format(codec.getOutputFormat());
                    if(index>=0) {
                        if(info.size>0 && (info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                            if(sound.rate==0) sound.format(codec.getOutputFormat());
                            sound.append(codec.getOutputBuffer(index));
                            last=SystemClock.elapsedRealtime();
                        }
                        codec.releaseOutputBuffer(index,false);
                        if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0) break;
                    }
                    if(SystemClock.elapsedRealtime()-last>10000) throw new Problem("Не удалось декодировать запись.");
                }
            }
            if(id!=generation) throw new InterruptedIOException();
            sound.finish();
            return sound;
        } finally {
            if(codec!=null) codec.release();
            extractor.release();
        }
    }

    private int dp(int size) { return Math.round(size*host.getResources().getDisplayMetrics().density); }
    private TextView label(LinearLayout box,int size) {
        TextView t=new TextView(host);
        t.setTextSize(size); t.setTextColor(0xffeceefa);
        t.setPadding(0,dp(8),0,dp(4));
        box.addView(t);
        return t;
    }
    private SeekBar slider(LinearLayout box,String name,int max) {
        SeekBar bar=new SeekBar(host);
        bar.setContentDescription(name);
        bar.setMax(max);
        bar.setKeyProgressIncrement(441);
        bar.setProgressTintList(ColorStateList.valueOf(BLUE));
        LinearLayout row=new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for(int step:new int[]{-441,441}) {
            Button adjust=new Button(host, null, android.R.attr.borderlessButtonStyle);
            adjust.setText(step<0?"−":"+");
            adjust.setTextSize(20);
            adjust.setTextColor(0xffb5bbff);
            adjust.setContentDescription(name+(step<0?" на 0,01 с раньше":" на 0,01 с позже"));
            adjust.setOnClickListener(v->bar.incrementProgressBy(step));
            row.addView(adjust,dp(46),dp(48));
            if(step<0) row.addView(bar,new LinearLayout.LayoutParams(0,dp(48),1));
        }
        box.addView(row);
        return bar;
    }
    private static String time(int frames) {
        return String.format(Locale.forLanguageTag("ru"),"%.3f с",frames/(double)RATE);
    }
    private void trim(Pcm sound,Consumer<byte[]> done) {
        int count=sound.frames;
        LinearLayout box=new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18),dp(10),dp(18),dp(6));
        label(box,20).setText("Обрезка звука");
        TextView duration=label(box,14);
        int[] range={0,Math.min(CLIP,count)};
        View wave=new View(host) {
            final Paint pen=new Paint();
            @Override protected void onDraw(Canvas c) {
                int w=getWidth(), mid=getHeight()/2;
                float scale=w/(float)count;
                pen.setColor(0xff363b69);
                c.drawRect(range[0]*scale,0,range[1]*scale,getHeight(),pen);
                for(int x=0;x<w;x+=3) {
                    int from=(int)(x/scale), to=Math.min(count-1,(int)((x+3)/scale));
                    int peak=0;
                    for(int i=from/441;i<=to/441;i++) peak=Math.max(peak,sound.peaks[i]);
                    int h=Math.max(1,peak*mid/32768);
                    pen.setColor(from>=range[0] && from<range[1]?0xffadb4ff:0xff666a84);
                    c.drawRect(x,mid-h,x+2,mid+h,pen);
                }
            }
        };
        wave.setBackgroundColor(0xff171922);
        box.addView(wave,-1,dp(64));
        TextView a=label(box,15);
        SeekBar start=slider(box,"Начало",count-1);
        TextView b=label(box,15);
        SeekBar end=slider(box,"Конец",count);
        preview=new Button(host);
        preview.setBackgroundTintList(ColorStateList.valueOf(BLUE));
        preview.setTextColor(0xffffffff);
        preview.setAllCaps(false);
        box.addView(preview,-1,dp(52));
        SeekBar.OnSeekBarChangeListener changed=new SeekBar.OnSeekBarChangeListener() {
            boolean syncing;
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
            public void onProgressChanged(SeekBar bar,int value,boolean user) {
                if(syncing) return;
                syncing=true;
                pause();
                if(bar==start) {
                    range[0]=value;
                    if(range[1]<=value) range[1]=Math.min(count,value+CLIP);
                } else {
                    range[1]=Math.max(1,value);
                    if(range[0]>=range[1]) range[0]=Math.max(0,range[1]-CLIP);
                }
                if(range[1]-range[0]>CLIP) {
                    if(bar==start) range[1]=range[0]+CLIP;
                    else range[0]=range[1]-CLIP;
                }
                start.setProgress(range[0]); end.setProgress(range[1]);
                a.setText("Начало   "+time(range[0]));
                b.setText("Конец   "+time(range[1]));
                duration.setText("Выбрано "+time(range[1]-range[0])+" из "+time(count)+"\nДо 30 с  ·  Шаг кнопок 0,01 с");
                wave.invalidate();
                syncing=false;
            }
        };
        start.setOnSeekBarChangeListener(changed);
        end.setOnSeekBarChangeListener(changed);
        changed.onProgressChanged(start,0,false);
        preview.setOnClickListener(v->{
            if("Стоп".contentEquals(preview.getText())) pause();
            else listen(pcm,range[0],range[1]);
        });
        ScrollView scroll=new ScrollView(host);
        scroll.addView(box);
        dialog=new AlertDialog.Builder(host,android.R.style.Theme_Material_Dialog_Alert)
                .setView(scroll).setPositiveButton("Применить",(d,w)->{
                    pause();
                    save(pcm,range[0],range[1],done);
                }).setNegativeButton("Отмена",(d,w)->reset()).setOnCancelListener(d->reset()).show();
        dialog.getWindow().setBackgroundDrawable(new ColorDrawable(0xff20222b));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(0xffaab1ff);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(0xffd0d2df);
    }

    private void listen(File file,int first,int last) {
        int token=++playback;
        preview.setText("Стоп");
        worker.execute(()->{
            AudioTrack track=null;
            boolean failed=false;
            try(RandomAccessFile in=new RandomAccessFile(file,"r")) {
                in.seek(first*4L);
                int config=AudioFormat.CHANNEL_OUT_STEREO, enc=AudioFormat.ENCODING_PCM_16BIT;
                track=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA).build())
                        .setAudioFormat(new AudioFormat.Builder().setEncoding(enc).setSampleRate(RATE)
                                .setChannelMask(config).build())
                        .setBufferSizeInBytes(Math.max(16384,AudioTrack.getMinBufferSize(RATE,config,enc)))
                        .setTransferMode(AudioTrack.MODE_STREAM).build();
                byte[] buf=new byte[8192];
                track.play();
                int remaining=(last-first)*4;
                while(remaining>0 && token==playback) {
                    int n=Math.min(remaining,buf.length);
                    in.readFully(buf,0,n);
                    for(int p=0;p<n && token==playback;) {
                        int written=track.write(buf,p,n-p);
                        if(written<=0) throw new IOException();
                        p+=written;
                    }
                    remaining-=n;
                }
                // A short clip can end before the stream reaches its start threshold.
                // Fill up to one buffer, then wait for the real samples to play.
                int silence=track.getBufferSizeInFrames()-(last-first);
                if(silence>0) java.util.Arrays.fill(buf,(byte)0);
                while(silence>0 && token==playback) {
                    int n=track.write(buf,0,Math.min(silence*4,buf.length));
                    if(n<4) throw new IOException();
                    silence-=n/4;
                }
                long deadline=SystemClock.elapsedRealtime()+2000;
                while(token==playback && track.getPlaybackHeadPosition()<last-first
                        && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(10);
                if(token==playback) track.stop();
                else { track.pause(); track.flush(); }
            } catch(Exception e) { failed=true; }
            finally {
                if(track!=null) track.release();
                boolean error=failed;
                host.runOnUiThread(()->{
                    if(token==playback) {
                        pause();
                        if(error) warn("Не удалось прослушать фрагмент.");
                    }
                });
            }
        });
    }

    static byte[] wav(File file,int first,int last) throws IOException {
        int size=(last-first)*4;
        if(first<0 || last<=first || last>MAX || size>CLIP*4) throw new IOException();
        ByteBuffer b=ByteBuffer.allocate(44+size).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(size+36).putInt(0x45564157).putInt(0x20746d66);
        b.putInt(16).putShort((short)1).putShort((short)2).putInt(RATE).putInt(4*RATE);
        b.putShort((short)4).putShort((short)16).putInt(0x61746164).putInt(size);
        try(RandomAccessFile in=new RandomAccessFile(file,"r")) {
            in.seek(first*4L);
            in.readFully(b.array(),44,size);
        }
        return b.array();
    }
    private void save(File file,int first,int last,Consumer<byte[]> done) {
        int id=generation;
        worker.execute(()->{
            try {
                byte[] result=wav(file,first,last);
                host.runOnUiThread(()->{
                    if(active(id)) { reset(); done.accept(result); }
                });
            } catch(IOException | OutOfMemoryError error) {
                host.runOnUiThread(()->{
                    if(active(id)) { reset(); warn("Не удалось сохранить фрагмент."); }
                });
            }
        });
    }
}
