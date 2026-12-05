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
    private CameraDevice closingDevice;
    private Runnable afterClose;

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
                @Override public void onClosed(CameraDevice closed) {
                    if (closed == closingDevice) finishClose();
                }
                @Override public void onDisconnected(CameraDevice disconnected) { disconnected.close(); if(current==generation) listener.failed("Camera disconnected"); }
                @Override public void onError(CameraDevice failed,int error) { failed.close(); if(current==generation) listener.failed("Camera error " + error); }
            },handler);
        } catch(CameraAccessException | SecurityException | IllegalArgumentException e) { if(current==generation) listener.failed("Camera open failed: " + e.getMessage()); }
    }
    /** Wait for the provider to release the device before starting the next probe. */
    public void closeThen(Runnable next) {
        closingDevice = device;
        afterClose = next;
        close();
        if (closingDevice == null) handler.post(closeDeadline);
        else handler.postDelayed(closeDeadline, 2000);
    }

    private final Runnable closeDeadline = this::finishClose;

    private void finishClose() {
        handler.removeCallbacks(closeDeadline);
        Runnable next = afterClose;
        afterClose = null;
        closingDevice = null;
        if (next != null) next.run();
    }

    public void close() { generation++; if(session!=null) { session.close(); session=null; } if(device!=null) { device.close(); device=null; } }
}
