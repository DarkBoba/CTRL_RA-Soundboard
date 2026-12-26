package com.ctrlra.soundboard.live;

import android.graphics.*;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.*;
import static com.ctrlra.soundboard.live.Panel.*;

/** Keeps the pointer on one view while the overlay expands. Raw coordinates don't jump at edges. */
final class RadialPad extends View {
    private final Floating host;
    private final Studio app;
    private final TextPaint paint=new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect=new RectF();
    private final int[] origin=new int[2];
    private final Clip[] slots=new Clip[SoundLibrary.QUICK];
    private final int slop;
    private float downX,downY;
    private int startX,startY,selected=-1;
    private boolean pressed,moving,open;
    private final Runnable expand=this::expand;

    RadialPad(Floating host,Studio app){
        super(host.window.getContext());
        this.host=host;this.app=app;slop=ViewConfiguration.get(getContext()).getScaledTouchSlop();
        setContentDescription("Удерживайте и ведите к звуку. Коснитесь для мини-панели");
        setOnClickListener(v->host.toggle());
        paint.setTextAlign(Paint.Align.CENTER);paint.setTypeface(Typeface.DEFAULT_BOLD);
    }
    private void expand(){
        Board board=app.board;
        if(!pressed||moving||!isAttachedToWindow()||board==null||app.busy)return;
        for(int i=0;i<slots.length;i++)slots[i]=board.library.quickAt(board.clips,i);
        open=true;selected=-1;
        host.openRing();invalidate();
        TouchControls.feedback(app,this);
    }
    static int sector(float x,float y,float side){
        double r=Math.hypot(x,y);
        if(side<=0||r<side*.21||r>side*.52)return -1;
        return Math.floorMod((int)Math.round((Math.atan2(y,x)+Math.PI/2)*3/Math.PI),6);
    }
    private void track(MotionEvent e){
        getLocationOnScreen(origin);
        int next=sector(e.getRawX()-origin[0]-getWidth()/2f,e.getRawY()-origin[1]-getHeight()/2f,Math.min(getWidth(),getHeight()));
        if(next!=selected){selected=next;invalidate();}
    }
    private Clip slot(int i){return i>=0&&i<slots.length?slots[i]:null;}
    void cancel(){
        removeCallbacks(expand);pressed=false;
        if(open){open=false;java.util.Arrays.fill(slots,null);host.closeRing();invalidate();}
    }
    @Override protected void onDetachedFromWindow(){
        removeCallbacks(expand);pressed=false;super.onDetachedFromWindow();
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        float dx=e.getRawX()-downX,dy=e.getRawY()-downY;
        switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                downX=e.getRawX();downY=e.getRawY();startX=host.pos.x;startY=host.pos.y;
                pressed=true;moving=false;postDelayed(expand,ViewConfiguration.getLongPressTimeout());return true;
            case MotionEvent.ACTION_MOVE:
                if(!pressed)return true;
                if(Math.hypot(dx,dy)>slop){moving=true;removeCallbacks(expand);}
                if(open)track(e);
                else if(moving&&!host.locked){
                    host.pos.x=startX+Math.round(dx);host.pos.y=startY+Math.round(dy);host.resize();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if(!pressed)return true;
                if(open){
                    track(e);
                    Clip c=moving&&Math.hypot(dx,dy)>slop?slot(selected):null;
                    cancel();
                    if(c!=null){TouchControls.feedback(app,this);app.restart(c);}
                }else{
                    cancel();
                    if(moving)host.finishMove();else performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN:
                if(pressed&&moving&&!open&&!host.locked){host.pos.x=startX;host.pos.y=startY;host.resize();}
                cancel();return true;
            default:return true;
        }
    }
    private void circle(Canvas c,float x,float y,float radius,int color){
        paint.setColor(color);c.drawCircle(x,y,radius,paint);
    }
    private void text(Canvas c,String s,float x,float y,float size,float maxWidth){
        paint.setColor(FG);paint.setTextSize(size);
        c.drawText(TextUtils.ellipsize(s,paint,maxWidth,TextUtils.TruncateAt.END).toString(),
                x,y-(paint.ascent()+paint.descent())/2,paint);
    }
    @Override protected void onDraw(Canvas c){
        float cx=getWidth()/2f,cy=getHeight()/2f,side=Math.min(getWidth(),getHeight());
        if(!open){
            text(c,host.docked?"⋮":app.mixer.total()>0?"♫ "+app.mixer.total():"♫",cx,cy,host.dp(18),getWidth());
            return;
        }
        circle(c,cx,cy,side*.5f,0xf5191a24);
        for(int i=0;i<6;i++){
            double angle=i*Math.PI/3-Math.PI/2;
            float x=cx+side*.352f*(float)Math.cos(angle),y=cy+side*.352f*(float)Math.sin(angle);
            Clip clip=slot(i);
            boolean highlight=i==selected&&clip!=null;
            int color=clip==null?EDGE:clip.color==0?SEL:SoundLibrary.colors[clip.color];
            circle(c,x,y,side*.142f,highlight?FG:color);
            circle(c,x,y,side*.129f,highlight?ACC:CARD);
            Bitmap image=clip==null?null:app.pads.image(clip.image);
            if(image!=null){
                float scale=side*.144f/Math.max(image.getWidth(),image.getHeight());
                float w=image.getWidth()*scale/2,h=image.getHeight()*scale/2;
                rect.set(x-w,y-side*.026f-h,x+w,y-side*.026f+h);
                paint.setColor(Color.WHITE);paint.setFilterBitmap(true);c.drawBitmap(image,null,rect,paint);
            }
            text(c,clip==null?"—":clip.name,x,image==null?y:y+side*.074f,side*.036f,side*.177f);
        }
        Clip current=slot(selected);
        text(c,current==null?"Отмена":current.name,cx,cy,side*.048f,side*.32f);
    }
}
