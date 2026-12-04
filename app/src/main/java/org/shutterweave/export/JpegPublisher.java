package org.shutterweave.export;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.provider.MediaStore;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

/** Worker-thread export. The caller supplies a display-oriented SDR bitmap. */
public final class JpegPublisher {
    private JpegPublisher() { }
    public static Uri publish(ContentResolver resolver, Bitmap bitmap, String name, CancellationSignal cancel) throws IOException {
        Objects.requireNonNull(resolver); Objects.requireNonNull(bitmap); Objects.requireNonNull(cancel);
        if (name == null || name.isEmpty() || name.contains("/") || name.contains("\\")) throw new IllegalArgumentException("Invalid name");
        cancel.throwIfCanceled();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Shutterweave");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("Could not create pending image");
        boolean published = false;
        try {
            try (OutputStream raw = resolver.openOutputStream(uri, "w")) {
                if (raw == null) throw new IOException("Could not open pending image");
                OutputStream checked = new FilterOutputStream(raw) {
                    @Override public void write(int b) throws IOException { check(); out.write(b); }
                    @Override public void write(byte[] b, int off, int len) throws IOException { check(); out.write(b, off, len); }
                    private void check() { cancel.throwIfCanceled(); }
                };
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, checked)) throw new IOException("JPEG encoding failed");
                checked.flush();
            }
            cancel.throwIfCanceled();
            ContentValues ready = new ContentValues(); ready.put(MediaStore.Images.Media.IS_PENDING, 0);
            if (resolver.update(uri, ready, null, null) != 1) throw new IOException("Could not publish image");
            published = true;
            return uri;
        } catch (OperationCanceledException e) {
            throw e;
        } finally {
            if (!published) {
                try { resolver.delete(uri, null, null); } catch (RuntimeException ignored) { /* Best effort; a provider may be unavailable. */ }
            }
        }
    }
}
