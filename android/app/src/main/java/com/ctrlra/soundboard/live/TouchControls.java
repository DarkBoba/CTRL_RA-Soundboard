package com.ctrlra.soundboard.live;

import android.os.SystemClock;
import android.view.*;
import java.util.function.IntConsumer;

/** Per-window tap sequence. The first tap always takes effect immediately. */
final class TouchControls {
    static final String[] DOUBLE={"Обычное нажатие","Ещё одна копия","Начать сначала","Стоп все"};
    static final String[] HOLD={"Меню звука","Ещё одна копия","Начать сначала","Стоп все","Закрепить или открепить"};
    static final String[] SWIPE={"Вкладки и наборы","Только вкладки","Только наборы","Выключено"};
    private final Studio app;
    private Clip last;
    private long time;
    TouchControls(Studio app){this.app=app;}

    static void feedback(Studio app,View view){
        if(app.gestures.getBoolean("haptic",false))view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }
    void reset(){last=null;}
    boolean tap(View view,Clip c,boolean hold,Runnable menu){
        if(c==null||app.busy||app.board==null||!app.board.clips.contains(c))return false;
        long now=SystemClock.uptimeMillis();
        boolean twice=!hold&&last==c&&now-time<=ViewConfiguration.getDoubleTapTimeout();
        int action=hold?app.gestures.getInt(menu==null?"overlayHold":"hold",menu==null?4:0)
                :twice?app.gestures.getInt("double",0):0;
        last=hold||twice?null:c;time=now;
        if(!hold||action!=0)feedback(app,view);
        switch(action){
            case 1:app.play(c,true);return app.mixer.copies(c)>0;
            case 2:return app.restart(c);
            case 3:app.mixer.stopAll();return false;
            case 4:app.pin(c);return false;
            default:
                if(hold){if(menu!=null)menu.run();return false;}
                boolean start=app.mixer.copies(c)==0;
                app.play(c,false);
                return start&&app.mixer.copies(c)>0;
        }
    }

    /** Cancel the child once horizontal intent is clear. Never steal vertical scrolling. */
    static final class Swipe {
        private float x,y;
        private long down;
        private boolean tracking,claimed;
        boolean take(View v,MotionEvent e,IntConsumer change,Runnable cancel){
            int action=e.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN){
                x=e.getX();y=e.getY();down=e.getEventTime();tracking=true;claimed=false;return false;
            }
            if(action==MotionEvent.ACTION_POINTER_DOWN){
                tracking=false;
                if(!claimed){claimed=true;cancel.run();}
                return true;
            }
            if(action==MotionEvent.ACTION_CANCEL)tracking=false;
            if(!tracking)return claimed;
            float dx=e.getX()-x,dy=e.getY()-y;
            float adx=Math.abs(dx),ady=Math.abs(dy);
            int slop=ViewConfiguration.get(v.getContext()).getScaledTouchSlop();
            if(!claimed){
                if(ady>slop&&ady>=adx*.7f||e.getEventTime()-down>=ViewConfiguration.getLongPressTimeout()){
                    tracking=false;return false;
                }
                if(adx>slop&&adx>ady*1.6f){claimed=true;cancel.run();}
            }
            if(action==MotionEvent.ACTION_UP){
                tracking=false;
                if(claimed&&adx>=v.getResources().getDisplayMetrics().density*44&&adx>ady*1.4f)
                    change.accept(dx<0?1:-1);
            }
            return claimed;
        }
    }

    static int next(int mode,int tabs,int sets,int current,int delta){
        if(mode==3)return current;
        if(mode==2&&sets==0)return current;
        int offset=mode==2?tabs:0;
        int count=(mode==1?tabs:tabs+sets)-offset;
        if(current<offset||current>=offset+count)return offset+(delta>0?0:count-1);
        return offset+Math.floorMod(current-offset+delta,count);
    }
}
