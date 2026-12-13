package ch.lkmc.shutterweave.export;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import ch.lkmc.shutterweave.core.PublishTransaction;

import java.io.File;
import java.nio.file.Files;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class HandsetArchive {
    private HandsetArchive() {}

    public static Uri save(ContentResolver resolver, String name, Map<String, byte[]> entries, Map<String, File> comparisons)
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
                        for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                            zip.putNextEntry(new ZipEntry(entry.getKey()));
                            zip.write(entry.getValue());
                            zip.closeEntry();
                        }
                        // Inner linear stacks are already compressed. Stream one file at a time.
                        zip.setLevel(0);
                        for (Map.Entry<String, File> entry : comparisons.entrySet()) {
                            zip.putNextEntry(new ZipEntry(entry.getKey()));
                            Files.copy(entry.getValue().toPath(), zip);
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
