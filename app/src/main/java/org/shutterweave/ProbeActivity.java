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
import org.shutterweave.core.TimestampPairer;
import java.util.*;

/** Small, foreground-only delivery probe. Evidence is never used to qualify a mode. */
public final class ProbeActivity extends Activity {
    private HandlerThread thread; private Handler worker; private CameraDevice device; private CameraCaptureSession session;
    private ImageReader reader; private android.view.Surface previewSurface; private android.view.TextureView preview; private CheckBox withPreview, manual; private EditText exposureMs, sensitivity; private Long requestedNs; private Integer requestedIso; private int generation; private TextView text; private Button run; private JSONObject report;
    private TimestampPairer<Sample, TotalCaptureResult> pairer;
    private boolean running; private int pairs, drops, failures, started, completedSequences, abortedSequences; private String id; private int format; private boolean repeating;
    private static final class Sample { final long arrival; final double mean; final int row, pixel, left, top, width, height; Sample(long a, double m, int r, int p, Rect c) { arrival=a; mean=m; row=r; pixel=p; left=c.left; top=c.top; width=c.width(); height=c.height(); } }
    @Override public void onCreate(Bundle b) { super.onCreate(b);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        text = new TextView(this); ScrollView scroll = new ScrollView(this); scroll.addView(text); root.addView(scroll, new LinearLayout.LayoutParams(-1,0,1));
        preview = new android.view.TextureView(this); root.addView(preview, new LinearLayout.LayoutParams(-1, 300));
        manual = new CheckBox(this); manual.setText("Manual exposure (up to 1000 ms)"); root.addView(manual);
        LinearLayout controls = new LinearLayout(this); controls.setOrientation(LinearLayout.HORIZONTAL);
        exposureMs = new EditText(this); exposureMs.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); exposureMs.setHint("Exposure ms"); exposureMs.setText("10"); controls.addView(exposureMs, new LinearLayout.LayoutParams(0,-2,1));
        sensitivity = new EditText(this); sensitivity.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); sensitivity.setHint("ISO"); sensitivity.setText("100"); controls.addView(sensitivity, new LinearLayout.LayoutParams(0,-2,1)); root.addView(controls);
        withPreview = new CheckBox(this); withPreview.setText("Include preview surface (experimental combination)"); root.addView(withPreview);
        Spinner choice = new Spinner(this); String[] options = {"YUV still", "YUV repeating (5 s)", "RAW still", "RAW repeating (5 s)"}; choice.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, options)); root.addView(choice);
        run = new Button(this); run.setText("Run delivery probe"); run.setOnClickListener(v -> startProbe(choice.getSelectedItemPosition())); root.addView(run);
        Button save = new Button(this); save.setText("Export report"); save.setOnClickListener(v -> { if (report != null) { Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"shutterweave-probe.json"); startActivityForResult(i, 7); } }); root.addView(save);
        setContentView(root); show("Choose a delivery probe. Results are preliminary; no mode is qualified. Capture-only session, without preview.");
    }
    private void show(String s) { runOnUiThread(() -> text.setText(s)); }
    @Override protected void onResume() { super.onResume(); thread = new HandlerThread("probe-camera"); thread.start(); worker = new Handler(thread.getLooper()); }
    @Override protected void onPause() {
        if (worker != null) {
            Handler owner = worker; HandlerThread ownerThread = thread;
            owner.removeCallbacksAndMessages(null);
            java.util.concurrent.CountDownLatch closed = new java.util.concurrent.CountDownLatch(1);
            owner.post(() -> { try { if (running) finishRun("Interrupted by backgrounding"); else closeResources(); } finally { closed.countDown(); } });
            try { closed.await(2, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            ownerThread.quitSafely(); worker=null; run.setEnabled(true);
        }
        super.onPause();
    }
    @Override protected void onActivityResult(int request, int result, Intent data) { super.onActivityResult(request,result,data); if (request == 7 && result == RESULT_OK && data != null && report != null) try (java.io.OutputStream out = getContentResolver().openOutputStream(data.getData())) { if (out != null) out.write(report.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8)); } catch (Exception e) { show("Export failed: " + e); } }
    private void startProbe(int option) {
        if (worker == null || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { show("Grant camera permission on the main screen first."); return; }
        Long exp = null; Integer iso = null;
        if (manual.isChecked()) { try { long ms = Long.parseLong(exposureMs.getText().toString()); int value = Integer.parseInt(sensitivity.getText().toString()); if (ms < 1 || ms > 1000 || value < 1) throw new NumberFormatException(); exp = ms * 1_000_000L; iso = value; } catch (NumberFormatException e) { show("Enter an exposure from 1 to 1000 ms and a positive ISO."); return; } }
        final Long expValue = exp; final Integer isoValue = iso;
        boolean previewRequested = withPreview.isChecked(); android.graphics.SurfaceTexture texture = previewRequested ? preview.getSurfaceTexture() : null;
        if (previewRequested && texture == null) { show("Preview surface is not ready. Try again."); return; }
        if (texture != null) texture.setDefaultBufferSize(640, 480);
        run.setEnabled(false); worker.post(() -> begin(option, texture, expValue, isoValue));
    }
    private void begin(int option, android.graphics.SurfaceTexture texture, Long exposure, Integer iso) {
        closeResources(); final int g=++generation; running=true; report=null; pairs=0; drops=0; failures=0; started=0; completedSequences=0; abortedSequences=0;
        previewSurface = texture == null ? null : new android.view.Surface(texture); requestedNs=exposure; requestedIso=iso;
        pairer = new TimestampPairer<>(g, 16, 2_000_000_000L, new TimestampPairer.Listener<Sample, TotalCaptureResult>() {
            public void matched(long ts, Sample image, TotalCaptureResult result) { recordPair(ts, image, result); }
            public void discardedImage(Sample image, String reason) { drops++; }
            public void discardedResult(TotalCaptureResult result, String reason) { drops++; }
        });
        format = option >= 2 ? ImageFormat.RAW_SENSOR : ImageFormat.YUV_420_888; repeating = (option % 2)==1;
        try {
            CameraManager manager=(CameraManager)getSystemService(CAMERA_SERVICE); id=select(manager);
            if (id==null) { finishRun("No rear camera"); return; }
            CameraCharacteristics c=manager.getCameraCharacteristics(id); StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] sizes=map == null ? null : map.getOutputSizes(format);
            if (requestedNs != null) {
                int[] caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES); boolean supports = false;
                if (caps != null) for (int capability : caps) if (capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) supports = true;
                android.util.Range<Long> expRange = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE); android.util.Range<Integer> isoRange = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
                if (!supports || expRange == null || isoRange == null || !expRange.contains(requestedNs) || !isoRange.contains(requestedIso)) { finishRun("Manual sensor settings unavailable or outside advertised range"); return; }
            }
            report=new JSONObject(); report.put("schema",1); report.put("model",Build.MODEL); report.put("firmwareDigest", firmwareDigest()); report.put("api",Build.VERSION.SDK_INT); report.put("abis",new JSONArray(Arrays.asList(Build.SUPPORTED_ABIS))); report.put("camera",id); report.put("format",format==ImageFormat.RAW_SENSOR?"RAW_SENSOR":"YUV_420_888"); report.put("pattern",repeating?"repeating":"still"); report.put("preview",previewSurface != null); report.put("advertised",sizes!=null && sizes.length>0); report.put("configured",false); report.put("requestedExposureNs", requestedNs); report.put("requestedIso",requestedIso);
            report.put("hardwareLevel",c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)); report.put("timestampSource",c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)); report.put("syncMaxLatency",c.get(CameraCharacteristics.SYNC_MAX_LATENCY)); report.put("pipelineMaxDepth",c.get(CameraCharacteristics.REQUEST_PIPELINE_MAX_DEPTH)); report.put("exposureRange",String.valueOf(c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE))); report.put("sensitivityRange",String.valueOf(c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE))); report.put("frames",new JSONArray());
            if (sizes==null || sizes.length==0) { finishRun("Format not advertised"); return; }
            // Start with a small advertised output for bounded diagnostic traffic.
            Size size=Collections.min(Arrays.asList(sizes), Comparator.comparingLong(s -> (long)s.getWidth()*s.getHeight())); report.put("width",size.getWidth()); report.put("height",size.getHeight()); report.put("minimumFrameDurationNs",map.getOutputMinFrameDuration(format,size)); report.put("stallDurationNs",map.getOutputStallDuration(format,size)); report.put("cfaArrangement",c.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)); report.put("physicalCameraIds",new JSONArray(c.getPhysicalCameraIds()));
            JSONArray availableSizes = new JSONArray(); for (Size available : sizes) availableSizes.put(available.toString()); report.put("advertisedSizes",availableSizes);
            reader=ImageReader.newInstance(size.getWidth(),size.getHeight(),format,3);
            reader.setOnImageAvailableListener(r -> { Image image=null; try { while ((image=r.acquireNextImage())!=null) { try { if (g!=generation) continue; Sample sample=sample(image); pairer.image(g, image.getTimestamp(), SystemClock.elapsedRealtimeNanos(), sample); } finally { image.close(); } } } catch (IllegalStateException e) { failures++; } },worker);
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { finishRun("Camera permission revoked"); return; }
            manager.openCamera(id,new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) { if (g!=generation) { d.close(); return; } device=d; configure(g); }
                @Override public void onDisconnected(CameraDevice d) { d.close(); if(g==generation) finishRun("Camera disconnected"); }
                @Override public void onError(CameraDevice d,int error) { d.close(); if(g==generation) finishRun("Camera error " + error); }
            },worker);
            worker.postDelayed(() -> { if(g==generation) finishRun("Deadline reached"); }, 12000);
        } catch(Exception e) { finishRun("Setup failed: " + e); }
    }
    private static String firmwareDigest() throws java.security.NoSuchAlgorithmException {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(Build.FINGERPRINT.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder text = new StringBuilder(); for (byte b : digest) text.append(String.format(java.util.Locale.ROOT, "%02x", b & 255)); return text.toString();
    }
    private String select(CameraManager m) throws CameraAccessException {
        String best=null; double distance=Double.MAX_VALUE;
        for(String candidate:m.getCameraIdList()) { CameraCharacteristics c=m.getCameraCharacteristics(candidate); Integer facing=c.get(CameraCharacteristics.LENS_FACING); float[] f=c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS); android.util.SizeF sensor=c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE); if(facing==null || facing!=CameraCharacteristics.LENS_FACING_BACK || f==null || f.length==0) continue; double eq=sensor==null?f[0]*7:f[0]*43.27/Math.hypot(sensor.getWidth(),sensor.getHeight()); if(Math.abs(eq-26)<distance) { distance=Math.abs(eq-26); best=candidate; } } return best;
    }
    private void configure(int g) { try { device.createCaptureSession(previewSurface == null ? Collections.singletonList(reader.getSurface()) : Arrays.asList(reader.getSurface(), previewSurface),new CameraCaptureSession.StateCallback() {
        @Override public void onConfigured(CameraCaptureSession s) { if(g!=generation) { s.close(); return; } session=s; try { report.put("configured",true); CaptureRequest.Builder b=device.createCaptureRequest(repeating?CameraDevice.TEMPLATE_PREVIEW:CameraDevice.TEMPLATE_STILL_CAPTURE); b.addTarget(reader.getSurface()); if (previewSurface != null) b.addTarget(previewSurface); b.set(CaptureRequest.FLASH_MODE,CaptureRequest.FLASH_MODE_OFF); if (requestedNs != null) { b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF); b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,requestedNs); b.set(CaptureRequest.SENSOR_SENSITIVITY,requestedIso); } b.setTag(repeating?"repeat":"still"); CameraCaptureSession.CaptureCallback cb=new CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureStarted(CameraCaptureSession ss, CaptureRequest request, long timestamp, long frameNumber) { if(g==generation) started++; }
            @Override public void onCaptureSequenceCompleted(CameraCaptureSession ss, int sequenceId, long frameNumber) { if(g==generation) completedSequences++; }
            @Override public void onCaptureSequenceAborted(CameraCaptureSession ss, int sequenceId) { if(g==generation) abortedSequences++; }
            @Override public void onCaptureCompleted(CameraCaptureSession ss,CaptureRequest request,TotalCaptureResult result) { if(g!=generation) return; Long ts=result.get(CaptureResult.SENSOR_TIMESTAMP); if(ts!=null) { pairer.result(g, ts, SystemClock.elapsedRealtimeNanos(), result); } else failures++; }
            @Override public void onCaptureFailed(CameraCaptureSession ss,CaptureRequest request,CaptureFailure failure) { if(g==generation) failures++; }
        }; if(repeating) { s.setRepeatingRequest(b.build(),cb,worker); worker.postDelayed(() -> { if(g==generation) { try { s.stopRepeating(); } catch(Exception ignored) {} worker.postDelayed(() -> { if(g==generation) finishRun("Repeating probe complete"); },2000); } },5000); } else s.capture(b.build(),cb,worker);
        } catch(Exception e) { finishRun("Request failed: " + e); } }
        @Override public void onConfigureFailed(CameraCaptureSession s) { if(g==generation) finishRun("Session configuration failed"); }
    },worker); } catch(Exception e) { finishRun("Configuration failed: " + e); } }
    private Sample sample(Image image) { Image.Plane p=image.getPlanes()[0]; ByteBuffer b=p.getBuffer(); Rect c=image.getCropRect(); int row=p.getRowStride(), pixel=p.getPixelStride(), base=b.position(); long sum=0; int count=0; int step=Math.max(1,Math.min(c.width(),c.height())/32); for(int y=c.top;y<c.bottom;y+=step) for(int x=c.left;x<c.right;x+=step) { int pos=base+y*row+x*pixel; if(pos>=base && pos+(format==ImageFormat.RAW_SENSOR?1:0)<b.limit()) { sum+=format==ImageFormat.RAW_SENSOR ? ((b.get(pos)&255)|((b.get(pos+1)&255)<<8)) : (b.get(pos)&255); count++; } } return new Sample(SystemClock.elapsedRealtimeNanos(),count==0?0:(double)sum/count,row,pixel,c); }
    private void recordPair(long ts, Sample image, TotalCaptureResult result) { pairs++; try { JSONObject f=new JSONObject(); f.put("timestampNs",ts); f.put("frame",result.getFrameNumber()); f.put("tag",String.valueOf(result.getRequest().getTag())); f.put("imageArrivalElapsedNs",image.arrival); f.put("sampleMeanCode",image.mean); f.put("rowStride",image.row); f.put("pixelStride",image.pixel); f.put("cropLeft",image.left); f.put("cropTop",image.top); f.put("cropWidth",image.width); f.put("cropHeight",image.height); f.put("exposureNs",result.get(CaptureResult.SENSOR_EXPOSURE_TIME)); f.put("sensitivity",result.get(CaptureResult.SENSOR_SENSITIVITY)); f.put("frameDurationNs",result.get(CaptureResult.SENSOR_FRAME_DURATION)); report.getJSONArray("frames").put(f); } catch(JSONException ignored) {} if(!repeating) { final int g=generation; worker.post(() -> { if (g == generation) finishRun("Still pair received"); }); } }
    private void finishRun(String message) { running=false; try { if(report!=null) { report.put("status",message); report.put("matched",pairs); report.put("unmatchedImages",(pairer==null?0:pairer.pendingImages())); report.put("unmatchedResults",(pairer==null?0:pairer.pendingResults())); report.put("evicted",drops); report.put("failures",failures); report.put("started",started); report.put("sequencesCompleted",completedSequences); report.put("sequencesAborted",abortedSequences); report.put("qualification","unverified"); } } catch(JSONException ignored) {} String summary=message + "\nMatched: " + pairs + "  unmatched images: " + (pairer==null?0:pairer.pendingImages()) + "  unmatched results: " + (pairer==null?0:pairer.pendingResults()) + "  evicted: " + drops + "  failures: " + failures + "\nAll modes remain unverified."; closeResources(); show(summary); runOnUiThread(() -> run.setEnabled(true)); }
    private void closeResources() { generation++; if(pairer!=null) { pairer.reset(generation); pairer=null; } if(session!=null) { session.close(); session=null; } if(device!=null) { device.close(); device=null; } if(reader!=null) { reader.close(); reader=null; } if(previewSurface!=null) { previewSurface.release(); previewSurface=null; } }
}
