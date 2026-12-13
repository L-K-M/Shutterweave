package ch.lkmc.shutterweave.camera;

import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.util.Size;
import android.util.SizeF;
import java.util.Arrays;
import java.util.Comparator;

/** Select a public rear camera near a conventional wide field of view; IDs are never assumed. */
public final class CameraSelector {
    private CameraSelector() { }
    public static String rearWide(CameraManager manager) throws CameraAccessException {
        String best=null, fallback=null; double bestScore=Double.POSITIVE_INFINITY;
        for (String id : manager.getCameraIdList()) {
            CameraCharacteristics c=manager.getCameraCharacteristics(id); Integer facing=c.get(CameraCharacteristics.LENS_FACING);
            float[] focals=c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS); SizeF sensor=c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            if(facing==null || facing!=CameraCharacteristics.LENS_FACING_BACK) continue;
            if(fallback==null) fallback=id;
            if(focals==null || focals.length==0) continue;
            double diagonal=sensor==null ? 0 : Math.hypot(sensor.getWidth(),sensor.getHeight());
            for(float focal:focals) {
                if(!Float.isFinite(focal) || focal<=0) continue;
                double equivalent=diagonal>0 ? focal*43.27/diagonal : focal*7;
                if(!Double.isFinite(equivalent)) continue;
                double score=Math.abs(equivalent-26);
                if(score<bestScore) { best=id; bestScore=score; }
            }
        }
        return best==null ? fallback : best;
    }
    public static Size boundedSize(Size[] sizes, long cap) {
        Comparator<Size> byArea=Comparator.comparingLong(s -> (long)s.getWidth()*s.getHeight());
        return Arrays.stream(sizes).filter(s -> (long)s.getWidth()*s.getHeight()<=cap)
                .max(byArea).orElseGet(() -> Arrays.stream(sizes).min(byArea).orElseThrow(IllegalArgumentException::new));
    }
    public static Size previewSize(CameraCharacteristics characteristics) {
        StreamConfigurationMap map=characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size[] sizes=map==null ? null : map.getOutputSizes(SurfaceTexture.class);
        if(sizes==null || sizes.length==0) throw new IllegalStateException("No preview sizes advertised");
        return Arrays.stream(sizes).min(Comparator.comparingLong(s -> Math.abs((long)s.getWidth()*s.getHeight()-640L*480))).get();
    }
}
