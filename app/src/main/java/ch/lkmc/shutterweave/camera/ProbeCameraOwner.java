package ch.lkmc.shutterweave.camera;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.camera2.*;
import android.os.Handler;
import android.view.Surface;
import java.util.ArrayList;
import java.util.List;

/** Confined to its Handler: owns the probe camera and session through close or failure. */
public final class ProbeCameraOwner {
    public interface Listener { void ready(CameraDevice device, CameraCaptureSession session); void failed(String reason); }
    private final Context context; private final Handler handler; private CameraDevice device; private CameraCaptureSession session; private int generation;
    public ProbeCameraOwner(Context context,Handler handler) { this.context=context; this.handler=handler; }
    public void open(String id,List<Surface> outputs,Listener listener) {
        close(); final int current=++generation; List<Surface> surfaces=new ArrayList<>(outputs);
        if(context.checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) { listener.failed("Camera permission revoked"); return; }
        try {
            CameraManager manager=(CameraManager)context.getSystemService(Context.CAMERA_SERVICE);
            manager.openCamera(id,new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice opened) {
                    if(current!=generation) { opened.close(); return; }
                    device=opened;
                    try { opened.createCaptureSession(surfaces,new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession configured) {
                            if(current!=generation) { configured.close(); return; }
                            session=configured; listener.ready(opened,configured);
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession failed) { failed.close(); if(current==generation) listener.failed("Session configuration failed"); }
                    },handler); } catch(CameraAccessException | IllegalStateException e) { if(current==generation) listener.failed("Configuration failed: " + e.getMessage()); }
                }
                @Override public void onDisconnected(CameraDevice disconnected) { disconnected.close(); if(current==generation) listener.failed("Camera disconnected"); }
                @Override public void onError(CameraDevice failed,int error) { failed.close(); if(current==generation) listener.failed("Camera error " + error); }
            },handler);
        } catch(CameraAccessException | SecurityException | IllegalArgumentException e) { if(current==generation) listener.failed("Camera open failed: " + e.getMessage()); }
    }
    public void close() { generation++; if(session!=null) { session.close(); session=null; } if(device!=null) { device.close(); device=null; } }
}
