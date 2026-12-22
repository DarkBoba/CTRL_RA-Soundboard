package com.ctrlra.soundboard.live;

import android.graphics.Rect;
import android.view.*;
import android.widget.ListView;

/** One drop target on the scrolling list also covers rows created mid-drag. */
final class CardOrder implements View.OnDragListener {
    private final Panel panel;
    private final ListView list;
    private Clip selected;
    private View hover;
    private int scroll;
    private final Runnable tick=new Runnable(){
        public void run(){
            if(scroll==0||!list.isShown()||!panel.sorting)return;
            list.scrollListBy(scroll);
            list.postDelayed(this,32);
        }
    };
    CardOrder(Panel p,ListView target){
        panel=p;list=target;list.setOnDragListener(this);
    }
    void bind(View card,Clip clip){
        card.setTag(clip);
        card.setAlpha(selected==clip?.55f:1f);
        card.setContentDescription("Переместить · "+clip.name);
        card.setOnClickListener(v->{
            if(selected==null){selected=clip;panel.refresh(false);}
            else drop(selected,clip);
        });
        card.setOnLongClickListener(v->{
            selected=null;
            v.startDragAndDrop(android.content.ClipData.newPlainText("CTRL_RA",""),new View.DragShadowBuilder(v),clip,0);
            return true;
        });
    }
    void reset(){
        selected=null;highlight(null);scroll=0;list.removeCallbacks(tick);
    }
    private void highlight(View target){
        if(hover==target)return;
        if(hover!=null)hover.setAlpha(1f);
        hover=target;
        if(target!=null)target.setAlpha(.5f);
    }
    private View hit(ViewGroup group,int x,int y){
        for(int i=0;i<group.getChildCount();i++){
            View child=group.getChildAt(i);
            Rect r=new Rect();
            child.getHitRect(r);
            if(!r.contains(x,y))continue;
            if(child.getTag() instanceof Clip)return child;
            if(child instanceof ViewGroup)return hit((ViewGroup)child,x-r.left,y-r.top);
        }
        return null;
    }
    void drop(Clip from,Clip to){
        reset();
        if(panel.sorting&&!panel.studio.editLocked()&&from!=to&&to!=null){
            if(SoundLibrary.move(panel.board.clips,panel.activeSet,from,to))panel.schedule();
            else panel.info("Выберите место внутри того же раздела");
        }
        panel.refresh(false);
    }
    @Override public boolean onDrag(View view,DragEvent e){
        if(!(e.getLocalState() instanceof Clip)||!panel.sorting)return false;
        int x=(int)e.getX(), y=(int)e.getY();
        switch(e.getAction()){
            case DragEvent.ACTION_DRAG_STARTED:return true;
            case DragEvent.ACTION_DRAG_LOCATION:
                View target=hit(list,x,y);
                highlight(target);
                int zone=panel.dp(38);
                int speed=y<zone?-panel.dp(9):y>list.getHeight()-zone?panel.dp(9):0;
                if(speed!=scroll){
                    scroll=speed;list.removeCallbacks(tick);
                    if(scroll!=0)list.post(tick);
                }
                return true;
            case DragEvent.ACTION_DROP:
                View dest=hit(list,x,y);
                drop((Clip)e.getLocalState(),dest==null?null:(Clip)dest.getTag());
                return dest!=null;
            case DragEvent.ACTION_DRAG_EXITED:
            case DragEvent.ACTION_DRAG_ENDED:
                reset();return true;
            default:return true;
        }
    }
}
