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


/** Foreground owner of a preview device and session; callbacks are on the main looper. */
public final class PreviewController {
    private final Finder finder;
    private final Activity activity; private final TextureView view; private final Listener status;
    private CameraDevice camera; private CameraCaptureSession session;
    private CaptureRequest.Builder previewRequest;
    private boolean canFocus;
    private int afMode;
    private Rect active;
    private Size target;
    public interface Listener {
        void ready();
        void failed(String reason);
    }
    private boolean canMeter, canFocusRegion; private int generation; private boolean opening, foreground;
    public PreviewController(Activity activity, Finder finder, Listener status) {
        this.activity=activity; this.finder=finder; this.view=finder.getTexture(); this.status=status;
        view.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture t,int w,int h) { open(); }
            public void onSurfaceTextureSizeChanged(SurfaceTexture t,int w,int h) { }
            public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { close(); return true; }
            public void onSurfaceTextureUpdated(SurfaceTexture t) { }
        });
    }
    public static MeteringRectangle region(Rect active, Size stream, float x, float y) {
        float scale=Math.min((float)active.width()/stream.getWidth(), (float)active.height()/stream.getHeight());
        int half=Math.max(1, Math.min(active.width(), active.height())/12);
        int cx=Math.round(active.exactCenterX()+(x-.5f)*stream.getWidth()*scale);
        int cy=Math.round(active.exactCenterY()+(y-.5f)*stream.getHeight()*scale);
        cx=Math.min(active.right-half, Math.max(active.left+half,cx));
        cy=Math.min(active.bottom-half, Math.max(active.top+half,cy));
        return new MeteringRectangle(cx-half,cy-half,half*2,half*2,MeteringRectangle.METERING_WEIGHT_MAX);
    }

    public void focusAndMeter(float x, float y) {
        if (session==null || previewRequest==null) return;
        try {
            MeteringRectangle centerRegion=canMeter || canFocusRegion ? region(active,target,x,y) : null;
            if (canMeter) previewRequest.set(CaptureRequest.CONTROL_AE_REGIONS, new MeteringRectangle[]{centerRegion});
            if (canFocus) {
                if (canFocusRegion) previewRequest.set(CaptureRequest.CONTROL_AF_REGIONS, new MeteringRectangle[]{centerRegion});
                previewRequest.set(CaptureRequest.CONTROL_AF_MODE, afMode);
                previewRequest.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START);
                session.capture(previewRequest.build(), null, null);
                previewRequest.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
            }
            session.setRepeatingRequest(previewRequest.build(), null, null);
        } catch (CameraAccessException | IllegalStateException e) {
            status.failed("Focus or meter request failed. " + e.getMessage());
        }
    }

    public void resume() { foreground=true; open(); }
    public void pause() { foreground=false; close(); }
    public void open() {
        if(!foreground || opening || camera!=null || !view.isAvailable() || activity.checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) return;
        final int current=++generation; opening=true;
        view.postDelayed(() -> {
            if (generation==current && foreground && (opening || camera!=null && session==null)) {
                close();
                status.failed("Camera took too long to open. Close other camera apps and retry.");
            }
        }, 10000);
        try {
            CameraManager manager=(CameraManager)activity.getSystemService(Activity.CAMERA_SERVICE); String id=CameraSelector.rearWide(manager);
            if(id==null) { opening=false; status.failed("No public rear camera found."); return; }
            CameraCharacteristics characteristics=manager.getCameraCharacteristics(id);
            android.hardware.camera2.params.StreamConfigurationMap map=characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map==null) throw new IllegalStateException("No camera streams");
            Size[] sizes=map.getOutputSizes(android.graphics.ImageFormat.YUV_420_888);
            if (sizes==null || sizes.length==0) throw new IllegalStateException("No photo stream");
            target=CameraSelector.boundedSize(sizes,400_000);
            Size[] available=map.getOutputSizes(SurfaceTexture.class);
            Size size=available!=null && java.util.Arrays.asList(available).contains(target) ?
                    target : CameraSelector.previewSize(characteristics);
            Integer sensor=characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
            finder.configure(size,target,sensor==null ? 0 : sensor);
            active=characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            boolean valid=active!=null && active.width()>=4 && active.height()>=4;
            Integer aeRegions=characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE);
            Integer afRegions=characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF);
            canMeter=valid && aeRegions!=null && aeRegions>0;
            canFocusRegion=valid && afRegions!=null && afRegions>0;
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
                                try { CaptureRequest.Builder b=device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW); b.addTarget(surface); previewRequest=b; s.setRepeatingRequest(b.build(),null,null); status.ready(); }
                                catch(CameraAccessException | IllegalStateException e) { status.failed("Preview failed: " + e.getMessage()); close(); }
                            }
                            public void onConfigureFailed(CameraCaptureSession s) { s.close(); if(current==generation) { status.failed("Preview configuration failed."); close(); } }
                            public void onClosed(CameraCaptureSession s) { surface.release(); }
                        },null); } catch (CameraAccessException | IllegalStateException e) { surface.release(); throw e; }
                    } catch(CameraAccessException | IllegalStateException e) { status.failed("Session failed: " + e.getMessage()); close(); }
                }
                public void onDisconnected(CameraDevice d) { d.close(); if(current==generation) { close(); status.failed("Camera disconnected."); } }
                public void onError(CameraDevice d,int error) { d.close(); if(current==generation) { close(); status.failed("Camera error " + error); } }
            },null);
        } catch(CameraAccessException | SecurityException | IllegalArgumentException | IllegalStateException e) { opening=false; status.failed("Camera unavailable: " + e.getMessage()); }
    }
    private void close() { previewRequest=null; generation++; opening=false; if(session!=null) { session.close(); session=null; } if(camera!=null) { camera.close(); camera=null; } }
}
