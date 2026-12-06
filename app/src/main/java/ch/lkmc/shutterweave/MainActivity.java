package ch.lkmc.shutterweave;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.TextureView;
import android.widget.*;
import ch.lkmc.shutterweave.camera.PreviewController;
import ch.lkmc.shutterweave.core.CaptureMode;
import ch.lkmc.shutterweave.core.ReleaseEvidence;
import ch.lkmc.shutterweave.profile.ReleaseProfileStore;

/** Foreground launcher; experimental capture and device diagnostics are separate. */
public final class MainActivity extends Activity {
    private TextView status; private PreviewController preview;
    private Spinner modes;
    private Button captureButton, permissionButton;
    private TextView qualification;
    private static final int IMPORT_ACCEPTANCE = 19;
    private static final String[] MODES = {"Night HDR", "Long Exposure", "Light Trails"};
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        status=new TextView(this); status.setPadding(16,16,16,16); root.addView(status);
        TextureView texture=new TextureView(this); root.addView(texture,new LinearLayout.LayoutParams(-1,0,1));
        modes=new Spinner(this); modes.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,MODES)); root.addView(modes);
        TextView durationLabel = new TextView(this);
        EditText seconds = new EditText(this);
        seconds.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        seconds.setText("5");
        seconds.setId(android.view.View.generateViewId());
        durationLabel.setText("Capture window (1–60 seconds)");
        durationLabel.setLabelFor(seconds.getId());
        seconds.setContentDescription("Capture window in seconds");
        root.addView(durationLabel);
        root.addView(seconds);
        qualification = new TextView(this);
        root.addView(qualification);
        captureButton = new Button(this);
        captureButton.setText("Open capture trial");
        captureButton.setOnClickListener(v -> {
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                requestCamera();
                return;
            }
            try {
                int duration = Integer.parseInt(seconds.getText().toString());
                if (duration < 1 || duration > 60) throw new NumberFormatException();
                CaptureMode mode = CaptureMode.values()[modes.getSelectedItemPosition()];
                startActivity(new Intent(this, ProbeActivity.class)
                        .putExtra(ProbeActivity.EXTRA_MODE, mode.name())
                        .putExtra(ProbeActivity.EXTRA_DURATION, duration));
            } catch (NumberFormatException e) {
                seconds.setError("Choose 1 to 60 seconds");
            }
        });
        root.addView(captureButton);
        Button modeStatus=new Button(this); modeStatus.setText("Mode validation"); modeStatus.setOnClickListener(v -> {
            ReleaseEvidence measured = new ReleaseProfileStore(this).load(CaptureMode.values()[modes.getSelectedItemPosition()]);
            String reason;
            switch(modes.getSelectedItemPosition()) {
                case 0: reason="Night HDR needs verified exposure response, calibrated RAW or processed brackets, and matched-scene comparisons."; break;
                case 1: reason="Long Exposure needs a measured repeating stream, motion comparison and a qualified response. An unverified average trial is available in Diagnostics."; break;
                default: reason="Light Trails needs a registered background, static false-trigger test and a timed moving-light continuity test. An unverified trial is available in Diagnostics.";
            }
            new android.app.AlertDialog.Builder(this)
                    .setTitle(MODES[modes.getSelectedItemPosition()])
                    .setMessage(measured == null ? reason : measured.evaluate().getReason())
                    .setPositiveButton("Diagnostics", (dialog,which) -> startActivity(new Intent(this,ProbeActivity.class)))
                    .setNeutralButton("Import validation record", (dialog,which) -> openAcceptanceRecord())
                    .setNegativeButton("Close",null).show();
        }); root.addView(modeStatus);
        permissionButton=new Button(this);
        permissionButton.setText("Grant camera access");
        permissionButton.setOnClickListener(v -> requestCamera());
        root.addView(permissionButton);
        Button handsetTest = new Button(this);
        handsetTest.setText("Run handset test");
        handsetTest.setOnClickListener(v -> startActivity(new Intent(this, ProbeActivity.class)
                .putExtra(ProbeActivity.EXTRA_HANDSET_TEST, true)));
        root.addView(handsetTest);
        Button diagnostics=new Button(this); diagnostics.setText("Diagnostics and experimental trials"); diagnostics.setOnClickListener(v -> startActivity(new Intent(this,ProbeActivity.class))); root.addView(diagnostics);
        SystemInsets.pad(root);
        setContentView(root); preview=new PreviewController(this,texture,status::setText);
        texture.setOnClickListener(v -> preview.focusAndMeter());
        modes.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, android.view.View view, int position, long id) {
                refreshQualification();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        status.setText("Grant camera access to open the preview.");
    }
    private void requestCamera() {
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.CAMERA},1);
        else preview.open();
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(code,permissions,results);
        if (code!=1) return;
        if (results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED) {
            permissionButton.setVisibility(android.view.View.GONE);
            preview.open();
        } else {
            status.setText("Camera permission denied. Allow access in Android Settings or try again.");
        }
    }
    private void refreshQualification() {
        int position = modes.getSelectedItemPosition();
        if (position < 0) return;
        ReleaseEvidence record = new ReleaseProfileStore(this).load(CaptureMode.values()[position]);
        qualification.setText(record == null ? "Unverified on this device" : "Qualified for the tested camera settings");
        captureButton.setText(record == null ? "Open capture trial" : "Capture");
    }

    private void openAcceptanceRecord() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json"), IMPORT_ACCEPTANCE);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != IMPORT_ACCEPTANCE || result != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri source = data.getData();
        new Thread(() -> {
            try (java.io.InputStream in = getContentResolver().openInputStream(source)) {
                if (in == null) throw new java.io.IOException("Could not read the record");
                String message = new ReleaseProfileStore(this).importDocument(in);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    refreshQualification();
                    status.setText(message);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isDestroyed()) status.setText("Acceptance record rejected. " + e.getMessage());
                });
            }
        }, "profile-import").start();
    }

    @Override protected void onResume() {
        super.onResume();
        permissionButton.setVisibility(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED ?
                android.view.View.GONE : android.view.View.VISIBLE);
        preview.resume();
        refreshQualification();
    }
    @Override protected void onPause() { preview.pause(); super.onPause(); }
}
