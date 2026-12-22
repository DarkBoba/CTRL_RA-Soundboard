package com.ctrlra.soundboard.live;

import android.app.Application;
import android.content.*;
import android.media.*;
import android.os.*;
import android.widget.Toast;
import java.util.concurrent.*;
import java.util.ArrayList;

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
                if(output==null)return;
                for(AudioDeviceInfo d:gone)if(d.getId()==output.getId()){
                    mixer.stopAll();
                    route(null);
                    message("Выход отключён. Звуки остановлены, выбор сброшен.");
                    break;
                }
            }
        },ui);
    }
    void message(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}
    void save(){
        ui.removeCallbacks(saveLater);
        if(board==null||readOnly||busy)return;
        Board snapshot=board.snapshot();
        io.execute(()->{
            try{snapshot.save(this);}
            catch(Exception e){ui.post(()->message("Проверьте свободное место. Изменения не сохранены."));}
        });
    }
    void schedule(){
        ui.removeCallbacks(saveLater);
        ui.postDelayed(saveLater,450);
    }
    void changed(){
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
        mixer.play(c,stack);
        ensurePlayer();
    }
    boolean restart(Clip c){
        if(c==null){message("Нет звуков для запуска");return false;}
        if(busy||board==null||!board.clips.contains(c))return false;
        mixer.stop(c);
        play(c,false);
        return true;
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
    static String name(AudioDeviceInfo d){
        if(d==null)return "Авто";
        String prefix;
        switch(d.getType()){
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
        return prefix+" · "+d.getProductName();
    }
}
