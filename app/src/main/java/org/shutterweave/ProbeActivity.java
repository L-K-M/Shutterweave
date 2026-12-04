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
    private ImageReader reader; private android.view.Surface previewSurface; private android.view.TextureView preview; private CheckBox withPreview, manual, keepSample; private EditText exposureMs, sensitivity, compensation; private int requestedCompensation; private Long requestedNs; private Integer requestedIso; private int generation; private TextView text; private Button run; private JSONObject report;
    private TimestampPairer<Sample, ResultSample> pairer;
    private final Map<Long, Long> starts = new LinkedHashMap<>();
    private boolean retainSample, sampleReserved; private Sample matchedSample; private boolean running; private int pairs, drops, failures, started, bufferLost, completedSequences, abortedSequences; private String id; private int format; private boolean repeating;
    private static final class ResultSample { final TotalCaptureResult result; final long arrival; final Long start; ResultSample(TotalCaptureResult r, long a, Long s) { result=r; arrival=a; start=s; } }
    private static final class Sample { final long arrival; final double mean; final double[] cfaMeans; final int row, pixel, left, top, width, height; byte[][] planes; JSONObject layout; Sample(long a, double m, double[] means, int r, int p, Rect c) { arrival=a; mean=m; cfaMeans=means; row=r; pixel=p; left=c.left; top=c.top; width=c.width(); height=c.height(); } }
    @Override public void onCreate(Bundle b) { super.onCreate(b);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        text = new TextView(this); root.addView(text);
        preview = new android.view.TextureView(this); root.addView(preview, new LinearLayout.LayoutParams(-1, (int)(120 * getResources().getDisplayMetrics().density)));
        manual = new CheckBox(this); manual.setText("Manual exposure (up to 1000 ms)"); root.addView(manual);
        LinearLayout controls = new LinearLayout(this); controls.setOrientation(LinearLayout.HORIZONTAL);
        exposureMs = new EditText(this); exposureMs.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); exposureMs.setHint("Exposure ms"); exposureMs.setText("10"); controls.addView(exposureMs, new LinearLayout.LayoutParams(0,-2,1));
        sensitivity = new EditText(this); sensitivity.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); sensitivity.setHint("ISO"); sensitivity.setText("100"); controls.addView(sensitivity, new LinearLayout.LayoutParams(0,-2,1)); compensation = new EditText(this); compensation.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED); compensation.setHint("AE steps"); compensation.setText("0"); controls.addView(compensation, new LinearLayout.LayoutParams(0,-2,1)); root.addView(controls);
        keepSample = new CheckBox(this); keepSample.setText("Retain one matched sample (up to 64 MiB)"); root.addView(keepSample);
        withPreview = new CheckBox(this); withPreview.setText("Include preview surface (experimental combination)"); root.addView(withPreview);
        Spinner choice = new Spinner(this); String[] options = {"YUV still", "YUV repeating (5 s)", "RAW still", "RAW repeating (5 s)"}; choice.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, options)); root.addView(choice);
        run = new Button(this); run.setText("Run delivery probe"); run.setOnClickListener(v -> startProbe(choice.getSelectedItemPosition())); root.addView(run);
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
        if (worker == null || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { show("Grant camera permission on the main screen first."); return; }
        Long exp = null; Integer iso = null;
        if (manual.isChecked()) { try { long ms = Long.parseLong(exposureMs.getText().toString()); int value = Integer.parseInt(sensitivity.getText().toString()); if (ms < 1 || ms > 1000 || value < 1) throw new NumberFormatException(); exp = ms * 1_000_000L; iso = value; } catch (NumberFormatException e) { show("Enter an exposure from 1 to 1000 ms and a positive ISO."); return; } }
        final Long expValue = exp; final Integer isoValue = iso; final int compensationValue; try { compensationValue = Integer.parseInt(compensation.getText().toString()); } catch (NumberFormatException e) { show("Enter a whole-number AE compensation step."); return; }
        final boolean savePixels=keepSample.isChecked();
        boolean previewRequested = withPreview.isChecked(); android.graphics.SurfaceTexture texture = previewRequested ? preview.getSurfaceTexture() : null;
        if (previewRequested && texture == null) { show("Preview surface is not ready. Try again."); return; }
                run.setEnabled(false); worker.post(() -> begin(option, texture, expValue, isoValue, compensationValue, savePixels));
    }
    private void begin(int option, android.graphics.SurfaceTexture texture, Long exposure, Integer iso, int aeCompensation, boolean savePixels) {
        closeResources(); final int g=++generation; running=true; report=null; pairs=0; drops=0; failures=0; started=0; bufferLost=0; completedSequences=0; abortedSequences=0; starts.clear(); retainSample=savePixels; sampleReserved=false; matchedSample=null;
        previewSurface = texture == null ? null : new android.view.Surface(texture); requestedNs=exposure; requestedIso=iso; requestedCompensation=aeCompensation;
        pairer = new TimestampPairer<>(g, 16, 2_000_000_000L, new TimestampPairer.Listener<Sample, ResultSample>() {
            public void matched(long ts, Sample image, ResultSample result) { recordPair(ts, image, result); }
            public void discardedImage(Sample image, String reason) { if (image.planes != null) sampleReserved=false; drops++; }
            public void discardedResult(ResultSample result, String reason) { drops++; }
        });
        format = option >= 2 ? ImageFormat.RAW_SENSOR : ImageFormat.YUV_420_888; repeating = (option % 2)==1;
        try {
            report=new JSONObject(); report.put("schema",1); report.put("frames",new JSONArray()); report.put("format",format==ImageFormat.RAW_SENSOR?"RAW_SENSOR":"YUV_420_888"); report.put("pattern",repeating?"repeating":"still");
            CameraManager manager=(CameraManager)getSystemService(CAMERA_SERVICE); id=select(manager);
            if (id==null) { finishRun("No rear camera"); return; }
            CameraCharacteristics c=manager.getCameraCharacteristics(id); StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] sizes=map == null ? null : map.getOutputSizes(format);
            android.util.Range<Integer> compRange = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
            if (requestedNs == null && (compRange == null || !compRange.contains(requestedCompensation))) { finishRun("AE compensation is outside the advertised range"); return; }
            if (texture != null && map != null) {
                Size[] previewSizes=map.getOutputSizes(android.graphics.SurfaceTexture.class);
                if (previewSizes == null || previewSizes.length == 0) { finishRun("No preview output advertised"); return; }
                Size chosen = Collections.min(Arrays.asList(previewSizes), Comparator.comparingLong(s -> Math.abs((long)s.getWidth()*s.getHeight() - 640L*480)));
                texture.setDefaultBufferSize(chosen.getWidth(), chosen.getHeight());
            }
            if (requestedNs != null) {
                int[] caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES); boolean supports = false;
                if (caps != null) for (int capability : caps) if (capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) supports = true;
                android.util.Range<Long> expRange = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE); android.util.Range<Integer> isoRange = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
                if (!supports || expRange == null || isoRange == null || !expRange.contains(requestedNs) || !isoRange.contains(requestedIso)) { finishRun("Manual sensor settings unavailable or outside advertised range"); return; }
            }
            report.put("model",Build.MODEL); report.put("firmwareDigest", firmwareDigest()); report.put("api",Build.VERSION.SDK_INT); report.put("abis",new JSONArray(Arrays.asList(Build.SUPPORTED_ABIS))); report.put("camera",id); report.put("format",format==ImageFormat.RAW_SENSOR?"RAW_SENSOR":"YUV_420_888"); report.put("pattern",repeating?"repeating":"still"); report.put("preview",previewSurface != null); report.put("advertised",sizes!=null && sizes.length>0); report.put("configured",false); report.put("requestedExposureNs", requestedNs); report.put("requestedIso",requestedIso); report.put("requestedAeCompensation",requestedNs == null ? requestedCompensation : JSONObject.NULL); report.put("aeCompensationRange",String.valueOf(compRange)); report.put("aeCompensationStep",String.valueOf(c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)));
            report.put("hardwareLevel",c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)); report.put("timestampSource",c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)); report.put("syncMaxLatency",c.get(CameraCharacteristics.SYNC_MAX_LATENCY)); report.put("pipelineMaxDepth",c.get(CameraCharacteristics.REQUEST_PIPELINE_MAX_DEPTH)); report.put("exposureRange",String.valueOf(c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE))); report.put("sensitivityRange",String.valueOf(c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)));
            if (sizes==null || sizes.length==0) { finishRun("Format not advertised"); return; }
            // Probe guaranteed maximum RAW or a small advertised YUV stream.
            Comparator<Size> byArea=Comparator.comparingLong(s -> (long)s.getWidth()*s.getHeight()); Size size=format==ImageFormat.RAW_SENSOR ? Collections.max(Arrays.asList(sizes),byArea) : Collections.min(Arrays.asList(sizes),byArea); report.put("width",size.getWidth()); report.put("height",size.getHeight()); report.put("minimumFrameDurationNs",map.getOutputMinFrameDuration(format,size)); report.put("stallDurationNs",map.getOutputStallDuration(format,size)); report.put("cfaArrangement",c.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)); report.put("physicalCameraIds",new JSONArray(c.getPhysicalCameraIds()));
            JSONArray availableSizes = new JSONArray(); for (Size available : sizes) availableSizes.put(available.toString()); report.put("advertisedSizes",availableSizes);
            reader=ImageReader.newInstance(size.getWidth(),size.getHeight(),format,3);
            reader.setOnImageAvailableListener(r -> { Image image=null; try { while ((image=r.acquireNextImage())!=null) { long timestamp=image.getTimestamp(); Sample owned; try { if (g!=generation) continue; owned=sample(image); if (retainSample && !sampleReserved) copySample(image, owned); } finally { image.close(); } if (g==generation) pairer.image(g, timestamp, SystemClock.elapsedRealtimeNanos(), owned); } } catch (IllegalStateException e) { failures++; } },worker);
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
        @Override public void onConfigured(CameraCaptureSession s) { if(g!=generation) { s.close(); return; } session=s; try { report.put("configured",true); CaptureRequest.Builder b=device.createCaptureRequest(repeating?CameraDevice.TEMPLATE_PREVIEW:CameraDevice.TEMPLATE_STILL_CAPTURE); b.addTarget(reader.getSurface()); if (previewSurface != null) b.addTarget(previewSurface); b.set(CaptureRequest.FLASH_MODE,CaptureRequest.FLASH_MODE_OFF); if (requestedNs != null) { b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF); b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,requestedNs); b.set(CaptureRequest.SENSOR_SENSITIVITY,requestedIso); } else { b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, requestedCompensation); } b.setTag(repeating?"repeat":"still"); CameraCaptureSession.CaptureCallback cb=new CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureStarted(CameraCaptureSession ss, CaptureRequest request, long timestamp, long frameNumber) { if(g==generation) { started++; starts.put(frameNumber, timestamp); while (starts.size() > 64) starts.remove(starts.keySet().iterator().next()); } }
            @Override public void onCaptureSequenceCompleted(CameraCaptureSession ss, int sequenceId, long frameNumber) { if(g==generation) completedSequences++; }
            @Override public void onCaptureSequenceAborted(CameraCaptureSession ss, int sequenceId) { if(g==generation) abortedSequences++; }
            @Override public void onCaptureCompleted(CameraCaptureSession ss,CaptureRequest request,TotalCaptureResult result) { if(g!=generation) return; Long ts=result.get(CaptureResult.SENSOR_TIMESTAMP); if(ts!=null) { long received=SystemClock.elapsedRealtimeNanos(); pairer.result(g, ts, received, new ResultSample(result, received, starts.remove(result.getFrameNumber()))); } else failures++; }
            @Override public void onCaptureFailed(CameraCaptureSession ss,CaptureRequest request,CaptureFailure failure) { if(g==generation) { failures++; starts.remove(failure.getFrameNumber()); } }
            @Override public void onCaptureBufferLost(CameraCaptureSession ss, CaptureRequest request, android.view.Surface target, long frameNumber) { if(g==generation && reader != null && target.equals(reader.getSurface())) bufferLost++; }
        }; if(repeating) { s.setRepeatingRequest(b.build(),cb,worker); worker.postDelayed(() -> { if(g==generation) { try { s.stopRepeating(); } catch(Exception ignored) {} worker.postDelayed(() -> { if(g==generation) finishRun("Repeating probe complete"); },2000); } },5000); } else s.capture(b.build(),cb,worker);
        } catch(Exception e) { finishRun("Request failed: " + e); } }
        @Override public void onConfigureFailed(CameraCaptureSession s) { if(g==generation) finishRun("Session configuration failed"); }
    },worker); } catch(Exception e) { finishRun("Configuration failed: " + e); } }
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
        return new Sample(SystemClock.elapsedRealtimeNanos(),count==0?0:(double)sum/count,means,row,pixel,c);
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
    private void exportSample(Uri uri, Sample captured) {
        try (java.io.OutputStream stream=getContentResolver().openOutputStream(uri); java.util.zip.ZipOutputStream zip=new java.util.zip.ZipOutputStream(java.util.Objects.requireNonNull(stream))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("layout.json")); zip.write(captured.layout.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8)); zip.closeEntry();
            for(int i=0;i<captured.planes.length;i++) { zip.putNextEntry(new java.util.zip.ZipEntry("plane"+i+".bin")); zip.write(captured.planes[i]); zip.closeEntry(); }
            show("Matched sample exported. Keep its associated report for capture metadata.");
        } catch(Exception e) { show("Sample export failed: " + e.getMessage()); }
    }
    private void recordPair(long ts, Sample image, ResultSample sample) { TotalCaptureResult result=sample.result; pairs++; if (image.planes != null) { try { image.layout.put("sensorTimestampNs",ts); image.layout.put("frameNumber",result.getFrameNumber()); image.layout.put("sequenceId",result.getSequenceId()); } catch (JSONException ignored) {} matchedSample=image; } try { JSONObject f=new JSONObject(); f.put("timestampNs",ts); f.put("frame",result.getFrameNumber()); f.put("sequenceId",result.getSequenceId()); f.put("captureStartedTimestampNs",sample.start); f.put("resultArrivalElapsedNs",sample.arrival); f.put("rollingShutterSkewNs",result.get(CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW)); f.put("tag",String.valueOf(result.getRequest().getTag())); f.put("imageArrivalElapsedNs",image.arrival); f.put("sampleMeanCode",image.mean); if (format==ImageFormat.RAW_SENSOR) { JSONArray siteMeans=new JSONArray(); for (double v : image.cfaMeans) siteMeans.put(v); f.put("sampleCfaSiteMeans",siteMeans); } f.put("output",format==ImageFormat.RAW_SENSOR?"raw":"yuv"); f.put("activePhysicalCamera",result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)); f.put("rowStride",image.row); f.put("pixelStride",image.pixel); f.put("cropLeft",image.left); f.put("cropTop",image.top); f.put("cropWidth",image.width); f.put("cropHeight",image.height); f.put("exposureNs",result.get(CaptureResult.SENSOR_EXPOSURE_TIME)); f.put("sensitivity",result.get(CaptureResult.SENSOR_SENSITIVITY)); f.put("frameDurationNs",result.get(CaptureResult.SENSOR_FRAME_DURATION)); report.getJSONArray("frames").put(f); } catch(JSONException ignored) {} if(!repeating) { final int g=generation; worker.post(() -> { if (g == generation) finishRun("Still pair received"); }); } }
    private void finishRun(String message) { running=false; try { if(report!=null) { report.put("status",message); report.put("matched",pairs); report.put("unmatchedImages",(pairer==null?0:pairer.pendingImages())); report.put("unmatchedResults",(pairer==null?0:pairer.pendingResults())); report.put("evicted",drops); report.put("failures",failures); report.put("bufferLost",bufferLost); report.put("started",started); report.put("sequencesCompleted",completedSequences); report.put("sequencesAborted",abortedSequences); report.put("qualification","unverified"); } } catch(JSONException ignored) {} String summary=message + "\nMatched: " + pairs + "  unmatched images: " + (pairer==null?0:pairer.pendingImages()) + "  unmatched results: " + (pairer==null?0:pairer.pendingResults()) + "  evicted: " + drops + "  failures: " + failures + "\nAll modes remain unverified."; closeResources(); show(summary); runOnUiThread(() -> run.setEnabled(true)); }
    private void closeResources() { generation++; if(pairer!=null) { pairer.reset(generation); pairer=null; } if(session!=null) { session.close(); session=null; } if(device!=null) { device.close(); device=null; } if(reader!=null) { reader.close(); reader=null; } if(previewSurface!=null) { previewSurface.release(); previewSurface=null; } }
}
