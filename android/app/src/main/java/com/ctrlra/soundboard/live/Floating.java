package com.ctrlra.soundboard.live;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Build;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import static com.ctrlra.soundboard.live.Panel.*;

/** A single bounded window. No knowledge of other apps or screen contents. */
final class Floating {
    private final Studio app;
    private final Context ctx;
    private final WindowManager wm;
    final WindowManager.LayoutParams pos;
    final LinearLayout window;
    private final ArrayList<Clip> items=new ArrayList<>();
    private final String[] names={"Все","★","Мои","Частые"};
    private final TextView[] tabs=new TextView[4];
    private TextView header,stop,more;
    private boolean actions,recent,quick;
    private SoundLibrary.SoundSet selected;
    private final ArrayList<String> choices=new ArrayList<>();
    private BaseAdapter adapter;
    private GridView list;
    private TextView empty;
    private ImageView lockButton;
    private View handle;
    private int width,height,boundW,boundH;
    boolean locked;
    private int first;
    private int savedX,savedY;
    private boolean small,attached;
    private int tab;
    private final android.content.SharedPreferences location;

    private final TouchControls touch;
    private final int layout;
    private boolean landscape,ringOpen,dimmed;
    boolean docked;
    private RadialPad ring;
    private LinearLayout miniKeys;
    private final String[] miniState=new String[SoundLibrary.CAPACITY];
    private Board pickerBoard;
    private int pickerX,pickerY;
    private static final int[] SECONDS={0,5,15,30,60};
    private final Runnable dim=()->{dimmed=true;opacity();};
    private final Runnable hide=this::hideIdle;
    private void hideIdle(){
        if(!attached||ringOpen||pickerBoard!=null)return;
        if(!small)toggle();
        else if(!docked&&location.getBoolean("dock",false))dock();
    }
    private void opacity(){
        float base=location.getInt("opacity",100)/100f;
        window.setAlpha(dimmed?base*(1-.25f*location.getInt("fade",0)):base);
    }
    private void clearTimers(){
        app.ui.removeCallbacks(dim);app.ui.removeCallbacks(hide);
    }
    private void activity(boolean released){
        clearTimers();dimmed=false;opacity();
        if(!attached||!released||pickerBoard!=null)return;
        if(location.getInt("fade",0)>0)app.ui.postDelayed(dim,3000);
        int delay=SECONDS[location.getInt("timeout",0)];
        if(delay>0&&(!small||(!docked&&location.getBoolean("dock",false))))app.ui.postDelayed(hide,delay*1000L);
    }
    private String prefix(){return landscape?"land_":"";}
    private void restore(){
        landscape=ctx.getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        String key=prefix();
        width=location.getInt(key+"width",dp(282));height=location.getInt(key+"height",dp(348));
        pos.x=savedX=location.getInt(key+"x",dp(12));pos.y=savedY=location.getInt(key+"y",dp(90));
        tab=location.getInt(key+"tab",location.getInt("tab",0));
        if(tab<0||tab>=tabs.length)tab=0;
    }
    void savePosition(){
        String key=prefix();
        location.edit().putInt(key+"x",small?savedX:pos.x).putInt(key+"y",small?savedY:pos.y)
            .putInt(key+"tab",tab).putInt(key+"width",width).putInt(key+"height",height).apply();
    }
    void configurationChanged(){
        if(ring!=null)ring.cancel();
        boolean wasDocked=docked;
        pickerBoard=null;
        docked=false;restore();build();resize();
        if(wasDocked)dock();
        activity(true);
    }
    Floating(Player service,Studio app){
        this.app=app;
        int type=WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        ctx=Build.VERSION.SDK_INT>=30?service.createDisplayContext(service.getSystemService(android.hardware.display.DisplayManager.class)
              .getDisplay(Display.DEFAULT_DISPLAY)).createWindowContext(type,null):service;
        wm=ctx.getSystemService(WindowManager.class);
        location=app.getSharedPreferences("floating",0);
        pos=new WindowManager.LayoutParams(0,0,type,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                |WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,PixelFormat.TRANSLUCENT);
        pos.setTitle(app.appName);
        pos.gravity=Gravity.TOP|Gravity.LEFT;
        touch=new TouchControls(app);
        layout=location.getInt("layout",0);
        small=layout==2;
        locked=location.getBoolean("locked",false);
        restore();
        window=new LinearLayout(ctx){
            @Override public boolean dispatchTouchEvent(MotionEvent event){
                int action=event.getActionMasked();
                if(action==MotionEvent.ACTION_DOWN)activity(false);
                boolean result=super.dispatchTouchEvent(event);
                if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL)activity(true);
                return result;
            }
        };
        window.setMotionEventSplittingEnabled(false);
        window.setOrientation(LinearLayout.VERTICAL);window.setGravity(Gravity.CENTER_VERTICAL);
        window.setElevation(dp(6));
        window.setOnApplyWindowInsetsListener((v,insets)->insets);
    }
    int dp(int d){return Math.round(d*ctx.getResources().getDisplayMetrics().density);}
    GradientDrawable shape(int color,int radius){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));return g;
    }
    LinearLayout box(boolean vertical){
        LinearLayout row=new LinearLayout(ctx);
        row.setOrientation(vertical?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);return row;
    }
    void put(LinearLayout parent,View child,int width,int height,float weight){
        parent.addView(child,new LinearLayout.LayoutParams(width>0?dp(width):width,height>0?dp(height):height,weight));
    }
    TextView key(String name,int color,Runnable click){
        TextView t=new TextView(ctx);
        t.setText(name);t.setTextColor(FG);t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextSize(13);t.setSingleLine(true);t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);t.setBackground(shape(color,10));
        t.setOnClickListener(v->click.run());
        t.setForeground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x44ffffff),null,shape(Color.WHITE,10)));
        return t;
    }
    private void drag(View v,boolean sizing){
        drag(v,sizing,null);
    }
    private void drag(View v,boolean sizing,Runnable hold){
        int threshold=ViewConfiguration.get(ctx).getScaledTouchSlop();
        if(hold!=null)v.setOnLongClickListener(view->{hold.run();return true;});
        v.setOnTouchListener(new View.OnTouchListener(){
            float startX,startY;
            int x,y,initialWidth,initialHeight;
            boolean pressed,moving,held;
            final Runnable longPress=()->{
                if(pressed&&!moving&&v.isAttachedToWindow()){
                    held=true;
                    v.setPressed(false);
                    v.performLongClick();
                }
            };
            public boolean onTouch(View view,MotionEvent event){
                int dx=Math.round(event.getRawX()-startX),dy=Math.round(event.getRawY()-startY);
                switch(event.getActionMasked()){
                    case MotionEvent.ACTION_DOWN:
                        startX=event.getRawX();startY=event.getRawY();
                        x=pos.x;y=pos.y;initialWidth=pos.width;initialHeight=pos.height;
                        pressed=true;moving=false;held=false;view.setPressed(!sizing);
                        if(hold!=null)view.postDelayed(longPress,ViewConfiguration.getLongPressTimeout());
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if(!pressed||held)return true;
                        if(Math.abs(dx)+Math.abs(dy)>threshold){
                            moving=true;
                            view.setPressed(false);view.removeCallbacks(longPress);
                        }
                        if(!moving||locked)return true;
                        if(sizing){
                            width=Math.max(dp(224),Math.min(boundW,initialWidth+dx));
                            height=Math.max(dp(224),Math.min(boundH,initialHeight+dy));
                            pos.x=x;pos.y=y;
                        }else{
                            pos.x=x+dx;pos.y=y+dy;
                        }
                        resize();return true;
                    case MotionEvent.ACTION_UP:
                        view.setPressed(false);view.removeCallbacks(longPress);
                        if(!pressed||held)return true;
                        pressed=false;
                        if(Math.abs(dx)+Math.abs(dy)>threshold)moving=true;
                        if(!moving&&!sizing){view.performClick();return true;}
                        if(locked)return true;
                        if(!sizing&&location.getBoolean("snap",true)){
                            int range=dp(24);
                            if(pos.x<range)pos.x=0;
                            else if(boundW-pos.x-pos.width<range)pos.x=boundW-pos.width;
                            if(pos.y<range)pos.y=0;
                            else if(boundH-pos.y-pos.height<range)pos.y=boundH-pos.height;
                            resize();
                        }
                        if(small){finishMove();return true;}
                        savePosition();return true;
                    case MotionEvent.ACTION_CANCEL:
                    case MotionEvent.ACTION_POINTER_DOWN:
                        view.setPressed(false);view.removeCallbacks(longPress);
                        if(pressed&&moving&&!locked){pos.x=x;pos.y=y;if(sizing){width=initialWidth;height=initialHeight;}resize();}
                        pressed=false;
                        return true;
                    default:return true;
                }
            }
        });
    }
    void resize(){
        int w,h;
        if(Build.VERSION.SDK_INT>=30){
            WindowMetrics metrics=wm.getCurrentWindowMetrics();
            Insets bars=metrics.getWindowInsets().getInsetsIgnoringVisibility(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            w=metrics.getBounds().width()-bars.left-bars.right;
            h=metrics.getBounds().height()-bars.top-bars.bottom;
        }else{
            Point point=new Point();wm.getDefaultDisplay().getSize(point);w=point.x;h=point.y-dp(24);
        }
        boundW=w=Math.max(1,w);boundH=h=Math.max(1,h);
        if(pickerBoard!=null){
            pos.width=Math.min(w,dp(282));pos.height=Math.min(h,dp(300));
        }else if(ringOpen){
            pos.width=pos.height=Math.min(dp(280),Math.min(w,h));
        }else if(small){
            pos.width=Math.min(w,dp(docked?20:50));pos.height=Math.min(h,dp(50));
        }else if(layout!=0){
            int length=2*dp(6)+dp(36)+dp(42)+miniCount()*dp(46);
            pos.width=Math.min(w,vertical()?dp(58):length);
            pos.height=Math.min(h,vertical()?length:dp(58));
            fitMini();
        }else{
            pos.width=Math.min(width,w);pos.height=Math.min(height,h);
        }
        if(pickerBoard==null&&!small&&layout==0&&list!=null){
            int columns=columns();
            if(list.getNumColumns()!=columns)list.setNumColumns(columns);
        }
        pos.x=Math.max(0,Math.min(w-pos.width,pos.x));pos.y=Math.max(0,Math.min(h-pos.height,pos.y));
        if(attached)try{
            wm.updateViewLayout(window,pos);
        }catch(RuntimeException denied){
            app.ui.post(()->{if(attached&&app.overlay)app.setOverlay(false);});
        }
    }
    private int columns(){
        return actions?1:Math.max(2,Math.min(6,(pos.width-dp(10))/dp(72)));
    }
    void show(){
        build();resize();wm.addView(window,pos);attached=true;activity(true);
    }
    void remove(){
        clearTimers();
        if(attached)try{wm.removeViewImmediate(window);}catch(RuntimeException ignored){}
        attached=false;
        if(ring!=null)ring.cancel();
    }
    private int ringX,ringY;
    void openRing(){
        ringOpen=true;ringX=pos.x;ringY=pos.y;
        int r=Math.min(dp(280),Math.min(boundW,boundH))/2;
        pos.x+=pos.width/2-r;pos.y+=pos.height/2-r;
        window.setBackground(null);resize();
    }
    void closeRing(){
        ringOpen=false;pos.x=ringX;pos.y=ringY;
        surface();resize();
    }
    private void dock(){
        docked=true;
        boolean right=pos.x+pos.width/2>=boundW/2;
        pos.x=right?boundW-dp(20):0;
        surface();resize();refresh();
    }
    void finishMove(){
        if(locked)return;
        if(location.getBoolean("dock",false)&&(pos.x<dp(24)||pos.x+pos.width>boundW-dp(24)))dock();
        else{
            docked=false;
            if(location.getBoolean("snap",true)){
                if(pos.x<dp(24))pos.x=0;
                if(pos.x+pos.width>boundW-dp(24))pos.x=boundW-dp(50);
            }
            surface();resize();refresh();
        }
        savedX=pos.x;savedY=pos.y;savePosition();
    }
    void toggle(){
        if(!small){
            if(layout==0)first=list.getFirstVisiblePosition();
            savedX=pos.x;savedY=pos.y;
            if(pos.x+pos.width==boundW)pos.x=boundW-dp(50);
        }else{
            docked=false;pos.x=savedX;pos.y=savedY;
        }
        small=!small;build();resize();
        if(small&&location.getBoolean("dock",false))dock();
        if(!small&&layout==0)list.setSelection(first);
    }
    private void surface(){
        GradientDrawable surface=shape(small?ACC:BG,small?(docked?9:25):16);
        surface.setStroke(dp(1),0xff616587);window.setBackground(surface);
    }
    private void build(){
        window.removeAllViews();window.setOrientation(LinearLayout.VERTICAL);ring=null;miniKeys=null;touch.reset();
        int padding=small?0:dp(6);window.setPadding(padding,padding,padding,padding);
        surface();
        if(pickerBoard!=null){buildSourcePicker();return;}
        if(small){
            if(layout==2){
                ring=new RadialPad(this,app);put(window,ring,MATCH,MATCH,0);
            }else{
                header=key("♫",0,this::toggle);header.setTextSize(20);drag(header,false);
                header.setContentDescription("Развернуть или переместить "+app.appName);
                put(window,header,MATCH,MATCH,0);
            }
            refresh();return;
        }
        if(layout!=0){buildMini();refresh();return;}
        LinearLayout title=box(false);
        header=key("",0,this::toggle);header.setGravity(Gravity.CENTER_VERTICAL);
        header.setSingleLine(false);header.setMaxLines(2);
        header.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        header.setTextColor(LITE);drag(header,false);header.setContentDescription(app.appName+" · Перетащить или свернуть панель");
        put(title,header,0,38,1);
        lockButton=new ImageView(ctx);
        lockButton.setImageResource(android.R.drawable.ic_lock_lock);
        lockButton.setPadding(dp(9),dp(9),dp(9),dp(9));
        lockButton.setOnClickListener(v->{
            location.edit().putBoolean("locked",!locked).apply();refresh();
            app.message(locked?"Размер и положение зафиксированы":"Панель разблокирована");
        });
        put(title,lockButton,36,36,0);
        more=key("⋯",EDGE,()->{actions=!actions;refresh();list.setSelection(0);});
        more.setTextSize(20);more.setContentDescription("Быстрые действия и наборы");
        put(title,more,36,36,0);
        TextView close=key("×",0,()->app.setOverlay(false));close.setTextSize(21);close.setContentDescription("Скрыть панель");
        put(title,close,36,36,0);put(window,title,MATCH,38,0);
        LinearLayout strip=box(false);
        for(int i=0;i<tabs.length;i++){
            int n=i;
            tabs[i]=key(names[i],0,()->{actions=false;recent=false;quick=false;selected=null;touch.reset();tab=n;savePosition();refresh();list.setSelection(0);});
            if(i==1)tabs[i].setContentDescription("Избранное");
            tabs[i].setTextSize(12);
            put(strip,tabs[i],0,32,i==3?1.45f:1f);
        }
        put(window,strip,MATCH,38,0);
        list=new GridView(ctx){
            final TouchControls.Swipe detector=new TouchControls.Swipe();
            @Override public boolean dispatchTouchEvent(MotionEvent event){
                if(!actions&&app.gestures.getInt("swipe",0)!=3&&detector.take(this,event,Floating.this::swipe,()->{
                    MotionEvent cancel=MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);super.dispatchTouchEvent(cancel);cancel.recycle();
                }))return true;
                return super.dispatchTouchEvent(event);
            }
        };
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));list.setVerticalSpacing(dp(4));
        list.setHorizontalSpacing(dp(4));list.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        list.setNumColumns(3);list.setClipToPadding(false);list.setPadding(0,dp(2),0,dp(2));
        list.setVerticalScrollBarEnabled(false);
        adapter=new BaseAdapter(){
            public int getCount(){return actions?choices.size():items.size();}
            public Object getItem(int i){return actions?choices.get(i):items.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View unused,ViewGroup parent){
                if(actions){
                    TextView option=key(choices.get(i),CARD,()->choose(i));
                    option.setGravity(Gravity.CENTER_VERTICAL);option.setPadding(dp(10),0,dp(8),0);
                    option.setLayoutParams(new AbsListView.LayoutParams(MATCH,dp(42)));
                    return option;
                }
                Clip c=items.get(i);
                if(c==null){
                    TextView blank=key("—",CARD,()->{});
                    blank.setLayoutParams(new AbsListView.LayoutParams(MATCH,dp(62)));
                    blank.setEnabled(false);blank.setContentDescription("Слот "+(i+1)+" пуст");
                    return blank;
                }
                return app.pads.pad(ctx,c,app.mixer.copies(c),true,()->press(c,false),()->press(c,true));
            }
        };
        empty=new TextView(ctx);
        empty.setTextColor(SUB);empty.setTextSize(13);empty.setGravity(Gravity.CENTER);
        TouchControls.Swipe blankSwipe=new TouchControls.Swipe();
        empty.setOnTouchListener((v,e)->{
            if(app.gestures.getInt("swipe",0)==3)return false;
            blankSwipe.take(v,e,this::swipe,()->{});
            return true;
        });
        list.setAdapter(adapter);put(window,list,MATCH,0,1);put(window,empty,MATCH,0,1);
        list.setEmptyView(empty);
        put(window,new Space(ctx),1,4,0);
        LinearLayout bottom=box(false);
        put(bottom,key("−",EDGE,()->volume(-5)),38,36,0);
        put(bottom,new Space(ctx),4,1,0);
        stop=key("",RED,this::stopAll);put(bottom,stop,0,36,1);
        put(bottom,new Space(ctx),4,1,0);
        put(bottom,key("＋",EDGE,()->volume(5)),38,36,0);
        handle=new View(ctx){
            protected void onDraw(Canvas c){
                Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
                brush.setColor(SUB);brush.setStrokeWidth(dp(2));brush.setStrokeCap(Paint.Cap.ROUND);
                for(int i=0;i<3;i++){
                    int edge=dp(4),a=dp(12+i*6);
                    c.drawLine(getWidth()-a,getHeight()-edge,getWidth()-edge,getHeight()-a,brush);
                }
            }
        };
        handle.setContentDescription("Потяните за угол, чтобы изменить размер");
        drag(handle,true);put(bottom,handle,34,36,0);
        put(window,bottom,MATCH,38,0);
        refresh();
    }
    private void swipe(int delta){
        int n=tabs.length;
        ArrayList<SoundLibrary.SoundSet> sets=app.board.library.sets;
        int from=selected==null?tab:n+sets.indexOf(selected);
        int target=TouchControls.next(app.gestures.getInt("swipe",0),n,sets.size(),from,delta);
        if(target==from)return;
        if(target<n)tabs[target].performClick();
        else choose(3+target-n);
    }
    private void stopAll(){
        TouchControls.feedback(app,window);touch.reset();app.mixer.stopAll();
    }
    private void press(Clip c,boolean hold){
        boolean start=touch.tap(window,c,hold,null);
        if(start&&!small&&location.getBoolean("auto",false))toggle();
    }
    private boolean vertical(){return location.getInt("axis",0)==1;}
    private int miniCount(){return location.getInt("length",2)+4;}
    private void buildMini(){
        boolean vertical=vertical();
        window.setOrientation(vertical?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        header=key("⠿",0,this::toggle);header.setTextSize(20);
        header.setContentDescription("Переместить или свернуть · удерживайте для смены источника");
        drag(header,false,this::showSlotSources);put(window,header,vertical?MATCH:36,vertical?36:MATCH,0);
        miniKeys=box(vertical);
        FrameLayout scroll;
        if(vertical){
            ScrollView sv=new ScrollView(ctx);sv.setVerticalScrollBarEnabled(false);scroll=sv;
        }else{
            HorizontalScrollView sv=new HorizontalScrollView(ctx);sv.setHorizontalScrollBarEnabled(false);scroll=sv;
        }
        scroll.addView(miniKeys,new FrameLayout.LayoutParams(vertical?MATCH:WRAP,vertical?WRAP:MATCH));
        put(window,scroll,vertical?MATCH:0,vertical?0:MATCH,1);
        stop=key("■",RED,this::stopAll);stop.setTextSize(17);stop.setContentDescription("Стоп все");
        put(window,stop,vertical?MATCH:42,vertical?42:MATCH,0);
    }
    private void fitMini(){
        boolean column=vertical();
        int room=(column?pos.height:pos.width)-2*dp(6)-dp(36)-dp(42);
        int size=Math.max(dp(40),Math.min(dp(46),room/miniCount()));
        for(int i=0;i<miniKeys.getChildCount();i++){
            View key=miniKeys.getChildAt(i);
            ViewGroup.LayoutParams lp=key.getLayoutParams();
            int w=column?MATCH:size,h=column?size:MATCH;
            if(lp.width!=w||lp.height!=h){
                lp.width=w;lp.height=h;key.setLayoutParams(lp);
            }
        }
    }
    private void refreshMini(){
        stop.setAlpha(app.mixer.total()>0?1:.64f);
        // Preserve touch targets when another clip starts or finishes.
        boolean progress=app.gestures.getBoolean("progress",true);
        for(int i=0;i<miniCount();i++){
            Clip c=app.board.library.quickAt(app.board.clips,i);
            int copies=c==null?0:app.mixer.copies(c);
            View old=miniKeys.getChildAt(i);
            String state=c==null?"":c.color+"/"+copies+"/"+progress;
            if(old!=null&&old.getTag()==c&&state.equals(miniState[i]))continue;
            miniState[i]=state;
            if(old!=null)miniKeys.removeViewAt(i);
            if(c==null){
                TextView blank=key("—",CARD,()->{});
                blank.setTextColor(SUB);blank.setEnabled(false);
                blank.setContentDescription("Слот "+(i+1)+" пуст");
                miniKeys.addView(blank,i,new LinearLayout.LayoutParams(dp(46),dp(46)));continue;
            }
            FrameLayout cell=new FrameLayout(ctx);cell.setTag(c);
            GradientDrawable bg=shape(copies==0?CARD:SEL,9);
            bg.setStroke(dp(2),c.color!=0?SoundLibrary.colors[c.color]:copies>0?LITE:BG);
            cell.setBackground(bg);
            ImageView image=new ImageView(ctx);
            Bitmap art=app.pads.image(c.image);
            if(art!=null)image.setImageBitmap(art);else image.setImageResource(android.R.drawable.ic_media_play);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            cell.addView(image,new FrameLayout.LayoutParams(dp(31),dp(31),Gravity.CENTER));
            cell.setOnClickListener(v->press(c,false));
            cell.setOnLongClickListener(v->{press(c,true);return true;});
            cell.setContentDescription("Слот "+(i+1)+" · "+c.name+" · играет "+copies);
            if(copies>0){
                app.pads.progress(cell,c,0);
                TextView badge=new TextView(ctx);
                badge.setText("×"+copies);badge.setTextSize(10);badge.setTextColor(FG);
                badge.setBackground(shape(BG,4));
                cell.addView(badge,new FrameLayout.LayoutParams(WRAP,WRAP,Gravity.END|Gravity.TOP));
            }
            miniKeys.addView(cell,i,new LinearLayout.LayoutParams(dp(46),dp(46)));
        }
        fitMini();
    }
    private void choose(int i){
        if(i==4+app.board.library.sets.size()){
            showSlotSources();
            return;
        }
        actions=false;
        if(i<=1){
            Clip clip=i==0?app.board.library.last(app.board.clips):app.board.library.random(items);
            refresh();
            if(clip!=null)TouchControls.feedback(app,window);
            if(app.restart(clip)&&!small&&location.getBoolean("auto",false))toggle();
            return;
        }
        selected=null;quick=false;recent=i==2;touch.reset();
        if(i==3+app.board.library.sets.size())quick=true;
        else if(i>=3&&i-3<app.board.library.sets.size())selected=app.board.library.sets.get(i-3);
        refresh();list.setSelection(0);
    }
    void showSlotSources(){
        if(small||pickerBoard!=null||app.board==null)return;
        if(app.busy){app.message("Дождитесь окончания операции с библиотекой");return;}
        if(app.readOnly){app.message("Сначала восстановите библиотеку");return;}
        pickerBoard=app.board;pickerX=pos.x;pickerY=pos.y;
        clearTimers();dimmed=false;opacity();
        build();resize();
    }
    private void closeSlotSources(){
        pickerBoard=null;pos.x=pickerX;pos.y=pickerY;
        build();resize();activity(true);
    }
    private void buildSourcePicker(){
        Board board=pickerBoard;
        SoundLibrary library=board.library;
        ArrayList<String> options=library.sources();
        TextView back=key("‹  Источник быстрых слотов",EDGE,this::closeSlotSources);
        back.setContentDescription("Назад · Источник быстрых слотов");
        put(window,back,MATCH,40,0);
        ListView sources=new ListView(ctx);
        sources.setAdapter(new BaseAdapter(){
            public int getCount(){return options.size();}
            public String getItem(int position){return options.get(position);}
            public long getItemId(int position){return position;}
            public View getView(int position,View unused,ViewGroup parent){
                String name=getItem(position);
                boolean current=name.equals(library.sourceSet()==null?"":library.slotSet);
                TextView row=key((current?"✓  ":"")+SoundLibrary.sourceLabel(name),current?SEL:CARD,()->{
                    if(app.board!=board||app.busy||app.readOnly)return;
                    if(!library.selectSource(name)){closeSlotSources();return;}
                    if(layout==0){
                        actions=false;recent=false;selected=null;quick=true;
                    }
                    closeSlotSources();
                    app.schedule();app.updateControls();
                });
                row.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10),0,dp(10),0);
                row.setSingleLine(false);row.setMaxLines(2);row.setMinHeight(dp(44));
                return row;
            }
        });
        put(window,sources,MATCH,0,1);
        stop=key("■  Стоп",RED,this::stopAll);
        stop.setContentDescription("Стоп все");
        put(window,stop,MATCH,36,0);
        refresh();
    }
    void volume(int delta){
        int value=Math.max(0,Math.min(100,Math.round(app.board.master*100)+delta));
        app.board.master=value/100f;
        app.mixer.level(app.board.master,app.board.normalize,app.board.multi);
        app.schedule();app.updateControls();
    }
    void refresh(){
        int count=app.mixer.total();
        locked=location.getBoolean("locked",false);
        opacity();
        if(pickerBoard!=null){
            if(pickerBoard!=app.board||app.busy||app.readOnly){closeSlotSources();return;}
            stop.setAlpha(count>0?1:.64f);return;
        }
        if(small){
            if(ring!=null)ring.invalidate();
            else header.setText(docked?"⋮":count>0?"♫ "+count:"♫");
            return;
        }
        if(layout!=0){refreshMini();return;}
        handle.setVisibility(locked?View.GONE:View.VISIBLE);
        lockButton.setColorFilter(locked?0xffffffff:SUB);
        lockButton.setBackground(shape(locked?ACC:0,10));
        lockButton.setContentDescription(locked?"Разблокировать панель":"Зафиксировать панель");
        SoundLibrary library=app.board.library;
        if(selected!=null&&!library.sets.contains(selected))selected=null;
        String title=actions?"Действия":quick?library.sourceLabel():recent?"История":selected!=null?selected.name:app.appName;
        header.setText("⠿  "+title+"  "+Math.round(app.board.master*100)+"%");
        more.setText(actions?"‹":"⋯");
        more.setContentDescription(actions?"К звукам":"Быстрые действия и наборы");
        if(list.getNumColumns()!=columns())list.setNumColumns(columns());
        stop.setText(count>0?"■  Стоп · "+count:"■  Стоп");
        stop.setAlpha(count==0?.58f:1f);
        for(int i=0;i<tabs.length;i++)
            tabs[i].setBackground(shape(!actions&&!recent&&!quick&&selected==null&&i==tab?ACC:0,10));
        items.clear();
        if(selected!=null)items.addAll(SoundLibrary.resolve(app.board.clips,selected.ids));
        else if(quick){
            for(int i=0;i<SoundLibrary.QUICK;i++)items.add(library.quickAt(app.board.clips,i));
        }
        else if(recent)items.addAll(SoundLibrary.resolve(app.board.clips,library.history));
        else{
            for(Clip c:app.board.clips)if(tab==0||tab==3||(tab==1&&c.favorite)||(tab==2&&"custom".equals(c.section)))items.add(c);
            if(tab==3)Pads.topSix(items);
            else items.sort((a,b)->Boolean.compare(b.pinned,a.pinned));
        }
        choices.clear();
        if(actions){
            Clip last=library.last(app.board.clips);
            choices.add(last==null?"Повторить последний":"Повторить · "+last.name);
            int playable=0;
            for(Clip c:items)if(c!=null)playable++;
            choices.add("Случайный звук · "+playable);
            choices.add("История · "+library.history.size());
            for(SoundLibrary.SoundSet set:library.sets)choices.add("Набор · "+set.name);
            choices.add("Быстрые слоты");
            choices.add("Источник быстрых слотов…");
        }
        empty.setText(quick?(library.sourceSet()==null?"Назначьте звуки в приложении":"В наборе нет звуков"):recent?"История пока пуста":selected!=null?"В наборе нет звуков":
                tab==1?"Отметьте звуки звёздочкой":"Нет звуков");
        adapter.notifyDataSetChanged();
    }
}
