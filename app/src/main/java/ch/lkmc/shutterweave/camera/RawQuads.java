package ch.lkmc.shutterweave.camera;

import android.graphics.Rect;
import android.media.Image;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Bounded, phase-preserving RAW16 sampling for the CPU trial. */
public final class RawQuads {
    public static final int MAX_PIXELS = 400_000;
    public final int width, height, left, top, step;
    public final short[] codes;

    private RawQuads(Rect crop) {
        left = crop.left;
        top = crop.top;
        int sitesX = crop.width() / 2, sitesY = crop.height() / 2;
        int stride = 1;
        while ((long) (sitesX / stride) * (sitesY / stride) > MAX_PIXELS) stride++;
        width = sitesX / stride;
        height = sitesY / stride;
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("RAW crop too small");
        step = stride * 2;
        codes = new short[width * height * 4];
    }

    public static RawQuads copy(Image image, RawQuads reusable) {
        Rect crop = image.getCropRect();
        RawQuads quads = reusable != null && reusable.left == crop.left && reusable.top == crop.top &&
                reusable.width == crop.width() / reusable.step && reusable.height == crop.height() / reusable.step
                ? reusable : new RawQuads(crop);
        Image.Plane plane = image.getPlanes()[0];
        ByteBuffer bytes = plane.getBuffer().duplicate().order(ByteOrder.nativeOrder());
        int base = bytes.position(), row = plane.getRowStride(), pixel = plane.getPixelStride();
        int out = 0;
        for (int y = 0; y < quads.height; y++) {
            long top = (long) base + (crop.top + y * quads.step) * (long) row;
            for (int x = 0; x < quads.width; x++) {
                long offset = top + (crop.left + x * quads.step) * (long) pixel;
                if (offset < base || offset + row + pixel + 1 >= bytes.limit()) {
                    throw new IllegalArgumentException("RAW plane layout exceeds its buffer");
                }
                int at = (int) offset;
                quads.codes[out++] = bytes.getShort(at);
                quads.codes[out++] = bytes.getShort(at + pixel);
                quads.codes[out++] = bytes.getShort(at + row);
                quads.codes[out++] = bytes.getShort(at + row + pixel);
            }
        }
        return quads;
    }
}
