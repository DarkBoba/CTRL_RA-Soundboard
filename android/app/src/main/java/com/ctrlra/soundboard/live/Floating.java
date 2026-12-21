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
    private final WindowManager.LayoutParams pos;
    private final LinearLayout window;
    private final ArrayList<Clip> items=new ArrayList<>();
    private final String[] names={"Все","★","Мои","Частые"};
    private final TextView[] tabs=new TextView[4];
    private TextView header,stop,more;
    private boolean actions,recent;
    private SoundLibrary.SoundSet selected;
    private final ArrayList<String> choices=new ArrayList<>();
    private BaseAdapter adapter;
    private GridView list;
    private TextView empty;
    private ImageView lockButton;
    private View handle;
    private int width,height,boundW,boundH;
    private boolean locked;
    private int first;
    private int savedX,savedY;
    private boolean small,attached;
    private int tab;
    private final android.content.SharedPreferences location;

    void savePosition(){
        location.edit().putInt("x",pos.x).putInt("y",pos.y).putInt("tab",tab)
            .putInt("width",width).putInt("height",height).apply();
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
        pos.x=location.getInt("x",dp(12));pos.y=location.getInt("y",dp(90));
        width=location.getInt("width",dp(282));height=location.getInt("height",dp(348));
        tab=location.getInt("tab",0);locked=location.getBoolean("locked",false);
        if(tab<0||tab>=tabs.length)tab=0;
        window=box(true);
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
        int threshold=ViewConfiguration.get(ctx).getScaledTouchSlop();
        v.setOnTouchListener(new View.OnTouchListener(){
            float startX,startY;
            int x,y,initialWidth,initialHeight;
            boolean moving;
            public boolean onTouch(View view,MotionEvent event){
                int dx=Math.round(event.getRawX()-startX),dy=Math.round(event.getRawY()-startY);
                switch(event.getActionMasked()){
                    case MotionEvent.ACTION_DOWN:
                        startX=event.getRawX();startY=event.getRawY();
                        x=pos.x;y=pos.y;initialWidth=pos.width;initialHeight=pos.height;
                        moving=false;return true;
                    case MotionEvent.ACTION_MOVE:
                        if(Math.abs(dx)+Math.abs(dy)>threshold)moving=true;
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
                        if(small){savedX=pos.x;savedY=pos.y;}
                        savePosition();return true;
                    case MotionEvent.ACTION_CANCEL:
                        if(moving){pos.x=x;pos.y=y;if(sizing){width=initialWidth;height=initialHeight;}resize();}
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
        boundW=w;boundH=h;
        pos.width=Math.min(small?dp(50):width,w);pos.height=Math.min(small?dp(50):height,h);
        if(!small&&list!=null){
            int columns=columns();
            if(list.getNumColumns()!=columns)list.setNumColumns(columns);
        }
        pos.x=Math.max(0,Math.min(w-pos.width,pos.x));pos.y=Math.max(0,Math.min(h-pos.height,pos.y));
        if(attached)try{wm.updateViewLayout(window,pos);}catch(RuntimeException denied){app.ui.post(()->app.setOverlay(false));}
    }
    private int columns(){
        return actions?1:Math.max(2,Math.min(6,(pos.width-dp(10))/dp(72)));
    }
    void show(){
        build();resize();wm.addView(window,pos);attached=true;
    }
    void remove(){
        if(attached)try{wm.removeViewImmediate(window);}catch(RuntimeException ignored){}
        attached=false;
    }
    private void toggle(){
        if(!small){
            first=list.getFirstVisiblePosition();
            savedX=pos.x;savedY=pos.y;
            if(pos.x+pos.width==boundW)pos.x=boundW-dp(50);
        }else{
            pos.x=savedX;pos.y=savedY;
        }
        small=!small;build();resize();
        if(!small)list.setSelection(first);
    }
    private void build(){
        window.removeAllViews();
        int padding=small?0:dp(6);window.setPadding(padding,padding,padding,padding);
        GradientDrawable surface=shape(small?ACC:BG,small?25:16);
        surface.setStroke(dp(1),0xff616587);window.setBackground(surface);
        if(small){
            header=key("♫",0,this::toggle);header.setTextSize(20);drag(header,false);
            header.setContentDescription("Развернуть или переместить "+app.appName);
            put(window,header,MATCH,MATCH,0);refresh();return;
        }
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
            tabs[i]=key(names[i],0,()->{actions=false;recent=false;selected=null;tab=n;savePosition();refresh();list.setSelection(0);});
            if(i==1)tabs[i].setContentDescription("Избранное");
            tabs[i].setTextSize(12);
            put(strip,tabs[i],0,32,i==3?1.45f:1f);
        }
        put(window,strip,MATCH,38,0);
        list=new GridView(ctx);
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
                return app.pads.pad(ctx,c,app.mixer.copies(c),true,()->{
                    boolean start=app.mixer.copies(c)==0;
                    app.play(c,false);
                    if(start&&!app.busy&&!small&&location.getBoolean("auto",false))toggle();
                },()->app.pin(c));
            }
        };
        empty=key("Нет звуков",0,()->{});empty.setEnabled(false);empty.setTextColor(SUB);
        list.setAdapter(adapter);put(window,list,MATCH,0,1);put(window,empty,MATCH,0,1);
        list.setEmptyView(empty);
        put(window,new Space(ctx),1,4,0);
        LinearLayout bottom=box(false);
        put(bottom,key("−",EDGE,()->volume(-5)),38,36,0);
        put(bottom,new Space(ctx),4,1,0);
        stop=key("",RED,app.mixer::stopAll);put(bottom,stop,0,36,1);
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
    private void choose(int i){
        actions=false;
        if(i<=1){
            Clip clip=i==0?app.board.library.last(app.board.clips):app.board.library.random(items);
            refresh();
            if(app.restart(clip)&&!small&&location.getBoolean("auto",false))toggle();
            return;
        }
        selected=null;recent=i==2;
        if(i>=3&&i-3<app.board.library.sets.size())selected=app.board.library.sets.get(i-3);
        refresh();list.setSelection(0);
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
        window.setAlpha(location.getInt("opacity",100)/100f);
        if(small){header.setText(count>0?"♫ "+count:"♫");return;}
        handle.setVisibility(locked?View.GONE:View.VISIBLE);
        lockButton.setColorFilter(locked?0xffffffff:SUB);
        lockButton.setBackground(shape(locked?ACC:0,10));
        lockButton.setContentDescription(locked?"Разблокировать панель":"Зафиксировать панель");
        SoundLibrary library=app.board.library;
        if(selected!=null&&!library.sets.contains(selected))selected=null;
        String title=actions?"Действия":recent?"История":selected!=null?selected.name:app.appName;
        header.setText("⠿  "+title+"  "+Math.round(app.board.master*100)+"%");
        more.setText(actions?"‹":"⋯");
        more.setContentDescription(actions?"К звукам":"Быстрые действия и наборы");
        if(list.getNumColumns()!=columns())list.setNumColumns(columns());
        stop.setText(count>0?"■  Стоп · "+count:"■  Стоп");
        stop.setAlpha(count==0?.58f:1f);
        for(int i=0;i<tabs.length;i++)
            tabs[i].setBackground(shape(!actions&&!recent&&selected==null&&i==tab?ACC:0,10));
        items.clear();
        if(selected!=null)items.addAll(SoundLibrary.resolve(app.board.clips,selected.ids));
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
            choices.add("Случайный звук · "+items.size());
            choices.add("История · "+library.history.size());
            for(SoundLibrary.SoundSet set:library.sets)choices.add("Набор · "+set.name);
        }
        empty.setText(recent?"История пока пуста":selected!=null?"В наборе нет звуков":
                tab==1?"Отметьте звуки звёздочкой":"Нет звуков");
        adapter.notifyDataSetChanged();
    }
}
