package com.ctrlra.soundboard.live;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.AudioManager;
import android.media.AudioDeviceInfo;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.concurrent.*;
import java.io.*;

public final class Panel extends Activity {
    static final int BG=0xff191a20, CARD=0xff292b34, EDGE=0xff393c49, FG=0xfff4f5ff,
        SUB=0xffb7bccf, ACC=0xff626cf0, LITE=0xffc7ceff, SEL=0xff383f65, RED=0xffa73447;
    static final String WEBSITE="https://www.ctrl-ra.org/", TELEGRAM="https://t.me/ctrl_ra", VK="https://vk.ru/ctrl_ra";
    static final int MATCH=-1,WRAP=-2,PICK=20,EXPORT=21,IMPORT=22;
    static final String[] tabs={"Все","Частые","Звуки сервера CTRL_RA","Мои","Избранное"};
    static final String[] groups={"server","custom"};
    static final String[] labels={"Звуки сервера CTRL_RA","Мои звуки"};
    ExecutorService io;
    final List<Object> rows=new ArrayList<>();
    final Map<Clip,Integer> counts=new IdentityHashMap<>();

    final LinearLayout[] nav=new LinearLayout[tabs.length];
    static final String[] modes={"Список","Сетка","Ультракомпактный"};
    int mode,columns;
    View floatButton,filterButton,viewButton;
    HorizontalScrollView strip;
    SharedPreferences ui;
    boolean expanded;
    SoundLibrary.SoundSet activeSet;
    CardOrder order;
    View quickButton;

    TouchControls touch;
    ControlsMenu shortcuts(){return new ControlsMenu(this);}
    final LibraryTools tools=new LibraryTools(this);
    boolean blocked(){
        if(studio.busy){info("Дождитесь завершения операции");return true;}
        if(readOnly){info("Только чтение · Настройки → Резервные копии");return true;}
        if(!studio.editLocked())return false;
        info("Включена защита · Настройки → Жесты и управление");return true;
    }
    void swipe(int delta){
        if(sorting)return;
        touch.reset();
        int n=tabs.length;
        int current=activeSet==null?tab:n+board.library.sets.indexOf(activeSet);
        int target=TouchControls.next(studio.gestures.getInt("swipe",0),n,board.library.sets.size(),current,delta);
        if(target==current)return;
        if(target<n)navigate(target);else openSet(board.library.sets.get(target-n));
    }
    LibraryMenu menu(){return new LibraryMenu(this);}
    List<Clip> displayedClips(){
        ArrayList<Clip> clips=new ArrayList<>();
        for(Object row:rows){
            if(row instanceof Clip)clips.add((Clip)row);
            else if(row instanceof Clip[])Collections.addAll(clips,(Clip[])row);
        }
        return clips;
    }
    void openSet(SoundLibrary.SoundSet set){
        tab=0;category="";sorting=false;activeSet=set;
        hideSearch();refresh(true);
    }
    void startOrdering(){
        if(blocked())return;
        if(activeSet==null&&(tab==1||tab==4))navigate(0);
        category="";hideSearch();sorting=true;order.reset();refresh(false);
    }


    void chooseView(){
        new AlertDialog.Builder(this).setTitle("Вид библиотеки")
            .setSingleChoiceItems(modes,mode,(dialog,index)->{
                dialog.dismiss();setMode(index);
            }).setNegativeButton("Отмена",null).show();
    }
    void setMode(int index){
        mode=index;ui.edit().putInt("mode",mode).apply();
        sorting=false;refresh(true);
    }
    void toggleFilters(){
        expanded=!expanded;
        ui.edit().putBoolean("categories",expanded).apply();
        refresh(false);
    }
    void floatingSettings(){
        SharedPreferences prefs=studio.getSharedPreferences("floating",0);
        LinearLayout form=box(true);pad(form,18,6);
        TextView label=label("",15,LITE,true);int opacity=prefs.getInt("opacity",100);
        label.setText("Прозрачность · "+(100-opacity)+"%");add(form,label,MATCH,34,0);
        SeekBar shade=new SeekBar(this);shade.setMax(60);shade.setProgress(100-opacity);
        shade.setContentDescription("Прозрачность панели");add(form,shade,MATCH,42,0);
        shade.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int i,boolean user){
                label.setText("Прозрачность · "+i+"%");
                if(user){prefs.edit().putInt("opacity",100-i).apply();studio.updateControls();}
            }
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
        });
        shortcuts().overlay(form);
        String[] keys={"snap","auto","locked"};
        String[] captions={"Прилипать к краям","Сворачивать после запуска звука","Зафиксировать размер и положение"};
        for(int i=0;i<keys.length;i++){
            String key=keys[i];
            CheckBox field=new CheckBox(this);field.setText(captions[i]);field.setTextSize(15);
            field.setChecked(prefs.getBoolean(key,i==0));
            field.setOnCheckedChangeListener((v,on)->{prefs.edit().putBoolean(key,on).apply();studio.updateControls();});
            add(form,field,MATCH,WRAP,0);
        }
        TextView hint=label("Перетащите заголовок, чтобы переместить окно. Потяните за нижний правый угол для изменения размера. Действие удержания меняется в разделе «Жесты и управление».",13,SUB,false);
        pad(hint,0,8);add(form,hint,MATCH,WRAP,0);
        ScrollView scroll=new ScrollView(this);scroll.addView(form);
        new AlertDialog.Builder(this).setTitle("Плавающая панель").setView(scroll)
            .setNeutralButton("Сбросить",(d,n)->{
                prefs.edit().clear().apply();
                if(studio.player!=null)studio.player.resetWindow();
            }).setPositiveButton("Готово",null).show();
    }
    void clipMenu(Clip clip){
        if(studio.editLocked()||readOnly||studio.busy){
            new AlertDialog.Builder(this).setTitle(clip.name)
                .setItems(new String[]{"Запустить ещё одну копию","Поделиться WAV","Жесты и управление"},(d,i)->{
                    if(i==0){TouchControls.feedback(studio,root);studio.play(clip,true);}else if(i==1)share(clip);else shortcuts().gestures();
                }).show();
            return;
        }
        String[] actions={"Изменить звук",clip.pinned?"Открепить":"Закрепить вверху",
            clip.favorite?"Убрать из избранного":"В избранное","Запустить ещё одну копию","Поделиться WAV","Мои наборы…","Цвет метки…","В быстрый слот…"};
        new AlertDialog.Builder(this).setTitle(clip.name).setItems(actions,(dialog,i)->{
            switch(i){
                case 0: edit(clip);break;
                case 1: studio.pin(clip);break;
                case 2: clip.favorite=!clip.favorite;refresh(false);schedule();break;
                case 3: TouchControls.feedback(studio,root);studio.play(clip,true);break;
                case 4: share(clip);break;
                case 5: menu().membership(clip);break;
                case 6: menu().color(clip);break;
                case 7: shortcuts().slots(clip);break;
            }
        }).show();
    }

    Studio studio;
    boolean visible,waitingOverlay;
    void ready(){
        if(board!=studio.board){
            touch.reset();counts.clear();activeSet=null;category="";tab=0;sorting=false;
        }
        board=studio.board;mixer=studio.mixer;readOnly=studio.readOnly;
        mixer.level(board.master,board.normalize,board.multi);
        build();liveStatus();
        if(readOnly)tools.recovery();
    }
    void liveStatus(){
        if(floatButton==null||board==null||isDestroyed())return;
        floatButton.setContentDescription(studio.overlay?"Скрыть панель":"Поверх окон");
        floatButton.setBackground(bg(studio.overlay?ACC:CARD,10));
        int value=Math.round(board.master*100);
        if(volume.getProgress()!=value)volume.setProgress(value);
        now();
    }
    void notifyPermission(){
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                !=android.content.pm.PackageManager.PERMISSION_GRANTED
                &&!getPreferences(0).getBoolean("asked",false)){
            getPreferences(0).edit().putBoolean("asked",true).apply();
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},121);
        }
    }
    boolean openAfterNotification;
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(code,permissions,grants);
        if(code==121&&openAfterNotification){
            openAfterNotification=false;
            if(android.provider.Settings.canDrawOverlays(this))studio.setOverlay(true);
        }
    }
    void floating(){
        if(studio.overlay){studio.setOverlay(false);return;}
        if(android.provider.Settings.canDrawOverlays(this)){
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    !=android.content.pm.PackageManager.PERMISSION_GRANTED&&!getPreferences(0).getBoolean("asked",false)){
                openAfterNotification=true;notifyPermission();
            }else studio.setOverlay(true);
            return;
        }
        new AlertDialog.Builder(this).setTitle("Панель поверх окон")
            .setMessage("Разрешите "+studio.appName+" показывать кнопки поверх других приложений. Вернитесь сюда и откройте нужное приложение. Чтобы скрыть панель, снова нажмите кнопку окна в приложении.\n\nВыбрать стандартный, мини- или радиальный режим можно в настройках плавающей панели.")
            .setNegativeButton("Отмена",null).setPositiveButton("Открыть настройки",(dialog,n)->{
                waitingOverlay=true;
                try{startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())));}
                catch(Exception e){
                    try{startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION));}
                    catch(Exception ex){waitingOverlay=false;info("Откройте настройки «Поверх других приложений» вручную.");}
                }
            }).show();
    }
    @Override protected void onResume(){
        super.onResume();visible=true;
        if(studio==null)return;
        if(waitingOverlay&&board!=null){
            waitingOverlay=false;
            if(android.provider.Settings.canDrawOverlays(this))floating();
            else info("Панель выключена. Нужно разрешение поверх других приложений.");
        }
        if(studio.overlay&&!android.provider.Settings.canDrawOverlays(this))studio.setOverlay(false);
        if(studio.board!=null&&board!=null&&board!=studio.board)ready();
        if(scheduleBackgroundRedraw&&board!=null){scheduleBackgroundRedraw=false;refresh(false);}
        liveStatus();
    }
    void outputs(){
        ArrayList<AudioDeviceInfo> devices=studio.outputs();
        devices.add(0,null);
        String[] names=new String[devices.size()];int selected=0;
        for(int i=0;i<names.length;i++){
            AudioDeviceInfo d=devices.get(i);
            names[i]=d==null?"Авто · по выбору Android":Studio.name(d);
            if(d!=null&&studio.output!=null&&studio.output.getId()==d.getId())selected=i;
        }
        new AlertDialog.Builder(this).setTitle("Выход для эффектов")
            .setSingleChoiceItems(names,selected,(dialog,n)->{
                studio.route(devices.get(n));dialog.dismiss();
                info("Выбрано: "+studio.routeName());
            }).setNegativeButton("Отмена",null).show();
    }
    void controls(){
        LinearLayout form=box(true);pad(form,18,8);
        TextView out=button("Выход  ·  "+studio.routeName(),14,FG,SEL,()->{});
        out.setSingleLine(true);out.setEllipsize(TextUtils.TruncateAt.END);pad(out,10,0);
        add(form,out,MATCH,48,0);
        CheckBox bgSwitch=new CheckBox(this);
        bgSwitch.setText("Фоновое воспроизведение");bgSwitch.setTextSize(15);
        bgSwitch.setTextColor(FG);bgSwitch.setChecked(studio.background);
        add(form,bgSwitch,MATCH,WRAP,0);
        CheckBox overlap=new CheckBox(this);
        overlap.setText("Наложение звуков");overlap.setTextColor(FG);overlap.setTextSize(15);
        overlap.setChecked(board.multi);add(form,overlap,MATCH,WRAP,0);
        overlap.setOnCheckedChangeListener((v,on)->{
            board.multi=on;if(!on)mixer.stopAll();levels();schedule();
        });
        CheckBox normalize=new CheckBox(this);
        normalize.setText("Выравнивание громкости");normalize.setTextColor(FG);normalize.setTextSize(15);
        normalize.setChecked(board.normalize);add(form,normalize,MATCH,WRAP,0);
        normalize.setOnCheckedChangeListener((v,on)->{board.normalize=on;levels();schedule();});
        TextView note=label("Звуки продолжат играть при сворачивании. С открытой панелью фон работает автоматически.",13,SUB,false);
        add(form,note,MATCH,WRAP,0);
        add(form,new Space(this),1,14,0);
        TextView tip=label("Выбор относится к звукам панели. Во время звонка Android может ограничить доступные выходы.",13,SUB,false);
        pad(tip,0,10);add(form,tip,MATCH,WRAP,0);
        ScrollView scroll=new ScrollView(this);scroll.addView(form);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Звук и фон").setView(scroll).setPositiveButton("Готово",null).create();
        out.setOnClickListener(v->{dialog.dismiss();outputs();});
        bgSwitch.setOnCheckedChangeListener((v,on)->{
            if(!on&&studio.overlay)info("Панель скрыта. Фоновое воспроизведение выключено.");
            studio.setBackground(on);if(on)notifyPermission();
        });
        dialog.show();
    }

    Board board;Mixer mixer;Importer importer;
    ListView list;
    BaseAdapter adapter;
    EditText query;
    LinearLayout root,filters;
    TextView volText,stop,orderDone,summary;
    SeekBar volume;
    int tab=0;
    boolean sorting=false,readOnly=false,loading=false;
    String category="";
    Consumer<Uri> picked;
    float density;
    int dp(int d){return Math.round(d*density);}
    LinearLayout box(boolean vertical){
        LinearLayout l=new LinearLayout(this);
        l.setOrientation(vertical?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        l.setGravity(vertical?Gravity.CENTER_HORIZONTAL:Gravity.CENTER_VERTICAL);
        return l;
    }
    void add(LinearLayout l,View v,int width,int height,float weight){
        l.addView(v,new LinearLayout.LayoutParams(width>0?dp(width):width,height>0?dp(height):height,weight));
    }
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    GradientDrawable bg(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    TextView label(String t,int size,int color,boolean bold){
        TextView v=new TextView(this);v.setText(t);v.setTextSize(size);v.setTextColor(color);
        if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        v.setGravity(Gravity.CENTER_VERTICAL);return v;
    }
    void action(View v,String desc,Runnable run){
        v.setContentDescription(desc);v.setOnClickListener(x->run.run());
        v.setFocusable(true);
        v.setForeground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33ffffff),null,bg(Color.WHITE,12)));
    }
    TextView button(String title,int size,int color,int fill,Runnable r){
        TextView v=label(title,size,color,true);v.setGravity(Gravity.CENTER);
        if(fill!=0)v.setBackground(bg(fill,12));
        action(v,title,r);return v;
    }
    void info(String s){if(!isDestroyed())Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    void openLink(String url){
        try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}catch(Exception e){info("Нет приложения для ссылки");}
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        ui=getPreferences(0);
        mode=ui.getInt("mode",1);expanded=ui.getBoolean("categories",false);
        studio=(Studio)getApplication();studio.panel=this;io=studio.io;touch=new TouchControls(studio);
        density=getResources().getDisplayMetrics().density;
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        FrameLayout screen=new FrameLayout(this);screen.setBackgroundColor(BG);
        if(Build.VERSION.SDK_INT>=30){
            getWindow().setDecorFitsSystemWindows(false);
            screen.setOnApplyWindowInsetsListener((v,in)->{
                Insets s=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                v.setPadding(s.left,s.top,s.right,s.bottom);return WindowInsets.CONSUMED;
            });
        }
        root=box(true);screen.addView(root,new FrameLayout.LayoutParams(MATCH,MATCH));
        setContentView(screen);
        TextView wait=label(studio.appName+"   •   Открываем звуки…",17,LITE,true);wait.setGravity(Gravity.CENTER);
        add(root,wait,MATCH,MATCH,0);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::back);
        importer=new Importer(this);
        if(studio.board!=null){ready();return;}
        io.execute(()->{
            try{
                Board data;
                try{data=Board.load(this);}
                catch(Exception invalid){data=Board.defaults(this);readOnly=true;}
                final Board loaded=data;
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    if(studio.board==null){studio.board=loaded;studio.readOnly=readOnly;}
                    ready();
                });
            }catch(OutOfMemoryError e){runOnUiThread(()->wait.setText("Мало памяти для библиотеки. Освободите память и откройте приложение снова."));}
            catch(Exception e){runOnUiThread(()->wait.setText("Ошибка чтения библиотеки. Откройте приложение заново."));}
        });
    }
    // Simple density-independent line icons for navigation and the toolbar.
    class Glyph extends View{
        int fig;int ink=SUB;
        Glyph(int f){super(Panel.this);fig=f;}
        protected void onDraw(Canvas c){
            super.onDraw(c);c.save();float k=Math.min(getWidth(),getHeight())/24f;
            c.translate(getWidth()/2f-12*k,getHeight()/2f-12*k);c.scale(k,k);
            Paint p=new Paint(1);p.setColor(ink);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.9f);
            p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
            Path path=new Path();
            switch(fig){
            case 0: for(int x:new int[]{3,14})for(int y:new int[]{3,14})c.drawRoundRect(x,y,x+7,y+7,1,1,p);break;
            case 1: path.moveTo(14,2);path.lineTo(4,14);path.lineTo(11,14);path.lineTo(10,22);path.lineTo(20,9);path.lineTo(13,9);path.close();c.drawPath(path,p);break;
            case 2:c.drawCircle(6,18,3,p);c.drawCircle(17,15,3,p);c.drawLines(new float[]{9,18,9,6,9,6,20,3,20,3,20,15,9,10,20,7},p);break;
            case 3:path.moveTo(2,5);path.lineTo(9,5);path.lineTo(12,8);path.lineTo(22,8);path.lineTo(22,20);path.lineTo(2,20);path.close();c.drawPath(path,p);break;
            case 4:for(int i=0;i<10;i++){double a=i*Math.PI/5-Math.PI/2;float n=i%2==0?10:4.7f;float x=12+n*(float)Math.cos(a),y=12+n*(float)Math.sin(a);if(i==0)path.moveTo(x,y);else path.lineTo(x,y);}path.close();c.drawPath(path,p);break;
            case 5:c.drawCircle(10,10,7,p);c.drawLine(15,15,21,21,p);break;
            case 6:c.drawLine(4,12,20,12,p);c.drawLine(12,4,12,20,p);break;
            case 7:c.drawCircle(9,7,2.5f,p);c.drawCircle(16,17,2.5f,p);c.drawLines(new float[]{3,7,6,7,12,7,21,7,3,17,13,17,19,17,21,17},p);break;
            case 9:c.drawRoundRect(2,3,22,20,3,3,p);p.setStyle(Paint.Style.FILL);c.drawRoundRect(10,10,19,17,1,1,p);break;
            case 10:c.drawLines(new float[]{3,6,21,6,6,12,18,12,9,18,15,18},p);break;
            case 13:path.moveTo(5,9);path.lineTo(12,16);path.lineTo(19,9);c.drawPath(path,p);break;
            case 12:p.setStyle(Paint.Style.FILL);for(int x=5;x<=19;x+=7)c.drawCircle(x,12,2,p);break;
            case 11:for(int x=3;x<=17;x+=7)for(int y=3;y<=17;y+=7)c.drawRoundRect(x,y,x+4,y+4,1,1,p);break;
            case 8:path.moveTo(2,9);path.lineTo(6,9);path.lineTo(11,5);path.lineTo(11,19);path.lineTo(6,15);path.lineTo(2,15);path.close();c.drawPath(path,p);c.drawArc(8,7,17,17,-50,100,false,p);c.drawArc(4,3,21,21,-45,90,false,p);break;
            }
            c.restore();
        }
    }
    View tool(LinearLayout bar,int n,String name,Runnable r){
        LinearLayout l=box(true);l.setGravity(Gravity.CENTER);
        Glyph g=new Glyph(n);g.ink=FG;add(l,g,21,21,0);
        l.setBackground(bg(n==6?ACC:CARD,13));action(l,name,r);
        add(bar,new Space(this),4,1,0);add(bar,l,40,40,0);return l;
    }
    void build(){
        root.removeAllViews();LinearLayout bar=box(false);pad(bar,10,4);
        ImageView logo=new ImageView(this);logo.setImageResource(getResources().getIdentifier("ctrlra","drawable",getPackageName()));
        LinearLayout brand=box(false);
        action(brand,"CTRL_RA · Медиаресурсы и поддержка",this::media);
        brand.setScreenReaderFocusable(true);
        add(brand,logo,30,30,0);
        TextView title=label(studio.appName.replace(" ","\n"),16,FG,true);
        title.setMaxLines(2);title.setAutoSizeTextTypeUniformWithConfiguration(9,16,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        title.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);title.setPadding(dp(6),0,0,0);
        title.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            String text=r-l<dp(196)?studio.appName.replace(" ","\n"):studio.appName;
            if(!text.contentEquals(title.getText()))title.setText(text);
        });
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        add(brand,title,0,40,1);
        Glyph down=new Glyph(13);add(brand,down,14,18,0);
        add(bar,brand,0,40,1);
        tool(bar,5,"Поиск",this::search);
        floatButton=tool(bar,9,"Поверх окон",this::floating);
        tool(bar,7,"Настройки и библиотека",this::settings);
        tool(bar,6,"Добавить звук",()->edit(null));
        add(root,bar,MATCH,WRAP,0);
        query=new EditText(this);query.setHint("Поиск звуков");query.setSingleLine(true);query.setTextSize(15);
        pad(query,18,4);query.setVisibility(View.GONE);
        query.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){if(list!=null)refresh(true);}
            public void afterTextChanged(Editable s){}
        });add(root,query,MATCH,46,0);
        LinearLayout audio=box(false);pad(audio,6,0);
        viewButton=tool(audio,0,"Вид библиотеки",this::chooseView);
        filterButton=tool(audio,10,"Категории",this::toggleFilters);
        quickButton=tool(audio,12,"Быстрые действия и наборы",()->menu().quick());
        volume=new SeekBar(this);volume.setMax(100);
        volume.setContentDescription("Общая громкость");volume.setProgressTintList(android.content.res.ColorStateList.valueOf(0xff939eff));
        add(audio,volume,0,40,1);
        volText=label("",13,FG,false);add(audio,volText,40,40,0);
        stop=button("■ Стоп",13,FG,RED,()->{touch.reset();TouchControls.feedback(studio,stop);mixer.stopAll();});stop.setContentDescription("Стоп все");stop.setSingleLine(true);stop.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,android.util.TypedValue.COMPLEX_UNIT_SP);add(audio,stop,68,36,0);
        audio.setPadding(dp(6),0,dp(10),dp(2));add(root,audio,MATCH,42,0);
        volume.setProgress(Math.round(board.master*100));volText.setText(volume.getProgress()+"%");
        volume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int i,boolean user){
                volText.setText(i+"%");if(user){board.master=i/100f;levels();schedule();}
            }
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){schedule();}
        });
        strip=new HorizontalScrollView(this);strip.setHorizontalScrollBarEnabled(false);
        filters=box(false);pad(filters,10,3);strip.addView(filters);add(root,strip,MATCH,43,0);
        orderDone=button("Перетащите карточку   ·   Готово ✓",13,FG,ACC,()->{sorting=false;refresh(false);});
        add(root,orderDone,MATCH,44,0);
        list=new ListView(this){
            final TouchControls.Swipe detector=new TouchControls.Swipe();
            @Override public boolean dispatchTouchEvent(MotionEvent event){
                if(!sorting&&studio.gestures.getInt("swipe",0)!=3&&detector.take(this,event,Panel.this::swipe,()->{
                    MotionEvent cancel=MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);super.dispatchTouchEvent(cancel);cancel.recycle();
                }))return true;
                return super.dispatchTouchEvent(event);
            }
        };list.setDivider(null);list.setSelector(new ColorDrawable(Color.TRANSPARENT));list.setCacheColorHint(Color.TRANSPARENT);
        order=new CardOrder(this,list);
        list.setItemsCanFocus(true);list.setClipToPadding(false);pad(list,8,2);
        list.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l!=or-ol&&columns!=columnCount())list.post(()->refresh(true));
        });
        adapter=new BaseAdapter(){
            public int getCount(){return rows.size();}
            public Object getItem(int i){return rows.get(i);}
            public long getItemId(int i){return i;}
            public boolean isEnabled(int i){return activeSet!=null||!(rows.get(i) instanceof String);}
            public View getView(int i,View unused,ViewGroup parent){
                Object row=rows.get(i);
                if(row instanceof Clip)return tile((Clip)row);
                if(row instanceof Clip[])return gridRow((Clip[])row);
                TextView text=label(row.toString()+(activeSet==null?"":"   ⋯"),13,activeSet==null?SUB:LITE,true);pad(text,3,6);
                if(activeSet!=null)action(text,"Управление набором "+activeSet.name,()->menu().manage(activeSet));
                return text;
            }
        };
        list.setAdapter(adapter);add(root,list,MATCH,0,1);
        summary=label("",13,LITE,true);pad(summary,12,3);summary.setBackgroundColor(SEL);summary.setSingleLine(true);
        summary.setEllipsize(TextUtils.TruncateAt.END);add(root,summary,MATCH,28,0);
        LinearLayout bot=box(false);pad(bot,5,3);bot.setBackgroundColor(0xff20212a);
        for(int i=0;i<tabs.length;i++){
            int idx=i;LinearLayout cell=box(true);cell.setGravity(Gravity.CENTER);
            Glyph g=new Glyph(i);add(cell,g,19,19,0);
            TextView t=label(i==2?"Сервер":tabs[i],10,SUB,true);t.setMaxLines(i==2?2:1);t.setGravity(Gravity.CENTER);t.setAutoSizeTextTypeUniformWithConfiguration(8,11,1,android.util.TypedValue.COMPLEX_UNIT_SP);add(cell,t,MATCH,19,0);
            action(cell,tabs[i],()->navigate(idx));if(i==1){
                cell.setOnLongClickListener(v->{shortcuts().quick();return true;});
                cell.setContentDescription("Частые · удерживайте для быстрых слотов");
            }
            nav[i]=cell;add(bot,cell,0,44,i==4?1.25f:1f);
        }
        add(root,bot,MATCH,WRAP,0);
        refresh(true);
    }
    void levels(){mixer.level(board.master,board.normalize,board.multi);}
    void search(){
        if(query.getVisibility()==View.VISIBLE){hideSearch();return;}
        query.setVisibility(View.VISIBLE);query.requestFocus();
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(query,InputMethodManager.SHOW_IMPLICIT);
    }
    void hideSearch(){
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(query.getWindowToken(),0);
        query.setVisibility(View.GONE);if(query.length()>0)query.setText("");
    }
    void navigate(int n){touch.reset();activeSet=null;tab=n;category="";sorting=false;hideSearch();refresh(true);}
    void chip(String title,boolean on,Runnable run){
        TextView t=button(title,13,on?FG:SUB,on?SEL:CARD,run);pad(t,14,2);
        add(filters,t,WRAP,37,0);add(filters,new Space(this),7,1,0);
    }
    void refresh(boolean top){
        if(board==null||list==null)return;
        if(activeSet!=null&&!board.library.sets.contains(activeSet))activeSet=null;
        if(!sorting)order.reset();
        columns=columnCount();
        volText.setVisibility(getResources().getConfiguration().screenWidthDp<340?View.GONE:View.VISIBLE);
        quickButton.setBackground(bg(activeSet==null?CARD:SEL,10));
        strip.setVisibility(expanded?View.VISIBLE:View.GONE);
        filterButton.setBackground(bg(expanded||!category.isEmpty()?SEL:CARD,10));
        filterButton.setContentDescription(category.isEmpty()?"Категории":"Категория · "+category);
        Glyph icon=(Glyph)((LinearLayout)viewButton).getChildAt(0);
        icon.fig=mode==0?2:mode==1?0:11;icon.invalidate();
        viewButton.setContentDescription("Вид библиотеки · "+modes[mode]);
        filters.removeAllViews();
        chip("Наборы…",activeSet!=null,()->menu().sets());
        if(activeSet!=null&&!studio.editLocked())chip("Изменить набор",false,()->menu().manage(activeSet));
        chip("Все категории",category.isEmpty(),()->{category="";refresh(true);});
        for(String name:board.categories)chip(name,name.equals(category),()->{category=name;refresh(true);});
        if(!studio.editLocked())chip("Категории ＋",false,this::categories);
        for(int i=0;i<nav.length;i++){
            boolean on=activeSet==null&&tab==i;
            nav[i].setBackground(bg(on?SEL:0,13));nav[i].setSelected(on);
            Glyph g=(Glyph)nav[i].getChildAt(0);g.ink=on?LITE:SUB;g.invalidate();
            ((TextView)nav[i].getChildAt(1)).setTextColor(on?LITE:SUB);
        }
        orderDone.setVisibility(sorting?View.VISIBLE:View.GONE);
        String q=query.getText().toString().trim().toLowerCase(Locale.ROOT);
        ArrayList<Clip> found=new ArrayList<>();
        for(Clip c:board.clips)if((category.isEmpty()||category.equals(c.category))&&c.name.toLowerCase(Locale.ROOT).contains(q))found.add(c);
        rows.clear();
        if(activeSet!=null){
            ArrayList<Clip> subset=SoundLibrary.resolve(found,activeSet.ids);
            String title="Набор · "+activeSet.name;
            if(subset.isEmpty())rows.add(title+(activeSet.ids.isEmpty()?"  ·  Выбрать звуки":"  ·  Нет совпадений"));
            else group(title,subset);
        }else if(tab==1||tab==4){
            if(tab==1){
                Pads.topSix(found);
            }else found.removeIf(c->!c.favorite);
            group(tab==1?"Часто используемые":"Избранное",found);
        }else{
            ArrayList<Clip> pins=new ArrayList<>();
            for(Clip c:found)if(c.pinned&&(tab==0||c.section.equals(groups[tab-2])))pins.add(c);
            group("Закреплено",pins);
            found.removeIf(c->c.pinned);
            for(int n=0;n<groups.length;n++)if(tab==0||tab==n+2){
                ArrayList<Clip> subset=new ArrayList<>();
                for(Clip c:found)if(c.section.equals(groups[n]))subset.add(c);
                group(labels[n],subset);
            }
        }
        if(rows.isEmpty())rows.add(tab==3?"Добавьте звук кнопкой ＋":tab==4?"Добавьте звуки звёздочкой":"Нет подходящих звуков");
        adapter.notifyDataSetChanged();if(top)list.setSelection(0);now();
    }
    void group(String title,List<Clip> sounds){
        if(sounds.isEmpty())return;
        rows.add(title+"   ·   "+sounds.size()+(category.isEmpty()?"":"   /   "+category));
        if(columns==1)rows.addAll(sounds);
        else for(int i=0;i<sounds.size();i+=columns)
            rows.add(sounds.subList(i,Math.min(i+columns,sounds.size())).toArray(new Clip[0]));
    }
    void now(){
        int n=mixer.total();stop.setAlpha(n>0?1f:.45f);stop.setEnabled(n>0);
        summary.setVisibility(n>0?View.VISIBLE:View.GONE);
        if(n>0){
            StringBuilder desc=new StringBuilder("Играет: "+n+(mixer.actual.isEmpty()?"":"  ·  "+mixer.actual));
            for(Clip c:board.clips)if(mixer.copies(c)>0)desc.append("  ·  ").append(c.name);
            summary.setText(desc.toString());
        }
    }
    boolean scheduleBackgroundRedraw;
    void mixChanged(){
        if(isDestroyed()||mixer==null||board==null||adapter==null)return;
        if(!visible){scheduleBackgroundRedraw=true;return;}
        if(tab==1&&mixer.total()==0)refresh(false);
        else{adapter.notifyDataSetChanged();now();}
        boolean diff=false;for(Clip c:board.clips){Integer prev=counts.put(c,c.count);if(prev==null||prev!=c.count)diff=true;}
        if(diff)schedule();
    }
    int columnCount(){
        int width=list.getWidth()>0?Math.round(list.getWidth()/density):getResources().getConfiguration().screenWidthDp;
        return Pads.columns(mode,width);
    }
    View gridRow(Clip[] cells){
        LinearLayout row=box(false);
        for(int i=0;i<columns;i++){
            View view;
            if(i<cells.length){
                Clip c=cells[i];
                view=studio.pads.pad(this,c,mixer.copies(c),mode==2,()->touch.tap(list,c,false,null),()->touch.tap(list,c,true,()->clipMenu(c)));
                if(sorting)order.bind(view,c);
            }else view=new Space(this);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,WRAP,1);
            int m=dp(mode==2?2:3);lp.setMargins(m,m,m,m);row.addView(view,lp);
        }
        return row;
    }
    View tile(Clip c){
        int count=mixer.copies(c);
        FrameLayout wrap=new FrameLayout(this);wrap.setPadding(0,0,0,dp(4));
        LinearLayout row=box(false);row.setBackground(bg(count>0?SEL:CARD,15));row.setMinimumHeight(dp(50));pad(row,3,1);
        LinearLayout main=box(false);pad(main,6,3);
        if(c.color!=0){
            View stripe=new View(this);stripe.setBackground(bg(SoundLibrary.colors[c.color],2));
            add(main,stripe,3,30,0);add(main,new Space(this),4,1,0);
        }
        ImageView img=new ImageView(this);img.setBackground(bg(0xff20222a,10));img.setClipToOutline(true);
        Bitmap b=studio.pads.image(c.image);if(b!=null)img.setImageBitmap(b);else img.setImageResource(android.R.drawable.ic_media_play);
        add(main,img,34,34,0);
        LinearLayout text=box(true);text.setGravity(Gravity.CENTER_VERTICAL);text.setPadding(dp(9),0,dp(4),0);
        TextView name=label((c.pinned?"◆  ":"")+c.name,14,FG,true);name.setMaxLines(3);name.setEllipsize(TextUtils.TruncateAt.END);
        add(text,name,MATCH,WRAP,0);
        String extra=(c.loop?"↻  ":"")+(c.speed!=1?c.speed+"×  ":"")+(c.volume!=1?Math.round(c.volume*100)+"%  ":"");
        if(count>0)extra="■  Стоп  "+extra;
        if(!extra.isEmpty())add(text,label(extra,11,LITE,false),MATCH,WRAP,0);
        add(main,text,0,WRAP,1);
        action(main,(count==0?"Проиграть ":"Остановить ")+c.name+(c.color==0?"":" · "+SoundLibrary.colorNames[c.color]+" метка"),()->touch.tap(main,c,false,null));
        main.setOnLongClickListener(v->{touch.tap(v,c,true,()->clipMenu(c));return true;});
        add(row,main,0,MATCH,1);main.setMinimumHeight(dp(48));
        if(sorting){
            order.bind(main,c);
            add(row,button("↑",21,LITE,EDGE,()->shift(c,-1)),46,44,0);add(row,new Space(this),6,1,0);
            add(row,button("↓",21,LITE,EDGE,()->shift(c,1)),46,44,0);
        }else{
            TextView more=button(count>0?"▶ ×"+count:"▶",count>0?12:16,FG,count>0?ACC:0xff41455c,()->{TouchControls.feedback(studio,main);studio.play(c,true);});
            more.setContentDescription("Запустить ещё раз "+c.name+" · "+count);
            add(row,more,54,44,0);
            TextView star=button(c.favorite?"★":"☆",22,c.favorite?0xffffca65:SUB,0,()->{if(blocked())return;c.favorite=!c.favorite;refresh(false);schedule();});
            star.setContentDescription("Избранное · "+c.name);add(row,star,40,44,0);
        }
        wrap.addView(row,new FrameLayout.LayoutParams(MATCH,WRAP));
        if(count>0)studio.pads.progress(wrap,c,4);
        return wrap;
    }
    void shift(Clip c,int dir){
        List<Clip> shown=displayedClips();
        int i=shown.indexOf(c),j=i+dir;
        if(i>=0&&j>=0&&j<shown.size())order.drop(c,shown.get(j));
    }
    void schedule(){
        studio.schedule();
        if(studio.player!=null)studio.player.update();
    }
    void saveNow(){studio.save();}
    @Override protected void onStop(){
        visible=false;
        if(mixer!=null&&!studio.keepPlaying())mixer.stopAll();
        if(importer!=null)importer.pause();
        saveNow();super.onStop();
    }
    @Override protected void onDestroy(){
        tools.detach();
        if(importer!=null)importer.close();
        if(studio.panel==this)studio.panel=null;
        super.onDestroy();
    }
    void back(){
        if(query==null){finish();return;}
        if(query.getVisibility()==View.VISIBLE) hideSearch();
        else if(expanded)toggleFilters();
        else if(sorting){sorting=false;refresh(false);}
        else if(activeSet!=null||!category.isEmpty()||tab!=0)navigate(0);
        else{if(!studio.keepPlaying())mixer.stopAll();moveTaskToBack(true);}
    }
    @Override public void onBackPressed(){back();}
    @Override public boolean onKeyDown(int code,KeyEvent e){
        if(board!=null&&!loading&&query.getVisibility()!=View.VISIBLE&&!e.isAltPressed()&&!e.isCtrlPressed()&&!e.isMetaPressed()){
            if(code==KeyEvent.KEYCODE_ESCAPE){mixer.stopAll();return true;}
            String key=KeyEvent.keyCodeToString(code).replace("KEYCODE_","");
            if(key.matches("[A-Z]"))key="Key"+key;
            else if(key.matches("[0-9]"))key="Digit"+key;
            else if(key.matches("NUMPAD_[0-9]"))key="Numpad"+key.substring(7);
            else if(key.startsWith("NUMPAD_")){
                String op=key.substring(7).toLowerCase(Locale.ROOT);
                if(op.equals("dot"))op="decimal";
                key="Numpad"+Character.toUpperCase(op.charAt(0))+op.substring(1);
            }
            if(e.isShiftPressed())key="Shift+"+key;
            for(Clip c:board.clips)if(c.hotkey.equals(key)){
                if(e.getRepeatCount()==0)studio.play(c,false);
                return true;
            }
        }
        return super.onKeyDown(code,e);
    }
    void edit(Clip c){if(blocked())return;new Editor(this,c,board.categories,category).show();}
    void pickAudio(Consumer<Uri> cb){pick("audio/*",cb);}
    void pickImage(Consumer<Uri> cb){pick("image/*",cb);}
    void pick(String mime,Consumer<Uri> cb){
        picked=cb;choose(PICK,mime);
    }
    void choose(int code,String mime){
        Intent i=new Intent(code==EXPORT?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE).setType(mime);
        if(code==EXPORT)i.putExtra(Intent.EXTRA_TITLE,"CTRL_RA.json");
        try{startActivityForResult(i,code);}
        catch(Exception ex){picked=null;info("Не удалось открыть выбор файлов");}
    }
    void importAudio(Uri u,Consumer<byte[]> cb){importer.audio(u,cb);}
    void importImage(Uri u,Consumer<byte[]> cb){importer.image(u,cb);}
    void share(Clip c){
        io.execute(()->{
            try{
                File dir=ShareProvider.folder(this);dir.mkdirs();
                File[] files=dir.listFiles();
                if(files!=null)for(File f:files)if(System.currentTimeMillis()-f.lastModified()>86400000L)f.delete();
                String key=UUID.randomUUID().toString().replace("-","");
                try(FileOutputStream s=new FileOutputStream(new File(dir,key+".wav"))){s.write(c.exportWav());}
                String name=c.name.replaceAll("[^\\p{L}\\p{N} _.-]","_");
                Uri u=new Uri.Builder().scheme("content").authority(ShareProvider.AUTH).appendPath(key).appendPath(name+".wav").build();
                Intent send=new Intent(Intent.ACTION_SEND).setType("audio/wav").putExtra(Intent.EXTRA_STREAM,u);
                send.setClipData(ClipData.newRawUri(studio.appName,u));send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                runOnUiThread(()->{
                    if(!isDestroyed())try{startActivity(Intent.createChooser(send,"Поделиться WAV"));}
                    catch(Exception ex){info("Не найдено приложение для отправки");}
                });
            }catch(Exception e){runOnUiThread(()->info("Не удалось подготовить запись"));}
        });
    }
    void deleteClip(Clip old){
        if(blocked())return;
        if(!board.clips.contains(old))return;
        studio.checkpoint();
        mixer.stop(old);board.clips.remove(old);board.library.remove(old);counts.remove(old);refresh(false);schedule();
    }
    boolean commit(Clip orig,Clip edited){
        if(blocked())return false;
        int index=board.clips.indexOf(orig);
        if(orig!=null&&index<0){info("Запись уже удалена");return false;}
        if(orig!=null)edited.count=orig.count;
        Board test=board.snapshot();
        if(orig==null)test.clips.add(edited);else test.clips.set(index,edited);
        try{test.validate();}catch(IOException e){info(e.getMessage());return false;}
        if(orig==null)board.clips.add(edited);
        else{studio.checkpoint();mixer.stop(orig);counts.remove(orig);board.clips.set(index,edited);}
        if(activeSet!=null){
            activeSet.include(edited,true);refresh(false);
        }else if(orig!=null&&orig.section.equals(edited.section)&&orig.category.equals(edited.category))refresh(false);
        else navigate(edited.section.equals("custom")?3:2);
        schedule();return true;
    }
    void settings(){
        if(studio.busy){info("Дождитесь завершения операции");return;}
        String[] options={"Звук и фон", "Плавающая панель", "Жесты и управление",
            "Настроить быстрые слоты", "Вид библиотеки · "+modes[mode],
            "Библиотека и наборы", "Резервные копии", "Проверить приложение", "Медиаресурсы CTRL_RA", "Поддержать CTRL_RA"};
        new AlertDialog.Builder(this).setTitle(studio.appName+" · 0.20.1").setItems(options,(d,n)->{
            switch(n){
                case 0:controls();break;
                case 1:floatingSettings();break;
                case 2:shortcuts().gestures();break;
                case 3:shortcuts().slots(null);break;
                case 4:chooseView();break;
                case 5:librarySettings();break;
                case 6:tools.backups();break;
                case 7:tools.diagnostics();break;
                case 8:media();break;
                case 9:donations();break;
            }
        }).show();
    }
    void media(){
        LinearLayout form=box(true);pad(form,16,6);
        ScrollView scroll=new ScrollView(this);scroll.addView(form);
        AlertDialog menu=new AlertDialog.Builder(this).setTitle("CTRL_RA")
            .setView(scroll).setNegativeButton("Закрыть",null).create();
        mediaLink(form,menu,"Сайт","www.ctrl-ra.org",WEBSITE);
        mediaLink(form,menu,"Telegram","t.me/ctrl_ra",TELEGRAM);
        mediaLink(form,menu,"ВКонтакте","vk.ru/ctrl_ra",VK);
        add(form,new Space(this),1,6,0);
        TextView support=button("Как поддержать канал",15,FG,SEL,()->{
            menu.dismiss();donations();
        });
        pad(support,10,10);support.setMinimumHeight(dp(48));add(form,support,MATCH,WRAP,0);
        menu.show();
    }
    private void mediaLink(LinearLayout form,AlertDialog menu,String name,String address,String url){
        LinearLayout row=box(false);pad(row,14,8);row.setBackground(bg(CARD,11));
        LinearLayout text=box(true);
        add(text,label(name,15,FG,true),MATCH,WRAP,0);
        add(text,label(address,13,SUB,false),MATCH,WRAP,0);
        add(row,text,0,WRAP,1);
        add(row,label("↗",19,LITE,false),WRAP,WRAP,0);
        action(row,name+" · "+address,()->{menu.dismiss();openLink(url);});
        row.setMinimumHeight(dp(52));row.setScreenReaderFocusable(true);
        add(form,row,MATCH,WRAP,0);add(form,new Space(this),1,6,0);
    }
    void donations(){
        LinearLayout form=box(true);pad(form,20,6);
        wallet(form,"USDT · TRC20","TREtSobmu6zjQEmEJPHuqCp1upZLcK9mLK");
        wallet(form,"Gram · TON network","UQDD4aCbMQTfxRa8vE5xpVOT9jAXjWPiVR-_nz0SoD0ID9L7");
        add(form,label("Перед переводом сверьте сеть и адрес в кошельке.",13,SUB,false),MATCH,WRAP,0);
        ScrollView scroll=new ScrollView(this);scroll.addView(form);
        new AlertDialog.Builder(this).setTitle("Реквизиты для донатов")
            .setView(scroll).setPositiveButton("Закрыть",null).show();
    }
    private void wallet(LinearLayout form,String network,String address){
        add(form,label(network,16,LITE,true),MATCH,WRAP,0);
        TextView value=label(address,14,FG,false);
        value.setTypeface(Typeface.MONOSPACE);
        value.setTextDirection(View.TEXT_DIRECTION_LTR);
        value.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        value.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        value.setTextIsSelectable(true);pad(value,0,8);add(form,value,MATCH,WRAP,0);
        TextView copy=button("Скопировать адрес",14,FG,SEL,()->{
            try{
                getSystemService(android.content.ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(network,address));
                if(Build.VERSION.SDK_INT<33)info("Адрес скопирован · "+network);
            }catch(RuntimeException denied){info("Выделите адрес и скопируйте вручную");}
        });
        copy.setContentDescription("Скопировать адрес · "+network);
        copy.setMinimumHeight(dp(44));pad(copy,6,6);
        add(form,copy,MATCH,WRAP,0);add(form,new Space(this),1,16,0);
    }
    void librarySettings(){
        String[] items={"Мои наборы","История запусков","Изменить порядок звуков","Управление категориями"};
        new AlertDialog.Builder(this).setTitle("Библиотека и наборы").setItems(items,(d,n)->{
            switch(n){
                case 0:menu().sets();break;
                case 1:menu().history();break;
                case 2:startOrdering();break;
                case 3:if(!blocked())categories();break;
            }
        }).show();
    }
    void categories(){
        ArrayList<String> items=new ArrayList<>(board.categories);items.add(0,"＋  Новая категория");
        new AlertDialog.Builder(this).setTitle("Категории").setItems(items.toArray(new String[0]),
            (dialog,i)->categoryForm(i==0?null:items.get(i))).show();
    }
    void categoryForm(String old){
        EditText name=new EditText(this);name.setSingleLine(true);name.setHint("Название");
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(40)});
        if(old!=null)name.setText(old);name.selectAll();
        AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle(old==null?"Новая категория":"Изменить категорию")
            .setView(name).setPositiveButton("Сохранить",null).setNegativeButton("Отмена",null);
        if(old!=null)b.setNeutralButton("Удалить",(d,k)->new AlertDialog.Builder(this)
            .setMessage("Удалить категорию «"+old+"»? Звуки останутся в библиотеке.")
            .setPositiveButton("Удалить",(q,w)->replaceCategory(old,"")).setNegativeButton("Отмена",null).show());
        AlertDialog a=b.show();a.getButton(-1).setOnClickListener(v->{
            String next=name.getText().toString().trim();
            if(next.isEmpty()){name.setError("Введите название");return;}
            if(old==null&&board.categories.size()>=50){name.setError("Максимум 50 категорий");return;}
            for(String s:board.categories)if(!s.equals(old)&&s.equalsIgnoreCase(next)){name.setError("Название уже занято");return;}
            replaceCategory(old,next);a.dismiss();
        });
    }
    void replaceCategory(String old,String next){
        if(blocked())return;
        if(old!=null&&next.isEmpty())studio.checkpoint();
        if(old==null)board.categories.add(next);
        else{
            if(next.isEmpty())board.categories.remove(old);else board.categories.set(board.categories.indexOf(old),next);
            for(Clip c:board.clips)if(old.equals(c.category))c.category=next;
            if(old.equals(category))category=next;
        }
        refresh(true);schedule();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        Consumer<Uri> cb=picked;picked=null;
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri u=data.getData();
        if(!"content".equals(u.getScheme())||ShareProvider.AUTH.equals(u.getAuthority())){info("Выберите файл на устройстве");return;}
        if(board==null||request==PICK&&cb==null){info("Повторите выбор файла");return;}
        if(request==PICK)cb.accept(u);
        else if(request==EXPORT)tools.export(u);
        else if(request==IMPORT)tools.preview(u);
    }
}
