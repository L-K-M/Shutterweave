package ch.lkmc.shutterweave.export;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import ch.lkmc.shutterweave.core.PublishTransaction;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class HandsetArchive {
    private HandsetArchive() {}

    public static Uri save(ContentResolver resolver, String name, Map<String, String> entries)
            throws IOException {
        return PublishTransaction.run(new PublishTransaction.Operations<Uri>() {
            @Override public Uri create() {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, name);
                values.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/");
                values.put(MediaStore.Downloads.IS_PENDING, 1);
                return resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            }

            @Override public void write(Uri uri) throws IOException {
                try (OutputStream raw = resolver.openOutputStream(uri, "w")) {
                    if (raw == null) throw new IOException("Could not open the report ZIP");
                    try (ZipOutputStream zip = new ZipOutputStream(raw)) {
                        for (Map.Entry<String, String> entry : entries.entrySet()) {
                            zip.putNextEntry(new ZipEntry(entry.getKey()));
                            zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                            zip.closeEntry();
                        }
                    }
                }
            }

            @Override public void publish(Uri uri) throws IOException {
                ContentValues ready = new ContentValues();
                ready.put(MediaStore.Downloads.IS_PENDING, 0);
                if (resolver.update(uri, ready, null, null) != 1) {
                    throw new IOException("Could not publish the report ZIP");
                }
            }

            @Override public void rollback(Uri uri) {
                resolver.delete(uri, null, null);
            }
        });
    }
}
