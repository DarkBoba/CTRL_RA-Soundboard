package com.ctrlra.soundboard.live;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.*;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import android.view.*;
import android.widget.*;
import android.os.*;
import android.graphics.*;
import android.app.*;
import android.content.*;
import android.media.AudioManager;
import java.util.concurrent.TimeUnit;
import java.io.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk={29,35},application=Studio.class,qualifiers="w360dp-h720dp-hdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class UiTest {
 ActivityController<Panel> activity;
 ServiceController<Player> service;
 Studio app;
 Panel p;
 Player player;
 Floating f;
 SharedPreferences prefs;
 void idle(){Shadows.shadowOf(Looper.getMainLooper()).idle();}
 void tick(int ms){Shadows.shadowOf(Looper.getMainLooper()).idleFor(ms,TimeUnit.MILLISECONDS);}
 void show(int mode){
    if(f!=null)f.remove();
    prefs.edit().putInt("layout",mode).apply();
    f=new Floating(player,app);
    f.show();idle();
 }
 void save(View v,String name)throws Exception{
    String dir=System.getProperty("captureDir");if(dir==null)return;
    Bitmap image=Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888);
    if(v==p.root)image.eraseColor(Panel.BG);
    v.draw(new Canvas(image));
    try(FileOutputStream s=new FileOutputStream(dir+"/"+name+Build.VERSION.SDK_INT+".png")){
      image.compress(Bitmap.CompressFormat.PNG,100,s);
    }
    image.recycle();
 }
 void send(View v,int action,int x,int y){
    long t=SystemClock.uptimeMillis();
    MotionEvent e=MotionEvent.obtain(t,t,action,x,y,0);
    v.dispatchTouchEvent(e);e.recycle();
 }
 void swipe(View v){
    send(v,0,320,125);send(v,2,190,126);send(v,1,80,128);idle();
 }
 @Before public void init()throws Exception{
    app=(Studio)RuntimeEnvironment.getApplication();
    app.board=Board.defaults(app);
    activity=Robolectric.buildActivity(Panel.class).setup();p=activity.get();
    service=Robolectric.buildService(Player.class).create();player=service.get();
    prefs=app.getSharedPreferences("floating",0);
    idle();
 }
 @After public void end(){
    if(f!=null)f.remove();
    if(service!=null)service.destroy();
    if(activity!=null)activity.pause().stop().destroy();
    idle();app.mixer.close();
 }
 @Test public void library() throws Exception{
    assertEquals(65,p.board.clips.size());assertEquals(3,p.columns);
    save(p.root,"home");
    int top=p.list.getTop();
    swipe(p.list);assertEquals(1,p.tab);assertEquals(0,app.mixer.total());
    p.setMode(2);p.navigate(0);idle();
    assertEquals(top,p.list.getTop());assertEquals(5,p.columns);save(p.root,"dense");
    app.gestures.edit().putBoolean("protect",true).apply();
    p.startOrdering();assertFalse(p.sorting);
    Clip c=p.board.clips.get(0);p.deleteClip(c);assertEquals(65,p.board.clips.size());
    app.pin(c);assertFalse(c.pinned);
    p.nav[1].performLongClick();idle();
    AlertDialog d=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(d.isShowing());save(d.getWindow().getDecorView(),"slots");d.dismiss();
    p.floatingSettings();idle();d=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(d.isShowing());save(d.getWindow().getDecorView(),"settings");d.dismiss();
 }
 @Test public void overlay()throws Exception{
    prefs.edit().putInt("timeout",1).putInt("fade",2).putBoolean("dock",true).apply();
    show(0);save(f.window,"overlay");
    GridView list=(GridView)f.window.getChildAt(2);
    assertEquals(65,list.getCount());
    swipe(list);assertEquals(0,list.getCount());
    View empty=f.window.getChildAt(3);assertEquals(View.VISIBLE,empty.getVisibility());
    swipe(empty);assertEquals(11,list.getCount());
    tick(3100);assertEquals(.5f,f.window.getAlpha(),.02f);
    tick(2000);assertTrue(f.docked);assertEquals(f.dp(20),f.pos.width);
    f.window.getChildAt(0).performClick();idle();assertFalse(f.docked);
    show(1);assertEquals(f.dp(58),f.pos.height);save(f.window,"mini");
    HorizontalScrollView bar=(HorizontalScrollView)f.window.getChildAt(1);
    ViewGroup tiles=(ViewGroup)bar.getChildAt(0);
    assertEquals(6,tiles.getChildCount());assertTrue(tiles.getWidth()<=bar.getWidth());
    assertTrue(f.window.getChildAt(2).getRight()<=f.window.getWidth());
    View last=tiles.getChildAt(5);f.refresh();assertSame(last,tiles.getChildAt(5));
    prefs.edit().putInt("axis",1).putInt("length",4).apply();show(1);
    assertEquals(f.dp(58),f.pos.width);save(f.window,"vertical");
    assertEquals(8,((ViewGroup)((ScrollView)f.window.getChildAt(1)).getChildAt(0)).getChildCount());
 }
 @Test public void ring() throws Exception{
    show(2);View wheel=f.window.getChildAt(0);assertTrue(wheel instanceof RadialPad);
    send(wheel,0,30,30);tick(ViewConfiguration.getLongPressTimeout()+200);
    assertEquals(f.dp(280),f.pos.width);assertEquals(f.pos.width,wheel.getWidth());
    int[] origin=new int[2];wheel.getLocationOnScreen(origin);
    int x=origin[0]+wheel.getWidth()/2,y=origin[1]+f.dp(40);
    send(wheel,2,x,y);idle();save(f.window,"ring");
    send(wheel,3,200,200);idle();assertEquals(f.dp(50),f.pos.width);
    assertEquals(0,app.mixer.total());
    send(wheel,0,30,30);tick(ViewConfiguration.getLongPressTimeout()+200);
    send(wheel,2,x,y);send(wheel,1,x,origin[1]+wheel.getHeight()/2);
    idle();assertEquals(0,app.mixer.total());
    send(wheel,0,30,30);tick(ViewConfiguration.getLongPressTimeout()+200);
    synchronized(mixerLock()){
        send(wheel,2,x,y);send(wheel,1,x,y);
        assertEquals(1,app.mixer.copies(app.board.clips.get(0)));
        app.mixer.stopAll();
    }
    wheel.performClick();idle();assertEquals(f.dp(58),f.pos.height);
 }

 // Inspect playback commands deterministically before the audio thread consumes them.
 Object mixerLock()throws Exception{
    java.lang.reflect.Field field=Mixer.class.getDeclaredField("lock");
    field.setAccessible(true);return field.get(app.mixer);
 }
 @Test public void gestures()throws Exception{
    Clip c=app.board.clips.get(0);
    app.mixer.level(.4f,false,true);
    synchronized(mixerLock()){
        p.touch.tap(p.list,c,false,null);
        assertEquals(1,app.mixer.total());assertEquals(0,app.mixer.progress(c),0);
        p.touch.tap(p.list,c,false,null);assertEquals(0,app.mixer.total());
        app.gestures.edit().putInt("double",1).putInt("hold",2).putInt("overlayHold",3).apply();
        p.touch.tap(p.list,c,false,null);p.touch.tap(p.list,c,false,null);
        assertEquals(2,app.mixer.copies(c));
        p.touch.tap(p.list,c,true,()->fail("hold opens menu"));assertEquals(1,app.mixer.copies(c));
        p.touch.tap(p.list,c,true,null);assertEquals(0,app.mixer.total());
        assertEquals(-1,app.mixer.progress(c),0);
    }
    for(int i=0;i<6;i++){
        double a=i*Math.PI/3-Math.PI/2;
        assertEquals(i,RadialPad.sector((float)Math.cos(a)*100,(float)Math.sin(a)*100,280));
    }
    assertEquals(-1,RadialPad.sector(0,0,280));assertEquals(-1,RadialPad.sector(150,0,280));
 }
 @Test public void position(){
    show(0);f.pos.x=27;f.pos.y=53;f.savePosition();
    prefs.edit().putInt("land_x",44).putInt("land_y",60).apply();
    android.content.res.Configuration config=f.window.getResources().getConfiguration();
    int orientation=config.orientation;
    try{
        config.orientation=android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        f.configurationChanged();assertEquals(44,f.pos.x);assertEquals(60,f.pos.y);
    }finally{config.orientation=orientation;}
    f.configurationChanged();assertEquals(27,f.pos.x);assertEquals(53,f.pos.y);
 }
 AlertDialog dialog(){
    AlertDialog d=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(d.isShowing());return d;
 }
 void awaitIO()throws Exception{
    app.io.submit(()->{}).get(25,TimeUnit.SECONDS);idle();
 }
 View mediaItem(String description){
    java.util.ArrayList<View> items=new java.util.ArrayList<>();
    dialog().getWindow().getDecorView().findViewsWithText(items,description,View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
    assertEquals(1,items.size());return items.get(0);
 }
 @Test public void mediaLinks()throws Exception{
    ViewGroup toolbar=(ViewGroup)p.root.getChildAt(0);
    ViewGroup brand=(ViewGroup)toolbar.getChildAt(0);
    String[] urls={"https://www.ctrl-ra.org/","https://t.me/ctrl_ra","https://vk.ru/ctrl_ra"};
    String[] names={"Сайт · www.ctrl-ra.org","Telegram · t.me/ctrl_ra","ВКонтакте · vk.ru/ctrl_ra"};
    for(int i=0;i<3;i++){
        int x=i==0?p.dp(12):p.dp(50);
        send(brand,MotionEvent.ACTION_DOWN,x,p.dp(18));
        send(brand,MotionEvent.ACTION_UP,x,p.dp(18));idle();
        assertNull(Shadows.shadowOf(p).getNextStartedActivity());
        AlertDialog menu=dialog();
        if(i==0)save(menu.getWindow().getDecorView(),"media");
        mediaItem(names[i]).performClick();idle();assertFalse(menu.isShowing());
        Intent intent=Shadows.shadowOf(p).getNextStartedActivity();
        assertEquals(Intent.ACTION_VIEW,intent.getAction());assertEquals(urls[i],intent.getDataString());
    }
    brand.performClick();idle();dialog().getButton(-2).performClick();idle();
    assertNull(Shadows.shadowOf(p).getNextStartedActivity());
    assertEquals(0,app.mixer.total());
 }
 @Test public void linksAndWallets()throws Exception{
    ((ViewGroup)p.root.getChildAt(0)).getChildAt(0).performClick();idle();
    mediaItem("Как поддержать канал").performClick();idle();
    assertNull(Shadows.shadowOf(p).getNextStartedActivity());
    AlertDialog d=dialog();View root=d.getWindow().getDecorView();
    save(root,"donations");
    String[] addresses={"TREtSobmu6zjQEmEJPHuqCp1upZLcK9mLK","UQDD4aCbMQTfxRa8vE5xpVOT9jAXjWPiVR-"+'_'+"nz0SoD0ID9L7"};
    java.util.ArrayList<View> buttons=new java.util.ArrayList<>();
    root.findViewsWithText(buttons,"Скопировать адрес",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
    assertEquals(2,buttons.size());
    for(int i=0;i<2;i++){
        buttons.get(i).performClick();
        assertEquals(addresses[i],p.getSystemService(ClipboardManager.class).getPrimaryClip().getItemAt(0).getText().toString());
    }
    d.dismiss();
 }
 @Test public void replacement()throws Exception{
    Board old=app.board;Clip first=old.clips.get(0);
    first.name="Private name";app.gestures.edit().putInt("double",2).apply();
    Board other=old.snapshot();other.clips.remove(0);other.library.remove(first);
    p.tools.confirm(other,false);idle();dialog().getButton(-2).performClick();idle();assertSame(old,app.board);
    p.tools.confirm(other,false);idle();dialog().getButton(-1).performClick();idle();awaitIO();
    assertFalse(app.busy);assertSame(other,app.board);assertEquals(64,Board.load(app).clips.size());
    assertEquals("Private name",Board.previous(app).clips.get(0).name);
    p.tools.preview(null);awaitIO();dialog().getButton(-1).performClick();idle();awaitIO();
    assertEquals(65,app.board.clips.size());assertEquals(64,Board.previous(app).clips.size());
    assertEquals(2,app.gestures.getInt("double",0));
    p.tools.diagnostics();awaitIO();
    AlertDialog report=dialog();save(report.getWindow().getDecorView(),"diagnostics");
    report.getButton(-3).performClick();idle();
    String text=p.getSystemService(ClipboardManager.class).getPrimaryClip().getItemAt(0).getText().toString();
    assertFalse(text.contains("Private name"));assertFalse(text.contains("/data/"));assertTrue(text.contains("65 звуков"));
    assertTrue(text.contains("проверена"));assertEquals(0,app.mixer.total());
 }
 @Test public void sourcePicker()throws Exception{
    SoundLibrary lib=p.board.library;SoundLibrary.SoundSet a=new SoundLibrary.SoundSet("Реакции");
    a.include(p.board.clips.get(5),true);a.include(p.board.clips.get(2),true);lib.sets.add(a);
    Clip manual=lib.at(p.board.clips,0);
    show(1);View handle=f.window.getChildAt(0);
    send(handle,0,20,20);tick(ViewConfiguration.getLongPressTimeout()+200);
    ListView picker=(ListView)f.window.getChildAt(1);
    save(f.window,"picker");picker.getChildAt(1).performClick();idle();
    assertSame(p.board.clips.get(5),lib.quickAt(p.board.clips,0));assertSame(manual,lib.at(p.board.clips,0));
    assertNull(lib.quickAt(p.board.clips,2));assertEquals(0,app.mixer.total());
    p.nav[1].performLongClick();idle();AlertDialog d=dialog();save(d.getWindow().getDecorView(),"set");d.dismiss();
    show(0);f.showSlotSources();idle();
    ((ListView)f.window.getChildAt(1)).getChildAt(0).performClick();idle();
    assertSame(manual,lib.quickAt(p.board.clips,0));assertEquals(0,app.mixer.total());
 }
 @Test public void windowCycles()throws Exception{
    android.content.res.Configuration config=p.getResources().getConfiguration();
    int orientation=config.orientation;
    try{
       for(int i=0;i<55;i++){
          show(i%3);View window=f.window;
          assertTrue(window.isAttachedToWindow());
          if(i%3==2){
             View wheel=f.window.getChildAt(0);
             send(wheel,0,15,20);tick(ViewConfiguration.getLongPressTimeout()+120);
             send(wheel,MotionEvent.ACTION_POINTER_DOWN,20,20);
             assertEquals(f.dp(50),f.pos.width);
             send(wheel,0,15,20);tick(ViewConfiguration.getLongPressTimeout()+120);
          }
          config.orientation=i%2==0?1:2;f.configurationChanged();idle();
          f.remove();f=null;idle();assertFalse(window.isAttachedToWindow());
          if(i==4||i==54){
             System.gc();Runtime rt=Runtime.getRuntime();
             System.out.println("JVM heap after "+(i+1)+" cycles on API "+Build.VERSION.SDK_INT+" = "+(rt.totalMemory()-rt.freeMemory())/1048576+" MiB");
          }
       }
    }finally{config.orientation=orientation;}
    assertEquals(0,app.mixer.total());
 }
 @Test public void dimensions() throws Exception{
    for(int width:new int[]{320,360,412}){
        for(boolean land:new boolean[]{false,true}){
            int w=land?720:width,h=land?width:720;
            RuntimeEnvironment.setQualifiers("w"+w+"dp-h"+h+"dp-"+(land?"land":"port")+"-hdpi");
            activity.recreate();p=activity.get();idle();
            p.setMode(1);p.navigate(0);idle();
            String key="size"+width+(land?"land":"port");
            System.out.println("SIZE "+key+" "+p.root.getWidth()+" "+p.root.getHeight()+" "+p.list.getTop()+" "+p.stop.getRight());
            assertEquals(5,p.nav.length);assertEquals(p.dp(90),p.list.getTop());
            assertTrue(p.stop.getRight()<=p.root.getWidth());
            assertTrue(p.stop.getWidth()>=p.dp(60));
            assertTrue(p.list.getHeight()>p.dp(85));
            save(p.root,key);
            show(1);assertTrue(f.window.getChildAt(2).getRight()<=f.window.getWidth());
            assertTrue(f.window.getChildAt(2).getWidth()>=f.dp(40));
            f.remove();f=null;
        }
    }
 }
 @Test public void ringer() throws Exception {

   Clip c=app.board.clips.get(0);
   java.lang.reflect.Field focus=Studio.class.getDeclaredField("focus"),lock=Mixer.class.getDeclaredField("lock");
   focus.setAccessible(true);lock.setAccessible(true);
   synchronized(lock.get(app.mixer)){
     app.play(c,false);
     assertEquals(1,app.mixer.total());
     AudioManager.OnAudioFocusChangeListener listener=(AudioManager.OnAudioFocusChangeListener)focus.get(app);
     assertNotNull(listener);
     listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
     assertEquals(0,app.mixer.total());
     listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN);
     assertEquals(0,app.mixer.total());
     for(int i=0;i<10;i++){
       app.play(c,false);
       listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS);
       assertEquals(1,app.mixer.total());
       app.sendBroadcast(new Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
       Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(0,app.mixer.total());
     }
     app.audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
     app.play(c,false);assertEquals(1,app.mixer.total());assertNull(focus.get(app));
     app.mixer.stopAll();
   }

 }
 @Test public void permissionAndClose()throws Exception{
    org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true);
    app.overlay=true;
    player.onStartCommand(new Intent(),0,1);idle();
    assertSame(player,app.player);assertTrue(app.overlay);
    org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(false);
    tick(1900);assertFalse(app.overlay);
    org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true);
    app.overlay=true;player.onStartCommand(new Intent(),0,2);idle();
    assertTrue(app.overlay);
    synchronized(mixerLock()){
        app.play(app.board.clips.get(0),false);
        assertEquals(1,app.mixer.total());
        player.onStartCommand(new Intent("stop"),0,3);
        assertEquals(0,app.mixer.total());assertTrue(app.overlay);
        player.onStartCommand(new Intent("close"),0,4);
        assertFalse(app.overlay);assertNull(app.player);
    }
    tick(2100);assertNull(app.player);
 }
 @Test public void beforeDebounce()throws Exception{
    Clip c=app.board.clips.get(4);
    c.name="До удаления";app.board.library.assign(3,c);app.schedule();
    p.deleteClip(c);p.saveNow();awaitIO();
    assertEquals(64,Board.load(app).clips.size());
    Board backup=Board.previous(app);
    assertEquals("До удаления",backup.library.at(backup.clips,3).name);
    app.board.library.started(app.board.clips.get(0));app.save();awaitIO();
    assertEquals(65,Board.previous(app).clips.size());
    p.tools.backups();awaitIO();AlertDialog d=dialog();assertEquals(4,d.getListView().getCount());
    save(d.getWindow().getDecorView(),"backup");d.dismiss();
 }
 @Test public void largeText()throws Exception{
    RuntimeEnvironment.setQualifiers("w320dp-h640dp-port-hdpi");
    RuntimeEnvironment.setFontScale(1.3f);
    activity.recreate();p=activity.get();idle();
    assertTrue(p.stop.getRight()<=p.root.getWidth());assertEquals(1,p.stop.getLineCount());
    save(p.root,"large");
    p.media();idle();save(dialog().getWindow().getDecorView(),"mediaLarge");
    mediaItem("Как поддержать канал").performClick();idle();AlertDialog d=dialog();
    save(d.getWindow().getDecorView(),"donationsLarge");d.dismiss();
 }
}
