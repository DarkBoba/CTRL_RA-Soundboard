package com.ctrlra.soundboard.plus;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.AudioManager;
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
    static final String DISCORD="https://discord.com/channels/1037472336133230702", TELEGRAM="https://t.me/ctrl_ra";
    static final int MATCH=-1,WRAP=-2,PICK=20,EXPORT=21,IMPORT=22;
    static final String[] tabs={"Все","Частые","Звуки сервера CTRL_RA","Мои","Избранное"};
    static final String[] groups={"server","custom"};
    static final String[] labels={"Звуки сервера CTRL_RA","Мои звуки"};
    final Handler handler=new Handler(Looper.getMainLooper());
    final ExecutorService io=Executors.newSingleThreadExecutor();
    final List<Object> rows=new ArrayList<>();
    final Map<Clip,Integer> counts=new IdentityHashMap<>();
    final Map<byte[],Bitmap> art=new WeakHashMap<>();
    final LinearLayout[] nav=new LinearLayout[tabs.length];
    final Runnable saveLater=()->saveNow();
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
        TextView wait=label("CTRL_RA Soundboard   •   Открываем звуки…",17,LITE,true);wait.setGravity(Gravity.CENTER);
        add(root,wait,MATCH,MATCH,0);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::back);
        importer=new Importer(this);
        io.execute(()->{
            try{
                Board data;
                try{data=Board.load(this);}
                catch(Exception invalid){data=Board.defaults(this);readOnly=true;}
                final Board loaded=data;
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    board=loaded;mixer=new Mixer(this::mixChanged,msg->runOnUiThread(()->info(msg)));
                    mixer.level(board.master,board.normalize,board.multi);
                    build();if(readOnly)info("Копия повреждена. Открыта исходная библиотека без автосохранения.");
                });
            }catch(Exception e){runOnUiThread(()->wait.setText("Ошибка чтения библиотеки. Откройте приложение заново."));}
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
            case 8:path.moveTo(2,9);path.lineTo(6,9);path.lineTo(11,5);path.lineTo(11,19);path.lineTo(6,15);path.lineTo(2,15);path.close();c.drawPath(path,p);c.drawArc(8,7,17,17,-50,100,false,p);c.drawArc(4,3,21,21,-45,90,false,p);break;
            }
            c.restore();
        }
    }
    void tool(LinearLayout bar,int n,String name,Runnable r){
        LinearLayout l=box(true);l.setGravity(Gravity.CENTER);
        Glyph g=new Glyph(n);g.ink=FG;add(l,g,21,21,0);
        l.setBackground(bg(n==6?ACC:CARD,13));action(l,name,r);
        add(bar,new Space(this),6,1,0);add(bar,l,42,42,0);
    }
    void build(){
        root.removeAllViews();LinearLayout bar=box(false);pad(bar,12,8);
        ImageView logo=new ImageView(this);logo.setImageResource(getResources().getIdentifier("ctrlra","drawable",getPackageName()));
        action(logo,"Открыть сервер в Discord",()->openLink(DISCORD));add(bar,logo,39,39,0);
        TextView title=label("CTRL_RA\nSoundboard",16,FG,true);title.setMaxLines(2);title.setAutoSizeTextTypeUniformWithConfiguration(9,16,1,android.util.TypedValue.COMPLEX_UNIT_SP);pad(title,8,0);
        action(title,"Открыть сервер CTRL_RA",()->openLink(DISCORD));add(bar,title,0,44,1);
        tool(bar,5,"Поиск",this::search);tool(bar,6,"Добавить звук",()->edit(null));tool(bar,7,"Настройки и библиотека",this::settings);
        add(root,bar,MATCH,WRAP,0);
        query=new EditText(this);query.setHint("Поиск звуков");query.setSingleLine(true);query.setTextSize(15);
        pad(query,18,4);query.setVisibility(View.GONE);
        query.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){if(list!=null)refresh(true);}
            public void afterTextChanged(Editable s){}
        });add(root,query,MATCH,46,0);
        LinearLayout audio=box(false);pad(audio,12,6);audio.setBackground(bg(CARD,14));
        Glyph speaker=new Glyph(8);add(audio,speaker,21,21,0);
        volume=new SeekBar(this);volume.setMax(100);
        volume.setContentDescription("Общая громкость");volume.setProgressTintList(android.content.res.ColorStateList.valueOf(0xff939eff));
        add(audio,volume,0,42,1);
        volText=label("",13,FG,false);add(audio,volText,46,40,0);
        stop=button("■  Стоп все",13,FG,RED,()->mixer.stopAll());add(audio,stop,99,42,0);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(MATCH,WRAP);
        p.setMargins(dp(12),0,dp(12),0);root.addView(audio,p);
        volume.setProgress(Math.round(board.master*100));volText.setText(volume.getProgress()+"%");
        volume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int i,boolean user){
                volText.setText(i+"%");if(user){board.master=i/100f;levels();schedule();}
            }
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){schedule();}
        });
        HorizontalScrollView strip=new HorizontalScrollView(this);strip.setHorizontalScrollBarEnabled(false);
        filters=box(false);pad(filters,12,6);strip.addView(filters);add(root,strip,MATCH,49,0);
        orderDone=button("Готово",14,FG,ACC,()->{sorting=false;refresh(false);});
        add(root,orderDone,MATCH,44,0);
        list=new ListView(this);list.setDivider(null);list.setSelector(new ColorDrawable(Color.TRANSPARENT));list.setCacheColorHint(Color.TRANSPARENT);
        list.setItemsCanFocus(true);list.setClipToPadding(false);pad(list,12,2);
        adapter=new BaseAdapter(){
            public int getCount(){return rows.size();}
            public Object getItem(int i){return rows.get(i);}
            public long getItemId(int i){return i;}
            public boolean isEnabled(int i){return rows.get(i) instanceof Clip;}
            public View getView(int i,View unused,ViewGroup parent){
                Object row=rows.get(i);
                if(row instanceof Clip)return tile((Clip)row);
                TextView text=label(row.toString(),15,FG,true);pad(text,1,10);return text;
            }
        };
        list.setAdapter(adapter);add(root,list,MATCH,0,1);
        summary=label("",13,LITE,true);pad(summary,14,7);summary.setBackgroundColor(SEL);summary.setSingleLine(true);
        summary.setEllipsize(TextUtils.TruncateAt.END);add(root,summary,MATCH,36,0);
        LinearLayout bot=box(false);pad(bot,5,6);bot.setBackgroundColor(0xff20212a);
        for(int i=0;i<tabs.length;i++){
            int idx=i;LinearLayout cell=box(true);cell.setGravity(Gravity.CENTER);
            Glyph g=new Glyph(i);add(cell,g,21,21,0);
            TextView t=label(tabs[i],10,SUB,true);t.setMaxLines(i==2?2:1);t.setGravity(Gravity.CENTER);t.setAutoSizeTextTypeUniformWithConfiguration(8,11,1,android.util.TypedValue.COMPLEX_UNIT_SP);add(cell,t,MATCH,30,0);
            action(cell,tabs[i],()->navigate(idx));nav[i]=cell;add(bot,cell,0,57,i==2?1.66f:i==4?1.35f:1f);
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
    void navigate(int n){tab=n;category="";sorting=false;hideSearch();refresh(true);}
    void chip(String title,boolean on,Runnable run){
        TextView t=button(title,13,on?FG:SUB,on?SEL:CARD,run);pad(t,14,2);
        add(filters,t,WRAP,37,0);add(filters,new Space(this),7,1,0);
    }
    void refresh(boolean top){
        if(board==null||list==null)return;
        filters.removeAllViews();
        chip("Все категории",category.isEmpty(),()->{category="";refresh(true);});
        for(String name:board.categories)chip(name,name.equals(category),()->{category=name;refresh(true);});
        chip("Категории ＋",false,this::categories);
        for(int i=0;i<nav.length;i++){
            boolean on=tab==i;
            nav[i].setBackground(bg(on?SEL:0,13));nav[i].setSelected(on);
            Glyph g=(Glyph)nav[i].getChildAt(0);g.ink=on?LITE:SUB;g.invalidate();
            ((TextView)nav[i].getChildAt(1)).setTextColor(on?LITE:SUB);
        }
        orderDone.setVisibility(sorting?View.VISIBLE:View.GONE);
        String q=query.getText().toString().trim().toLowerCase(Locale.ROOT);
        ArrayList<Clip> found=new ArrayList<>();
        for(Clip c:board.clips)if((category.isEmpty()||category.equals(c.category))&&c.name.toLowerCase(Locale.ROOT).contains(q))found.add(c);
        rows.clear();
        if(tab==1||tab==4){
            if(tab==1){
                Collections.sort(found,(a,b)->Integer.compare(b.count,a.count));
                if(found.size()>6)found.subList(6,found.size()).clear();
            }else found.removeIf(c->!c.favorite);
            group(tab==1?"Часто используемые":"Избранное",found);
        }else for(int n=0;n<groups.length;n++)if(tab==0||tab==n+2){
            ArrayList<Clip> subset=new ArrayList<>();
            for(Clip c:found)if(c.section.equals(groups[n]))subset.add(c);
            group(labels[n],subset);
        }
        if(rows.isEmpty())rows.add(tab==3?"Добавьте звук кнопкой ＋":tab==4?"Добавьте звуки звёздочкой":"Нет подходящих звуков");
        adapter.notifyDataSetChanged();if(top)list.setSelection(0);now();
    }
    void group(String title,List<Clip> sounds){
        if(sounds.isEmpty())return;
        rows.add(title+"   ·   "+sounds.size());rows.addAll(sounds);
    }
    void now(){
        int n=mixer.total();stop.setAlpha(n>0?1f:.45f);stop.setEnabled(n>0);
        summary.setVisibility(n>0?View.VISIBLE:View.GONE);
        if(n>0){
            StringBuilder desc=new StringBuilder("Играет: "+n);
            for(Clip c:board.clips)if(mixer.copies(c)>0)desc.append("  ·  ").append(c.name);
            summary.setText(desc.toString());
        }
    }
    void mixChanged(){
        if(isDestroyed()||mixer==null||board==null||adapter==null)return;
        if(tab==1&&mixer.total()==0)refresh(false);
        else{adapter.notifyDataSetChanged();now();}
        boolean diff=false;for(Clip c:board.clips){Integer prev=counts.put(c,c.count);if(prev==null||prev!=c.count)diff=true;}
        if(diff)schedule();
    }
    Bitmap bitmap(byte[] bytes){
        if(bytes==null||bytes.length==0)return null;
        Bitmap b=art.get(bytes);
        if(b==null){BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);opt.inJustDecodeBounds=false;opt.inSampleSize=Math.max(1,Math.max(opt.outWidth,opt.outHeight)/112);b=BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);if(b!=null)art.put(bytes,b);}
        return b;
    }
    View tile(Clip c){
        int count=mixer.copies(c);
        FrameLayout wrap=new FrameLayout(this);wrap.setPadding(0,0,0,dp(7));
        LinearLayout row=box(false);row.setBackground(bg(count>0?SEL:CARD,15));row.setMinimumHeight(dp(68));pad(row,3,4);
        LinearLayout main=box(false);pad(main,6,5);
        ImageView img=new ImageView(this);img.setBackground(bg(0xff20222a,10));img.setClipToOutline(true);
        Bitmap b=bitmap(c.image);if(b!=null)img.setImageBitmap(b);else img.setImageResource(android.R.drawable.ic_media_play);
        add(main,img,38,38,0);
        LinearLayout text=box(true);text.setGravity(Gravity.CENTER_VERTICAL);text.setPadding(dp(9),0,dp(4),0);
        TextView name=label(c.name,14,FG,true);name.setMaxLines(3);name.setEllipsize(TextUtils.TruncateAt.END);
        add(text,name,MATCH,WRAP,0);
        String extra=(c.loop?"↻  ":"")+(c.speed!=1?c.speed+"×  ":"")+(c.volume!=1?Math.round(c.volume*100)+"%  ":"");
        if(count>0)extra="■  Стоп  "+extra;
        if(!extra.isEmpty())add(text,label(extra,11,LITE,false),MATCH,WRAP,0);
        add(main,text,0,WRAP,1);
        action(main,(count==0?"Проиграть ":"Остановить ")+c.name,()->mixer.play(c,false));
        main.setOnLongClickListener(v->{edit(c);return true;});
        add(row,main,0,MATCH,1);main.setMinimumHeight(dp(56));
        if(sorting){
            add(row,button("↑",21,LITE,EDGE,()->shift(c,-1)),46,44,0);add(row,new Space(this),6,1,0);
            add(row,button("↓",21,LITE,EDGE,()->shift(c,1)),46,44,0);
        }else{
            TextView more=button(count>0?"▶ ×"+count:"▶",count>0?12:16,FG,count>0?ACC:0xff41455c,()->mixer.play(c,true));
            more.setContentDescription("Запустить ещё раз "+c.name+" · "+count);
            add(row,more,54,44,0);
            TextView star=button(c.favorite?"★":"☆",22,c.favorite?0xffffca65:SUB,0,()->{c.favorite=!c.favorite;refresh(false);schedule();});
            star.setContentDescription("Избранное · "+c.name);add(row,star,39,50,0);
            TextView dots=button("⋮",23,SUB,0,()->edit(c));dots.setContentDescription("Изменить "+c.name);add(row,dots,33,50,0);
        }
        wrap.addView(row,new FrameLayout.LayoutParams(MATCH,WRAP));return wrap;
    }
    void shift(Clip c,int dir){
        int i=board.clips.indexOf(c);
        for(int j=i+dir;j>=0&&j<board.clips.size();j+=dir){
            Clip other=board.clips.get(j);
            if(other.section.equals(c.section)&&rows.contains(other)){Collections.swap(board.clips,i,j);refresh(false);schedule();return;}
        }
    }
    void schedule(){handler.removeCallbacks(saveLater);handler.postDelayed(saveLater,260);}
    void saveNow(){
        handler.removeCallbacks(saveLater);
        if(board==null||readOnly||io.isShutdown()||loading)return;
        Board snapshot=board.snapshot();
        io.execute(()->{
            try{snapshot.save(getApplicationContext());}
            catch(Exception e){runOnUiThread(()->info("Не удалось сохранить изменения. Проверьте свободное место."));}
        });
    }
    @Override protected void onStop(){
        if(mixer!=null)mixer.stopAll();
        if(importer!=null)importer.pause();
        saveNow();super.onStop();
    }
    @Override protected void onDestroy(){
        handler.removeCallbacksAndMessages(null);
        if(importer!=null)importer.close();
        if(mixer!=null)mixer.close();
        io.shutdown();super.onDestroy();
    }
    void back(){
        if(query==null){finish();return;}
        if(query.getVisibility()==View.VISIBLE) hideSearch();
        else if(sorting||!category.isEmpty()||tab!=0)navigate(0);
        else{mixer.stopAll();moveTaskToBack(true);}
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
                if(e.getRepeatCount()==0)mixer.play(c,false);
                return true;
            }
        }
        return super.onKeyDown(code,e);
    }
    void edit(Clip c){new Editor(this,c,board.categories,category).show();}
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
                try(FileOutputStream s=new FileOutputStream(new File(dir,key+".wav"))){s.write(c.wav);}
                String name=c.name.replaceAll("[^\\p{L}\\p{N} _.-]","_");
                Uri u=new Uri.Builder().scheme("content").authority(ShareProvider.AUTH).appendPath(key).appendPath(name+".wav").build();
                Intent send=new Intent(Intent.ACTION_SEND).setType("audio/wav").putExtra(Intent.EXTRA_STREAM,u);
                send.setClipData(ClipData.newRawUri("CTRL_RA Soundboard",u));send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                runOnUiThread(()->{
                    if(!isDestroyed())try{startActivity(Intent.createChooser(send,"Поделиться WAV"));}
                    catch(Exception ex){info("Не найдено приложение для отправки");}
                });
            }catch(Exception e){runOnUiThread(()->info("Не удалось подготовить запись"));}
        });
    }
    void deleteClip(Clip old){
        mixer.stop(old);board.clips.remove(old);counts.remove(old);refresh(false);schedule();
    }
    boolean commit(Clip orig,Clip edited){
        int index=board.clips.indexOf(orig);
        if(orig!=null&&index<0){info("Запись уже удалена");return false;}
        if(orig!=null)edited.count=orig.count;
        Board test=board.snapshot();
        if(orig==null)test.clips.add(edited);else test.clips.set(index,edited);
        try{test.validate();}catch(IOException e){info(e.getMessage());return false;}
        if(orig==null)board.clips.add(edited);
        else{mixer.stop(orig);counts.remove(orig);board.clips.set(index,edited);}
        if(orig!=null&&orig.section.equals(edited.section)&&orig.category.equals(edited.category))refresh(false);
        else navigate(edited.section.equals("custom")?3:2);
        schedule();return true;
    }
    void settings(){
        String[] options={
            "Наложение звуков  ·  "+(board.multi?"вкл":"выкл"),
            "Выравнивание громкости  ·  "+(board.normalize?"вкл":"выкл"),
            "Изменить порядок звуков","Управление категориями","Сохранить копию JSON","Загрузить копию JSON",
            "Как передать звук в Discord","Сервер CTRL_RA","Telegram  ·  @ctrl_ra"};
        new AlertDialog.Builder(this).setTitle("CTRL_RA Soundboard   ·   0.9.0").setItems(options,(d,n)->{
            switch(n){
                case 0:board.multi=!board.multi;if(!board.multi)mixer.stopAll();levels();schedule();
                    info(board.multi?"Звуки можно накладывать":"Один звук за раз");break;
                case 1:board.normalize=!board.normalize;levels();schedule();
                    info(board.normalize?"Выравнивание включено":"Выравнивание выключено");break;
                case 2:navigate(0);sorting=true;refresh(true);break;
                case 3:categories();break;
                case 4:choose(EXPORT,"application/json");break;
                case 5:choose(IMPORT,"*/*");break;
                case 6:new AlertDialog.Builder(this).setTitle("Звук в Discord")
                    .setMessage("В голосовом канале включите демонстрацию экрана со звуком и вернитесь в CTRL_RA Soundboard. Звук смогут услышать зрители трансляции, если телефон и Discord поддерживают захват аудио. Учтите, что на экране могут быть видны уведомления.\n\nПриложение не подменяет микрофон. Чтобы отправить запись файлом, откройте ⋮ у звука и выберите «Поделиться WAV».")
                    .setPositiveButton("Понятно",null).show();break;
                case 7:openLink(DISCORD);break;
                case 8:openLink(TELEGRAM);break;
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
        else if(request==EXPORT)backup(u,false);
        else if(request==IMPORT)new AlertDialog.Builder(this).setTitle("Заменить библиотеку?")
            .setMessage("Все текущие звуки и настройки будут заменены данными из JSON. К старой копии добавятся новые встроенные записи. Сначала сохраните нужные изменения.")
            .setPositiveButton("Заменить",(d,i)->backup(u,true)).setNegativeButton("Отмена",null).show();
    }
    void backup(Uri u,boolean restore){
        mixer.stopAll();saveNow();loading=true;
        AlertDialog busy=new AlertDialog.Builder(this).setMessage(restore?"Проверяем библиотеку…":"Сохраняем копию…").setCancelable(false).show();
        Board snapshot=board.snapshot();
        io.execute(()->{
            try{
                Board data;
                if(restore){
                    try(InputStream s=getContentResolver().openInputStream(u)){data=Board.readBackup(this,s);}
                    data.save(this);
                }else{
                    try(OutputStream s=getContentResolver().openOutputStream(u,"wt")){snapshot.writeBackup(s);}
                    data=null;
                }
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    loading=false;busy.dismiss();
                    if(restore){
                        board=data;readOnly=false;counts.clear();art.clear();levels();
                        volume.setProgress(Math.round(board.master*100));navigate(0);
                    }
                    info(restore?"Загружено звуков: "+board.clips.size():"Копия сохранена");
                });
            }catch(Exception|OutOfMemoryError ex){
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    loading=false;busy.dismiss();
                    info(restore?"Не удалось прочитать копию. Проверьте размер и формат JSON.":"Ошибка записи копии");
                });
            }
        });
    }
}
