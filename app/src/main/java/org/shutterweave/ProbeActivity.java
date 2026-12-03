package org.shutterweave;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.*;
import android.util.Size;
import android.view.View;
import android.widget.*;
import org.json.*;
import java.nio.ByteBuffer;
import java.util.*;

/** Small, foreground-only delivery probe. Evidence is never used to qualify a mode. */
public final class ProbeActivity extends Activity {
    private HandlerThread thread; private Handler worker; private CameraDevice device; private CameraCaptureSession session;
    private ImageReader reader; private int generation; private TextView text; private Button run; private JSONObject report;
    private final Map<Long, Sample> images = new LinkedHashMap<>();
    private final Map<Long, TotalCaptureResult> results = new LinkedHashMap<>();
    private int pairs, drops, failures; private String id; private int format; private boolean repeating;
    private static final class Sample { final long arrival; final double mean; final int row, pixel, left, top, width, height; Sample(long a, double m, int r, int p, Rect c) { arrival=a; mean=m; row=r; pixel=p; left=c.left; top=c.top; width=c.width(); height=c.height(); } }
    @Override public void onCreate(Bundle b) { super.onCreate(b);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        text = new TextView(this); ScrollView scroll = new ScrollView(this); scroll.addView(text); root.addView(scroll, new LinearLayout.LayoutParams(-1,0,1));
        Spinner choice = new Spinner(this); String[] options = {"YUV still", "YUV repeating (5 s)", "RAW still", "RAW repeating (5 s)"}; choice.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, options)); root.addView(choice);
        run = new Button(this); run.setText("Run delivery probe"); run.setOnClickListener(v -> startProbe(choice.getSelectedItemPosition())); root.addView(run);
        Button save = new Button(this); save.setText("Export report"); save.setOnClickListener(v -> { if (report != null) { Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"shutterweave-probe.json"); startActivityForResult(i, 7); } }); root.addView(save);
        setContentView(root); show("Choose a delivery probe. Results are preliminary; no mode is qualified. Capture-only session, without preview.");
    }
    private void show(String s) { runOnUiThread(() -> text.setText(s)); }
    @Override protected void onResume() { super.onResume(); thread = new HandlerThread("probe-camera"); thread.start(); worker = new Handler(thread.getLooper()); }
    @Override protected void onPause() { if (worker != null) { worker.removeCallbacksAndMessages(null); worker.post(this::closeResources); thread.quitSafely(); worker=null; run.setEnabled(true); } super.onPause(); }
    @Override protected void onActivityResult(int request, int result, Intent data) { super.onActivityResult(request,result,data); if (request == 7 && result == RESULT_OK && data != null && report != null) try (java.io.OutputStream out = getContentResolver().openOutputStream(data.getData())) { if (out != null) out.write(report.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8)); } catch (Exception e) { show("Export failed: " + e); } }
    private void startProbe(int option) {
        if (worker == null || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { show("Grant camera permission on the main screen first."); return; }
        run.setEnabled(false); worker.post(() -> begin(option));
    }
    private void begin(int option) {
        closeResources(); final int g=++generation; images.clear(); results.clear(); pairs=0; drops=0; failures=0;
        format = option >= 2 ? ImageFormat.RAW_SENSOR : ImageFormat.YUV_420_888; repeating = (option % 2)==1;
        try {
            CameraManager manager=(CameraManager)getSystemService(CAMERA_SERVICE); id=select(manager);
            if (id==null) { finishRun("No rear camera"); return; }
            CameraCharacteristics c=manager.getCameraCharacteristics(id); StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] sizes=map == null ? null : map.getOutputSizes(format);
            report=new JSONObject(); report.put("schema",1); report.put("model",Build.MODEL); report.put("api",Build.VERSION.SDK_INT); report.put("abis",new JSONArray(Arrays.asList(Build.SUPPORTED_ABIS))); report.put("camera",id); report.put("format",format==ImageFormat.RAW_SENSOR?"RAW_SENSOR":"YUV_420_888"); report.put("pattern",repeating?"repeating":"still"); report.put("preview",false); report.put("advertised",sizes!=null && sizes.length>0); report.put("configured",false); report.put("frames",new JSONArray());
            if (sizes==null || sizes.length==0) { finishRun("Format not advertised"); return; }
            // Start with a small advertised output for bounded diagnostic traffic.
            Size size=Collections.min(Arrays.asList(sizes), Comparator.comparingLong(s -> (long)s.getWidth()*s.getHeight())); report.put("width",size.getWidth()); report.put("height",size.getHeight());
            reader=ImageReader.newInstance(size.getWidth(),size.getHeight(),format,3);
            reader.setOnImageAvailableListener(r -> { Image image=null; try { while ((image=r.acquireNextImage())!=null) { try { if (g!=generation) continue; Sample sample=sample(image); images.put(image.getTimestamp(),sample); pair(image.getTimestamp()); trim(); } finally { image.close(); } } } catch (IllegalStateException e) { failures++; } },worker);
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { finishRun("Camera permission revoked"); return; }
            manager.openCamera(id,new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) { if (g!=generation) { d.close(); return; } device=d; configure(g); }
                @Override public void onDisconnected(CameraDevice d) { d.close(); if(g==generation) finishRun("Camera disconnected"); }
                @Override public void onError(CameraDevice d,int error) { d.close(); if(g==generation) finishRun("Camera error " + error); }
            },worker);
            worker.postDelayed(() -> { if(g==generation) finishRun("Deadline reached"); }, 12000);
        } catch(Exception e) { finishRun("Setup failed: " + e); }
    }
    private String select(CameraManager m) throws CameraAccessException {
        String best=null; double distance=Double.MAX_VALUE;
        for(String candidate:m.getCameraIdList()) { CameraCharacteristics c=m.getCameraCharacteristics(candidate); Integer facing=c.get(CameraCharacteristics.LENS_FACING); float[] f=c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS); android.util.SizeF sensor=c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE); if(facing==null || facing!=CameraCharacteristics.LENS_FACING_BACK || f==null || f.length==0) continue; double eq=sensor==null?f[0]*7:f[0]*43.27/Math.hypot(sensor.getWidth(),sensor.getHeight()); if(Math.abs(eq-26)<distance) { distance=Math.abs(eq-26); best=candidate; } } return best;
    }
    private void configure(int g) { try { device.createCaptureSession(Collections.singletonList(reader.getSurface()),new CameraCaptureSession.StateCallback() {
        @Override public void onConfigured(CameraCaptureSession s) { if(g!=generation) { s.close(); return; } session=s; try { report.put("configured",true); CaptureRequest.Builder b=device.createCaptureRequest(repeating?CameraDevice.TEMPLATE_PREVIEW:CameraDevice.TEMPLATE_STILL_CAPTURE); b.addTarget(reader.getSurface()); b.set(CaptureRequest.FLASH_MODE,CaptureRequest.FLASH_MODE_OFF); b.setTag(repeating?"repeat":"still"); CameraCaptureSession.CaptureCallback cb=new CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureCompleted(CameraCaptureSession ss,CaptureRequest request,TotalCaptureResult result) { if(g!=generation) return; Long ts=result.get(CaptureResult.SENSOR_TIMESTAMP); if(ts!=null) { results.put(ts,result); pair(ts); trim(); } else failures++; }
            @Override public void onCaptureFailed(CameraCaptureSession ss,CaptureRequest request,CaptureFailure failure) { if(g==generation) failures++; }
        }; if(repeating) { s.setRepeatingRequest(b.build(),cb,worker); worker.postDelayed(() -> { if(g==generation) { try { s.stopRepeating(); } catch(Exception ignored) {} worker.postDelayed(() -> { if(g==generation) finishRun("Repeating probe complete"); },2000); } },5000); } else s.capture(b.build(),cb,worker);
        } catch(Exception e) { finishRun("Request failed: " + e); } }
        @Override public void onConfigureFailed(CameraCaptureSession s) { if(g==generation) finishRun("Session configuration failed"); }
    },worker); } catch(Exception e) { finishRun("Configuration failed: " + e); } }
    private Sample sample(Image image) { Image.Plane p=image.getPlanes()[0]; ByteBuffer b=p.getBuffer(); Rect c=image.getCropRect(); int row=p.getRowStride(), pixel=p.getPixelStride(), base=b.position(); long sum=0; int count=0; int step=Math.max(1,Math.min(c.width(),c.height())/32); for(int y=c.top;y<c.bottom;y+=step) for(int x=c.left;x<c.right;x+=step) { int pos=base+y*row+x*pixel; if(pos>=base && pos+(format==ImageFormat.RAW_SENSOR?1:0)<b.limit()) { sum+=format==ImageFormat.RAW_SENSOR ? ((b.get(pos)&255)|((b.get(pos+1)&255)<<8)) : (b.get(pos)&255); count++; } } return new Sample(SystemClock.elapsedRealtimeNanos(),count==0?0:(double)sum/count,row,pixel,c); }
    private void pair(long ts) { Sample image=images.get(ts); TotalCaptureResult result=results.get(ts); if(image==null || result==null) return; images.remove(ts); results.remove(ts); pairs++; try { JSONObject f=new JSONObject(); f.put("timestampNs",ts); f.put("frame",result.getFrameNumber()); f.put("tag",String.valueOf(result.getRequest().getTag())); f.put("imageArrivalElapsedNs",image.arrival); f.put("sampleMeanCode",image.mean); f.put("rowStride",image.row); f.put("pixelStride",image.pixel); f.put("cropLeft",image.left); f.put("cropTop",image.top); f.put("cropWidth",image.width); f.put("cropHeight",image.height); f.put("exposureNs",result.get(CaptureResult.SENSOR_EXPOSURE_TIME)); f.put("sensitivity",result.get(CaptureResult.SENSOR_SENSITIVITY)); f.put("frameDurationNs",result.get(CaptureResult.SENSOR_FRAME_DURATION)); report.getJSONArray("frames").put(f); } catch(JSONException ignored) {} if(!repeating) finishRun("Still pair received"); }
    private void trim() { while(images.size()>16) { images.remove(images.keySet().iterator().next()); drops++; } while(results.size()>16) { results.remove(results.keySet().iterator().next()); drops++; } }
    private void finishRun(String message) { try { if(report!=null) { report.put("status",message); report.put("matched",pairs); report.put("unmatchedImages",images.size()); report.put("unmatchedResults",results.size()); report.put("evicted",drops); report.put("failures",failures); report.put("qualification","unverified"); } } catch(JSONException ignored) {} String summary=message + "\nMatched: " + pairs + "  unmatched images: " + images.size() + "  unmatched results: " + results.size() + "  evicted: " + drops + "  failures: " + failures + "\nAll modes remain unverified."; closeResources(); show(summary); runOnUiThread(() -> run.setEnabled(true)); }
    private void closeResources() { generation++; if(session!=null) { session.close(); session=null; } if(device!=null) { device.close(); device=null; } if(reader!=null) { reader.close(); reader=null; } }
}
