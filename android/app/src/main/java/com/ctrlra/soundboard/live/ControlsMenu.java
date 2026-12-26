package com.ctrlra.soundboard.live;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;
import static com.ctrlra.soundboard.live.Panel.*;

final class ControlsMenu {
    private final Panel p;
    private final Studio app;
    private final Board board;
    private final SharedPreferences gestures,overlay;
    private final SoundLibrary library;
    ControlsMenu(Panel p){
        this.p=p;app=p.studio;gestures=app.gestures;board=p.board;
        overlay=app.getSharedPreferences("floating",0);library=board.library;
    }
    private void choice(LinearLayout form,SharedPreferences prefs,String key,String title,String[] names,int fallback){
        TextView row=p.button("",14,FG,CARD,()->{});
        p.pad(row,12,8);row.setGravity(Gravity.CENTER_VERTICAL);
        Runnable sync=()->row.setText(title+"  ·  "+names[prefs.getInt(key,fallback)]+"   ›");
        sync.run();
        row.setOnClickListener(v->new AlertDialog.Builder(p).setTitle(title)
            .setSingleChoiceItems(names,prefs.getInt(key,fallback),(d,i)->{
                prefs.edit().putInt(key,i).apply();sync.run();d.dismiss();
                if(prefs==overlay&&app.player!=null)app.player.resetWindow();
                else p.touch.reset();
            }).setNegativeButton("Отмена",null).show());
        row.setMinHeight(p.dp(46));p.add(form,row,MATCH,WRAP,0);p.add(form,new Space(p),1,5,0);
    }
    private void check(LinearLayout form,SharedPreferences prefs,String key,String title,boolean fallback){
        CheckBox b=new CheckBox(p);b.setText(title);b.setTextSize(15);b.setChecked(prefs.getBoolean(key,fallback));
        b.setOnCheckedChangeListener((v,on)->{
            prefs.edit().putBoolean(key,on).apply();
            if("protect".equals(key)&&on)p.sorting=false;
            p.refresh(false);
            if(prefs==overlay&&app.player!=null)app.player.resetWindow();
            else app.updateControls();
        });
        p.add(form,b,MATCH,WRAP,0);
    }
    void overlay(LinearLayout form){
        choice(form,overlay,"layout","Режим",new String[]{"Стандартный","Мини","Радиальный"},0);
        choice(form,overlay,"axis","Мини-панель",new String[]{"Горизонтально","Вертикально"},0);
        choice(form,overlay,"length","Кнопок в мини-панели",new String[]{"4","5","6","7","8"},2);
        choice(form,overlay,"timeout","Свернуть при простое",new String[]{"Никогда","Через 5 с","Через 15 с","Через 30 с","Через 60 с"},0);
        choice(form,overlay,"fade","Через 3 с без касаний",new String[]{"Без изменений","Непрозрачность 75%","Непрозрачность 50%","Непрозрачность 25%"},0);
        check(form,overlay,"dock","Прятать за боковой край при сворачивании",false);
        TextView help=p.label("Коснитесь ручки мини-панели, чтобы свернуть её. Удерживайте ручку для смены источника звуков. В радиальном режиме удерживайте значок, ведите палец к звуку и отпускайте. Касание открывает мини-панель.",13,SUB,false);
        p.pad(help,0,6);p.add(form,help,MATCH,WRAP,0);
        p.add(form,p.button("Настроить слоты",14,LITE,SEL,()->slots(null)),MATCH,42,0);
    }
    void gestures(){
        LinearLayout form=p.box(true);p.pad(form,16,6);
        choice(form,gestures,"double","Второе нажатие",TouchControls.DOUBLE,0);
        choice(form,gestures,"hold","Удержание карточки",TouchControls.HOLD,0);
        String[] floating=TouchControls.HOLD.clone();floating[0]="Без действия";
        choice(form,gestures,"overlayHold","Удержание в панели",floating,4);
        choice(form,gestures,"swipe","Свайп влево и вправо",TouchControls.SWIPE,0);
        check(form,gestures,"haptic","Виброотклик при запуске и остановке",false);
        check(form,gestures,"progress","Прогресс на карточках",true);
        check(form,gestures,"protect","Защита библиотеки от изменений",false);
        TextView hint=p.label("Первое касание срабатывает сразу. При переназначении удержания меню звука остаётся в «⋯». Для сортировки выключите защиту.",13,SUB,false);
        p.pad(hint,0,8);p.add(form,hint,MATCH,WRAP,0);
        ScrollView scroll=new ScrollView(p);scroll.addView(form);
        new AlertDialog.Builder(p).setTitle("Жесты и управление").setView(scroll)
          .setPositiveButton("Готово",null).show();
    }
    void chooseClip(){
        List<Clip> items=p.displayedClips();
        if(items.isEmpty()){p.info("В этой подборке нет звуков");return;}
        new AlertDialog.Builder(p).setTitle("Меню звука").setItems(names(items),(d,i)->p.clipMenu(items.get(i)))
            .setNegativeButton("Отмена",null).show();
    }
    private String[] names(List<Clip> clips){
        String[] names=new String[clips.size()];
        for(int i=0;i<names.length;i++)names[i]=clips.get(i).name;
        return names;
    }
    void quick(){
        if(p.isDestroyed()||app.board!=board)return;
        LinearLayout grid=p.box(true);p.pad(grid,10,4);
        AlertDialog dialog=new AlertDialog.Builder(p)
            .setNeutralButton("Настроить",(d,n)->slots(null)).setPositiveButton("Закрыть",null).create();
        TextView title=p.button("Быстрые слоты\n"+library.sourceLabel()+"  ▾",16,LITE,0,()->{
            if(!canSelect())return;
            dialog.dismiss();
            sources();
        });
        title.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        title.setMaxLines(3);title.setEllipsize(TextUtils.TruncateAt.END);
        title.setContentDescription("Быстрые слоты · "+library.sourceLabel()+" · Сменить источник");
        p.pad(title,22,12);
        dialog.setCustomTitle(title);
        boolean manual=library.sourceSet()==null;
        for(int row=0;row<2;row++){
            LinearLayout strip=p.box(false);p.add(grid,strip,MATCH,WRAP,0);
            for(int col=0;col<3;col++){
                int index=3*row+col;
                Clip c=library.quickAt(board.clips,index);
                Runnable edit=manual?()->{
                    if(canEdit()){dialog.dismiss();pick(index);}
                }:null;
                View cell;
                if(c==null){
                    cell=p.button(edit==null?"—":"＋ "+(index+1),14,SUB,CARD,edit==null?()->{}:edit);
                    cell.setEnabled(edit!=null);
                }
                else cell=app.pads.pad(p,c,app.mixer.copies(c),false,()->{
                    TouchControls.feedback(app,grid);app.play(c,false);dialog.dismiss();
                },edit);
                if(edit==null){cell.setOnLongClickListener(null);cell.setLongClickable(false);}
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,p.dp(94),1);
                int gap=p.dp(3);lp.setMargins(gap,gap,gap,gap);strip.addView(cell,lp);
            }
        }
        ScrollView scroll=new ScrollView(p);scroll.addView(grid);dialog.setView(scroll);dialog.show();
    }
    private boolean canSelect(){
        if(p.isDestroyed()||app.board!=board)return false;
        if(app.busy){p.info("Дождитесь окончания операции с библиотекой");return false;}
        if(app.readOnly){p.info("Сначала восстановите библиотеку");return false;}
        return true;
    }
    private boolean canEdit(){return canSelect()&&!p.blocked();}
    private void sources(){
        List<String> options=library.sources();
        String[] rows=new String[options.size()];
        for(int i=0;i<rows.length;i++)rows[i]=SoundLibrary.sourceLabel(options.get(i));
        new AlertDialog.Builder(p).setTitle("Источник быстрых слотов")
            .setSingleChoiceItems(rows,Math.max(0,options.indexOf(library.slotSet)),(d,i)->{
                if(canSelect()&&library.selectSource(options.get(i))){
                    p.touch.reset();p.schedule();
                }
                d.dismiss();quick();
            }).setNegativeButton("Назад",(d,i)->quick()).setOnCancelListener(d->quick()).show();
    }
    void slots(Clip assign){
        if(!canEdit())return;
        String[] rows=new String[SoundLibrary.CAPACITY];
        for(int i=0;i<rows.length;i++){
            Clip c=library.at(p.board.clips,i);
            rows[i]=(i+1)+"   "+(c==null?"Пусто":c.name)+(i>=6?"   · мини":"");
        }
        new AlertDialog.Builder(p).setTitle(assign==null?"Настройка слотов":"Куда добавить «"+assign.name+"»?")
            .setItems(rows,(d,i)->{if(assign==null)pick(i);else set(i,assign);})
            .setNegativeButton("Готово",null).show();
    }
    private void pick(int index){
        if(!canEdit())return;
        List<Clip> clips=new ArrayList<>(p.board.clips);
        clips.sort((a,b)->a.name.compareToIgnoreCase(b.name));
        AlertDialog d=new AlertDialog.Builder(p).setTitle("Слот "+(index+1)).setItems(names(clips),(q,i)->{
            set(index,clips.get(i));slots(null);
        }).setNeutralButton("Очистить",(q,j)->{set(index,null);slots(null);})
          .setNegativeButton("Отмена",null).show();
        d.getListView().setFastScrollEnabled(true);
    }
    private void set(int index,Clip clip){
        if(!canEdit()||clip!=null&&!board.clips.contains(clip))return;
        library.assign(index,clip);p.schedule();
        p.info("Слот "+(index+1)+" · "+(clip==null?"Очищен":clip.name));
    }
}
