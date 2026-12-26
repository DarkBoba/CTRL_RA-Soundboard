package com.ctrlra.soundboard.live;

import android.app.Application;
import android.content.*;
import android.media.*;
import android.os.*;
import android.widget.Toast;
import java.util.concurrent.*;
import java.util.ArrayList;
import java.io.IOException;

/** One board, one audio thread, no Activity ownership of the player. Main-thread state. */
public final class Studio extends Application {
    final Handler ui=new Handler(Looper.getMainLooper());
    final ExecutorService io=Executors.newSingleThreadExecutor();
    String appName;
    Board board;
    final Pads pads=new Pads(this);
    SharedPreferences gestures;
    boolean editLocked(){return gestures.getBoolean("protect",false);}
    Mixer mixer;
    Panel panel;
    Player player;
    AudioManager audio;
    AudioDeviceInfo output;
    boolean background, overlay, readOnly, busy, pending;
    private SharedPreferences prefs;
    private final Runnable saveLater=this::save;
    @Override public void onCreate(){
        super.onCreate();
        appName=getApplicationInfo().loadLabel(getPackageManager()).toString();
        gestures=getSharedPreferences("gestures",0);
        prefs=getSharedPreferences("audio",MODE_PRIVATE);
        background=prefs.getBoolean("background",false);
        audio=getSystemService(AudioManager.class);
        mixer=new Mixer(this::changed,this::message,c->{
            if(board!=null&&!busy&&board.clips.contains(c)){
                board.library.started(c);
                schedule();
            }
        });
        audio.registerAudioDeviceCallback(new AudioDeviceCallback(){
            @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] gone){
                for(AudioDeviceInfo d:gone){
                    if(!d.isSink())continue;
                    if(output!=null&&d.getId()==output.getId()){
                        mixer.stopAll();
                        route(null);
                        message("Выход отключён. Звуки остановлены, выбор сброшен.");
                        break;
                    }
                    if(output==null&&mixer.total()>0&&(d.getId()==mixer.actualId()
                            ||mixer.actualId()==0&&headset(d.getType()))){
                        lostHeadset();break;
                    }
                }
            }
        },ui);
        BroadcastReceiver noisy=new BroadcastReceiver(){
            @Override public void onReceive(Context context,Intent intent){
                if(AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())
                        &&(output==null||headset(output.getType())))lostHeadset();
            }
        };
        IntentFilter filter=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(noisy,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(noisy,filter);
        if(Build.VERSION.SDK_INT>=31)watchCalls();
    }
    private boolean inConversation;
    private void watchCalls(){
        try{
            audio.addOnModeChangedListener(getMainExecutor(),ignored->{
                if(mixer.total()==0)return;
                int mode=audio.getMode();
                if(mode==AudioManager.MODE_RINGTONE||mode==AudioManager.MODE_IN_CALL
                        ||inConversation!=(mode==AudioManager.MODE_IN_COMMUNICATION))mixer.stopAll();
            });
        }catch(RuntimeException unsupported){/* Older vendor services still send focus losses. */}
    }
    private void lostHeadset(){
        if(mixer.total()==0)return;
        mixer.stopAll();
        message("Аудиовыход отключён. Для продолжения снова нажмите на звук.");
    }

    // One listener per focus request. A delayed loss from a retired session is harmless.
    private Focus focus;
    private final class Focus implements AudioManager.OnAudioFocusChangeListener {
        final AudioFocusRequest request=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setWillPauseWhenDucked(true).setOnAudioFocusChangeListener(this,ui).build();
        @Override public void onAudioFocusChange(int change){
            if(focus==this&&change<0){
                mixer.stopAll();
                releaseFocus();
            }
            // Never replay effects on AUDIOFOCUS_GAIN.
        }
    }
    private void releaseFocus(){
        Focus previous=focus;focus=null;
        if(previous!=null)try{audio.abandonAudioFocusRequest(previous.request);}
        catch(RuntimeException ignored){}
    }
    private boolean allowPlayback(){
        try{
            int mode=audio.getMode();
            // Do not request focus, change communication mode or redirect the call.
            inConversation=mode==AudioManager.MODE_IN_COMMUNICATION;
            if(inConversation){releaseFocus();return true;}
            if(mode==AudioManager.MODE_IN_CALL||mode==AudioManager.MODE_RINGTONE)return false;
            if(focus!=null)return true;
            Focus next=new Focus();
            if(audio.requestAudioFocus(next.request)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED)return false;
            focus=next;
            return true;
        }catch(RuntimeException unavailable){return false;}
    }
    void message(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}

    // On the main thread take the pre-edit image before the mutation, even when
    // earlier user changes have not yet reached the debounced writer.
    private Board checkpointOwner, before;
    void checkpoint(){
        if(board==null||readOnly||busy)return;
        checkpointOwner=board;
        before=board.snapshot();
    }
    // Access the retry state only on the serial IO executor. Routine history saves
    // cannot silently downgrade an unsuccessful checkpoint to an ordinary save.
    private Board retryOwner,retryBefore,retryAfter;
    void flushPending(Board owner) throws IOException {
        if(retryOwner!=owner||retryAfter==null)return;
        if(retryBefore!=null){
            retryBefore.save(this);
            retryAfter.saveCheckpoint(this);
        }else retryAfter.save(this);
        retryOwner=retryBefore=retryAfter=null;
    }
    void save(){
        ui.removeCallbacks(saveLater);
        if(board==null||readOnly||busy)return;
        Board owner=board,snapshot=owner.snapshot(),prior=checkpointOwner==owner?before:null;
        checkpointOwner=before=null;
        io.execute(()->{
            if(owner!=retryOwner||prior!=null)retryBefore=prior;
            retryOwner=owner;retryAfter=snapshot;
            try{flushPending(owner);}
            catch(Exception|OutOfMemoryError e){ui.post(()->message("Проверьте свободное место. Изменения не сохранены."));}
        });
    }
    void schedule(){
        ui.removeCallbacks(saveLater);
        ui.postDelayed(saveLater,450);
    }
    void changed(){
        if(mixer.total()==0)releaseFocus();
        if(board==null)return;
        if(panel!=null)panel.mixChanged();
        else schedule();
        if(player!=null)player.update();
    }
    void updateControls(){
        if(panel!=null)panel.liveStatus();
        if(player!=null)player.update();
    }
    boolean keepPlaying(){return background||overlay;}
    void play(Clip c,boolean stack){
        if(busy||board==null||!board.clips.contains(c))return;
        if((stack||mixer.copies(c)==0)&&!allowPlayback()){
            message("Звук временно недоступен. Повторите запуск после звонка или смены аудиовыхода.");
            return;
        }
        mixer.play(c,stack);
        if(mixer.total()==0)releaseFocus();
        ensurePlayer();
    }
    boolean restart(Clip c){
        if(c==null){message("Нет звуков для запуска");return false;}
        if(busy||board==null||!board.clips.contains(c))return false;
        mixer.stop(c);
        play(c,false);
        return mixer.copies(c)>0;
    }
    void ensurePlayer(){
        if(player!=null){player.update();return;}
        if(pending||(!overlay&&(!background||mixer.total()==0)))return;
        pending=true;
        try{startForegroundService(new Intent(this,Player.class));}
        catch(RuntimeException e){unavailable();}
    }
    void unavailable(){
        pending=false;overlay=false;
        background=false;prefs.edit().putBoolean("background",false).apply();
        if(panel==null||!panel.visible)mixer.stopAll();
        message("Фоновый запуск недоступен. Откройте приложение и повторите.");
        updateControls();
    }
    void setBackground(boolean enabled){
        background=enabled;
        prefs.edit().putBoolean("background",enabled).apply();
        if(!enabled)overlay=false;
        ensurePlayer();updateControls();
    }
    void setOverlay(boolean enabled){
        overlay=enabled;
        if(!keepPlaying()&&(panel==null||!panel.visible))mixer.stopAll();
        ensurePlayer();updateControls();
    }
    void pin(Clip c){
        if(readOnly){message("Сначала восстановите библиотеку");return;}
        if(editLocked()){message("Включена защита от изменений");return;}
        if(busy||!board.clips.contains(c))return;
        c.pinned=!c.pinned;
        if(panel!=null)panel.refresh(false);
        schedule();updateControls();
        message(c.pinned?"Закреплено · "+c.name:"Откреплено · "+c.name);
    }
    void route(AudioDeviceInfo device){
        output=device;
        mixer.route(device);
        updateControls();
    }
    String routeName(){return name(output);}
    ArrayList<AudioDeviceInfo> outputs(){
        ArrayList<AudioDeviceInfo> devices=new ArrayList<>();
        for(AudioDeviceInfo d:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)){
            if(!d.isSink())continue;
            switch(d.getType()){
                case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:
                case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE:
                case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                case AudioDeviceInfo.TYPE_USB_HEADSET:
                case AudioDeviceInfo.TYPE_USB_DEVICE:
                case AudioDeviceInfo.TYPE_USB_ACCESSORY:
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
                case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                case AudioDeviceInfo.TYPE_BLE_HEADSET:
                case AudioDeviceInfo.TYPE_BLE_SPEAKER:
                case AudioDeviceInfo.TYPE_HEARING_AID:
                case AudioDeviceInfo.TYPE_DOCK:
                case AudioDeviceInfo.TYPE_HDMI:
                case AudioDeviceInfo.TYPE_HDMI_ARC:
                case AudioDeviceInfo.TYPE_HDMI_EARC:
                case AudioDeviceInfo.TYPE_LINE_ANALOG:
                case AudioDeviceInfo.TYPE_LINE_DIGITAL:
                    devices.add(d);
            }
        }
        return devices;
    }
    static boolean headset(int type){
        switch(type){
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_BLE_SPEAKER:
            case AudioDeviceInfo.TYPE_HEARING_AID:
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_ACCESSORY:return true;
            default:return false;
        }
    }
    static String typeName(int type){
        String prefix;
        switch(type){
            case 0:return "Неизвестен";
            case AudioDeviceInfo.TYPE_HEARING_AID:return "Слуховой аппарат";
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:return "Динамик телефона";
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE:return "Защищённый динамик";
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:return "Проводная гарнитура";
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:return "Наушники";
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:prefix="Bluetooth";break;
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:prefix="Bluetooth · связь";break;
            case AudioDeviceInfo.TYPE_BLE_HEADSET:case AudioDeviceInfo.TYPE_BLE_SPEAKER:prefix="Bluetooth LE";break;
            case AudioDeviceInfo.TYPE_USB_HEADSET:case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_ACCESSORY:prefix="USB";break;
            default:prefix="Аудиовыход";
        }
        return prefix;
    }
    static String name(AudioDeviceInfo d){
        if(d==null)return "Авто";
        String prefix=typeName(d.getType());
        if(prefix.startsWith("Bluetooth")||prefix.equals("USB")||prefix.equals("Аудиовыход"))
            return prefix+" · "+d.getProductName();
        return prefix;
    }
}
