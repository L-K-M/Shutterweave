package org.shutterweave.camera;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;
import java.util.Collections;
import java.util.function.Consumer;

/** Foreground owner of a preview device and session; callbacks are on the main looper. */
public final class PreviewController {
    private final Activity activity; private final TextureView view; private final Consumer<String> status;
    private CameraDevice camera; private CameraCaptureSession session; private int generation; private boolean opening, foreground;
    public PreviewController(Activity activity, TextureView view, Consumer<String> status) {
        this.activity=activity; this.view=view; this.status=status;
        view.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture t,int w,int h) { open(); }
            public void onSurfaceTextureSizeChanged(SurfaceTexture t,int w,int h) { }
            public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { close(); return true; }
            public void onSurfaceTextureUpdated(SurfaceTexture t) { }
        });
    }
    public void resume() { foreground=true; open(); }
    public void pause() { foreground=false; close(); }
    public void open() {
        if(!foreground || opening || camera!=null || !view.isAvailable() || activity.checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) return;
        final int current=++generation; opening=true;
        try {
            CameraManager manager=(CameraManager)activity.getSystemService(Activity.CAMERA_SERVICE); String id=CameraSelector.rearWide(manager);
            if(id==null) { opening=false; status.accept("No public rear camera found."); return; }
            Size size=CameraSelector.previewSize(manager.getCameraCharacteristics(id));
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
                                try { CaptureRequest.Builder b=device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW); b.addTarget(surface); s.setRepeatingRequest(b.build(),null,null); status.accept("Rear camera " + id + " preview. Modes are unverified."); }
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
    private void close() { generation++; opening=false; if(session!=null) { session.close(); session=null; } if(camera!=null) { camera.close(); camera=null; } }
}
