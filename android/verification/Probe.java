package com.ctrlra.soundboard.live;
import android.app.*;
import android.content.*;
import android.media.AudioDeviceInfo;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import java.lang.reflect.Field;

public class Probe extends Instrumentation {
    final StringBuilder log=new StringBuilder();
    Studio app; Panel p;
    boolean screenshots;
    public void onCreate(Bundle b){
        super.onCreate(b);
        screenshots=b!=null&&"true".equals(b.getString("screenshots"));
        start();
    }
    void capture(String name){
        if(!screenshots)return;
        try{
            waitForIdleSync();
            SystemClock.sleep(1200);
            android.graphics.Bitmap image=getUiAutomation().takeScreenshot();
            if(image==null)return;
            try(java.io.FileOutputStream out=new java.io.FileOutputStream(
                    new java.io.File(getTargetContext().getExternalFilesDir(null),name+".png"))){
                image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
            }finally{image.recycle();}
        }catch(Exception e){android.util.Log.w("CtrlTest","Screenshot "+name,e);}
    }
    void check(String msg,BooleanSupplier f) throws Exception {
        for(int i=0;i<150;i++){
            AtomicBoolean ok=new AtomicBoolean();
            runOnMainSync(()->ok.set(f.getAsBoolean()));
            if(ok.get()){log.append("PASS "+msg+"\n");android.util.Log.i("CtrlTest",msg);return;}
            Thread.sleep(200);
        }
        throw new AssertionError(msg);
    }
    Object field(Object o,String name){
        try{Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);}
        catch(Exception ex){throw new RuntimeException(ex);}
    }
    Floating floating(){return (Floating)field(app.player,"floating");}
    GridView list(){return (GridView)field(floating(),"list");}
    WindowManager.LayoutParams pos(){return (WindowManager.LayoutParams)field(floating(),"pos");}
    View control(String name){return (View)field(floating(),name);}
    void drag(String name,int dx,int dy){
        View view=control(name);
        long now=SystemClock.uptimeMillis();
        for(int action:new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP}){
            MotionEvent event=MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,
                12+(action==0?0:dx),12+(action==0?0:dy),0);
            view.dispatchTouchEvent(event);
            event.recycle();
        }
    }
    void point(long start,int action,float x,float y){
        MotionEvent e=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,x,y,0);
        e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        try{sendPointerSync(e);}finally{e.recycle();}
    }
    void dragCard() {
        int[] from=new int[2],to=new int[2];
        runOnMainSync(()->{
            LinearLayout row=(LinearLayout)p.list.getChildAt(1);
            View a=row.getChildAt(0),b=row.getChildAt(1);
            a.getLocationOnScreen(from);b.getLocationOnScreen(to);
            from[0]+=a.getWidth()/2;from[1]+=a.getHeight()/2;
            to[0]+=b.getWidth()/2;to[1]+=b.getHeight()/2;
        });
        long start=SystemClock.uptimeMillis();
        point(start,MotionEvent.ACTION_DOWN,from[0],from[1]);
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout()+1400);
        for(int i=1;i<=5;i++){
            point(start,MotionEvent.ACTION_MOVE,from[0]+(to[0]-from[0])*i/5f,to[1]);
            SystemClock.sleep(120);
        }
        point(start,MotionEvent.ACTION_UP,to[0],to[1]);
    }
    boolean roundTrip(Clip source) throws Exception {
        Board test=new Board();
        Clip a=new Clip();a.id="phone";a.name="Образец";a.color=4;
        a.wav=new byte[48];source.pcm().get(a.wav);
        a.pcm().putInt(4,40).putInt(40,4);
        test.clips.add(a);
        SoundLibrary.SoundSet group=new SoundLibrary.SoundSet("Диалоги");
        group.include(a,true);test.library.sets.add(group);test.library.started(a);
        java.io.ByteArrayOutputStream data=new java.io.ByteArrayOutputStream();
        test.writeBackup(data);
        Board restored=Board.readBackup(app,new java.io.ByteArrayInputStream(data.toByteArray()));
        return restored.library.history.isEmpty()&&restored.clips.get(0).color==4
            &&restored.library.sets.get(0).ids.get(0).equals("phone")&&restored.library.sets.get(0).name.equals("Диалоги");
    }
    void tab(int n){((TextView[])field(floating(),"tabs"))[n].performClick();}
    public void onStart(){
        try{
            Context c=getTargetContext();
            p=(Panel)startActivitySync(new Intent(c,Panel.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            app=(Studio)p.getApplication();
            check("board",()->app.board!=null&&app.board.clips.size()==65);
            check("library ready",()->p.list!=null&&p.list.getWidth()>0);
            check("app label",()->"CTRL_RA Soundboard".equals(app.appName)&&!app.readOnly);
            boolean valid=roundTrip(app.board.clips.get(0));
            check("JSON sets and color without history",()->valid);
            runOnMainSync(()->{
                app.board.library.sets.clear();app.board.library.history.clear();
                for(int i=0;i<6;i++)app.board.clips.get(i).color=i+1;
                p.navigate(0);p.setMode(1);
            });
            capture("home");
            SharedPreferences prefs=app.getSharedPreferences("floating",0);
            runOnMainSync(()->{prefs.edit().clear().apply();p.setMode(0);});
            check("list",()->p.columns==1&&p.rows.get(1) instanceof Clip);
            runOnMainSync(()->p.setMode(2));
            check("compact grid",()->p.columns>=4&&((Clip[])p.rows.get(1)).length==p.columns);
            capture("compact");
            runOnMainSync(()->{p.setMode(1);if(!p.expanded)p.toggleFilters();});
            check("grid and categories",()->p.columns>=3&&p.columns<=4&&p.strip.isShown());
            runOnMainSync(()->p.filterButton.performClick());
            check("collapse categories",()->!p.strip.isShown());
            SoundLibrary.SoundSet set=new SoundLibrary.SoundSet("Реакции");
            Clip first=app.board.clips.get(0),second=app.board.clips.get(1);
            runOnMainSync(()->{
                set.include(first,true);set.include(second,true);set.include(app.board.clips.get(54),true);
                app.board.library.sets.add(set);p.openSet(set);p.startOrdering();
            });
            check("set grid",()->p.sorting&&p.displayedClips().size()==3&&p.list.getFirstVisiblePosition()==0
                &&p.list.getChildCount()>=2&&p.list.getChildAt(1) instanceof LinearLayout&&!p.list.isLayoutRequested());
            waitForIdleSync();
            dragCard();
            check("touch drag changes only set order",()->set.ids.get(0).equals(second.id)&&app.board.clips.get(0)==first);
            runOnMainSync(()->{p.orderDone.performClick();p.navigate(0);});
            Clip pin=app.board.clips.get(5);
            runOnMainSync(()->{if(!pin.pinned)app.pin(pin);app.save();});
            check("pinned first",()->((Clip[])p.rows.get(1))[0]==pin);
            boolean saved=app.io.submit(()->{
                Board data=Board.load(app);
                return data.clips.get(5).pinned&&data.clips.get(0).color==1
                    &&data.library.sets.get(0).ids.get(0).equals(second.id);
            }).get();
            check("pin, color and set order survive disk reload",()->saved);
            runOnMainSync(()->{
                app.pin(pin);
                app.setBackground(true);
                app.board.clips.get(2).loop=true;
                app.play(app.board.clips.get(2),false);
            });
            check("foreground + audio",()->app.player!=null&&app.board.clips.get(2).count>0&&app.mixer.total()>0);
            check("history after start",()->app.board.library.last(app.board.clips)==app.board.clips.get(2));
            runOnMainSync(()->app.restart(app.board.library.last(app.board.clips)));
            check("restart while playing",()->app.board.library.history.size()==2&&app.mixer.total()==1);
            runOnMainSync(()->p.moveTaskToBack(true));
            check("background + continued playback",()->!p.visible&&app.mixer.total()>0&&app.player!=null);
            runOnMainSync(()->app.mixer.stopAll());
            check("idle service stopped",()->app.player==null&&app.mixer.total()==0);
            p=(Panel)startActivitySync(new Intent(c,Panel.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_MULTIPLE_TASK));
            check("resumed",()->p.visible&&p.floatButton!=null);
            runOnMainSync(()->{app.setBackground(false);p.floatButton.performClick();});
            check("overlay",()->app.player!=null&&floating()!=null&&list().isShown()&&list().getChildCount()>0);
            capture("overlay");
            runOnMainSync(()->control("more").performClick());
            check("overlay actions",()->list().getCount()==4&&list().getNumColumns()==1
                &&list().getChildCount()>=3&&!list().isLayoutRequested());
            capture("actions");
            runOnMainSync(()->list().getChildAt(2).performClick());
            check("overlay history",()->list().getCount()==2&&list().getItemAtPosition(0)==app.board.clips.get(2));
            runOnMainSync(()->control("more").performClick());
            check("set shortcut",()->list().getCount()==4&&list().getChildCount()>=4&&!list().isLayoutRequested());
            runOnMainSync(()->list().getChildAt(3).performClick());
            check("overlay set order",()->list().getCount()==3&&list().getItemAtPosition(0)==second);
            check("grid mode restored",()->p.mode==1&&!p.expanded);
            runOnMainSync(()->tab(3));
            check("six frequent sounds",()->list().getCount()==6&&((Clip)list().getItemAtPosition(0)).count>0);
            runOnMainSync(()->tab(0));
            check("all sounds",()->list().getCount()==65&&list().getChildCount()>1&&!list().isLayoutRequested());
            runOnMainSync(()->list().getChildAt(1).performLongClick());
            check("overlay pin",()->app.board.clips.get(1).pinned&&list().getItemAtPosition(0)==app.board.clips.get(1));
            runOnMainSync(()->{app.pin(app.board.clips.get(1));drag("header",-500,60);});
            check("snap left",()->pos().x==0);
            int[] size=new int[3];
            runOnMainSync(()->{size[0]=pos().width;drag("handle",-66,-45);size[1]=pos().width;size[2]=pos().y;});
            check("resize",()->size[1]<size[0]);
            runOnMainSync(()->{control("lockButton").performClick();drag("header",105,60);
                prefs.edit().putInt("opacity",72).apply();app.updateControls();});
            check("lock and opacity",()->pos().x==0&&pos().y==size[2]&&control("handle").getVisibility()==View.GONE&&Math.abs(control("window").getAlpha()-.72f)<.01f);
            runOnMainSync(()->app.player.resetWindow());
            check("restore panel",()->pos().width==size[1]&&pos().y==size[2]&&pos().x==0&&(Boolean)field(floating(),"locked")&&list().getChildCount()>0);
            runOnMainSync(()->{control("lockButton").performClick();control("header").performClick();});
            check("minimize",()->(Boolean)field(floating(),"small"));
            runOnMainSync(()->((TextView)field(floating(),"header")).performClick());
            check("expand",()->!(Boolean)field(floating(),"small")&&list().getChildCount()>0);
            runOnMainSync(()->{
                TextView[] tabs=(TextView[])field(floating(),"tabs");
                tabs[2].performClick();
            });
            check("custom tab",()->list().getCount()==11);
            runOnMainSync(()->{
                ((TextView[])field(floating(),"tabs"))[0].performClick();
                app.board.clips.get(0).loop=true;
                p.moveTaskToBack(true);
            });
            check("overlay after leaving",()->!p.visible&&list().getCount()==65&&list().isShown());
            check("overlay ready",()->list().getChildCount()>0&&!list().isLayoutRequested());
            runOnMainSync(()->{prefs.edit().putBoolean("auto",true).apply();list().getChildAt(0).performClick();});
            check("auto minimize",()->(Boolean)field(floating(),"small"));
            runOnMainSync(()->control("header").performClick());
            check("play from overlay",()->app.mixer.total()>0&&app.board.clips.get(0).count>0);
            check("history from overlay",()->app.board.library.last(app.board.clips)==first);
            runOnMainSync(()->((TextView)field(floating(),"stop")).performClick());
            check("overlay stop",()->app.mixer.total()==0);
            runOnMainSync(app::save);
            boolean persisted=app.io.submit(()->Board.load(app).library.history.get(0).equals(first.id)).get();
            check("local playback history",()->persisted);
            AudioDeviceInfo speaker=null;
            for(AudioDeviceInfo d:app.outputs())if(d.getType()==AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)speaker=d;
            final AudioDeviceInfo chosen=speaker;
            check("speaker present",()->chosen!=null);
            runOnMainSync(()->{app.route(chosen);app.play(app.board.clips.get(2),false);});
            check("speaker actual route",()->app.output==chosen&&app.mixer.total()>0&&!app.mixer.actual.isEmpty());
            runOnMainSync(()->{app.route(null);app.board.clips.get(0).loop=false;app.board.clips.get(2).loop=false;app.player.end();});
            prefs.edit().clear().apply();
            check("close",()->!app.overlay&&app.player==null&&app.mixer.total()==0);
        }catch(Throwable e){log.append("FAIL ").append(android.util.Log.getStackTraceString(e));}
        Bundle result=new Bundle();result.putString("stream","\n"+log.toString());finish(-1,result);
    }
}
