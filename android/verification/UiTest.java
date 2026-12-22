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
}
