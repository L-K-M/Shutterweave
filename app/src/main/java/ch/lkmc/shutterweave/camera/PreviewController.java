package ch.lkmc.shutterweave.camera;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.SurfaceTexture;
import android.graphics.Rect;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.*;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;
import java.util.Collections;
import java.util.function.Consumer;

/** Foreground owner of a preview device and session; callbacks are on the main looper. */
public final class PreviewController {
    private final Activity activity; private final TextureView view; private final Consumer<String> status;
    private CameraDevice camera; private CameraCaptureSession session;
    private CaptureRequest.Builder previewRequest;
    private boolean canFocus;
    private int afMode;
    private MeteringRectangle centerRegion;
    private boolean canMeter, canFocusRegion; private int generation; private boolean opening, foreground;
    public PreviewController(Activity activity, TextureView view, Consumer<String> status) {
        this.activity=activity; this.view=view; this.status=status;
        view.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture t,int w,int h) { open(); }
            public void onSurfaceTextureSizeChanged(SurfaceTexture t,int w,int h) { }
            public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { close(); return true; }
            public void onSurfaceTextureUpdated(SurfaceTexture t) { }
        });
    }
    public void focusAndMeter() {
        if (session==null || previewRequest==null) return;
        try {
            if (canMeter) previewRequest.set(CaptureRequest.CONTROL_AE_REGIONS, new MeteringRectangle[]{centerRegion});
            if (canFocus) {
                if (canFocusRegion) previewRequest.set(CaptureRequest.CONTROL_AF_REGIONS, new MeteringRectangle[]{centerRegion});
                previewRequest.set(CaptureRequest.CONTROL_AF_MODE, afMode);
                previewRequest.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START);
                session.capture(previewRequest.build(), null, null);
                previewRequest.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
            }
            session.setRepeatingRequest(previewRequest.build(), null, null);
            status.accept(canFocus ? "Focusing and metering the center of the preview…" : "Metering the preview…");
        } catch (CameraAccessException | IllegalStateException e) {
            status.accept("Focus or meter request failed. " + e.getMessage());
        }
    }

    public void resume() { foreground=true; open(); }
    public void pause() { foreground=false; close(); }
    public void open() {
        if(!foreground || opening || camera!=null || !view.isAvailable() || activity.checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) return;
        final int current=++generation; opening=true;
        try {
            CameraManager manager=(CameraManager)activity.getSystemService(Activity.CAMERA_SERVICE); String id=CameraSelector.rearWide(manager);
            if(id==null) { opening=false; status.accept("No public rear camera found."); return; }
            CameraCharacteristics characteristics=manager.getCameraCharacteristics(id);
            Size size=CameraSelector.previewSize(characteristics);
            Rect active=characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            centerRegion=null;
            if (active!=null && active.width()>=4 && active.height()>=4) {
                Rect middle=new Rect(active);
                middle.inset(active.width()/3,active.height()/3);
                centerRegion=new MeteringRectangle(middle,MeteringRectangle.METERING_WEIGHT_MAX);
            }
            Integer aeRegions=characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE);
            Integer afRegions=characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF);
            canMeter=centerRegion!=null && aeRegions!=null && aeRegions>0;
            canFocusRegion=centerRegion!=null && afRegions!=null && afRegions>0;
            int[] availableAf=characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
            canFocus=availableAf!=null && java.util.Arrays.stream(availableAf).anyMatch(mode ->
                    mode==CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE || mode==CaptureRequest.CONTROL_AF_MODE_AUTO);
            afMode=availableAf!=null && java.util.Arrays.stream(availableAf).anyMatch(mode ->
                    mode==CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) ?
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE : CaptureRequest.CONTROL_AF_MODE_AUTO;
            manager.openCamera(id,new CameraDevice.StateCallback() {
                public void onOpened(CameraDevice device) {
                    if(current!=generation || !foreground) { device.close(); return; }
                    opening=false; camera=device;
                    try {
                        SurfaceTexture texture=view.getSurfaceTexture(); if(texture==null) { close(); return; }
                        texture.setDefaultBufferSize(size.getWidth(),size.getHeight()); Surface surface=new Surface(texture);
                        try { device.createCaptureSession(Collections.singletonList(surface),new CameraCaptureSession.StateCallback() {
                            public void onConfigured(CameraCaptureSession s) {
                                if(current!=generation) { s.close(); return; }
                                session=s;
                                try { CaptureRequest.Builder b=device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW); b.addTarget(surface); previewRequest=b; s.setRepeatingRequest(b.build(),null,null); status.accept("Rear camera preview. Tap to focus and meter."); }
                                catch(CameraAccessException | IllegalStateException e) { status.accept("Preview failed: " + e.getMessage()); close(); }
                            }
                            public void onConfigureFailed(CameraCaptureSession s) { s.close(); if(current==generation) { status.accept("Preview configuration failed."); close(); } }
                            public void onClosed(CameraCaptureSession s) { surface.release(); }
                        },null); } catch (CameraAccessException | IllegalStateException e) { surface.release(); throw e; }
                    } catch(CameraAccessException | IllegalStateException e) { status.accept("Session failed: " + e.getMessage()); close(); }
                }
                public void onDisconnected(CameraDevice d) { d.close(); if(current==generation) { camera=null; opening=false; status.accept("Camera disconnected."); } }
                public void onError(CameraDevice d,int error) { d.close(); if(current==generation) { camera=null; opening=false; status.accept("Camera error " + error); } }
            },null);
        } catch(CameraAccessException | SecurityException | IllegalStateException e) { opening=false; status.accept("Camera unavailable: " + e.getMessage()); }
    }
    private void close() { previewRequest=null; generation++; opening=false; if(session!=null) { session.close(); session=null; } if(camera!=null) { camera.close(); camera=null; } }
}
