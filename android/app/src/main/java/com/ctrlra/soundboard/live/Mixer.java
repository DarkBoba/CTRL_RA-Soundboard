package com.ctrlra.soundboard.live;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.AudioDeviceInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import java.util.ArrayList;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/** Main-thread controls. The audio thread owns AudioTrack. Cursor snapshots are taken under the mixer lock. */
final class Mixer {
    private static final int RATE = 44100, BLOCK = 256, HEADER = 44, MAX_COPIES = 16;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable changed;
    private final Consumer<Clip> started;
    private final Consumer<String> error;
    private final Object lock = new Object();
    private final ArrayList<Voice> voices = new ArrayList<>();
    private final WeakHashMap<Clip, Float> gains = new WeakHashMap<>();
    private float master = 1;
    private boolean normalize, multi = true, closed;
    private int generation;
    private AudioDeviceInfo requested;
    volatile String actual="";

    void route(AudioDeviceInfo device){
        synchronized(lock){
            if(requested!=device){
                requested=device; generation++; actual="";
            }
        }
    }

    private static final class RouteException extends RuntimeException {}
    private static boolean matches(AudioDeviceInfo a,AudioDeviceInfo b){
        return a.getId()==b.getId() || (a.getType()==AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                && b.getType()==AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE);
    }

    Mixer(Runnable onChanged, Consumer<String> error, Consumer<Clip> started) {
        this.started=started;
        this.changed = onChanged;
        this.error = error;
        new Thread(this::run, "CTRL_RA audio").start();
    }

    private static float clamp(float value, float min, float max) {
        return Float.isNaN(value) ? 1f : Math.max(min, Math.min(max, value));
    }

    private static int sample(ByteBuffer pcm, int offset) {
        return pcm.getShort(offset);
    }

    // Sample at most 8192 stereo frames per distinct WAV. Target -18 dBFS RMS,
    // leaving a little peak headroom and limiting the boost on near-silent clips.
    private float gain(Clip clip, ByteBuffer wav) {
        Float cached = gains.get(clip);
        if (cached != null) return cached;
        int frames = (wav.capacity() - HEADER) / 4;
        int count = Math.min(8192, frames), peak = 0;
        double energy = 0;
        for (int i = 0; i < count; i++) {
            int p = HEADER + 4 * (int) ((long) i * frames / count);
            int l = sample(wav, p), r = sample(wav, p + 2);
            peak = Math.max(peak, Math.max(Math.abs(l), Math.abs(r)));
            energy += (double) l * l + (double) r * r;
        }
        float factor = peak == 0 ? 1f : (float) Math.min(4.0,
                Math.min(31000.0 / peak, 4125.0 / Math.sqrt(energy / (2 * count))));
        gains.put(clip, factor);
        return factor;
    }

    private static final class Voice {
        final Clip clip;
        final ByteBuffer wav;
        final int length;
        float volume, speed;
        boolean loop;
        double position;
        boolean rendered, started;
        int tail = -1;

        Voice(Clip clip) {
            this.clip = clip;
            wav = clip.pcm();
            length = (wav.capacity() - HEADER) / 4;
        }

        void mix(float[] sum, int bufferFrames) {
            rendered = true;
            if (tail >= 0) {
                tail -= BLOCK;
                if (tail < 0) tail = 0;
                return;
            }
            float level = volume, step = speed;
            boolean repeat = loop;
            for (int i = 0; i < BLOCK; i++) {
                int frame = (int) position;
                float fraction = (float) (position - frame);
                int p = HEADER + 4 * frame;
                int q = frame + 1 < length ? p + 4 : (repeat ? HEADER : p);
                int l = sample(wav, p), r = sample(wav, p + 2);
                sum[i * 2] += level * (l + fraction * (sample(wav, q) - l));
                sum[i * 2 + 1] += level * (r + fraction * (sample(wav, q + 2) - r));
                position += step;
                if (position >= length) {
                    if (repeat) position %= length;
                    else {
                        // Keep writing through the buffered tail before pausing the track.
                        tail = Math.max(0, bufferFrames - (BLOCK - i - 1));
                        break;
                    }
                }
            }
        }
    }

    private void update(Voice voice) {
        Clip c = voice.clip;
        voice.volume = master * clamp(c.volume, 0, 2) * (normalize ? gain(voice.clip, voice.wav) : 1f);
        voice.speed = clamp(c.speed, .5f, 2);
        voice.loop = c.loop;
    }

    void level(float master, boolean normalize, boolean multi) {
        synchronized (lock) {
            this.master = clamp(master, 0, 2);
            this.normalize = normalize;
            this.multi = multi;
            for (Voice v : voices) update(v);
        }
    }

    int copies(Clip clip) {
        synchronized (lock) {
            int count = 0;
            for (Voice v : voices) if (v.clip == clip) count++;
            return count;
        }
    }

    // The newest copy is the one represented by a tile. Never poll from a timer per library.
    float progress(Clip clip) {
        synchronized(lock){
            for(int i=voices.size()-1;i>=0;i--){
                Voice v=voices.get(i);
                if(v.clip==clip)return (float)Math.min(1.0,v.position/v.length);
            }
            return -1f;
        }
    }

    int total() {
        synchronized (lock) { return voices.size(); }
    }

    void play(Clip clip, boolean stack) {
        if (closed) return;
        int count = copies(clip);
        if (!stack && count > 0) {
            stop(clip);
            return;
        }
        if (clip == null || clip.audioSize() < HEADER + 4
                || (clip.audioSize() - HEADER) % 4 != 0) {
            error.accept("Нет звука для воспроизведения. Выберите аудиофайл.");
            return;
        }
        if (multi && count >= MAX_COPIES) {
            error.accept("Уже играют 16 копий этого звука.");
            return;
        }
        if (!multi) stopAll();
        synchronized (lock) {
            Voice v = new Voice(clip);
            update(v);
            voices.add(v);
            lock.notifyAll();
        }
    }

    void stop(Clip clip) {
        synchronized (lock) {
            if (!voices.removeIf(v -> v.clip == clip)) return;
            if (voices.isEmpty()) generation++;
        }
        changed.run();
    }

    void stopAll() {
        synchronized (lock) {
            if (voices.isEmpty()) return;
            voices.clear();
            generation++;
        }
        changed.run();
    }

    void close() {
        synchronized (lock) {
            closed = true;
            lock.notifyAll();
        }
        stopAll();
    }

    private static AudioTrack open() {
        int min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) throw new IllegalStateException();
        return new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(Math.max(min, BLOCK * 4 * 3))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build();
    }

    private void run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        while (true) {
            AudioTrack track = null;
            try {
                synchronized (lock) {
                    while (voices.isEmpty() && !closed) lock.wait();
                    if (closed) return;
                }
                track = open();
                do {
                    stream(track);
                    synchronized (lock) {
                        if (voices.isEmpty() && !closed) lock.wait(2000);
                        if (closed || voices.isEmpty()) break;
                    }
                } while (true);
            } catch (InterruptedException interrupted) {
                return;
            } catch (RuntimeException failure) {
                synchronized (lock) {
                    if (closed) return;
                    voices.clear();
                    generation++;
                }
                main.post(() -> {
                    if (!closed) {
                        changed.run();
                        error.accept(failure instanceof RouteException
                            ? "Android не выбрал указанный выход. Воспроизведение остановлено. Выберите другой выход или Авто."
                            : "Не удалось воспроизвести звук. Проверьте устройство вывода.");
                    }
                });
            } finally {
                if (track != null) track.release();
            }
        }
    }

    private void stream(AudioTrack track) throws InterruptedException {
        float[] sum = new float[BLOCK * 2];
        short[] out = new short[sum.length];
        int bufferFrames = track.getBufferSizeInFrames();
        int session;
        AudioDeviceInfo device;
        synchronized (lock) { session = generation; device=requested; actual=""; }
        if(!track.setPreferredDevice(device) && device!=null)throw new RouteException();
        track.play();
        // Prime the route with silence before sending a clip to an explicit output.
        if(device!=null){
            for(int i=0;i<32;i++){
                synchronized(lock){if(closed||session!=generation||voices.isEmpty())break;}
                AudioDeviceInfo active=track.getRoutedDevice();
                if(active!=null&&matches(device,active))break;
                if(track.write(out,0,out.length,AudioTrack.WRITE_NON_BLOCKING)<0)throw new RouteException();
                Thread.sleep(6);
            }
        }
        int check=0;
        while (true) {
            if(check++%10==0){
                AudioDeviceInfo active=track.getRoutedDevice();
                synchronized(lock){
                    if(closed||session!=generation||voices.isEmpty())break;
                    if(device!=null&&(active==null||!matches(device,active)))throw new RouteException();
                    if(active!=null){
                        String next=Studio.name(active);
                        if(!actual.equals(next)){actual=next;main.post(changed);}
                    }
                }
            }
            Arrays.fill(sum, 0f);
            synchronized (lock) {
                if (closed || voices.isEmpty() || session != generation) break;
                for (int i = 0; i < voices.size(); i++) voices.get(i).mix(sum, bufferFrames);
            }
            for (int i = 0; i < out.length; i++) {
                out[i] = (short) Math.max(-32768, Math.min(32767, Math.round(sum[i])));
            }
            int offset = 0, stalls = 0;
            while (offset < out.length) {
                int n = track.write(out, offset, out.length - offset, AudioTrack.WRITE_NON_BLOCKING);
                if (n < 0) throw new IllegalStateException();
                if (n == 0) {
                    if (++stalls > 1000) throw new IllegalStateException();
                    Thread.sleep(2);
                }
                offset += n;
                synchronized (lock) {
                    if (closed || session != generation) break;
                }
            }
            synchronized (lock) {
                if (closed || session != generation) break;
                for (int i = 0; i < voices.size(); i++) {
                    Voice v = voices.get(i);
                    if (!v.started && v.rendered) {
                        v.started = true;
                        main.post(() -> {
                            if (!closed) {
                                if(v.clip.count<Integer.MAX_VALUE)v.clip.count++;
                                started.accept(v.clip);
                                changed.run();
                            }
                        });
                    }
                    if (v.tail == 0) {
                        voices.remove(i--);
                        main.post(() -> { if (!closed) changed.run(); });
                    }
                }
            }
        }
        track.pause();
        track.flush();
    }
}
