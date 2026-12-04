package org.shutterweave;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.TextureView;
import android.widget.*;
import org.shutterweave.camera.PreviewController;

/** Foreground launcher; experimental capture and device diagnostics are separate. */
public final class MainActivity extends Activity {
    private TextView status; private PreviewController preview;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        status=new TextView(this); status.setPadding(16,16,16,16); root.addView(status);
        TextureView texture=new TextureView(this); root.addView(texture,new LinearLayout.LayoutParams(-1,0,1));
        Spinner modes=new Spinner(this); String[] modeNames={"Night HDR", "Long Exposure", "Light Trails"}; modes.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,modeNames)); root.addView(modes);
        Button modeStatus=new Button(this); modeStatus.setText("Why is this mode unavailable?"); modeStatus.setOnClickListener(v -> {
            String reason;
            switch(modes.getSelectedItemPosition()) {
                case 0: reason="Night HDR needs verified exposure response, calibrated RAW or processed brackets, and matched-scene comparisons. The release capture recipe is not implemented yet."; break;
                case 1: reason="Long Exposure needs a measured repeating stream, motion comparison and a qualified response. An unverified average trial is available in Diagnostics."; break;
                default: reason="Light Trails needs a registered background, static false-trigger test and a timed moving-light continuity test. An unverified trial is available in Diagnostics.";
            }
            new android.app.AlertDialog.Builder(this).setTitle(modeNames[modes.getSelectedItemPosition()] + " — unverified").setMessage(reason).setPositiveButton("Open diagnostics",(dialog,which) -> startActivity(new Intent(this,ProbeActivity.class))).setNegativeButton("Close",null).show();
        }); root.addView(modeStatus);
        Button permission=new Button(this); permission.setText("Grant camera access / retry"); permission.setOnClickListener(v -> requestCamera()); root.addView(permission);
        Button diagnostics=new Button(this); diagnostics.setText("Diagnostics and experimental trials"); diagnostics.setOnClickListener(v -> startActivity(new Intent(this,ProbeActivity.class))); root.addView(diagnostics);
        setContentView(root); preview=new PreviewController(this,texture,status::setText);
        status.setText("Camera access is needed for preview. Capture modes are unverified; run device validation before use.");
    }
    private void requestCamera() {
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.CAMERA},1);
        else preview.open();
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(code,permissions,results);
        if(code==1 && results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED) preview.open();
        else status.setText("Camera permission denied. Grant it in Settings or retry to use preview.");
    }
    @Override protected void onResume() { super.onResume(); preview.resume(); }
    @Override protected void onPause() { preview.pause(); super.onPause(); }
}
