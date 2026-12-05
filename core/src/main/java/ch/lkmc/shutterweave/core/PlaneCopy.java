package ch.lkmc.shutterweave.core;

import java.nio.ByteBuffer;

/** Copy a rectangular plane to packed rows, respecting source strides and buffer position. */
public final class PlaneCopy {
    private PlaneCopy() { }
    public static void copy(ByteBuffer source, int rowStride, int pixelStride, int bytesPerSample,
                            int left, int top, int width, int height, byte[] destination) {
        if (rowStride <= 0 || pixelStride <= 0 || bytesPerSample <= 0 || bytesPerSample > pixelStride ||
                left < 0 || top < 0 || width <= 0 || height <= 0) throw new IllegalArgumentException("Invalid layout");
        long required = (long)width * height * bytesPerSample;
        if (required != destination.length) throw new IllegalArgumentException("Wrong destination size");
        long base = source.position();
        long end = base + ((long)top + height - 1) * rowStride + ((long)left + width - 1) * pixelStride + bytesPerSample;
        long rowEnd = ((long)left + width - 1) * pixelStride + bytesPerSample;
        if (rowEnd > rowStride || end > source.limit() || end < base) throw new IllegalArgumentException("Crop exceeds plane buffer");
        int out = 0;
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            int offset = (int)(base + ((long)top + y) * rowStride + ((long)left + x) * pixelStride);
            for (int b = 0; b < bytesPerSample; b++) destination[out++] = source.get(offset + b);
        }
    }
}
