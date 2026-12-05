package ch.lkmc.shutterweave.export;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.MediaStore;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;
import ch.lkmc.shutterweave.core.PublishTransaction;

/** Worker-thread export. The caller supplies a display-oriented SDR bitmap. */
public final class JpegPublisher {
    private JpegPublisher() { }
    public static Uri publishEncoded(ContentResolver resolver, byte[] jpeg, String name, CancellationSignal cancel) throws IOException {
        Objects.requireNonNull(resolver); Objects.requireNonNull(jpeg); Objects.requireNonNull(cancel);
        if(name==null || name.isEmpty() || name.contains("/") || name.contains("\\") || jpeg.length<4) throw new IllegalArgumentException("Invalid JPEG or name");
        cancel.throwIfCanceled();
        return PublishTransaction.run(new PublishTransaction.Operations<Uri>() {
            @Override public Uri create() { ContentValues v=new ContentValues(); v.put(MediaStore.Images.Media.DISPLAY_NAME,name); v.put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg"); v.put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/Shutterweave"); v.put(MediaStore.Images.Media.IS_PENDING,1); return resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,v); }
            @Override public void write(Uri uri) throws IOException { try(OutputStream out=resolver.openOutputStream(uri,"w")) { if(out==null) throw new IOException("Could not open pending image"); for(int offset=0;offset<jpeg.length;) { cancel.throwIfCanceled(); int n=Math.min(65536,jpeg.length-offset); out.write(jpeg,offset,n); offset+=n; } out.flush(); } }
            @Override public void publish(Uri uri) throws IOException { cancel.throwIfCanceled(); ContentValues ready=new ContentValues(); ready.put(MediaStore.Images.Media.IS_PENDING,0); if(resolver.update(uri,ready,null,null)!=1) throw new IOException("Could not publish image"); }
            @Override public void rollback(Uri uri) { resolver.delete(uri,null,null); }
        });
    }
    public static Uri publish(ContentResolver resolver, Bitmap bitmap, String name, CancellationSignal cancel) throws IOException {
        Objects.requireNonNull(resolver); Objects.requireNonNull(bitmap); Objects.requireNonNull(cancel);
        if (name == null || name.isEmpty() || name.contains("/") || name.contains("\\")) throw new IllegalArgumentException("Invalid name");
        cancel.throwIfCanceled();
        return PublishTransaction.run(new PublishTransaction.Operations<Uri>() {
            @Override public Uri create() {
                ContentValues values=new ContentValues(); values.put(MediaStore.Images.Media.DISPLAY_NAME,name); values.put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");
                values.put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/Shutterweave"); values.put(MediaStore.Images.Media.IS_PENDING,1);
                return resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
            }
            @Override public void write(Uri uri) throws IOException {
                try (OutputStream raw=resolver.openOutputStream(uri,"w")) {
                    if(raw==null) throw new IOException("Could not open pending image");
                    OutputStream checked=new FilterOutputStream(raw) {
                        @Override public void write(int b) throws IOException { cancel.throwIfCanceled(); out.write(b); }
                        @Override public void write(byte[] b,int off,int len) throws IOException { cancel.throwIfCanceled(); out.write(b,off,len); }
                    };
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG,95,checked)) throw new IOException("JPEG encoding failed");
                    checked.flush();
                }
            }
            @Override public void publish(Uri uri) throws IOException {
                cancel.throwIfCanceled(); ContentValues ready=new ContentValues(); ready.put(MediaStore.Images.Media.IS_PENDING,0);
                if(resolver.update(uri,ready,null,null)!=1) throw new IOException("Could not publish image");
            }
            @Override public void rollback(Uri uri) { resolver.delete(uri,null,null); }
        });
    }
}
