package org.shutterweave;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Foreground-only preview and preliminary inventory. No capture is qualified yet. */
public final class MainActivity extends Activity {
    private TextureView preview;
    private TextView status;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private int generation;
    private boolean opening;
    private String selected;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(this); status.setPadding(16,16,16,16); root.addView(status);
        preview = new TextureView(this); root.addView(preview, new LinearLayout.LayoutParams(-1, 0, 1));
        Button permission = new Button(this); permission.setText("Grant camera access / retry"); permission.setOnClickListener(v -> requestCamera()); root.addView(permission);
        Button diagnostics = new Button(this); diagnostics.setText("Diagnostics"); diagnostics.setOnClickListener(v -> startActivity(new android.content.Intent(this, ProbeActivity.class))); root.addView(diagnostics);
        setContentView(root);
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) { open(); }
            public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { }
            public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { close(); return true; }
            public void onSurfaceTextureUpdated(SurfaceTexture t) { }
        });
        status.setText("Camera access is needed for preview. Capture modes are unverified; run device validation before use.");
    }
    private void requestCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
        else open();
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 1 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) open();
        else status.setText("Camera permission denied. Grant it in Settings or retry to use preview.");
    }
    @Override protected void onResume() { super.onResume(); if (preview.isAvailable()) open(); }
    @Override protected void onPause() { close(); super.onPause(); }
    private CameraManager manager() { return (CameraManager)getSystemService(CAMERA_SERVICE); }
    private String choose() throws CameraAccessException {
        String best = null; float score = Float.MAX_VALUE;
        for (String id : manager().getCameraIdList()) {
            CameraCharacteristics c = manager().getCameraCharacteristics(id);
            Integer facing = c.get(CameraCharacteristics.LENS_FACING);
            float[] focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            android.util.SizeF sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            if (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK || focal == null || focal.length == 0) continue;
            // Prefer a field of view near a conventional 26 mm equivalent where sensor size is known.
            float equivalent = sensor == null ? focal[0] * 7 : focal[0] * 43.27f / (float)Math.hypot(sensor.getWidth(), sensor.getHeight());
            float candidate = Math.abs(equivalent - 26);
            if (candidate < score) { score = candidate; best = id; }
        }
        return best;
    }
    private void open() {
        if (camera != null || opening || !preview.isAvailable() || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        final int current = ++generation;
        opening = true;
        try {
            selected = choose(); if (selected == null) { opening = false; status.setText("No public rear camera found."); return; }
            manager().openCamera(selected, new CameraDevice.StateCallback() {
                public void onOpened(CameraDevice device) {
                    if (current != generation || isFinishing()) { device.close(); return; }
                    opening = false; camera = device;
                    try {
                        SurfaceTexture texture = preview.getSurfaceTexture(); if (texture == null) { close(); return; }
                        texture.setDefaultBufferSize(640,480); Surface surface = new Surface(texture);
                        device.createCaptureSession(Collections.singletonList(surface), new CameraCaptureSession.StateCallback() {
                            public void onConfigured(CameraCaptureSession s) {
                                if (current != generation) { s.close(); surface.release(); return; }
                                session = s;
                                try { CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW); b.addTarget(surface); s.setRepeatingRequest(b.build(), null, null); status.setText("Rear camera " + selected + " preview. Modes are unverified."); }
                                catch (CameraAccessException | IllegalStateException e) { status.setText("Preview failed: " + e.getMessage()); }
                            }
                            public void onConfigureFailed(CameraCaptureSession s) { surface.release(); status.setText("Preview configuration failed."); }
                            public void onClosed(CameraCaptureSession s) { surface.release(); }
                        }, null);
                    } catch (CameraAccessException | IllegalStateException e) { status.setText("Session failed: " + e.getMessage()); close(); }
                }
                public void onDisconnected(CameraDevice device) { device.close(); if (current == generation) { opening = false; camera = null; status.setText("Camera disconnected."); } }
                public void onError(CameraDevice device, int error) { device.close(); if (current == generation) { opening = false; camera = null; status.setText("Camera error " + error); } }
            }, null);
        } catch (CameraAccessException | SecurityException e) { opening = false; status.setText("Camera unavailable: " + e.getMessage()); }
    }
    private void close() { generation++; opening = false; if (session != null) { session.close(); session = null; } if (camera != null) { camera.close(); camera = null; } }
    private void inventory() {
        StringBuilder b = new StringBuilder("Preliminary inventory; capture and timing not tested.\nModel: ").append(android.os.Build.MODEL).append("\nAPI: ").append(android.os.Build.VERSION.SDK_INT).append("\nABI: ").append(Arrays.toString(android.os.Build.SUPPORTED_ABIS));
        try { for (String id : manager().getCameraIdList()) { CameraCharacteristics c = manager().getCameraCharacteristics(id); b.append("\nCamera ").append(id).append(" facing ").append(c.get(CameraCharacteristics.LENS_FACING)).append(" hardware ").append(c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)).append(" focal ").append(Arrays.toString(c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS))).append(" capabilities ").append(Arrays.toString(c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES))); } }
        catch (CameraAccessException e) { b.append("\nInventory failed: ").append(e.getMessage()); }
        new android.app.AlertDialog.Builder(this).setTitle("Diagnostics").setMessage(b.toString()).setPositiveButton("Close", null).show();
    }
}
