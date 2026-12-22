package com.ctrlra.soundboard.live;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;
import static com.ctrlra.soundboard.live.Panel.*;

/** Shared artwork cache and tile layout for the two windows. */
final class Pads {
    private final Studio app;
    Pads(Studio app){this.app=app;}

    void progress(FrameLayout card,Clip clip,int bottom){
        if(!app.gestures.getBoolean("progress",true)||app.mixer.copies(clip)==0)return;
        float density=card.getResources().getDisplayMetrics().density;
        View line=new View(card.getContext()){
            final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas){
                float at=app.mixer.progress(clip);
                if(at<0)return;
                paint.setColor(0x55464f89);
                canvas.drawRect(0,0,getWidth(),getHeight(),paint);
                paint.setColor(0xff9faaff);
                canvas.drawRect(0,0,getWidth()*at,getHeight(),paint);
                if(at<1&&isShown())postInvalidateDelayed(40);
            }
        };
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(MATCH,Math.max(2,Math.round(2*density)),Gravity.BOTTOM);
        lp.setMargins(Math.round(9*density),0,Math.round(9*density),Math.round((bottom+2)*density));
        card.addView(line,lp);
    }

    private final Map<byte[],Bitmap> cache=new WeakHashMap<>();

    Bitmap image(byte[] bytes){
        if(bytes==null||bytes.length==0)return null;
        Bitmap found=cache.get(bytes);
        if(found!=null)return found;
        BitmapFactory.Options opt=new BitmapFactory.Options();
        opt.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);
        opt.inJustDecodeBounds=false;
        opt.inSampleSize=Math.max(1,Math.max(opt.outWidth,opt.outHeight)/112);
        Bitmap art=BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);
        if(art!=null)cache.put(bytes,art);
        return art;
    }

    static void topSix(List<Clip> clips){
        clips.sort((a,b)->Integer.compare(b.count,a.count));
        if(clips.size()>6)clips.subList(6,clips.size()).clear();
    }

    static int columns(int mode,int width){
        if(mode==0)return 1;
        return mode==1?(width>=396?4:3):(width>=350?5:4);
    }

    private static GradientDrawable background(int color,int radius){
        GradientDrawable bg=new GradientDrawable();bg.setColor(color);bg.setCornerRadius(radius);return bg;
    }
    View pad(Context ctx,Clip clip,int count,boolean dense,Runnable play,Runnable hold){
        float d=ctx.getResources().getDisplayMetrics().density;
        int inset=Math.round(d*2),radius=Math.round(d*(dense?9:13));
        FrameLayout surface=new FrameLayout(ctx);
        int height=Math.round(d*(dense?62:94));
        surface.setMinimumHeight(height);
        GradientDrawable bg=background(count>0?SEL:CARD,radius);
        if(count>0)bg.setStroke(Math.max(2,inset),0xff9ca7ff);
        surface.setBackground(bg);
        surface.setForeground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff),null,background(Color.WHITE,radius)));
        surface.setContentDescription(clip.name+(count>0?" · играет "+count:"")+(clip.pinned?" · закреплено":"")+(clip.favorite?" · избранное":""));
        surface.setOnClickListener(v->play.run());
        surface.setOnLongClickListener(v->{hold.run();return true;});
        surface.setFocusable(true);
        LinearLayout body=new LinearLayout(ctx);
        body.setGravity(Gravity.CENTER_HORIZONTAL);body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(inset,Math.round((dense?6:9)*d),inset,Math.round(3*d));
        surface.addView(body,new FrameLayout.LayoutParams(MATCH,height));
        ImageView icon=new ImageView(ctx);
        Bitmap art=image(clip.image);
        if(art!=null)icon.setImageBitmap(art);else icon.setImageResource(android.R.drawable.ic_media_play);
        int iconSize=Math.round(d*(dense?32:44));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setBackground(background(0xff20222a,Math.round(8*d)));icon.setClipToOutline(true);
        body.addView(icon,new LinearLayout.LayoutParams(iconSize,iconSize));
        TextView title=new TextView(ctx);
        title.setText(clip.name);title.setGravity(Gravity.CENTER);
        title.setTextColor(count>0?LITE:FG);title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(dense?1:2);title.setIncludeFontPadding(false);
        title.setTextSize(dense?10:12);title.setEllipsize(TextUtils.TruncateAt.END);
        body.addView(title,new LinearLayout.LayoutParams(MATCH,0,1));
        if(clip.pinned||clip.favorite||clip.loop){
            String mark=clip.pinned?"◆":clip.favorite?"★":"↻";
            badge(ctx,surface,mark,clip.pinned?0xff94e5cb:0xffffcf72,Gravity.START,d);
        }
        if(clip.color!=0){
            surface.setContentDescription(surface.getContentDescription()+" · "+SoundLibrary.colorNames[clip.color]+" метка");
            View stripe=new View(ctx);
            stripe.setBackground(background(SoundLibrary.colors[clip.color],Math.round(d*2)));
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(Math.round(d*3),Math.round(d*(dense?22:34)),Gravity.START|Gravity.CENTER_VERTICAL);
            lp.setMarginStart(Math.round(d*2));surface.addView(stripe,lp);
        }
        if(count>0)badge(ctx,surface,count==1?"■":"×"+count,FG,Gravity.END,d);
        if(count>0)progress(surface,clip,0);
        return surface;
    }
    private void badge(Context c,FrameLayout host,String text,int color,int side,float d){
        TextView v=new TextView(c);v.setText(text);v.setTextSize(10);v.setTextColor(color);
        v.setGravity(Gravity.CENTER);v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setMinWidth(Math.round(16*d));v.setBackground(background(0xed171922,Math.round(6*d)));
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(WRAP,Math.round(16*d),Gravity.TOP|side);
        int m=Math.round(3*d);lp.setMargins(m,m,m,0);host.addView(v,lp);
    }
}
