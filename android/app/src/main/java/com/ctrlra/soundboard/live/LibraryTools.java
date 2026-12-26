package com.ctrlra.soundboard.live;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.format.Formatter;
import java.io.*;
import java.util.Date;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/** Disk operations run on the same queue as autosaves. Dialogs belong to one Activity. */
final class LibraryTools {
    private final Panel p;
    private AlertDialog progress;
    LibraryTools(Panel p){this.p=p;}
    void detach(){
        if(progress!=null){progress.dismiss();progress=null;}
    }
    private boolean attached(){return !p.isDestroyed()&&!p.isFinishing()&&p.studio.panel==p;}
    private boolean protectedData(){
        if(p.studio.busy)return true;
        if(!p.studio.editLocked())return false;
        p.info("Отключите защиту в разделе «Жесты и управление»");return true;
    }
    private <T> void task(String label,Callable<T> read,Consumer<T> success,String failure){
        if(!attached()||p.loading||p.studio.busy)return;
        p.loading=true;
        progress=new AlertDialog.Builder(p).setMessage(label).setCancelable(false).show();
        p.io.execute(()->{
            T result=null;
            try{result=read.call();}catch(Exception|OutOfMemoryError failed){/* no file details in error messages */}
            T value=result;
            p.studio.ui.post(()->{
                p.loading=false;detach();
                if(!attached())return;
                if(value!=null)success.accept(value);else p.info(failure);
            });
        });
    }
    void recovery(){
        new AlertDialog.Builder(p).setTitle("Библиотека не открылась")
            .setMessage("Доступны встроенные звуки. Автосохранение выключено, чтобы сохранить личные файлы. Восстановите предыдущую версию или выберите копию JSON.")
            .setPositiveButton("Резервные копии",(d,i)->backups()).setNegativeButton("Позже",null).show();
    }
    private String date(long time){
        if(time<=0)return "нет";
        Date d=new Date(time);
        return android.text.format.DateFormat.getDateFormat(p).format(d)+" "+
            android.text.format.DateFormat.getTimeFormat(p).format(d);
    }
    void backups(){
        Studio app=p.studio;
        if(!app.readOnly)p.saveNow();
        task("Проверяем копии…",()->new long[]{Board.previousTime(app),Board.previousBytes(app)},data->{
            boolean exists=data[0]>0;
            String detail=exists?date(data[0])+" · "+(data[1]>0?Formatter.formatFileSize(p,data[1]):"требуется проверка"):"пока нет";
            String[] options=exists?new String[]{"Сохранить копию JSON","Загрузить копию JSON",
                "Вернуть предыдущую библиотеку","Удалить локальную копию"}:
                new String[]{"Сохранить копию JSON","Загрузить копию JSON"};
            new AlertDialog.Builder(p).setItems(options,(dialog,i)->{
                if(i==0){
                    if(app.readOnly)p.info("Экспорт недоступен до восстановления личной библиотеки");
                    else p.choose(Panel.EXPORT,"application/json");
                }else if(!protectedData()){
                    if(i==1)p.choose(Panel.IMPORT,"*/*");
                    else if(i==2)preview(null);
                    else clear(data[0]);
                }
            }).setNegativeButton("Закрыть",null).setCustomTitle(heading("Резервные копии","Локальная копия · "+detail+
                "\nПри удалении приложения она исчезнет. Для переноса сохраните JSON.")).show();
        },"Не удалось проверить локальную копию");
    }
    private android.view.View heading(String title,String detail){
        android.widget.LinearLayout box=p.box(true);p.pad(box,20,12);
        p.add(box,p.label(title,19,Panel.FG,true),Panel.MATCH,Panel.WRAP,0);
        android.widget.TextView sub=p.label(detail,13,Panel.SUB,false);
        sub.setPadding(0,p.dp(6),0,0);p.add(box,sub,Panel.MATCH,Panel.WRAP,0);
        return box;
    }
    private void clear(long expected){
        if(p.readOnly){p.info("Сначала восстановите библиотеку");return;}
        new AlertDialog.Builder(p).setTitle("Удалить локальную копию?")
            .setMessage("Вернуться к ней будет невозможно. Текущие звуки и экспортированные файлы JSON сохранятся.")
            .setPositiveButton("Удалить",(d,i)->{
                if(protectedData())return;
                task("Удаляем копию…",()->{
                    if(Board.previousTime(p.studio)!=expected)throw new IOException();
                    Board.clearPrevious(p.studio);return Boolean.TRUE;
                },ok->p.info("Локальная копия удалена"),"Копия изменилась или недоступна. Проверьте ещё раз.");
            }).setNegativeButton("Отмена",null).show();
    }
    void export(Uri uri){
        if(p.readOnly)return;
        Board snapshot=p.board.snapshot();
        task("Сохраняем JSON…",()->{
            try(OutputStream stream=p.studio.getContentResolver().openOutputStream(uri,"wt")){
                if(stream==null)throw new IOException();
                snapshot.writeBackup(stream);
            }
            return Boolean.TRUE;
        },ok->p.info("Копия сохранена"),"Не удалось сохранить JSON. Проверьте доступ и свободное место.");
    }
    // A null URI means local rollback. Parse exactly once, then commit the same validated board.
    void preview(Uri uri){
        if(protectedData())return;
        Studio app=p.studio;
        if(!app.readOnly)p.saveNow();
        task("Проверяем библиотеку…",()->{
            if(uri==null)return Board.previous(app);
            try(InputStream input=app.getContentResolver().openInputStream(uri)){
                if(input==null)throw new IOException();
                return Board.readBackup(app,input);
            }
        },candidate->confirm(candidate,uri==null),uri==null?
            "Локальная копия недоступна. Попробуйте загрузить JSON.":
            "Не удалось открыть JSON. Проверьте размер и формат. Библиотека не изменена.");
    }
    private String totals(Board b){return b.clips.size()+" звуков · "+b.library.sets.size()+" наборов";}
    void confirm(Board candidate,boolean rollback){
        String message=(p.readOnly?"Сейчас открыты только встроенные записи.":"Сейчас · "+totals(p.board))+
            "\nПосле замены · "+totals(candidate)+"\n\n"+
            (p.readOnly?"Исходные файлы останутся на устройстве.":"Текущая библиотека станет локальной копией. Предыдущая точка возврата будет заменена.")+
            (rollback?"":" История запусков сбросится.");
        new AlertDialog.Builder(p).setTitle(rollback?"Вернуть предыдущую библиотеку?":"Заменить библиотеку из JSON?")
            .setMessage(message).setPositiveButton(rollback?"Вернуть":"Заменить",(d,i)->replace(candidate))
            .setNegativeButton("Отмена",null).show();
    }
    private void replace(Board candidate){
        if(!attached()||protectedData()||p.loading)return;
        Studio app=p.studio;
        Board old=app.board;
        boolean damaged=app.readOnly;
        p.mixer.stopAll();
        if(!damaged)p.saveNow();
        app.busy=true;p.loading=true;
        progress=new AlertDialog.Builder(p).setMessage("Сохраняем библиотеку…").setCancelable(false).show();
        app.io.execute(()->{
            boolean saved=false;
            try{
                if(damaged)candidate.saveRecovered(app);
                else{app.flushPending(old);candidate.saveCheckpoint(app);}
                saved=true;
            }catch(Exception|OutOfMemoryError failure){/* retain the active board */}
            boolean committed=saved;
            app.ui.post(()->{
                app.busy=false;p.loading=false;detach();
                if(!committed){app.message("Не удалось заменить библиотеку. Проверьте свободное место. Текущая библиотека не заменена.");return;}
                app.mixer.stopAll();app.board=candidate;app.readOnly=false;
                app.mixer.level(candidate.master,candidate.normalize,candidate.multi);
                if(app.panel!=null&&!app.panel.isDestroyed())app.panel.ready();
                if(app.player!=null)app.player.resetWindow();
                app.updateControls();app.message("Библиотека обновлена · "+totals(candidate));
            });
        });
    }
    // Only fixed labels, counts and dates are permitted in the clipboard report.
    String report(long saved,long previous,boolean valid){
        Studio app=p.studio;
        int actual=app.mixer.total()>0?app.mixer.actualType():0;
        String state=app.readOnly?"только чтение":valid?"проверена":"требуется проверка";
        return "CTRL_RA Soundboard 0.20.0 · Android API "+Build.VERSION.SDK_INT+
            "\n\nБиблиотека · "+state+"\n"+totals(app.board)+
            "\nПоследняя запись · "+date(saved)+"\nЛокальная копия · "+date(previous)+
            "\n\nПанель · "+(!Settings.canDrawOverlays(app)?"нет разрешения":app.overlay?"открыта":"разрешена")+
            "\nФон · "+(app.background?"включён":app.overlay?"пока открыта панель":"выключен")+
            "\nАктивных копий · "+app.mixer.total()+
            "\n\nВыбранный выход · "+(app.output==null?"Авто":Studio.typeName(app.output.getType()))+
            "\nФактический выход · "+Studio.typeName(actual);
    }
    void diagnostics(){
        Studio app=p.studio;
        Board snapshot=p.board.snapshot();
        task("Проверяем приложение…",()->{
            boolean ok=true;
            long saved=Board.savedTime(app);
            try{snapshot.validate();if(saved>0)Board.checkSaved(app);}
            catch(IOException|RuntimeException|OutOfMemoryError invalid){ok=false;}
            return new long[]{saved,Board.previousTime(app),ok?1:0};
        },data->{
            String text=report(data[0],data[1],data[2]==1);
            new AlertDialog.Builder(p).setTitle("Проверить приложение").setMessage(text)
                .setPositiveButton("Готово",null).setNeutralButton("Копировать",(d,i)->{
                    try{
                        p.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("CTRL_RA",text));
                        if(Build.VERSION.SDK_INT<33)p.info("Сводка скопирована");
                    }catch(RuntimeException denied){p.info("Буфер обмена недоступен");}
                }).show();
        },"Не удалось завершить проверку");
    }
}
