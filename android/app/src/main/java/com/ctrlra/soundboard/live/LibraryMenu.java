package com.ctrlra.soundboard.live;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.*;
import android.text.style.ForegroundColorSpan;
import android.widget.EditText;
import java.util.*;
import com.ctrlra.soundboard.live.SoundLibrary.SoundSet;

/** Short-lived dialogs. Set edits are applied only on confirmation. */
final class LibraryMenu {
    final Panel host;
    final Board board;
    final SoundLibrary library;
    LibraryMenu(Panel host){
        this.host=host;
        board=host.board;
        library=board.library;
    }
    AlertDialog.Builder dialog(String title){
        return new AlertDialog.Builder(host).setTitle(title).setNegativeButton("Отмена",null);
    }
    void changed(){
        host.refresh(false);
        host.schedule();
    }
    private boolean canEdit(){
        if(host.isDestroyed()||host.studio.board!=board)return false;
        if(host.studio.busy){host.info("Дождитесь окончания операции с библиотекой");return false;}
        if(host.studio.readOnly){host.info("Сначала восстановите библиотеку");return false;}
        return !host.blocked();
    }
    private void replay(Clip clip){
        if(host.studio.restart(clip))TouchControls.feedback(host.studio,host.root);
    }
    void quick(){
        Clip last=library.last(board.clips);
        List<Clip> visible=host.displayedClips();
        String[] items={"Быстрые слоты",last==null?"Повторить последний":"Повторить · "+last.name,
                "Случайный звук · "+visible.size(),"История · "+library.history.size(),
                "Мои наборы · "+library.sets.size(),"Изменить порядок звуков","Меню звука…"};
        dialog("Быстрые действия").setItems(items,(d,i)->{
            switch(i){
                case 0:host.shortcuts().quick();break;
                case 1:replay(last);break;
                case 2:replay(library.random(visible));break;
                case 3:history();break;
                case 4:sets();break;
                case 5:host.startOrdering();break;
                case 6:host.shortcuts().chooseClip();break;
            }
        }).show();
    }
    void history(){
        List<Clip> recent=SoundLibrary.resolve(board.clips,library.history);
        if(recent.isEmpty()){host.info("История пока пуста");return;}
        String[] names=new String[recent.size()];
        for(int i=0;i<names.length;i++)names[i]=(i+1)+"   "+recent.get(i).name;
        AlertDialog.Builder history=dialog("История · сначала новые").setItems(names,(d,i)->replay(recent.get(i)));
        if(!host.studio.editLocked())history.setNeutralButton("Очистить",(d,n)->dialog("Очистить историю запусков?")
                .setMessage("Счётчики во вкладке «Частые» сохранятся.")
                .setPositiveButton("Очистить",(q,j)->{
                    if(canEdit()){library.history.clear();changed();}
                }).show());
        history.show();
    }
    void color(Clip clip){
        if(!canEdit())return;
        CharSequence[] names=new CharSequence[SoundLibrary.colors.length];
        names[0]=SoundLibrary.colorNames[0];
        for(int i=1;i<names.length;i++){
            SpannableString title=new SpannableString("●   "+SoundLibrary.colorNames[i]);
            title.setSpan(new ForegroundColorSpan(SoundLibrary.colors[i]),0,1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            names[i]=title;
        }
        dialog("Цвет метки").setSingleChoiceItems(names,clip.color,(d,i)->{
            if(canEdit()&&board.clips.contains(clip)){clip.color=i;changed();}
            d.dismiss();
        }).show();
    }
    void sets(){
        List<SoundSet> choices=new ArrayList<>(library.sets);
        String[] names=new String[choices.size()+1];
        names[0]="＋  Создать набор";
        for(int i=0;i<choices.size();i++){
            SoundSet s=choices.get(i);
            names[i+1]=s.name+"  ·  "+s.ids.size();
        }
        AlertDialog.Builder b=dialog("Мои наборы").setItems(names,(d,i)->{
            if(i==0){name(null,null);}
            else host.openSet(choices.get(i-1));
        });
        if(!choices.isEmpty())b.setNeutralButton("Управление",(d,n)->{
            String[] titles=new String[choices.size()];
            for(int i=0;i<titles.length;i++)titles[i]=choices.get(i).name;
            dialog("Изменить набор").setItems(titles,(q,i)->manage(choices.get(i))).show();
        });
        b.show();
    }
    void manage(SoundSet set){
        if(!canEdit()||!library.sets.contains(set))return;
        dialog(set.name).setItems(new String[]{"Выбрать звуки","Изменить порядок","Переименовать","Удалить набор"},(d,i)->{
            switch(i){
                case 0:members(set);break;
                case 1:host.openSet(set);host.startOrdering();break;
                case 2:name(set,null);break;
                case 3:dialog("Удалить набор «"+set.name+"»?")
                    .setMessage("Все звуки останутся в библиотеке.")
                    .setPositiveButton("Удалить",(q,j)->{
                        if(!canEdit()||!library.sets.contains(set))return;
                        host.studio.checkpoint();
                        library.removeSet(set);
                        if(host.activeSet==set)host.navigate(0);
                        changed();
                    }).show();break;
            }
        }).show();
    }
    void name(SoundSet original,Clip initial){
        if(!canEdit())return;
        if(original==null&&library.sets.size()>=SoundLibrary.MAX_SETS){
            host.info("Можно создать до 50 наборов");return;
        }
        EditText text=new EditText(host);text.setSingleLine(true);text.setHint("Название набора");
        text.setFilters(new InputFilter[]{new InputFilter.LengthFilter(40)});
        if(original!=null){text.setText(original.name);text.selectAll();}
        AlertDialog d=dialog(original==null?"Новый набор":"Переименовать набор").setView(text)
                .setPositiveButton(original==null?"Создать":"Сохранить",null).show();
        d.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{
            if(!canEdit()||original!=null&&!library.sets.contains(original)
                    ||initial!=null&&!board.clips.contains(initial))return;
            String value=text.getText().toString().trim();
            if(!library.validName(value,original)){
                text.setError(value.isEmpty()?"Введите название":"Такое название уже есть");return;
            }
            d.dismiss();
            if(original!=null){library.renameSet(original,value);changed();return;}
            SoundSet added=new SoundSet(value);
            library.sets.add(added);
            if(initial!=null)added.include(initial,true);
            changed();
            if(initial==null)members(added);
            else host.info("Добавлено в «"+value+"»");
        });
    }
    void members(SoundSet set){
        if(!canEdit()||!library.sets.contains(set))return;
        List<Clip> clips=new ArrayList<>(board.clips);
        boolean[] chosen=new boolean[clips.size()];
        String[] names=new String[clips.size()];
        for(int i=0;i<clips.size();i++){
            Clip c=clips.get(i);
            names[i]=c.name;
            chosen[i]=set.ids.contains(c.id);
        }
        dialog("Звуки · "+set.name).setMultiChoiceItems(names,chosen,(d,i,on)->chosen[i]=on)
            .setPositiveButton("Сохранить",(d,n)->{
                if(!canEdit()||!library.sets.contains(set))return;
                for(int i=0;i<chosen.length;i++)if(board.clips.contains(clips.get(i)))set.include(clips.get(i),chosen[i]);
                host.openSet(set);host.schedule();
            }).show();
    }
    void membership(Clip clip){
        if(!canEdit())return;
        if(library.sets.isEmpty()){name(null,clip);return;}
        List<SoundSet> choices=new ArrayList<>(library.sets);
        boolean[] chosen=new boolean[choices.size()];
        String[] names=new String[chosen.length];
        for(int i=0;i<names.length;i++){
            SoundSet set=choices.get(i);
            names[i]=set.name;chosen[i]=set.ids.contains(clip.id);
        }
        dialog("Наборы · "+clip.name).setMultiChoiceItems(names,chosen,(d,i,on)->chosen[i]=on)
            .setNeutralButton("＋ Новый",(d,i)->name(null,clip))
            .setPositiveButton("Сохранить",(d,n)->{
                if(!canEdit()||!board.clips.contains(clip))return;
                for(int i=0;i<chosen.length;i++)if(library.sets.contains(choices.get(i)))choices.get(i).include(clip,chosen[i]);
                changed();
            }).show();
    }
}
