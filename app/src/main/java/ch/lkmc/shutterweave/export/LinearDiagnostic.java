package ch.lkmc.shutterweave.export;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import ch.lkmc.shutterweave.core.LinearFrame;

/** Optional linear comparison data and the capture report. Uses sensor-space coordinates. */
public final class LinearDiagnostic {
    private LinearDiagnostic() {}

    public static void write(OutputStream out, LinearFrame frame, byte[] report) throws IOException {
        int width=frame.getWidth(), height=frame.getHeight();
        float[] rgb=frame.getRgb();
        boolean[] valid=frame.getValid();
        byte[] mask=new byte[width];
        ByteBuffer row=ByteBuffer.allocate(width*12).order(ByteOrder.LITTLE_ENDIAN);
        try (ZipOutputStream zip=new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("reference.pfm"));
            zip.write(("PF\n"+width+" "+height+"\n-1.0\n").getBytes(StandardCharsets.US_ASCII));
            for (int y=height-1;y>=0;y--) {
                row.clear();
                for (int x=0;x<width*3;x++) row.putFloat(rgb[y*width*3+x]);
                zip.write(row.array());
            }
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("validity.pgm"));
            zip.write(("P5\n"+width+" "+height+"\n255\n").getBytes(StandardCharsets.US_ASCII));
            for (int y=0;y<height;y++) {
                for (int x=0;x<width;x++) mask[x]=valid[y*width+x] ? (byte)255 : 0;
                zip.write(mask);
            }
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("report.json"));
            zip.write(report);
            zip.closeEntry();
        }
    }
}
