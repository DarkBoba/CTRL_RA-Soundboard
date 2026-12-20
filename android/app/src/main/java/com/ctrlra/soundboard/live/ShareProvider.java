package com.ctrlra.soundboard.live;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

// Only grant read access to the selected, temporary WAV. No access to JSON or arbitrary files.
public final class ShareProvider extends ContentProvider {
    static final String AUTH = "com.ctrlra.soundboard.live.wav";
    static File folder(Context ctx) { return new File(ctx.getCacheDir(),"clips"); }
    public boolean onCreate() { return true; }
    private File wav(Uri u) {
        if (!AUTH.equals(u.getAuthority()) || u.getPathSegments().size()!=2) return null;
        String id = u.getPathSegments().get(0);
        if (!id.matches("[0-9a-f]{32}")) return null;
        File f=new File(folder(getContext()),id+".wav");
        return f.isFile()?f:null;
    }
    public String getType(Uri u){return wav(u)!=null?"audio/wav":null;}
    public ParcelFileDescriptor openFile(Uri u,String mode) throws FileNotFoundException {
        File f=wav(u);
        if (!"r".equals(mode) || f==null) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Cursor query(Uri u,String[] cols,String sel,String[] args,String sort) {
        File f=wav(u); if(f==null)return null;
        if(cols==null) cols=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        MatrixCursor out=new MatrixCursor(cols);
        Object[] values=new Object[cols.length];
        for(int i=0;i<cols.length;i++){
            if(OpenableColumns.DISPLAY_NAME.equals(cols[i])) values[i]=u.getLastPathSegment();
            if(OpenableColumns.SIZE.equals(cols[i])) values[i]=f.length();
        }
        out.addRow(values);return out;
    }
    public Uri insert(Uri u,ContentValues v){ throw new UnsupportedOperationException(); }
    public int delete(Uri u,String s,String[] args){ throw new UnsupportedOperationException(); }
    public int update(Uri u,ContentValues v,String s,String[] args){ throw new UnsupportedOperationException(); }
}
