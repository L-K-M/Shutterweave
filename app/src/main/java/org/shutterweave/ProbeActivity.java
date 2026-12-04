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
    private ImageReader reader; private android.view.Surface previewSurface; private android.view.TextureView preview; private CheckBox withPreview, manual, keepSample, creativeTrial, trailsTrial; private EditText exposureMs, sensitivity, compensation, seconds; private int requestedCompensation; private Long requestedNs, requestedFrameNs; private Size previewSize; private Integer requestedIso; private int generation; private TextView text; private Button run; private JSONObject report;
    private TimestampPairer<Sample, ResultSample> pairer; private org.shutterweave.core.ProfileKey profileKey;
    private final Map<Long, Long> starts = new LinkedHashMap<>();
    private int displayDegrees, sensorDegrees; private Uri lastPhoto; private volatile Trial trial; private long windowNs, firstReceiptNs, lastProgressNs, lastPairNs; private Long firstStartNs; private int outsideWindow; private byte[] trialRgb; private int trialWidth, trialHeight, trialRotation;
    private static final class Trial {
        final java.util.concurrent.ExecutorService executor=java.util.concurrent.Executors.newSingleThreadExecutor();
        org.shutterweave.core.CreativeAverage accumulator; org.shutterweave.core.CreativeTrails trails; final boolean useTrails; Trial(boolean useTrails) { this.useTrails=useTrails; } int width, height, rotation; int skipped; Throwable error; String outcome;
    } private final java.util.concurrent.atomic.AtomicBoolean exportingPhoto=new java.util.concurrent.atomic.AtomicBoolean(); private boolean retainSample, sampleReserved; private Sample matchedSample; private boolean running, draining; private int pairs, drops, failures, started, bufferLost, startMismatch, startMissing, completedSequences, abortedSequences; private String id; private int format; private boolean repeating, ladder; private java.util.List<org.shutterweave.core.ExposureRequest> ladderSchedule; private int ladderIndex; private CameraCaptureSession.CaptureCallback captureCallback;
    private static final class ResultSample { final TotalCaptureResult result; final long arrival; final Long start; ResultSample(TotalCaptureResult r, long a, Long s) { result=r; arrival=a; start=s; } }
    private static final class Sample { final long arrival; final double mean; final double[] cfaMeans; final int row, pixel, left, top, width, height; byte[][] planes; JSONObject layout; int rotation; Sample(long a, double m, double[] means, int r, int p, Rect c) { arrival=a; mean=m; cfaMeans=means; row=r; pixel=p; left=c.left; top=c.top; width=c.width(); height=c.height(); } }
    @Override public void onCreate(Bundle b) { super.onCreate(b);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        text = new TextView(this); root.addView(text);
        preview = new android.view.TextureView(this); root.addView(preview, new LinearLayout.LayoutParams(-1, (int)(120 * getResources().getDisplayMetrics().density)));
        manual = new CheckBox(this); manual.setText("Manual exposure (up to 1000 ms)"); root.addView(manual);
        LinearLayout controls = new LinearLayout(this); controls.setOrientation(LinearLayout.HORIZONTAL);
        exposureMs = new EditText(this); exposureMs.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); exposureMs.setHint("Exposure ms"); exposureMs.setText("10"); controls.addView(exposureMs, new LinearLayout.LayoutParams(0,-2,1));
        sensitivity = new EditText(this); sensitivity.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); sensitivity.setHint("ISO"); sensitivity.setText("100"); controls.addView(sensitivity, new LinearLayout.LayoutParams(0,-2,1)); compensation = new EditText(this); compensation.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED); compensation.setHint("AE steps"); compensation.setText("0"); controls.addView(compensation, new LinearLayout.LayoutParams(0,-2,1)); root.addView(controls);
        creativeTrial = new CheckBox(this); creativeTrial.setText("Experimental YUV creative-average trial"); root.addView(creativeTrial); trailsTrial=new CheckBox(this); trailsTrial.setText("Experimental YUV light-trails trial"); root.addView(trailsTrial); seconds=new EditText(this); seconds.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); seconds.setHint("Repeating window (1–60 seconds)"); seconds.setText("5"); root.addView(seconds);
        keepSample = new CheckBox(this); keepSample.setText("Retain one matched sample (up to 64 MiB)"); root.addView(keepSample);
        withPreview = new CheckBox(this); withPreview.setText("Include preview surface (experimental combination)"); root.addView(withPreview);
        Spinner choice = new Spinner(this); String[] options = {"YUV still", "YUV repeating", "RAW still", "RAW repeating", "YUV exposure ladder", "RAW exposure ladder"}; choice.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, options)); root.addView(choice);
        run = new Button(this); run.setText("Run delivery probe"); run.setOnClickListener(v -> startProbe(choice.getSelectedItemPosition())); root.addView(run);
        Button stop = new Button(this); stop.setText("Stop and drain probe"); stop.setOnClickListener(v -> { Handler owner=worker; if (owner != null) owner.post(() -> stopAndDrain(generation,true)); }); root.addView(stop);
        Button saveTrial = new Button(this); saveTrial.setText("Save experimental result JPEG"); saveTrial.setOnClickListener(v -> {
            byte[] rgb=trialRgb; if(rgb==null) { show("Run the experimental repeating average trial first."); return; }
            if (!exportingPhoto.compareAndSet(false,true)) { show("A JPEG export is already running."); return; }
            int w=trialWidth,h=trialHeight,rotation=trialRotation; new Thread(() -> publishRgb(rgb,w,h,rotation), "average-export").start();
        }); root.addView(saveTrial);
        Button savePhoto = new Button(this); savePhoto.setText("Test JPEG export from retained YUV"); savePhoto.setOnClickListener(v -> {
            Sample sample=matchedSample; if (sample == null || sample.planes == null || sample.planes.length != 3) { show("Retain a matched YUV sample before testing JPEG export."); return; }
            if (!exportingPhoto.compareAndSet(false,true)) { show("A JPEG export is already running."); return; }
            new Thread(() -> exportTestPhoto(sample, sample.rotation), "jpeg-export").start();
        }); root.addView(savePhoto);
        Button viewPhoto = new Button(this); viewPhoto.setText("View last test JPEG"); viewPhoto.setOnClickListener(v -> { if(lastPhoto != null) { try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(lastPhoto,"image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); } catch (android.content.ActivityNotFoundException e) { show("No photo viewer available."); } } else show("No test JPEG saved yet."); }); root.addView(viewPhoto);
        Button saveSample = new Button(this); saveSample.setText("Export matched sample"); saveSample.setOnClickListener(v -> { if (matchedSample != null) { Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"shutterweave-sample.zip"); startActivityForResult(i, 8); } else show("No matched sample retained. Enable sample retention and rerun the probe."); }); root.addView(saveSample);
        Button save = new Button(this); save.setText("Export report"); save.setOnClickListener(v -> { if (report != null) { Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"shutterweave-probe.json"); startActivityForResult(i, 7); } }); root.addView(save);
        ScrollView page = new ScrollView(this); page.addView(root); setContentView(page); show("Choose a delivery probe. Results are preliminary; no mode is qualified. Capture-only session, without preview.");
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
    @Override protected void onActivityResult(int request, int result, Intent data) { super.onActivityResult(request,result,data); if (request == 8 && result == RESULT_OK && data != null && matchedSample != null) { Sample captured = matchedSample; Uri destination = data.getData(); new Thread(() -> exportSample(destination, captured), "sample-export").start(); return; } if (request == 7 && result == RESULT_OK && data != null && report != null) try (java.io.OutputStream out = getContentResolver().openOutputStream(data.getData())) { if (out != null) out.write(report.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8)); } catch (Exception e) { show("Export failed: " + e); } }
    private void startProbe(int option) {
        if (trial != null && !trial.executor.isTerminated()) { show("Finishing the previous trial; please wait."); return; }
        if (worker == null || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { show("Grant camera permission on the main screen first."); return; }
        if (option>=4 && !manual.isChecked()) { show("Enable manual exposure and enter the first ladder exposure and ISO."); return; }
        Long exp = null; Integer iso = null;
        if (manual.isChecked()) { try { long ms = Long.parseLong(exposureMs.getText().toString()); int value = Integer.parseInt(sensitivity.getText().toString()); if (ms < 1 || ms > 1000 || value < 1) throw new NumberFormatException(); exp = ms * 1_000_000L; iso = value; } catch (NumberFormatException e) { show("Enter an exposure from 1 to 1000 ms and a positive ISO."); return; } }
        final Long expValue = exp; final Integer isoValue = iso; final int compensationValue; try { compensationValue = Integer.parseInt(compensation.getText().toString()); } catch (NumberFormatException e) { show("Enter a whole-number AE compensation step."); return; }
        final int duration; try { duration=Integer.parseInt(seconds.getText().toString()); if(duration<1 || duration>60) throw new NumberFormatException(); } catch (NumberFormatException e) { show("Choose a repeating window from 1 to 60 seconds."); return; }
        final boolean savePixels=keepSample.isChecked(), trailRequested=trailsTrial.isChecked(), averageRequested=creativeTrial.isChecked(), trialRequested=averageRequested || trailRequested;
        if (trailRequested && averageRequested) { show("Choose one experimental trial at a time."); return; }
        if (trialRequested && (option!=1 || savePixels)) { show("For the average trial select YUV repeating and disable sample retention."); return; } int displayRotation=getWindowManager().getDefaultDisplay().getRotation(); displayDegrees=displayRotation==android.view.Surface.ROTATION_90?90:displayRotation==android.view.Surface.ROTATION_180?180:displayRotation==android.view.Surface.ROTATION_270?270:0;
        boolean previewRequested = withPreview.isChecked(); android.graphics.SurfaceTexture texture = previewRequested ? preview.getSurfaceTexture() : null;
        if (previewRequested && texture == null) { show("Preview surface is not ready. Try again."); return; }
                run.setEnabled(false); show("Starting camera trial…"); getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); worker.post(() -> begin(option, texture, expValue, isoValue, compensationValue, savePixels, trialRequested, trailRequested, duration));
    }
    private void begin(int option, android.graphics.SurfaceTexture texture, Long exposure, Integer iso, int aeCompensation, boolean savePixels, boolean trialRequested, boolean trailRequested, int duration) {
        closeResources(); final int g=++generation; running=true; draining=false; report=null; profileKey=null; pairs=0; drops=0; failures=0; started=0; bufferLost=0; startMismatch=0; startMissing=0; completedSequences=0; abortedSequences=0; starts.clear(); firstStartNs=null; firstReceiptNs=0; lastProgressNs=0; lastPairNs=0; outsideWindow=0; windowNs=duration*1_000_000_000L; retainSample=savePixels; sampleReserved=false; matchedSample=null; trial=trialRequested ? new Trial(trailRequested) : null; trialRgb=null;
        previewSurface = texture == null ? null : new android.view.Surface(texture); previewSize=null; requestedFrameNs=null; requestedNs=exposure; requestedIso=iso; requestedCompensation=aeCompensation;
        pairer = new TimestampPairer<>(g, 16, 2_000_000_000L, new TimestampPairer.Listener<Sample, ResultSample>() {
            public void matched(long ts, Sample image, ResultSample result) { recordPair(ts, image, result); }
            public void discardedImage(Sample image, String reason) { if (image.planes != null) sampleReserved=false; drops++; }
            public void discardedResult(ResultSample result, String reason) { drops++; }
        });
        format = (option==2 || option==3 || option==5) ? ImageFormat.RAW_SENSOR : ImageFormat.YUV_420_888; repeating = option==1 || option==3; ladder=option>=4; ladderIndex=0; ladderSchedule=null;
        try {
            report=new JSONObject(); report.put("schema",1); report.put("frames",new JSONArray()); report.put("format",format==ImageFormat.RAW_SENSOR?"RAW_SENSOR":"YUV_420_888"); report.put("pattern",ladder?"ladder":repeating?"repeating":"still"); report.put("windowNs",windowNs);
            CameraManager manager=(CameraManager)getSystemService(CAMERA_SERVICE); id=org.shutterweave.camera.CameraSelector.rearWide(manager);
            if (id==null) { finishRun("No rear camera"); return; }
            CameraCharacteristics c=manager.getCameraCharacteristics(id); Integer orientation=c.get(CameraCharacteristics.SENSOR_ORIENTATION); sensorDegrees=orientation==null?0:orientation; StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] sizes=map == null ? null : map.getOutputSizes(format);
            android.util.Range<Integer> compRange = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
            if (requestedNs == null && (compRange == null || !compRange.contains(requestedCompensation))) { finishRun("AE compensation is outside the advertised range"); return; }
            if (texture != null && map != null) {
                Size[] previewSizes=map.getOutputSizes(android.graphics.SurfaceTexture.class);
                if (previewSizes == null || previewSizes.length == 0) { finishRun("No preview output advertised"); return; }
                Size chosen = Collections.min(Arrays.asList(previewSizes), Comparator.comparingLong(s -> Math.abs((long)s.getWidth()*s.getHeight() - 640L*480)));
                previewSize=chosen; texture.setDefaultBufferSize(chosen.getWidth(), chosen.getHeight());
            }
            if (requestedNs != null) {
                int[] caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES); boolean supports = false;
                if (caps != null) for (int capability : caps) if (capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) supports = true;
                android.util.Range<Long> expRange = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE); android.util.Range<Integer> isoRange = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
                int[] aeModes=c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES); boolean aeOff=false; if (aeModes!=null) for(int mode:aeModes) if(mode==CaptureRequest.CONTROL_AE_MODE_OFF) aeOff=true;
                List<CaptureRequest.Key<?>> keys=c.getAvailableCaptureRequestKeys(); boolean keysPresent=keys!=null && keys.contains(CaptureRequest.SENSOR_EXPOSURE_TIME) && keys.contains(CaptureRequest.SENSOR_SENSITIVITY);
                if (!aeOff || !keysPresent || expRange == null || isoRange == null || !expRange.contains(requestedNs) || !isoRange.contains(requestedIso)) { finishRun("Manual sensor keys, AE-off or requested values unavailable"); return; }
                report.put("manualSensorAdvertised",supports);
                if (ladder) { Long maxFrame=c.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION); long ladderMax=Math.min(expRange.getUpper(),1_000_000_000L); if(maxFrame!=null) ladderMax=Math.min(ladderMax,maxFrame); ladderSchedule=org.shutterweave.core.ExposureScheduleKt.exposureLadder(expRange.getLower(),ladderMax,requestedNs,requestedIso,2,1); }
            }
            report.put("publicCameras", inventory(manager)); report.put("model",Build.MODEL); report.put("firmwareDigest", firmwareDigest()); report.put("api",Build.VERSION.SDK_INT); report.put("abis",new JSONArray(Arrays.asList(Build.SUPPORTED_ABIS))); report.put("camera",id); report.put("format",format==ImageFormat.RAW_SENSOR?"RAW_SENSOR":"YUV_420_888"); report.put("pattern",ladder?"ladder":repeating?"repeating":"still"); report.put("preview",previewSurface != null); report.put("advertised",sizes!=null && sizes.length>0); report.put("configured",false); report.put("requestedExposureNs", requestedNs); report.put("requestedIso",requestedIso); report.put("requestedAeCompensation",requestedNs == null ? requestedCompensation : JSONObject.NULL); report.put("aeCompensationRange",String.valueOf(compRange)); report.put("aeCompensationStep",String.valueOf(c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)));
            report.put("hardwareLevel",c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)); report.put("timestampSource",c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)); report.put("syncMaxLatency",c.get(CameraCharacteristics.SYNC_MAX_LATENCY)); report.put("pipelineMaxDepth",c.get(CameraCharacteristics.REQUEST_PIPELINE_MAX_DEPTH)); report.put("exposureRange",String.valueOf(c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE))); report.put("sensitivityRange",String.valueOf(c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)));
            if (sizes==null || sizes.length==0) { finishRun("Format not advertised"); return; }
            // Probe guaranteed maximum RAW or a small advertised YUV stream.
            Comparator<Size> byArea=Comparator.comparingLong(s -> (long)s.getWidth()*s.getHeight()); Size size=format==ImageFormat.RAW_SENSOR ? Collections.max(Arrays.asList(sizes),byArea) : Collections.min(Arrays.asList(sizes),byArea); report.put("width",size.getWidth()); report.put("height",size.getHeight()); report.put("minimumFrameDurationNs",map.getOutputMinFrameDuration(format,size)); report.put("stallDurationNs",map.getOutputStallDuration(format,size));
            if (previewSize!=null) { report.put("previewWidth",previewSize.getWidth()); report.put("previewHeight",previewSize.getHeight()); }
            if (requestedNs!=null) { long minDuration=map.getOutputMinFrameDuration(format,size); if(previewSize!=null) minDuration=Math.max(minDuration,map.getOutputMinFrameDuration(android.graphics.SurfaceTexture.class,previewSize)); long candidate=Math.max(minDuration,requestedNs); Long maxDuration=c.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION); if(maxDuration!=null && candidate>maxDuration) { finishRun("Required frame duration exceeds advertised sensor limit"); return; } requestedFrameNs=candidate; report.put("requestedFrameDurationNs",candidate); } report.put("cfaArrangement",c.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)); report.put("physicalCameraIds",new JSONArray(c.getPhysicalCameraIds()));
            profileKey=new org.shutterweave.core.ProfileKey(Build.MODEL,firmwareDigest(),id,format==ImageFormat.RAW_SENSOR?"RAW_SENSOR":"YUV_420_888",size.getWidth(),size.getHeight(),previewSurface!=null,
                (ladder?"ladder":repeating?"repeating":"still") + ":exp=" + requestedNs + ":iso=" + requestedIso + ":frame=" + requestedFrameNs + ":ae=" + requestedCompensation + ":preview=" + previewSize + ":window=" + windowNs + ":trial=" + (trial==null?"none":trial.useTrails?"trails":"average"));
            JSONArray availableSizes = new JSONArray(); for (Size available : sizes) availableSizes.put(available.toString()); report.put("advertisedSizes",availableSizes);
            reader=ImageReader.newInstance(size.getWidth(),size.getHeight(),format,3);
            reader.setOnImageAvailableListener(r -> { Image image=null; try { while ((image=r.acquireNextImage())!=null) { long timestamp=image.getTimestamp(); Sample owned; try { if (g!=generation) continue; owned=sample(image); if ((retainSample || trial != null) && !sampleReserved) copySample(image, owned); } finally { image.close(); } if (g==generation) pairer.image(g, timestamp, SystemClock.elapsedRealtimeNanos(), owned); } } catch (IllegalStateException e) { failures++; } },worker);
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { finishRun("Camera permission revoked"); return; }
            manager.openCamera(id,new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) { if (g!=generation) { d.close(); return; } device=d; configure(g); }
                @Override public void onDisconnected(CameraDevice d) { d.close(); if(g==generation) finishRun("Camera disconnected"); }
                @Override public void onError(CameraDevice d,int error) { d.close(); if(g==generation) finishRun("Camera error " + error); }
            },worker);
            worker.postDelayed(() -> checkProgress(g), 12000L);
        } catch(Exception e) { finishRun("Setup failed: " + e); }
    }
    private static JSONArray inventory(CameraManager manager) throws CameraAccessException, JSONException {
        JSONArray cameras=new JSONArray(); for(String id:manager.getCameraIdList()) {
            CameraCharacteristics c=manager.getCameraCharacteristics(id); JSONObject item=new JSONObject();
            item.put("id",id); item.put("facing",c.get(CameraCharacteristics.LENS_FACING)); item.put("hardwareLevel",c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL));
            item.put("physicalIds",new JSONArray(c.getPhysicalCameraIds())); JSONArray focals=new JSONArray(); float[] f=c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS); if(f!=null) for(float focal:f) if(Float.isFinite(focal)) focals.put((double)focal); item.put("focalLengthsMm",focals);
            JSONArray capabilities=new JSONArray(); int[] caps=c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES); if(caps!=null) for(int capability:caps) capabilities.put(capability); item.put("capabilities",capabilities); cameras.put(item);
        } return cameras;
    }
    private static String firmwareDigest() throws java.security.NoSuchAlgorithmException {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(Build.FINGERPRINT.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder text = new StringBuilder(); for (byte b : digest) text.append(String.format(java.util.Locale.ROOT, "%02x", b & 255)); return text.toString();
    }
    private void configure(int g) { try { device.createCaptureSession(previewSurface == null ? Collections.singletonList(reader.getSurface()) : Arrays.asList(reader.getSurface(), previewSurface),new CameraCaptureSession.StateCallback() {
        @Override public void onConfigured(CameraCaptureSession s) { if(g!=generation) { s.close(); return; } session=s; try { report.put("configured",true); CaptureRequest.Builder b=device.createCaptureRequest(repeating?CameraDevice.TEMPLATE_PREVIEW:CameraDevice.TEMPLATE_STILL_CAPTURE); b.addTarget(reader.getSurface()); if (previewSurface != null) b.addTarget(previewSurface); b.set(CaptureRequest.FLASH_MODE,CaptureRequest.FLASH_MODE_OFF); if (requestedNs != null) { b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF); b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,requestedNs); b.set(CaptureRequest.SENSOR_SENSITIVITY,requestedIso); if(requestedFrameNs!=null) b.set(CaptureRequest.SENSOR_FRAME_DURATION,requestedFrameNs); } else { b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, requestedCompensation); } b.setTag(repeating?"repeat":"still"); CameraCaptureSession.CaptureCallback cb=new CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureStarted(CameraCaptureSession ss, CaptureRequest request, long timestamp, long frameNumber) { if(g==generation) { if (firstStartNs==null) { firstStartNs=timestamp; firstReceiptNs=SystemClock.elapsedRealtimeNanos(); if (repeating) worker.postDelayed(() -> stopAndDrain(g,false),windowNs/1_000_000L); } started++; starts.put(frameNumber, timestamp); while (starts.size() > 64) starts.remove(starts.keySet().iterator().next()); } }
            @Override public void onCaptureSequenceCompleted(CameraCaptureSession ss, int sequenceId, long frameNumber) { if(g==generation) completedSequences++; }
            @Override public void onCaptureSequenceAborted(CameraCaptureSession ss, int sequenceId) { if(g==generation) abortedSequences++; }
            @Override public void onCaptureCompleted(CameraCaptureSession ss,CaptureRequest request,TotalCaptureResult result) { if(g!=generation) return; Long ts=result.get(CaptureResult.SENSOR_TIMESTAMP); if(ts!=null) { long received=SystemClock.elapsedRealtimeNanos(); pairer.result(g, ts, received, new ResultSample(result, received, starts.remove(result.getFrameNumber()))); } else failures++; }
            @Override public void onCaptureFailed(CameraCaptureSession ss,CaptureRequest request,CaptureFailure failure) { if(g==generation) { failures++; starts.remove(failure.getFrameNumber()); if(ladder) finishRun("Exposure ladder capture failed; partial report"); } }
            @Override public void onCaptureBufferLost(CameraCaptureSession ss, CaptureRequest request, android.view.Surface target, long frameNumber) { if(g==generation && reader != null && target.equals(reader.getSurface())) bufferLost++; }
        }; captureCallback=cb; if(ladder) submitLadder(g); else if(repeating) { s.setRepeatingRequest(b.build(),cb,worker); } else s.capture(b.build(),cb,worker);
        } catch(Exception e) { finishRun("Request failed: " + e); } }
        @Override public void onConfigureFailed(CameraCaptureSession s) { if(g==generation) finishRun("Session configuration failed"); }
    },worker); } catch(Exception e) { finishRun("Configuration failed: " + e); } }
    private void submitLadder(int g) {
        if(g!=generation || !running || draining) return;
        try {
            org.shutterweave.core.ExposureRequest item=ladderSchedule.get(ladderIndex++);
            CaptureRequest.Builder b=device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE); b.addTarget(reader.getSurface()); if(previewSurface!=null) b.addTarget(previewSurface);
            b.set(CaptureRequest.FLASH_MODE,CaptureRequest.FLASH_MODE_OFF); b.set(CaptureRequest.CONTROL_AE_MODE,CaptureRequest.CONTROL_AE_MODE_OFF); b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,item.getExposureNs()); b.set(CaptureRequest.SENSOR_SENSITIVITY,item.getIso()); b.set(CaptureRequest.SENSOR_FRAME_DURATION,Math.max(requestedFrameNs,item.getExposureNs()));
            b.setTag(item.getTag() + (item.getDiscardForSettling()?":settling":":sample")); session.capture(b.build(),captureCallback,worker);
        } catch(Exception e) { finishRun("Exposure ladder request failed: " + e.getMessage()); }
    }
    private void checkProgress(int g) {
        if (g!=generation || !running || draining) return;
        long now=SystemClock.elapsedRealtimeNanos();
        if (lastPairNs==0 || now-lastPairNs >= 12_000_000_000L) {
            draining=true; show("Camera stalled; aborting the trial…");
            try { if(session!=null) session.abortCaptures(); } catch(CameraAccessException | IllegalStateException ignored) { }
            worker.postDelayed(() -> { if(g==generation && running) finishRun("Camera timed out; partial or empty result"); },2000);
        } else worker.postDelayed(() -> checkProgress(g), 3000);
    }
    private void stopAndDrain(int g, boolean userStopped) {
        if (g!=generation || !running || draining) return;
        show("Stopping; draining in-flight frames…"); draining=true;
        if (session!=null) try { if (repeating) session.stopRepeating(); else session.abortCaptures(); } catch (CameraAccessException | IllegalStateException ignored) { }
        worker.postDelayed(() -> { if(g==generation && running) finishRun(userStopped ? "Stopped early; partial result" : "Capture window complete"); },2000);
    }
    private Sample sample(Image image) {
        Image.Plane p=image.getPlanes()[0]; ByteBuffer b=p.getBuffer().duplicate().order(java.nio.ByteOrder.nativeOrder()); Rect c=image.getCropRect();
        int row=p.getRowStride(), pixel=p.getPixelStride(), base=b.position(); long sum=0; int count=0;
        long[] siteSum=new long[4]; int[] siteCount=new int[4]; int step=Math.max(1,Math.min(c.width(),c.height())/32); if ((step&1)==0) step++;
        for(int y=c.top;y<c.bottom;y+=step) for(int x=c.left;x<c.right;x+=step) {
            long address=(long)base+(long)y*row+(long)x*pixel;
            if(address>=base && address+(format==ImageFormat.RAW_SENSOR?1:0)<b.limit()) {
                int pos=(int)address; int code=format==ImageFormat.RAW_SENSOR ? (b.getShort(pos)&65535) : (b.get(pos)&255);
                sum+=code; count++; int site=(y&1)*2+(x&1); siteSum[site]+=code; siteCount[site]++;
            }
        }
        double[] means=new double[4]; for(int i=0;i<4;i++) means[i]=siteCount[i]==0 ? 0 : (double)siteSum[i]/siteCount[i];
        Sample sample=new Sample(SystemClock.elapsedRealtimeNanos(),count==0?0:(double)sum/count,means,row,pixel,c); sample.rotation=(sensorDegrees-displayDegrees+360)%360; return sample;
    }
    private void copySample(Image image, Sample sample) {
        try {
            Image.Plane[] planes=image.getPlanes(); Rect crop=image.getCropRect(); byte[][] data=new byte[planes.length][]; JSONArray layouts=new JSONArray(); long total=0;
            for (int i=0;i<planes.length;i++) {
                boolean chroma=format==ImageFormat.YUV_420_888 && i>0;
                int left=chroma ? crop.left/2 : crop.left, top=chroma ? crop.top/2 : crop.top;
                int right=chroma ? (crop.right+1)/2 : crop.right, bottom=chroma ? (crop.bottom+1)/2 : crop.bottom;
                int width=right-left, height=bottom-top, bytes=format==ImageFormat.RAW_SENSOR ? 2 : 1;
                long size=(long)width*height*bytes; total+=size; if (size<=0 || total>64L*1024*1024) return;
                data[i]=new byte[(int)size]; Image.Plane plane=planes[i];
                org.shutterweave.core.PlaneCopy.copy(plane.getBuffer(),plane.getRowStride(),plane.getPixelStride(),bytes,left,top,width,height,data[i]);
                JSONObject layout=new JSONObject(); layout.put("plane",i); layout.put("left",left); layout.put("top",top); layout.put("width",width); layout.put("height",height); layout.put("bytesPerSample",bytes); layout.put("sourceRowStride",plane.getRowStride()); layout.put("sourcePixelStride",plane.getPixelStride()); layouts.put(layout);
            }
            JSONObject metadata=new JSONObject(); metadata.put("schema",1); metadata.put("format",format==ImageFormat.RAW_SENSOR?"RAW_SENSOR":"YUV_420_888"); metadata.put("cropLeft",crop.left); metadata.put("cropTop",crop.top); metadata.put("cropRight",crop.right); metadata.put("cropBottom",crop.bottom); metadata.put("raw16ByteOrder",java.nio.ByteOrder.nativeOrder().toString()); metadata.put("planes",layouts);
            sample.planes=data; sample.layout=metadata; sampleReserved=true;
        } catch (RuntimeException | JSONException e) { sample.planes=null; sample.layout=null; }
    }
    private void submitTrial(Sample image, Trial owner, int g) {
        if (image.planes.length != 3 || (long)image.width*image.height > (owner.useTrails ? 400_000L : 2_000_000L)) { sampleReserved=false; owner.skipped++; return; }
        Handler callback=worker;
        owner.executor.execute(() -> {
            try {
                if(owner.accumulator==null && owner.trails==null) { owner.width=image.width; owner.height=image.height; owner.rotation=image.rotation; if(owner.useTrails) owner.trails=new org.shutterweave.core.CreativeTrails(image.width,image.height,image.left,image.top,org.shutterweave.core.YuvRange.LIMITED,.08f); else owner.accumulator=new org.shutterweave.core.CreativeAverage(image.width,image.height,image.left,image.top,org.shutterweave.core.YuvRange.LIMITED); }
                if(owner.useTrails) owner.trails.add(image.planes[0],image.planes[1],image.planes[2]); else owner.accumulator.add(image.planes[0],image.planes[1],image.planes[2]);
            } catch (RuntimeException e) { owner.error=e; }
            finally { callback.post(() -> { if(g==generation && trial==owner) sampleReserved=false; }); }
        });
    }
    private void finishTrial(Trial owner) {
        owner.executor.execute(() -> {
            if(owner.useTrails ? owner.trails==null || owner.trails.getFrames()==0 : owner.accumulator==null || owner.accumulator.getFrames()==0) { if(trial==owner) runOnUiThread(() -> { run.setEnabled(true); show("Average trial empty; no usable paired YUV frames. Integration is unverified."); }); return; }
            try {
                byte[] rgb=owner.useTrails ? owner.trails.render() : owner.accumulator.render(); int count=owner.useTrails ? owner.trails.getFrames() : owner.accumulator.getFrames(); int registrationRejected=owner.useTrails ? owner.trails.getRejected() : 0; owner.accumulator=null; owner.trails=null;
                runOnUiThread(() -> { if(trial==owner) { run.setEnabled(true); trialRgb=rgb; trialWidth=owner.width; trialHeight=owner.height; trialRotation=owner.rotation; try { if (report!=null) { report.put("creativeFrames",count); report.put("creativeFramesWithoutCopy",owner.skipped); report.put("creativeProcessingErrors",owner.error!=null); report.put("registrationRejected",registrationRejected); report.put("trialRecipe",owner.useTrails?"experimental_trails":"experimental_average"); } } catch (JSONException ignored) {} show(owner.outcome + ". Experimental " + (owner.useTrails ? "trails" : "average") + ": " + count + " frames, " + owner.skipped + " without a copy, " + registrationRejected + " registration failures. Physical integration and color response are unverified." + (owner.error!=null?" Processing errors occurred.":"")); } });
            } catch (RuntimeException e) { owner.accumulator=null; owner.trails=null; if(trial==owner) runOnUiThread(() -> { run.setEnabled(true); show("Average rendering failed: " + e.getMessage()); }); }
        });
        owner.executor.shutdown();
    }
    private void publishRgb(byte[] rgb, int width, int height, int rotation) {
        android.graphics.Bitmap bitmap=null, oriented=null;
        try {
            int[] pixels=new int[width*height]; for (int i=0;i<pixels.length;i++) pixels[i]=0xff000000 | ((rgb[3*i]&255)<<16) | ((rgb[3*i+1]&255)<<8) | (rgb[3*i+2]&255);
            bitmap=android.graphics.Bitmap.createBitmap(pixels,width,height,android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Matrix matrix=new android.graphics.Matrix(); matrix.postRotate(rotation); oriented=android.graphics.Bitmap.createBitmap(bitmap,0,0,width,height,matrix,true);
            Uri result=org.shutterweave.export.JpegPublisher.publish(getContentResolver(),oriented,"Shutterweave-test-"+System.currentTimeMillis()+".jpg",new android.os.CancellationSignal());
            runOnUiThread(() -> { lastPhoto=result; show("Test JPEG saved. BT.601 limited-range color is assumed and unverified."); });
        } catch (Exception e) { show("Test JPEG export failed: " + e.getMessage()); }
        finally { if (oriented!=null && oriented!=bitmap) oriented.recycle(); if(bitmap!=null) bitmap.recycle(); exportingPhoto.set(false); }
    }
    private void exportTestPhoto(Sample captured, int rotation) {
        android.graphics.Bitmap bitmap=null, oriented=null;
        try {
            int width=captured.width, height=captured.height;
            if ((long)width*height > 8_000_000L) throw new IllegalArgumentException("Sample is too large for the test renderer");
            byte[] rgb=org.shutterweave.core.Yuv420Kt.yuv420ToRgb(width,height,captured.left,captured.top,captured.planes[0],captured.planes[1],captured.planes[2],org.shutterweave.core.YuvRange.LIMITED);
            int[] pixels=new int[width*height]; for (int i=0;i<pixels.length;i++) pixels[i]=0xff000000 | ((rgb[3*i]&255)<<16) | ((rgb[3*i+1]&255)<<8) | (rgb[3*i+2]&255);
            bitmap=android.graphics.Bitmap.createBitmap(pixels,width,height,android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Matrix matrix=new android.graphics.Matrix(); matrix.postRotate(rotation);
            oriented=android.graphics.Bitmap.createBitmap(bitmap,0,0,width,height,matrix,true);
            Uri result=org.shutterweave.export.JpegPublisher.publish(getContentResolver(),oriented,"Shutterweave-test-"+System.currentTimeMillis()+".jpg",new android.os.CancellationSignal());
            runOnUiThread(() -> { lastPhoto=result; show("Test JPEG saved. BT.601 limited-range color is assumed and unverified."); });
        } catch (Exception e) { show("Test JPEG export failed: " + e.getMessage()); }
        finally { if (oriented!=null && oriented!=bitmap) oriented.recycle(); if(bitmap!=null) bitmap.recycle(); exportingPhoto.set(false); }
    }
    private void exportSample(Uri uri, Sample captured) {
        try (java.io.OutputStream stream=getContentResolver().openOutputStream(uri); java.util.zip.ZipOutputStream zip=new java.util.zip.ZipOutputStream(java.util.Objects.requireNonNull(stream))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("layout.json")); zip.write(captured.layout.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8)); zip.closeEntry();
            for(int i=0;i<captured.planes.length;i++) { zip.putNextEntry(new java.util.zip.ZipEntry("plane"+i+".bin")); zip.write(captured.planes[i]); zip.closeEntry(); }
            show("Matched sample exported. Keep its associated report for capture metadata.");
        } catch(Exception e) { show("Sample export failed: " + e.getMessage()); }
    }
    private void recordPair(long ts, Sample image, ResultSample sample) { TotalCaptureResult result=sample.result;
        if (repeating && (firstStartNs == null || ts < firstStartNs || ts-firstStartNs >= windowNs)) { outsideWindow++; if(image.planes!=null) sampleReserved=false; return; }
        pairs++; if(sample.start==null) startMissing++; else if(sample.start.longValue()!=ts) startMismatch++; long now=SystemClock.elapsedRealtimeNanos(); lastPairNs=now;
        if (repeating && now-lastProgressNs >= 1_000_000_000L) { lastProgressNs=now; double elapsed=(now-firstReceiptNs)/1_000_000_000.0; show(String.format(java.util.Locale.ROOT,"Elapsed %.1f s; matched %d; dropped or evicted %d. Verified integration: unverified.",elapsed,pairs,drops+(trial==null?0:trial.skipped))); }
        if (image.planes != null && trial != null) submitTrial(image, trial, generation); else if (trial != null) trial.skipped++; if (image.planes != null && retainSample) { try { image.layout.put("sensorTimestampNs",ts); image.layout.put("frameNumber",result.getFrameNumber()); image.layout.put("sequenceId",result.getSequenceId()); } catch (JSONException ignored) {} matchedSample=image; } try { JSONObject f=new JSONObject(); f.put("timestampNs",ts); f.put("frame",result.getFrameNumber()); f.put("sequenceId",result.getSequenceId()); f.put("captureStartedTimestampNs",sample.start); f.put("resultArrivalElapsedNs",sample.arrival); f.put("rollingShutterSkewNs",result.get(CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW)); f.put("tag",String.valueOf(result.getRequest().getTag())); f.put("requestedExposureNs",result.getRequest().get(CaptureRequest.SENSOR_EXPOSURE_TIME)); f.put("requestedIso",result.getRequest().get(CaptureRequest.SENSOR_SENSITIVITY)); f.put("imageArrivalElapsedNs",image.arrival); f.put("sampleMeanCode",image.mean); if (format==ImageFormat.RAW_SENSOR) { JSONArray siteMeans=new JSONArray(); for (double v : image.cfaMeans) siteMeans.put(v); f.put("sampleCfaSiteMeans",siteMeans); } f.put("output",format==ImageFormat.RAW_SENSOR?"raw":"yuv"); f.put("activePhysicalCamera",result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)); f.put("rowStride",image.row); f.put("pixelStride",image.pixel); f.put("cropLeft",image.left); f.put("cropTop",image.top); f.put("cropWidth",image.width); f.put("cropHeight",image.height); f.put("exposureNs",result.get(CaptureResult.SENSOR_EXPOSURE_TIME)); f.put("sensitivity",result.get(CaptureResult.SENSOR_SENSITIVITY)); f.put("frameDurationNs",result.get(CaptureResult.SENSOR_FRAME_DURATION)); f.put("aeCompensation",result.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION)); f.put("awbMode",result.get(CaptureResult.CONTROL_AWB_MODE)); f.put("aeMode",result.get(CaptureResult.CONTROL_AE_MODE)); f.put("postRawSensitivityBoost",result.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST)); report.getJSONArray("frames").put(f); } catch(JSONException ignored) {} if(!repeating && !draining) { final int g=generation; worker.post(() -> { if (g == generation) { if(ladder && ladderIndex<ladderSchedule.size()) submitLadder(g); else finishRun(ladder?"Exposure ladder complete; response remains unverified":"Still pair received"); } }); } }
    private void finishRun(String message) { running=false; Trial finishing=trial; if(finishing!=null) finishing.outcome=message; try { if(report!=null) { report.put("status",message); report.put("matched",pairs); report.put("unmatchedImages",(pairer==null?0:pairer.pendingImages())); report.put("unmatchedResults",(pairer==null?0:pairer.pendingResults())); report.put("evicted",drops); report.put("failures",failures); report.put("bufferLost",bufferLost); report.put("captureStartMissing",startMissing); report.put("captureStartMismatch",startMismatch); report.put("outsideWindow",outsideWindow); report.put("firstStartNs",firstStartNs); report.put("integration", "unverified"); report.put("started",started); report.put("sequencesCompleted",completedSequences); report.put("sequencesAborted",abortedSequences); report.put("qualification","unverified"); } } catch(JSONException ignored) {} String summary=message + "\nMatched: " + pairs + "  unmatched images: " + (pairer==null?0:pairer.pendingImages()) + "  unmatched results: " + (pairer==null?0:pairer.pendingResults()) + "  evicted: " + drops + "  failures: " + failures + "\nAll modes remain unverified."; closeResources();
        if(profileKey!=null) try {
            java.util.EnumMap<org.shutterweave.core.CaptureMode,org.shutterweave.core.ModeEvidence> evidence=new java.util.EnumMap<>(org.shutterweave.core.CaptureMode.class);
            for(org.shutterweave.core.CaptureMode mode:org.shutterweave.core.CaptureMode.values()) evidence.put(mode,new org.shutterweave.core.ModeEvidence(org.shutterweave.core.QualificationState.UNVERIFIED,"Delivery trial alone does not establish response, timing, or scene acceptance. Complete the device protocol."));
            new org.shutterweave.profile.ProfileStore(this).save(profileKey,evidence);
        } catch(Exception e) { summary += "\nCould not save profile: " + e.getMessage(); }
        if(finishing != null) finishTrial(finishing); show(summary); runOnUiThread(() -> { if (finishing == null) run.setEnabled(true); getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); }); }
    private void closeResources() { generation++; if(pairer!=null) { pairer.reset(generation); pairer=null; } if(session!=null) { session.close(); session=null; } if(device!=null) { device.close(); device=null; } if(reader!=null) { reader.close(); reader=null; } if(previewSurface!=null) { previewSurface.release(); previewSurface=null; } }
}
