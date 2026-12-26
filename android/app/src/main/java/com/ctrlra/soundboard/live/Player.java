package com.ctrlra.soundboard.live;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.provider.Settings;

/** Only an explicit user action can start this local player. */
public final class Player extends Service {
    private static final String CHANNEL="controls";
    private static final int ID=10;
    private Studio app;
    private Floating floating;
    private NotificationManager notifications;
    private String previous="";
    private boolean started;
    private int lastId;
    private final Runnable idle=()->{
        // An immediately following manual launch must be able to start a new service.
        if(started&&!app.overlay&&(!app.background||app.mixer.total()==0)&&stopSelfResult(lastId))
            detach();
    };
    private final Runnable checkPermission=new Runnable(){
        public void run(){
            if(!started||!app.overlay||app.player!=Player.this)return;
            if(!Settings.canDrawOverlays(Player.this))app.setOverlay(false);
            else app.ui.postDelayed(this,1800);
        }
    };
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onCreate(){
        super.onCreate();
        app=(Studio)getApplication();
        notifications=getSystemService(NotificationManager.class);
    }
    private PendingIntent command(String action){
        return PendingIntent.getService(this,0,new Intent(this,Player.class).setAction(action),PendingIntent.FLAG_IMMUTABLE);
    }
    private Notification notification(String status){
        Intent open=new Intent(this,Panel.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int icon=getResources().getIdentifier("wave","drawable",getPackageName());
        if(icon==0)icon=android.R.drawable.ic_media_play;
        return new Notification.Builder(this,CHANNEL).setSmallIcon(icon)
            .setContentTitle(app.appName).setContentText(status)
            .setOnlyAlertOnce(true).setShowWhen(false).setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE))
            .addAction(new Notification.Action.Builder(null,"Стоп все",command("stop")).build())
            .addAction(new Notification.Action.Builder(null,"Закрыть",command("close")).build())
            .build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        app.pending=false;lastId=id;
        String action=intent==null?null:intent.getAction();
        // Always honor a stop before doing anything that might fail, including
        // posting notifications when runtime permission has changed.
        if("close".equals(action)){end();return START_NOT_STICKY;}
        if("stop".equals(action))app.mixer.stopAll();
        if(!started)try{
            NotificationChannel c=new NotificationChannel(CHANNEL,"Плеер и панель",NotificationManager.IMPORTANCE_LOW);
            c.setShowBadge(false);notifications.createNotificationChannel(c);
            startForeground(ID,notification("Плеер"),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        }catch(RuntimeException failure){
            app.unavailable();stopSelf(id);return START_NOT_STICKY;
        }
        started=true;app.player=this;previous="";
        update();
        return START_NOT_STICKY;
    }
    private void removeWindow(){
        app.ui.removeCallbacks(checkPermission);
        if(floating!=null){floating.remove();floating=null;}
    }
    private void detach(){
        started=false;
        app.ui.removeCallbacks(idle);
        removeWindow();
        if(app.player==this)app.player=null;
        stopForeground(STOP_FOREGROUND_REMOVE);
    }
    void end(){
        app.overlay=false;
        detach();
        app.mixer.stopAll();app.updateControls();
        stopSelf();
    }
    void resetWindow(){
        removeWindow();
        update();
    }
    void update(){
        if(!started)return;
        app.ui.removeCallbacks(idle);
        if(app.overlay&&floating==null){
            try{
                if(!Settings.canDrawOverlays(this))throw new SecurityException();
                floating=new Floating(this,app);
                floating.show();
                app.ui.postDelayed(checkPermission,1800);
            }catch(RuntimeException e){
                app.overlay=false;
                app.message("Не удалось открыть панель. Проверьте разрешение поверх других приложений.");
            }
        }
        if(!app.overlay&&floating!=null)removeWindow();
        if(floating!=null)floating.refresh();
        if(app.panel!=null)app.panel.liveStatus();
        int n=app.mixer.total();
        String status=(n>0?"Играет: "+n:"Панель") + "   ·   "+app.routeName();
        if(!status.equals(previous)){
            previous=status;
            try{notifications.notify(ID,notification(status));}
            catch(SecurityException denied){/* In-app controls stay usable without notifications. */}
        }
        if(!app.overlay&&(!app.background||n==0))app.ui.postDelayed(idle,500);
    }
    @Override public void onConfigurationChanged(Configuration c){
        super.onConfigurationChanged(c);
        if(floating!=null)floating.configurationChanged();
    }
    @Override public void onTaskRemoved(Intent intent){end();}
    @Override public void onDestroy(){
        boolean active=app.player==this;
        if(started)detach();
        if(active){
            app.overlay=false;
            if(app.panel==null||!app.panel.visible)app.mixer.stopAll();
            app.updateControls();
        }
        super.onDestroy();
    }
}
