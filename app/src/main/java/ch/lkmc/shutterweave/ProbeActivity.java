package ch.lkmc.shutterweave;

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
import ch.lkmc.shutterweave.core.CaptureAction;
import ch.lkmc.shutterweave.core.TimestampPairer;
import ch.lkmc.shutterweave.core.CaptureMode;
import ch.lkmc.shutterweave.core.HdrComparison;
import ch.lkmc.shutterweave.core.LinearFrame;
import ch.lkmc.shutterweave.core.BracketMeasurement;
import ch.lkmc.shutterweave.export.ComparisonFiles;
import ch.lkmc.shutterweave.core.HandsetAeLadder;
import ch.lkmc.shutterweave.core.LensWarmup;
import ch.lkmc.shutterweave.core.StackRecipe;
import ch.lkmc.shutterweave.core.TimedBrackets;
import ch.lkmc.shutterweave.core.TimedAeBrackets;
import ch.lkmc.shutterweave.camera.RawQuads;
import ch.lkmc.shutterweave.camera.PhotoSettings;
import ch.lkmc.shutterweave.camera.CameraSelector;
import ch.lkmc.shutterweave.camera.PreviewController;
import ch.lkmc.shutterweave.export.JpegPublisher;
import ch.lkmc.shutterweave.imaging.RawHdrTrial;
import ch.lkmc.shutterweave.export.HandsetArchive;
import ch.lkmc.shutterweave.core.CaptureWindow;
import ch.lkmc.shutterweave.core.ProfileKey;
import ch.lkmc.shutterweave.core.ReleaseEvidence;
import ch.lkmc.shutterweave.profile.ReleaseProfileStore;
import ch.lkmc.shutterweave.profile.RawCandidate;
import java.util.*;

/** Foreground capture and diagnostics share the same Camera2 session and photo pipeline. */
public final class ProbeActivity extends Activity {
    static final String EXTRA_QUICK = "ch.lkmc.shutterweave.quick";
    static final String EXTRA_MODE = "ch.lkmc.shutterweave.mode";
    static final String EXTRA_DURATION = "ch.lkmc.shutterweave.duration";
    static final String EXTRA_HANDSET_TEST = "ch.lkmc.shutterweave.handset_test";
    private static final int HANDSET_CAMERA_PERMISSION = 20;
    private static final long HANDSET_EARLY_STOP_MS = 2_000;
    private static final long DRAIN_TIMEOUT_MS = 2_000;
    static final String EXTRA_COMPARE = "ch.lkmc.shutterweave.compare";
    private boolean comparing;
    private int comparisonIndex, comparisonMerges;
    private ComparisonFiles comparisons;

    private String stageStem(HandsetStage stage) {
        if (!comparing) return stage.stem;
        return String.format(Locale.ROOT,"%02d-%s",comparisonIndex+1,
                HdrComparison.runs.get(comparisonIndex).name().toLowerCase(Locale.ROOT));
    }

    private enum HandsetStage {
        FIRST_AVERAGE(1, CaptureMode.LONG_EXPOSURE, 60, "01-long-exposure-first", "Long Exposure, first run"),
        WARM_AVERAGE(1, CaptureMode.LONG_EXPOSURE, 60, "02-long-exposure-repeat", "Long Exposure, warm repeat"),
        HDR(6, CaptureMode.NIGHT_HDR, 10, "03-night-hdr", "Night HDR"),
        STATIC_TRAILS(1, CaptureMode.LIGHT_TRAILS, 60, "04-light-trails-static", "Light Trails, still scene"),
        EARLY_STOP(1, CaptureMode.LONG_EXPOSURE, 10, "05-long-exposure-early-stop", "Early stop"),
        DELIVERY(1, null, 5, "06-yuv-repeating", "Reopen and measure YUV delivery"),
        COMPENSATION(6, null, 5, "07-yuv-ae-compensation", "YUV exposure compensation");

        final int probeOption, seconds;
        final CaptureMode mode;
        final String stem, title;

        HandsetStage(int probeOption, CaptureMode mode, int seconds, String stem, String title) {
            this.probeOption=probeOption;
            this.mode=mode;
            this.seconds=seconds;
            this.stem=stem;
            this.title=title;
        }

    }

    private boolean handsetTest, handsetStartRequested;
    // The camera worker owns the suite, including all intermediate reports.
    private HandsetStage handsetStage;
    private HandsetAeLadder handsetAeLadder;
    private boolean handsetInterrupted;
    private final Map<String, String> handsetReports = new LinkedHashMap<>();
    private final Map<String, byte[]> handsetPhotos = new LinkedHashMap<>();
    private String handsetFileName;

    private CaptureMode photoMode;
    private CaptureScreen screen;
    private boolean quickPending;
    private Size shotSize;
    private ReleaseEvidence storedEvidence;
    private RawCandidate storedRawCandidate;
    private ReleaseEvidence shotEvidence;
    private TextView exposureLabel;
    private Button hdrExportButton, sdrExportButton, photoStopButton, photoReportButton, linearExportButton;
    private Button viewSavedButton, shareSavedButton, cancelPhotoButton;
    private Spinner recipeChoice, hdrFormatChoice, photoSizeChoice;
    private final List<HdrPath> hdrPaths = new ArrayList<>();

    private enum HdrPath {
        RAW(5, "RAW Bayer"), MANUAL_YUV(4, "Processed YUV manual"), AUTO_YUV(6, "Processed YUV AE compensation");

        final int option;
        final String label;

        HdrPath(int option, String label) {
            this.option=option;
            this.label=label;
        }
    }
    private RawQuads reusableQuads;
    private EditText longExposureMs, highAeInput, diagnosticFrameMs, trailThresholdInput;
    private TimedBrackets timedBrackets;
    private TimedAeBrackets timedAeBrackets;
    private boolean timedShot, metering, timedAutoBracket;
    private boolean logicalCamera, lensWarmupTimedOut;
    private LensWarmup lensWarmup;
    private static final long LENS_WARMUP_DEADLINE_MS = 2_500;
    private int shortCompensation, longCompensation;
    private int aeWarmupPairs;
    private boolean capturingPhoto;
    private boolean repeatLadder, burstSwitch;
    private int repeatBlock, repeatBlockPairs, acceptedStageFrames;
    private int burstFrameCount;
    private final byte[][][] yuvPool=new byte[2][][];
    private final boolean[] yuvInUse=new boolean[2];
    private int yuvOwned;
    private boolean foreground;
    private long collectionStoppedAt;
    private String drainOutcome;
    private ch.lkmc.shutterweave.diagnostics.ResourceSampler captureResources;
    private StackRecipe stackRecipe;
    private static final long FINISH_DEADLINE_MS = 30_000;
    private HandlerThread thread; private Handler worker; private ch.lkmc.shutterweave.camera.ProbeCameraOwner cameraOwner; private CameraDevice device; private CameraCaptureSession session;
    private ImageReader reader; private android.view.Surface previewSurface; private android.view.TextureView preview; private CheckBox withPreview, manual, keepSample, creativeTrial, trailsTrial, hdrTrial, injectImageLoss, injectResultLoss, slowConsumer, fastDrain; private EditText exposureMs, sensitivity, compensation, seconds; private int requestedCompensation; private Long requestedNs, requestedFrameNs; private Size previewSize; private Integer requestedIso; private int generation; private TextView text; private ImageView resultPreview; private Button run; private JSONObject report;
    private ch.lkmc.shutterweave.core.CaptureLifecycle lifecycle; private TimestampPairer<Sample, ResultSample> pairer; private ch.lkmc.shutterweave.core.ProfileKey profileKey;
    private final Map<Long, Long> starts = new LinkedHashMap<>(); private final java.util.Set<String> activePhysicalIds=new java.util.TreeSet<>(); private boolean missingPhysicalId; private final java.util.LinkedHashSet<Long> outstandingStarts=new java.util.LinkedHashSet<>();
    private int displayDegrees, sensorDegrees; private Uri lastPhoto; private ch.lkmc.shutterweave.core.HdrIntents hdrIntents; private volatile byte[] codecSmoke; private final java.util.concurrent.atomic.AtomicBoolean codecRunning=new java.util.concurrent.atomic.AtomicBoolean(); private volatile Trial trial; private long windowNs, firstReceiptNs, lastProgressNs, lastPairNs, runStartNs, maxSampleNs, maxDrainNs, maxCopyNs, maxJavaUsed; private int ownedHighWater; private Long firstStartNs; private int outsideWindow; private byte[] trialRgb; private int trialWidth, trialHeight, trialRotation;
    private static final class Trial {
        RawHdrTrial raw;
        CaptureWindow collection, shortCollection;
        boolean collectionAnchored;
        volatile Long verifiedNs;
        ReleaseEvidence evidence;
        RawCandidate rawCandidate;
        volatile String qualificationIssue;
        String evidenceId = java.util.UUID.randomUUID().toString();
        boolean completedWindow;
        long peakPssKb, elapsedCaptureNs;
        BracketMeasurement measurement;
        boolean hasRaw, usesCompensation;
        int compensationBase;
        float trailThreshold=.08f;
        int bracketFrameCount() {
            return raw != null ? raw.getShortCount() + raw.getLongCount() :
                    hdr != null ? hdr.getShortCount() + hdr.getLongCount() : 0;
        }
        boolean hasBrackets() {
            return raw != null ? raw.hasRequiredFrames() : hdr != null && hdr.hasRequiredFrames();
        }
        ch.lkmc.shutterweave.core.BracketPlan meterBrackets() {
            if (raw!=null) return raw.meter();
            measurement=hdr.measurement();
            return measurement==null ? null : measurement.getPlan();
        }
        byte[] bracketPreview() { return raw != null ? raw.preview() : hdr.preview(); }
        ch.lkmc.shutterweave.core.HdrIntents finishBrackets() {
            return raw != null ? raw.finish() : hdr.renderIntents();
        }
        final java.util.concurrent.ExecutorService executor=java.util.concurrent.Executors.newSingleThreadExecutor();
        ch.lkmc.shutterweave.core.CreativeAverage accumulator; ch.lkmc.shutterweave.core.CreativeTrails trails; ch.lkmc.shutterweave.core.CreativeHdrTrial hdr; final boolean useTrails, useHdr; StackRecipe recipe=StackRecipe.BRACKETED; long shortRequest, longRequest; Trial(boolean useTrails,boolean useHdr) { this.useTrails=useTrails; this.useHdr=useHdr; } int width, height, rotation; int skipped; volatile boolean renderExpired; Throwable error; String outcome; long lastPreviewNs, totalProcessingNs, maxProcessingNs, totalPreviewNs, finishRenderNs; final java.util.concurrent.atomic.AtomicBoolean previewPending=new java.util.concurrent.atomic.AtomicBoolean();
    } private final java.util.concurrent.atomic.AtomicBoolean exportingPhoto=new java.util.concurrent.atomic.AtomicBoolean(); private volatile android.os.CancellationSignal exportCancellation; private TotalCaptureResult matchedResult; private CameraCharacteristics cameraCharacteristics, matchedCharacteristics; private boolean retainSample, sampleReserved, fakeImageLoss, fakeResultLoss, fakeSlowConsumer, drainOnly; private int injectedImages, injectedResults; private Sample matchedSample; private volatile boolean running; private boolean draining; private int pairs, drops, failures, started, bufferLost, startMismatch, startMissing, startLedgerEvictions, reportFramesOmitted, completedSequences, abortedSequences; private String id; private int format; private boolean repeating, ladder, aeLadder, switchTest; private java.util.List<Integer> aeSchedule; private java.util.List<ch.lkmc.shutterweave.core.ExposureRequest> ladderSchedule; private int ladderIndex; private CameraCaptureSession.CaptureCallback captureCallback;
    private static final class ResultSample { final TotalCaptureResult result; final long arrival; final Long start; ResultSample(TotalCaptureResult r, long a, Long s) { result=r; arrival=a; start=s; } }
    private static final class Sample { final long arrival; final double mean; final double[] cfaMeans; JSONArray patchSites, gridPatchSites; final int row, pixel, left, top, width, height; int imageWidth, imageHeight; byte[][] planes; RawQuads quads; int yuvSlot=-1; boolean ownsPixels() { return planes != null || quads != null; } JSONObject layout; int rotation; long sensorTime; Sample(long a, double m, double[] means, int r, int p, Rect c) { arrival=a; mean=m; cfaMeans=means; row=r; pixel=p; left=c.left; top=c.top; width=c.width(); height=c.height(); } }
    @Override public void onCreate(Bundle b) { super.onCreate(b);
        comparing = getIntent().getBooleanExtra(EXTRA_COMPARE, false);
        handsetTest = comparing || getIntent().getBooleanExtra(EXTRA_HANDSET_TEST, false);
        if (handsetTest) {
            comparisons = new ComparisonFiles(getCacheDir());
            configureHandsetScreen(b == null);
            return;
        }
        String mode = getIntent().getStringExtra(EXTRA_MODE);
        if (mode != null) {
            photoMode = CaptureMode.valueOf(mode);
            ReleaseProfileStore store=new ReleaseProfileStore(this);
            storedEvidence = store.load(photoMode);
            if (photoMode==CaptureMode.NIGHT_HDR) storedRawCandidate=store.loadRawCandidate();
            if (getIntent().getBooleanExtra(EXTRA_QUICK,false)) {
                screen=new CaptureScreen(this,photoMode,getIntent().getIntExtra(EXTRA_DURATION,5),
                        () -> worker.post(() -> stopAndDrain(generation,true)),this::savePhoto,
                        uri -> share(uri,"image/jpeg","Share photo"),false);
                resultPreview=screen.getImage();
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, screen::leave);
                }
                quickPending=b==null;
                if (quickPending && storedEvidence!=null && storedEvidence.getKey().getPreview()) {
                    preview=new android.view.TextureView(this);
                    preview.setSurfaceTextureListener(new android.view.TextureView.SurfaceTextureListener() {
                        public void onSurfaceTextureAvailable(android.graphics.SurfaceTexture surface,int w,int h) {
                            if (foreground && quickPending) startPhoto();
                        }
                        public void onSurfaceTextureSizeChanged(android.graphics.SurfaceTexture surface,int w,int h) {}
                        public boolean onSurfaceTextureDestroyed(android.graphics.SurfaceTexture surface) { return true; }
                        public void onSurfaceTextureUpdated(android.graphics.SurfaceTexture surface) {}
                    });
                    screen.attachPreview(preview);
                }
                if (!quickPending) screen.failed("Capture was interrupted. Check Gallery before trying again.");
                return;
            }
        }
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        text = new TextView(this); root.addView(text); resultPreview=new ImageView(this); resultPreview.setContentDescription("Experimental result preview"); resultPreview.setAdjustViewBounds(true); root.addView(resultPreview,new LinearLayout.LayoutParams(-1,(int)(160*getResources().getDisplayMetrics().density)));
        preview = new android.view.TextureView(this); root.addView(preview, new LinearLayout.LayoutParams(-1, (int)(120 * getResources().getDisplayMetrics().density)));
        ToolsUi.field(root,"Exposure, ISO and compensation");
        manual = new CheckBox(this); manual.setText("Manual exposure (up to 1000 ms)"); root.addView(manual);
        LinearLayout controls = new LinearLayout(this); controls.setOrientation(LinearLayout.HORIZONTAL);
        exposureMs = new EditText(this); exposureMs.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); exposureMs.setHint("Exposure ms"); exposureMs.setText("10"); controls.addView(exposureMs, new LinearLayout.LayoutParams(0,-2,1));
        sensitivity = new EditText(this); sensitivity.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); sensitivity.setHint("ISO"); sensitivity.setText("100"); controls.addView(sensitivity, new LinearLayout.LayoutParams(0,-2,1)); compensation = new EditText(this); compensation.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED); compensation.setHint("AE steps"); compensation.setText("0"); controls.addView(compensation, new LinearLayout.LayoutParams(0,-2,1)); root.addView(controls);
        diagnosticFrameMs=new EditText(this);
        diagnosticFrameMs.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        diagnosticFrameMs.setHint("Optional manual frame duration (ms)");
        root.addView(diagnosticFrameMs);
        ToolsUi.field(root,"Processing");
        creativeTrial = new CheckBox(this); creativeTrial.setText("Experimental YUV creative-average trial"); root.addView(creativeTrial); trailsTrial=new CheckBox(this); trailsTrial.setText("Experimental YUV light-trails trial"); root.addView(trailsTrial); hdrTrial=new CheckBox(this); hdrTrial.setText("Experimental processed HDR ladder trial"); root.addView(hdrTrial); seconds=new EditText(this); seconds.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); seconds.setHint("Repeating window (1–60 seconds)"); seconds.setText("5"); root.addView(seconds);
        keepSample = new CheckBox(this); keepSample.setText("Retain one matched sample (up to 64 MiB)"); root.addView(keepSample);
        fastDrain=new CheckBox(this); fastDrain.setText("Fast drain only (no pixel samples or copies)"); root.addView(fastDrain);
        injectImageLoss=new CheckBox(this); injectImageLoss.setText("Debug: discard images to test timeout"); root.addView(injectImageLoss);
        injectResultLoss=new CheckBox(this); injectResultLoss.setText("Debug: discard results to test timeout"); root.addView(injectResultLoss);
        slowConsumer=new CheckBox(this); slowConsumer.setText("Debug: slow processing to test backpressure"); root.addView(slowConsumer);
        withPreview = new CheckBox(this); withPreview.setText("Include preview surface (experimental combination)"); root.addView(withPreview);
        ToolsUi.field(root,"Stream and probe");
        Spinner sizeChoice=new Spinner(this); String[] sizeOptions={"Documented baseline size", "Largest up to 0.4 MP", "Largest up to 2 MP", "Maximum size"}; sizeChoice.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,sizeOptions)); root.addView(sizeChoice);
        Spinner choice = new Spinner(this); String[] options = {"YUV still", "YUV repeating", "RAW still", "RAW repeating", "YUV exposure ladder", "RAW exposure ladder", "YUV AE compensation ladder", "RAW AE compensation ladder", "YUV sequential exposure switch", "RAW sequential exposure switch", "YUV repeating exposure ladder", "RAW repeating exposure ladder",
                "YUV repeating AE ladder", "RAW repeating AE ladder", "YUV burst exposure switch", "RAW burst exposure switch"}; choice.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, options)); root.addView(choice);
        run = new Button(this); run.setText("Run delivery probe"); run.setOnClickListener(v -> startProbe(choice.getSelectedItemPosition(),sizeChoice.getSelectedItemPosition())); root.addView(run);
        Button stop = new Button(this); stop.setText("Stop and drain probe"); stop.setOnClickListener(v -> { Handler owner=worker; if (owner != null) owner.post(() -> stopAndDrain(generation,true)); }); root.addView(stop);
        ToolsUi.field(root,"Photo and export tests");
        Button saveTrial = new Button(this); saveTrial.setText("Save experimental result JPEG"); saveTrial.setOnClickListener(v -> {
            byte[] rgb=trialRgb; if(rgb==null) { show("Run the experimental repeating average trial first."); return; }
            if (!exportingPhoto.compareAndSet(false,true)) { show("A JPEG export is already running."); return; }
            show("Saving SDR JPEG…");
            int w=trialWidth,h=trialHeight,rotation=trialRotation; android.os.CancellationSignal cancel=new android.os.CancellationSignal(); exportCancellation=cancel; new Thread(() -> publishRgb(rgb,w,h,rotation,cancel), "average-export").start();
        }); root.addView(saveTrial);
        Button saveHdr = new Button(this); saveHdr.setText("Save experimental Ultra HDR result"); saveHdr.setOnClickListener(v -> {
            if (photoMode != null && storedEvidence != null && (shotEvidence == null || !shotEvidence.getUltraHdrFileAndDisplayPassed())) {
                show("Use SDR JPEG. Validate Ultra HDR file and display with the controls in Diagnostics.");
                return;
            }
            ch.lkmc.shutterweave.core.HdrIntents intents=hdrIntents; if(intents==null) { show("An experimental HDR result is required. Ultra HDR display is unverified."); return; }
            if(!exportingPhoto.compareAndSet(false,true)) { show("A JPEG export is already running."); return; }
            show("Saving Ultra HDR JPEG…");
            android.os.CancellationSignal cancel=new android.os.CancellationSignal(); exportCancellation=cancel; int rotation=trialRotation; new Thread(() -> exportExperimentalHdr(intents,rotation,cancel),"hdr-export").start();
        }); root.addView(saveHdr);
        Button savePhoto = new Button(this); savePhoto.setText("Test JPEG export from retained YUV"); savePhoto.setOnClickListener(v -> {
            Sample sample=matchedSample; if (sample == null || sample.planes == null || sample.planes.length != 3) { show("Retain a matched YUV sample before testing JPEG export."); return; }
            if (!exportingPhoto.compareAndSet(false,true)) { show("A JPEG export is already running."); return; }
            android.os.CancellationSignal cancel=new android.os.CancellationSignal(); exportCancellation=cancel; new Thread(() -> exportTestPhoto(sample, sample.rotation,cancel), "jpeg-export").start();
        }); root.addView(savePhoto);
        Button cancelExport=new Button(this); cancelExport.setText("Cancel JPEG export"); cancelExport.setOnClickListener(v -> { android.os.CancellationSignal cancel=exportCancellation; if(cancel!=null) { cancel.cancel(); show("Cancelling JPEG export…"); } }); root.addView(cancelExport);
        Button viewPhoto = new Button(this); viewPhoto.setText("View last test JPEG"); viewPhoto.setOnClickListener(v -> { if(lastPhoto != null) { try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(lastPhoto,"image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); } catch (android.content.ActivityNotFoundException e) { show("No photo viewer available."); } } else show("No test JPEG saved yet."); }); root.addView(viewPhoto);
        Button fixtureSdr=new Button(this); fixtureSdr.setText("Save generated SDR control"); fixtureSdr.setOnClickListener(v -> { if(!exportingPhoto.compareAndSet(false,true)) return; ch.lkmc.shutterweave.core.HdrIntents fixture=generatedFixture(); android.os.CancellationSignal cancel=new android.os.CancellationSignal(); exportCancellation=cancel; new Thread(() -> publishRgb(fixture.getSdr(),fixture.getWidth(),fixture.getHeight(),90,cancel),"fixture-sdr").start(); }); root.addView(fixtureSdr);
        Button fixtureHdr=new Button(this); fixtureHdr.setText("Save generated Ultra HDR fixture"); fixtureHdr.setOnClickListener(v -> { if(!exportingPhoto.compareAndSet(false,true)) return; ch.lkmc.shutterweave.core.HdrIntents fixture=generatedFixture(); android.os.CancellationSignal cancel=new android.os.CancellationSignal(); exportCancellation=cancel; new Thread(() -> exportExperimentalHdr(fixture,90,cancel),"fixture-hdr").start(); }); root.addView(fixtureHdr);
        Button witness=new Button(this); witness.setText("Record moving-light witness"); witness.setOnClickListener(v -> witnessDialog()); root.addView(witness);
        Button codecTest=new Button(this); codecTest.setText("Run Ultra HDR codec smoke test"); codecTest.setOnClickListener(v -> { if(!codecRunning.compareAndSet(false,true)) return; show("Running offline codec smoke test…"); new Thread(this::runCodecSmoke,"codec-smoke").start(); }); root.addView(codecTest);
        Button codecExport=new Button(this); codecExport.setText("Export codec smoke JPEG"); codecExport.setOnClickListener(v -> { if(codecSmoke==null) { show("Run the codec smoke test first."); return; } Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("image/jpeg").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"shutterweave-codec-smoke.jpg"); startActivityForResult(i,9); }); root.addView(codecExport);
        Button saveDng=new Button(this); saveDng.setText("Export matched RAW DNG"); saveDng.setOnClickListener(v -> { if(matchedSample==null || matchedSample.planes==null || matchedSample.planes.length!=1 || matchedResult==null || matchedCharacteristics==null) { show("Retain a matched RAW sample first. If DNG is unavailable, export its sample ZIP."); return; } Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("image/x-adobe-dng").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"shutterweave-sample.dng"); startActivityForResult(i,10); }); root.addView(saveDng);
        Button saveSample = new Button(this); saveSample.setText("Export matched sample"); saveSample.setOnClickListener(v -> { if (matchedSample != null) { Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"shutterweave-sample.zip"); startActivityForResult(i, 8); } else show("No matched sample retained. Enable sample retention and rerun the probe."); }); root.addView(saveSample);
        Button linear = new Button(this);
        linear.setText("Export linear HDR comparison");
        linear.setOnClickListener(v -> {
            if (hdrIntents==null || hdrIntents.getLinearReference()==null) {
                show("Complete an HDR stack or HDR control first.");
                return;
            }
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip")
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_TITLE,"shutterweave-linear.zip"), 11);
        });
        root.addView(linear);
        Button save = new Button(this); save.setText("Export report"); save.setOnClickListener(v -> { if (report != null) { Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"shutterweave-probe.json"); startActivityForResult(i, 7); } else show("Run a probe first to create a report."); }); root.addView(save);
        if (photoMode != null) {
            configurePhotoScreen(root, controls, saveTrial, saveHdr, cancelExport, viewPhoto, stop, save, linear);
            return;
        }
        preview.setVisibility(View.GONE);
        resultPreview.setVisibility(View.GONE);
        withPreview.setOnCheckedChangeListener((button,checked) -> preview.setVisibility(checked ? View.VISIBLE : View.GONE));
        ToolsUi.show(this,"Camera diagnostics",root,text);
        show("Choose a stream and a probe. Results appear here.");
    }
    private void startPhoto() {
        android.graphics.SurfaceTexture surface=preview==null ? null : preview.getSurfaceTexture();
        if (preview!=null && surface==null) return;
        quickPending=false;
        if (checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) {
            screen.failed("Allow camera access and try again.");
            return;
        }
        updateDisplayRotation();
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int duration=getIntent().getIntExtra(EXTRA_DURATION,5);
        worker.post(() -> {
            try {
                ProfileKey key=storedEvidence==null ? null : storedEvidence.getKey();
                PhotoSettings settings=PhotoSettings.resolve(getSystemService(CameraManager.class),photoMode,key);
                begin(settings.getOption(),surface,settings.getShortNs(),settings.getIso(),settings.getLow(),
                        false,true,photoMode==CaptureMode.LIGHT_TRAILS,photoMode==CaptureMode.NIGHT_HDR,
                        duration,false,false,false,key==null ? 1 : 4,false,settings.getLongNs(),
                        settings.getRecipe(),0,settings.getHigh(),settings.getThreshold());
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    screen.failed("Could not start the camera. "+e.getMessage());
                });
            }
        });
    }

    private void savePhoto(boolean ultra) {
        if (!foreground || !exportingPhoto.compareAndSet(false,true)) return;
        android.os.CancellationSignal cancel=new android.os.CancellationSignal();
        exportCancellation=cancel;
        screen.saving();
        armExportDeadline(cancel);
        new Thread(() -> {
            try {
                byte[] base=encodeJpeg(trialRgb,trialWidth,trialHeight,trialRotation);
                byte[] jpeg=ultra ? encodeUltraHdrJpeg(base,hdrIntents,trialRotation,cancel) : base;
                String name="Shutterweave-"+photoMode.name()+(ultra ? "-UltraHDR-" : "-")+System.currentTimeMillis()+".jpg";
                Uri uri=JpegPublisher.publishEncoded(getContentResolver(),jpeg,name,cancel);
                runOnUiThread(() -> {
                    exportCancellation=null;
                    exportingPhoto.set(false);
                    screen.saved(uri,ultra);
                });
            } catch (Exception | LinkageError e) {
                runOnUiThread(() -> {
                    exportCancellation=null;
                    exportingPhoto.set(false);
                    if (!isDestroyed()) screen.saveFailed(ultra,cancel.isCanceled() ?
                            "Save interrupted. Try again." : "Check available storage and try again. "+e.getMessage());
                });
            }
        },"photo-export").start();
    }

    private void reviewPhoto(Trial owner, int count, boolean fallback, boolean qualified) {
        boolean partial=!owner.completedWindow || owner.error!=null || owner.evidence!=null && !qualified;
        String label=fallback ? "Short exposures only. HDR merge unavailable." :
                owner.recipe==StackRecipe.SHORT_ONLY ? "Short exposures only." : "";
        String details=String.format(Locale.getDefault(),"%s%d frames · %.1f s · %s",
                partial ? "Partial · " : "",count,owner.elapsedCaptureNs/1e9,qualified ? "Verified" : "Trial");
        if (owner.verifiedNs!=null) details+=String.format(Locale.getDefault()," · %.2f s integration",owner.verifiedNs/1e9);
        if (!label.isEmpty()) details+="\n"+label;
        if (!fallback && owner.qualificationIssue!=null) details+="\n"+owner.qualificationIssue;
        if (partial && !owner.completedWindow && !"Stopped early; partial result".equals(owner.outcome)) {
            details+="\n"+owner.outcome;
        }
        boolean allowUltra=hdrIntents!=null && !fallback &&
                (storedEvidence==null || qualified && owner.evidence.getUltraHdrFileAndDisplayPassed());
        screen.result(makeBitmap(trialRgb,trialWidth,trialHeight,trialRotation,1f),details,
                allowUltra,foreground && !partial && !isFinishing(),owner.elapsedCaptureNs/1_000_000L);
    }

    private void configurePhotoScreen(LinearLayout root, LinearLayout exposureControls, Button savePhoto,
            Button saveHdr, Button cancelSave, Button viewPhoto, Button stop, Button reportButton, Button linear) {
        boolean hdr = photoMode == CaptureMode.NIGHT_HDR;
        boolean trails = photoMode == CaptureMode.LIGHT_TRAILS;
        String title = hdr ? "Night HDR" : trails ? "Light Trails" : "Long Exposure";
        root.removeAllViews();

        withPreview.setText("Live preview during capture");
        withPreview.setChecked(storedEvidence!=null && storedEvidence.getKey().getPreview());
        withPreview.setEnabled(storedEvidence==null);
        preview.setVisibility(withPreview.isChecked() ? View.VISIBLE : View.GONE);
        withPreview.setOnCheckedChangeListener((control,enabled) -> preview.setVisibility(enabled?View.VISIBLE:View.GONE));
        root.addView(preview,new LinearLayout.LayoutParams(-1,(int)(108*getResources().getDisplayMetrics().density)));
        root.addView(resultPreview, new LinearLayout.LayoutParams(-1, (int)(152*getResources().getDisplayMetrics().density)));
        resultPreview.setVisibility(View.GONE);
        resultPreview.setContentDescription("Capture and result preview");

        seconds.setText(String.valueOf(getIntent().getIntExtra(EXTRA_DURATION, 5)));
        seconds.setHint("Window in seconds");
        seconds.setContentDescription("Capture window in seconds");
        if (hdr) {
            manual.setChecked(true);
            hdrTrial.setChecked(true);
            exposureMs.setContentDescription("Short exposure in milliseconds");
            sensitivity.setContentDescription("Sensor ISO");
            compensation.setVisibility(View.GONE);
            longExposureMs = new EditText(this);
            longExposureMs.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            longExposureMs.setHint("Long ms");
            longExposureMs.setContentDescription("Long exposure in milliseconds");
            longExposureMs.setText("40");
            exposureControls.addView(longExposureMs, new LinearLayout.LayoutParams(0, -2, 1));
            exposureLabel=ToolsUi.field(root,"Short (ms) / ISO / Long (ms)");
            root.addView(exposureControls);
            recipeChoice = new Spinner(this);
            String[] recipes = {"Bracketed stack", "Short-only control", "Long-only control"};
            recipeChoice.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, recipes));
            root.addView(recipeChoice);
            highAeInput = new EditText(this);
            highAeInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER |
                    android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
            highAeInput.setHint("Higher AE steps");
            highAeInput.setContentDescription("Higher AE compensation steps");
            highAeInput.setVisibility(View.GONE);
            exposureControls.addView(highAeInput,new LinearLayout.LayoutParams(0,-2,1));
            configureHdrPaths(root);
        } else if (trails) {
            trailsTrial.setChecked(true);
            trailThresholdInput=new EditText(this);
            trailThresholdInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER |
                    android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
            trailThresholdInput.setHint("Trail threshold");
            trailThresholdInput.setContentDescription("Light trail brightness threshold");
            String tested=storedEvidence==null ? "0.08" : Arrays.stream(storedEvidence.getKey().getRequestPattern().split(":"))
                    .filter(entry -> entry.startsWith("threshold=")).map(entry -> entry.substring(10)).findFirst().orElse("0.08");
            trailThresholdInput.setText(tested);
            trailThresholdInput.setEnabled(storedEvidence==null);
            ToolsUi.field(root,"Trail threshold (0.01–0.50)");
            root.addView(trailThresholdInput);
        } else {
            creativeTrial.setChecked(true);
        }
        if (storedEvidence==null) {
            photoSizeChoice=new Spinner(this);
            String[] sizes=hdr || trails
                    ? new String[]{"Smallest advertised stream","Largest up to 0.4 MP"}
                    : new String[]{"Smallest advertised stream","Largest up to 0.4 MP","Largest up to 2 MP"};
            photoSizeChoice.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,sizes));
            photoSizeChoice.setSelection(1);
            root.addView(photoSizeChoice);
        } else if (hdr) {
            ProfileKey key=storedEvidence.getKey();
            String pattern=key.getRequestPattern();
            HdrPath verifiedPath="RAW_SENSOR".equals(key.getFormat()) ? HdrPath.RAW :
                    pattern.contains(":shortAE=") ? HdrPath.AUTO_YUV : HdrPath.MANUAL_YUV;
            int verifiedPosition=hdrPaths.indexOf(verifiedPath);
            if (verifiedPosition>=0) hdrFormatChoice.setSelection(verifiedPosition);
            else hdrPaths.clear();
            for (StackRecipe recipe : StackRecipe.values()) {
                if (pattern.startsWith("photo-v1:NIGHT_HDR:"+recipe+":")) recipeChoice.setSelection(recipe.ordinal());
            }
            for (String entry : pattern.split(":")) {
                try {
                    if (entry.startsWith("short=")) exposureMs.setText(String.valueOf(Long.parseLong(entry.substring(6))/1_000_000));
                    else if (entry.startsWith("long=")) longExposureMs.setText(String.valueOf(Long.parseLong(entry.substring(5))/1_000_000));
                    else if (entry.startsWith("iso=")) sensitivity.setText(entry.substring(4));
                    else if (entry.startsWith("shortAE=")) compensation.setText(entry.substring(8));
                    else if (entry.startsWith("longAE=")) highAeInput.setText(entry.substring(7));
                } catch (NumberFormatException ignored) {}
            }
        }
        root.addView(withPreview);
        ToolsUi.field(root,"Capture duration (1–60 seconds)");
        root.addView(seconds);
        run.setText("Start capture");
        run.setOnClickListener(v -> startProbe(hdr ? hdrPaths.get(hdrFormatChoice.getSelectedItemPosition()).option : 1,
                photoSizeChoice==null ? 4 : photoSizeChoice.getSelectedItemPosition()));
        stop.setText("Stop capture");
        savePhoto.setText("Save SDR JPEG");
        saveHdr.setText("Save Ultra HDR test JPEG");
        viewPhoto.setText("View saved photo");
        cancelSave.setText("Cancel save");

        photoStopButton=stop;
        sdrExportButton=savePhoto;
        viewSavedButton=viewPhoto;
        cancelPhotoButton=cancelSave;
        photoReportButton=reportButton;
        linearExportButton=hdr ? linear : null;
        shareSavedButton=new Button(this);
        shareSavedButton.setText("Share saved photo");
        shareSavedButton.setOnClickListener(v -> share(lastPhoto,"image/jpeg","Share photo"));
        root.addView(buttonRow(run,stop));
        root.addView(buttonRow(savePhoto,viewPhoto));
        if (hdr) {
            hdrExportButton=saveHdr;
            root.addView(buttonRow(saveHdr,linear));
        }
        root.addView(buttonRow(shareSavedButton,reportButton));
        root.addView(cancelSave);
        ToolsUi.show(this,storedEvidence==null ? title+" trial" : title,root,text);

        if (hdr && hdrPaths.isEmpty()) {
            run.setEnabled(false);
            show("This camera has no compatible exposure controls for Night HDR. Choose Long Exposure or Light Trails.");
        } else if (storedEvidence!=null) {
            if (hdr) {
                for (View control : new View[]{hdrFormatChoice,recipeChoice,exposureMs,longExposureMs,sensitivity,compensation,highAeInput}) {
                    control.setEnabled(false);
                }
            }
            show("Using the tested stream size and capture settings.");
        } else {
            show("Use a tripod. This trial uses the settings below.");
        }
    }

    private void configureHdrPaths(LinearLayout root) {
        hdrFormatChoice=new Spinner(this);
        try {
            CameraManager manager=getSystemService(CameraManager.class);
            String rear=ch.lkmc.shutterweave.camera.CameraSelector.rearWide(manager);
            if (rear!=null) {
                CameraCharacteristics c=manager.getCameraCharacteristics(rear);
                StreamConfigurationMap streams=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                List<CaptureRequest.Key<?>> keys=c.getAvailableCaptureRequestKeys();
                int[] aeModes=c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES);
                boolean manualAvailable=keys.contains(CaptureRequest.SENSOR_EXPOSURE_TIME) &&
                        keys.contains(CaptureRequest.SENSOR_SENSITIVITY) && aeModes!=null &&
                        Arrays.stream(aeModes).anyMatch(ae -> ae==CaptureRequest.CONTROL_AE_MODE_OFF);
                android.util.Range<Long> times=c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
                android.util.Range<Integer> gains=c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
                if (manualAvailable && times!=null && gains!=null && streams!=null) {
                    long minimumMs=Math.max(1,(times.getLower()+999_999)/1_000_000);
                    long maximumMs=Math.min(1000,times.getUpper()/1_000_000);
                    if (minimumMs<maximumMs) {
                        long shortMs=Math.max(minimumMs,Math.min(10,maximumMs-1));
                        exposureMs.setText(Long.toString(shortMs));
                        longExposureMs.setText(Long.toString(Math.min(maximumMs,Math.max(40,shortMs+1))));
                        sensitivity.setText(Integer.toString(gains.clamp(100)));
                        if (streams.getOutputSizes(ImageFormat.RAW_SENSOR)!=null) hdrPaths.add(HdrPath.RAW);
                        if (streams.getOutputSizes(ImageFormat.YUV_420_888)!=null) hdrPaths.add(HdrPath.MANUAL_YUV);
                    }
                }
                android.util.Range<Integer> range=c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
                android.util.Rational step=c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
                if (streams!=null && streams.getOutputSizes(ImageFormat.YUV_420_888)!=null &&
                        keys.contains(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION) &&
                        range!=null && range.getLower()<range.getUpper() && step!=null && step.doubleValue()>0) {
                    int[] bracket=defaultAeBracket(range,step);
                    compensation.setText(Integer.toString(bracket[0]));
                    highAeInput.setText(Integer.toString(bracket[1]));
                    hdrPaths.add(HdrPath.AUTO_YUV);
                }
            }
        } catch (CameraAccessException | IllegalArgumentException | SecurityException e) {
            // A fresh screen can retry enumeration when the camera is available.
        }
        String[] labels=hdrPaths.stream().map(path -> path.label).toArray(String[]::new);
        hdrFormatChoice.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,labels));
        hdrFormatChoice.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long item) {
                if (position<hdrPaths.size()) showHdrPath(hdrPaths.get(position));
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        if (!hdrPaths.isEmpty()) {
            HdrPath first=hdrPaths.get(0);
            showHdrPath(first);
            if (first==HdrPath.AUTO_YUV && storedEvidence==null) recipeChoice.setSelection(StackRecipe.SHORT_ONLY.ordinal());
        }
        hdrFormatChoice.setEnabled(hdrPaths.size()>1);
        root.addView(hdrFormatChoice);
    }

    private static int[] defaultAeBracket(android.util.Range<Integer> range, android.util.Rational step) {
        int target=(int)Math.max(1,Math.min(Integer.MAX_VALUE,Math.round(1.5/step.doubleValue())));
        int lower=range.clamp(-target);
        int upper=lower<0 && range.contains(0) ? 0 : range.clamp(target);
        return lower<upper ? new int[]{lower,upper} : new int[]{range.getLower(),range.getUpper()};
    }

    private void showHdrPath(HdrPath path) {
        boolean automatic=path==HdrPath.AUTO_YUV;
        manual.setChecked(!automatic);
        exposureLabel.setText(automatic ? "Lower / higher compensation steps" : "Short (ms) / ISO / Long (ms)");
        exposureMs.setVisibility(automatic ? View.GONE : View.VISIBLE);
        sensitivity.setVisibility(automatic ? View.GONE : View.VISIBLE);
        longExposureMs.setVisibility(automatic ? View.GONE : View.VISIBLE);
        compensation.setVisibility(automatic ? View.VISIBLE : View.GONE);
        highAeInput.setVisibility(automatic ? View.VISIBLE : View.GONE);
        compensation.setContentDescription("Lower AE compensation steps");
    }

    private void refreshPhotoActions() {
        if (photoStopButton==null) return;
        boolean exporting=exportingPhoto.get();
        boolean ready=run.isEnabled() && !exporting;
        photoStopButton.setEnabled(capturingPhoto && !draining);
        photoStopButton.setVisibility(capturingPhoto ? View.VISIBLE : View.GONE);
        run.setVisibility(capturingPhoto ? View.GONE : View.VISIBLE);
        sdrExportButton.setVisibility(trialRgb==null ? View.GONE : View.VISIBLE);
        viewSavedButton.setVisibility(lastPhoto==null ? View.GONE : View.VISIBLE);
        shareSavedButton.setVisibility(lastPhoto==null ? View.GONE : View.VISIBLE);
        photoReportButton.setVisibility(report==null || capturingPhoto ? View.GONE : View.VISIBLE);
        sdrExportButton.setEnabled(ready && trialRgb!=null);
        viewSavedButton.setEnabled(ready && lastPhoto!=null);
        shareSavedButton.setEnabled(ready && lastPhoto!=null);
        photoReportButton.setEnabled(!running && !exporting && report!=null);
        cancelPhotoButton.setVisibility(exporting ? View.VISIBLE : View.GONE);
        if (hdrExportButton!=null) {
            hdrExportButton.setVisibility(hdrIntents==null ? View.GONE : View.VISIBLE);
            linearExportButton.setVisibility(hdrIntents==null ? View.GONE : View.VISIBLE);
            boolean qualifiedHdr=shotEvidence!=null && shotEvidence.getUltraHdrFileAndDisplayPassed();
            hdrExportButton.setEnabled(ready && hdrIntents!=null && (storedEvidence==null || qualifiedHdr));
            linearExportButton.setEnabled(ready && hdrIntents!=null && hdrIntents.getLinearReference()!=null);
        }
    }

    private void share(Uri file, String mimeType, String title) {
        if (file==null) return;
        Intent share=new Intent(Intent.ACTION_SEND).setType(mimeType).putExtra(Intent.EXTRA_STREAM,file)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        share.setClipData(android.content.ClipData.newUri(getContentResolver(),title,file));
        startActivity(Intent.createChooser(share,title));
    }

    private LinearLayout buttonRow(Button first,Button second) {
        LinearLayout row=new LinearLayout(this);
        row.addView(first,new LinearLayout.LayoutParams(0,-2,1));
        row.addView(second,new LinearLayout.LayoutParams(0,-2,1));
        return row;
    }

    private void configureHandsetScreen(boolean start) {
        handsetStartRequested = start;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (16 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        SystemInsets.pad(content);
        TextView title = new TextView(this);
        title.setText(comparing ? "HDR comparison" : "Handset test");
        title.setTextSize(24);
        title.setTextColor(0xfff3f6f8);
        title.setPadding(0,0,0,padding);
        content.addView(title);
        text = new TextView(this);
        text.setTextSize(16);
        text.setTextColor(0xffb0c1ce);
        text.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        text.setText(start ? "Preparing the camera." :
                "If the previous test was interrupted, check Downloads for a partial report.");
        content.addView(text);
        resultPreview=new ImageView(this);
        resultPreview.setContentDescription("Handset test capture preview");
        resultPreview.setAdjustViewBounds(true);
        content.addView(resultPreview,new LinearLayout.LayoutParams(-1,0,1));
        run = new Button(this);
        ToolsUi.style(run);
        run.setText(comparing ? "Compare HDR" : "Run handset test");
        run.setVisibility(start ? View.GONE : View.VISIBLE);
        run.setOnClickListener(v -> {
            handsetStartRequested = true;
            startHandsetTestIfReady();
        });
        content.addView(run);
        setContentView(content);
    }

    private void startHandsetTestIfReady() {
        if (!handsetStartRequested || !foreground) return;
        handsetStartRequested = false;
        run.setVisibility(View.GONE);
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, HANDSET_CAMERA_PERMISSION);
            return;
        }
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateDisplayRotation();
        worker.post(() -> {
            handsetReports.clear();
            handsetPhotos.clear();
            handsetInterrupted = false;
            comparisonIndex=0;
            comparisonMerges=0;
            handsetFileName = (comparing ? "Shutterweave-HDR-" : "Shutterweave-handset-") + System.currentTimeMillis() + ".zip";
            startHandsetStage(comparing ? HandsetStage.HDR : HandsetStage.FIRST_AVERAGE);
        });
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request != HANDSET_CAMERA_PERMISSION) return;
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
            handsetStartRequested = true;
            startHandsetTestIfReady();
        } else {
            show("Camera access is required. Allow it in Android Settings if the prompt no longer appears.");
            run.setVisibility(View.VISIBLE);
        }
    }

    private void startHandsetStage(HandsetStage stage) {
        handsetStage=stage;
        photoMode=stage.mode;
        runOnUiThread(() -> {
            if (!isDestroyed()) resultPreview.setImageDrawable(null);
        });
        showHandsetProgress("Opening camera.");
        begin(stage.probeOption,null,null,null,0,false,stage.mode!=null,stage==HandsetStage.STATIC_TRAILS,stage==HandsetStage.HDR,
                stage.seconds,false,false,false,1,stage==HandsetStage.DELIVERY,0,
                comparing ? HdrComparison.runs.get(comparisonIndex) : StackRecipe.BRACKETED,0,0,.08f);
        if (running && handsetStage==stage) {
            int token=generation;
            long timeoutMs=stage.mode==null ? 30_000 : (stage.seconds+18L)*1000;
            worker.postDelayed(() -> {
                if (running && token==generation) finishRun("Handset test stage timed out");
            },timeoutMs);
        }
    }

    private void showHandsetProgress(String detail) {
        HandsetStage stage=handsetStage;
        if (comparing) {
            StackRecipe recipe=HdrComparison.runs.get(comparisonIndex);
            String label=recipe==StackRecipe.BRACKETED ? "Night HDR" :
                    recipe==StackRecipe.SHORT_ONLY ? "Short exposures" : "Long exposures";
            show((comparisonIndex+1)+" of "+HdrComparison.runs.size()+" · "+label+
                    "\n\nKeep the phone still until the ZIP is saved.\n"+detail);
            return;
        }
        show((stage.ordinal()+1)+" of "+HandsetStage.values().length+" · "+stage.title+
                "\n\nKeep the phone and scene still for about four minutes. The ZIP includes photos of the scene.\n"+detail);
    }

    private void advanceHandsetStage(HandsetStage finished) {
        if (comparing) {
            if (handsetInterrupted || ++comparisonIndex==HdrComparison.runs.size()) saveHandsetReports();
            else startHandsetStage(HandsetStage.HDR);
            return;
        }
        int next=finished.ordinal()+1;
        if (handsetInterrupted || next==HandsetStage.values().length) saveHandsetReports();
        else startHandsetStage(HandsetStage.values()[next]);
    }

    private void saveHandsetReports() {
        handsetStage = null;
        show("Saving the report ZIP to Downloads.");
        Map<String, byte[]> archive=new LinkedHashMap<>();
        handsetReports.forEach((name, body) -> archive.put(name,body.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        archive.putAll(handsetPhotos);
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("schema", comparing ? 3 : 2);
        if (comparing) manifest.put("comparisons", new JSONArray(comparisons.getEntries().keySet()));
        manifest.put("interrupted", handsetInterrupted);
        manifest.put("reports", new JSONArray(handsetReports.keySet()));
        manifest.put("photos",new JSONArray(handsetPhotos.keySet()));
        archive.put("manifest.json",new JSONObject(manifest).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try {
            Uri saved=HandsetArchive.save(getContentResolver(), handsetFileName, archive, comparisons.getEntries());
            int total=comparisons.getEntries().size();
            comparisons.clear();
            String savedStatus=comparing ? "HDR comparison saved. "+total+" of "+HdrComparison.runs.size()+
                    " stacks.\n"+comparisonMerges+" of 4 HDR shots combined both exposures." :
                    "Handset test saved.";
            show((handsetInterrupted ? "Partial test saved." : savedStatus) +
                    "\n\nSend this file from Downloads:\n" + handsetFileName);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                run.setText("Share ZIP");
                run.setOnClickListener(v -> share(saved,"application/zip","Share handset report"));
                run.setVisibility(View.VISIBLE);
            });
        } catch (java.io.IOException | RuntimeException e) {
            show("Could not save the ZIP to Downloads. " + e.getMessage());
            runOnUiThread(() -> {
                run.setText("Retry saving ZIP");
                run.setOnClickListener(v -> {
                    run.setVisibility(View.GONE);
                    worker.post(this::saveHandsetReports);
                });
                run.setVisibility(View.VISIBLE);
            });
        }
        runOnUiThread(() -> getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
    }

    private void show(String s) {
        if (screen!=null) return;
        runOnUiThread(() -> {
            if (!isDestroyed()) {
                text.setText(s);
                text.scrollTo(0,0);
                refreshPhotoActions();
            }
        });
    }
    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        if (worker == null) {
            thread = new HandlerThread("camera-owner");
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        if (handsetTest) startHandsetTestIfReady();
        if (quickPending) startPhoto();
    }

    // API 33+ uses the OnBackInvokedCallback registered with the quick capture screen.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() {
        if (screen != null) screen.leave();
        else super.onBackPressed();
    }

    @Override protected void onPause() {
        foreground = false;
        if (screen != null) screen.pause();
        android.os.CancellationSignal saving = exportCancellation;
        if (saving != null) saving.cancel();
        if (worker != null) worker.post(() -> {
            if (handsetStage != null) handsetInterrupted = true;
            if (running) {
                finishRun("Interrupted by backgrounding");
            } else {
                closeResources();
                if (handsetStage!=null) {
                    if (trial!=null) {
                        trial.renderExpired=true;
                        trial.executor.shutdown();
                    }
                    saveHandsetReports();
                }
            }
        });
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (comparisons!=null && worker!=null) worker.post(comparisons::clear);
        if (thread != null) thread.quitSafely();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if (result!=RESULT_OK || data==null || data.getData()==null) return;
        Uri destination=data.getData();
        if (request==10 && matchedSample!=null && matchedResult!=null && matchedCharacteristics!=null) {
            Sample saved=matchedSample;
            TotalCaptureResult capture=matchedResult;
            CameraCharacteristics characteristics=matchedCharacteristics;
            android.os.CancellationSignal cancel=beginExport();
            if (cancel!=null) new Thread(() -> exportDng(destination,saved,capture,characteristics,cancel),"dng-export").start();
        } else if (request==11 && hdrIntents!=null && hdrIntents.getLinearReference()!=null) {
            ch.lkmc.shutterweave.core.LinearFrame frame=hdrIntents.getLinearReference();
            byte[] metadata=report==null ? new byte[0] : report.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exportDocument(destination, "Linear comparison", stream ->
                    ch.lkmc.shutterweave.export.LinearDiagnostic.write(stream,frame,metadata));
        } else if (request==9 && codecSmoke!=null) {
            byte[] bytes=codecSmoke;
            exportDocument(destination, "Codec smoke JPEG", stream -> stream.write(bytes));
        } else if (request==8 && matchedSample!=null && matchedSample.planes!=null) {
            Sample captured=matchedSample;
            exportDocument(destination, "Matched sample", stream -> writeSample(stream,captured));
        } else if (request==7 && report!=null) {
            byte[] bytes=report.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exportDocument(destination, "Report", stream -> stream.write(bytes));
        }
    }

    private android.os.CancellationSignal beginExport() {
        if (!exportingPhoto.compareAndSet(false,true)) {
            show("Another export is in progress.");
            return null;
        }
        android.os.CancellationSignal cancel=new android.os.CancellationSignal();
        exportCancellation=cancel;
        armExportDeadline(cancel);
        return cancel;
    }

    private interface DocumentWriter {
        void write(java.io.OutputStream stream) throws java.io.IOException;
    }

    private void exportDocument(Uri destination, String label, DocumentWriter writer) {
        android.os.CancellationSignal cancel=beginExport();
        if (cancel==null) return;
        new Thread(() -> {
            boolean success=false;
            try {
                try (java.io.OutputStream output=getContentResolver().openOutputStream(destination,"w")) {
                    if (output==null) throw new java.io.IOException("Could not open destination");
                    java.io.OutputStream checked=new java.io.FilterOutputStream(output) {
                        @Override public void write(int b) throws java.io.IOException {
                            cancel.throwIfCanceled();
                            out.write(b);
                        }
                        @Override public void write(byte[] b,int offset,int count) throws java.io.IOException {
                            cancel.throwIfCanceled();
                            out.write(b,offset,count);
                        }
                    };
                    writer.write(checked);
                    cancel.throwIfCanceled();
                }
                success=true;
                show(label+" exported.");
            } catch (Exception e) {
                show(label+" export failed: "+ e.getMessage());
            } finally {
                if (!success) try { getContentResolver().delete(destination,null,null); } catch (RuntimeException ignored) {}
                exportCancellation=null;
                exportingPhoto.set(false);
            }
        },"diagnostic-export").start();
    }

    private void startProbe(int option,int sizeOption) {
        if (!foreground) return;
        if (exportingPhoto.get()) { show("Finish or cancel the current save first."); return; }
        if (trial != null && !trial.executor.isTerminated()) { show("Finishing the previous trial; please wait."); return; }
        if (worker == null || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { show("Grant camera permission on the main screen first."); return; }
        if ((option==4 || option==5 || option>=8 && option!=12 && option!=13) && !manual.isChecked()) { show("Enable manual exposure and enter the first ladder exposure and ISO."); return; }
        if ((option==6 || option==7 || option==12 || option==13) && manual.isChecked()) { show("Disable manual exposure for the AE compensation ladder."); return; }
        Long exp = null; Integer iso = null;
        if (manual.isChecked()) { try { long ms = Long.parseLong(exposureMs.getText().toString()); int value = Integer.parseInt(sensitivity.getText().toString()); if (ms < 1 || ms > 1000 || value < 1) throw new NumberFormatException(); exp = ms * 1_000_000L; iso = value; } catch (NumberFormatException e) { show("Enter an exposure from 1 to 1000 ms and a positive ISO."); return; } }
        final long longNs;
        final int highCompensation;
        final StackRecipe recipe;
        if (photoMode == CaptureMode.NIGHT_HDR) {
            try {
                if (option==6) {
                    longNs=0;
                    highCompensation=Integer.parseInt(highAeInput.getText().toString());
                    int low=Integer.parseInt(compensation.getText().toString());
                    if (highCompensation<=low) throw new NumberFormatException();
                } else {
                    highCompensation=0;
                    longNs = Math.multiplyExact(Long.parseLong(longExposureMs.getText().toString()), 1_000_000L);
                    if (exp == null || longNs <= exp || longNs > 1_000_000_000L) throw new NumberFormatException();
                }
            } catch (ArithmeticException | NumberFormatException e) {
                show(option==6 ? "Enter a higher AE step above the lower step." :
                        "Enter a long exposure greater than the short exposure, up to 1000 ms.");
                return;
            }
            recipe = StackRecipe.values()[recipeChoice.getSelectedItemPosition()];
        } else {
            longNs = 0;
            highCompensation=0;
            recipe = StackRecipe.BRACKETED;
        }
        final float threshold;
        try {
            threshold=trailThresholdInput==null ? .08f : Float.parseFloat(trailThresholdInput.getText().toString());
            if (!(threshold>=.01f && threshold<=.5f)) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            show("Enter a trail threshold from 0.01 to 0.50.");
            return;
        }
        final long frameOverride;
        try {
            String value=diagnosticFrameMs.getText().toString().trim();
            frameOverride=value.isEmpty()?0:Math.multiplyExact(Long.parseLong(value),1_000_000L);
            if (frameOverride<0 || frameOverride>30_000_000_000L || frameOverride>0 && exp==null)
                throw new NumberFormatException();
        } catch (ArithmeticException | NumberFormatException e) {
            show("Optional frame duration needs manual exposure and a value up to 30000 ms.");
            return;
        }
        final Long expValue = exp; final Integer isoValue = iso; final int compensationValue; try { compensationValue = Integer.parseInt(compensation.getText().toString()); } catch (NumberFormatException e) { show("Enter a whole-number AE compensation step."); return; }
        final int duration; try { duration=Integer.parseInt(seconds.getText().toString()); if(duration<1 || duration>60) throw new NumberFormatException(); } catch (NumberFormatException e) { show("Choose a repeating window from 1 to 60 seconds."); return; }
        final boolean dropImages=injectImageLoss.isChecked(), dropResults=injectResultLoss.isChecked(), slow=slowConsumer.isChecked(), drain=fastDrain.isChecked();
        final boolean savePixels=keepSample.isChecked(), trailRequested=trailsTrial.isChecked(), averageRequested=creativeTrial.isChecked(), hdrRequested=hdrTrial.isChecked(), trialRequested=averageRequested || trailRequested || hdrRequested;
        if (drain && (trialRequested || savePixels)) { show("Fast drain cannot retain or process image pixels."); return; }
        if ((trailRequested?1:0)+(averageRequested?1:0)+(hdrRequested?1:0)>1) { show("Choose one experimental trial at a time."); return; }
        if (trialRequested && (savePixels || (hdrRequested ? option!=4 && !(photoMode==CaptureMode.NIGHT_HDR && (option==5 || option==6)) : option!=1))) { show("Choose the matching YUV ladder or repeating stream and disable sample retention."); return; } updateDisplayRotation();
        boolean previewRequested = withPreview.isChecked(); android.graphics.SurfaceTexture texture = previewRequested ? preview.getSurfaceTexture() : null;
        if (previewRequested && texture == null) { show("Preview surface is not ready. Try again."); return; }
        run.setEnabled(false);
        if (photoMode!=null) lastPhoto=null;
        resultPreview.setVisibility(trialRequested ? View.VISIBLE : View.GONE);
        capturingPhoto=photoMode!=null;
        trialRgb=null;
        hdrIntents=null;
        report=null;
        resultPreview.setImageDrawable(null);
        if (hdrExportButton!=null) hdrExportButton.setText("Save Ultra HDR test JPEG");
        show("Starting camera…");
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        worker.post(() -> begin(option, texture, expValue, isoValue, compensationValue, savePixels,
                trialRequested, trailRequested, hdrRequested, duration, dropImages, dropResults,
                slow, sizeOption, drain, longNs, recipe, frameOverride, highCompensation, threshold));
    }
    private void updateDisplayRotation() {
        int rotation=getWindowManager().getDefaultDisplay().getRotation();
        displayDegrees=rotation==android.view.Surface.ROTATION_90 ? 90 :
                rotation==android.view.Surface.ROTATION_180 ? 180 :
                rotation==android.view.Surface.ROTATION_270 ? 270 : 0;
    }

    private void begin(int option, android.graphics.SurfaceTexture texture, Long exposure, Integer iso, int aeCompensation, boolean savePixels, boolean trialRequested, boolean trailRequested, boolean hdrRequested, int duration, boolean dropImages, boolean dropResults, boolean slow, int sizeOption, boolean drain, long longNs, StackRecipe recipe, long frameOverride, int highCompensation, float threshold) {
        closeResources(); final int g=++generation; running=true; draining=false; report=null; profileKey=null; pairs=0; drops=0; failures=0; started=0; bufferLost=0; startMismatch=0; startMissing=0; startLedgerEvictions=0; reportFramesOmitted=0; completedSequences=0; abortedSequences=0; runStartNs=SystemClock.elapsedRealtimeNanos(); maxSampleNs=0; maxDrainNs=0; maxCopyNs=0; maxJavaUsed=0; ownedHighWater=0; drainOnly=drain; fakeImageLoss=dropImages; fakeResultLoss=dropResults; fakeSlowConsumer=slow; injectedImages=0; injectedResults=0; starts.clear(); activePhysicalIds.clear(); missingPhysicalId=false; outstandingStarts.clear(); firstStartNs=null; firstReceiptNs=0; lastProgressNs=0; lastPairNs=0; outsideWindow=0; windowNs=duration*1_000_000_000L; retainSample=savePixels; sampleReserved=false; matchedSample=null; matchedResult=null; matchedCharacteristics=null; cameraCharacteristics=null; trial=trialRequested ? new Trial(trailRequested,hdrRequested) : null; trialRgb=null;
        if (trial!=null) trial.trailThreshold=threshold;
        timedShot = photoMode != null;
        timedAutoBracket=photoMode==CaptureMode.NIGHT_HDR && option==6;
        shortCompensation=aeCompensation;
        longCompensation=highCompensation;
        shotEvidence = null;
        captureResources = trialRequested ? new ch.lkmc.shutterweave.diagnostics.ResourceSampler() : null;
        metering = false;
        logicalCamera=false;
        lensWarmup=null;
        lensWarmupTimedOut=false;
        collectionStoppedAt=0;
        drainOutcome=null;
        Arrays.fill(yuvPool,null);
        Arrays.fill(yuvInUse,false);
        yuvOwned=0;
        reusableQuads = null;
        timedBrackets = null;
        stackRecipe = recipe;
        previewSurface = texture == null ? null : new android.view.Surface(texture); previewSize=null; requestedFrameNs=null; requestedNs=exposure; requestedIso=iso; requestedCompensation=aeCompensation;
        lifecycle=new ch.lkmc.shutterweave.core.CaptureLifecycle(g,SystemClock.elapsedRealtimeNanos(),12_000_000_000L,12_000_000_000L,DRAIN_TIMEOUT_MS*1_000_000L,2_000_000_000L);
        pairer = new TimestampPairer<>(g, 16, 2_000_000_000L, new TimestampPairer.Listener<Sample, ResultSample>() {
            public void matched(long ts, Sample image, ResultSample result) { recordPair(ts, image, result); }
            public void discardedImage(Sample image, String reason) {
                releasePixels(image);
                drops++;
                if (reason.equals("expired") || reason.equals("capacity")) settleLostTimestamp(image.sensorTime);
            }
            public void discardedResult(ResultSample result, String reason) {
                drops++;
                if (reason.equals("expired") || reason.equals("capacity")) settleLostFrame(result.result.getFrameNumber());
            }
        });
        boolean raw = option==2 || option==3 || option>=4 && option%2==1;
        format = raw ? ImageFormat.RAW_SENSOR : ImageFormat.YUV_420_888;
        repeatLadder=option>=10 && option<=13;
        burstSwitch=option>=14;
        repeating=option==1 || option==3 || repeatLadder;
        ladder=option>=4;
        aeLadder=option==6 || option==7 || option==12 || option==13;
        switchTest=option==8 || option==9 || burstSwitch;
        ladderIndex=0;
        repeatBlock=0;
        repeatBlockPairs=0;
        acceptedStageFrames=0;
        burstFrameCount=0;
        ladderSchedule=null;
        aeSchedule=null;
        handsetAeLadder=null;
        timedAeBrackets=null;
        aeWarmupPairs=0;
        try {
            report=new JSONObject(); report.put("schema",1); report.put("frames",new JSONArray()); report.put("format",format==ImageFormat.RAW_SENSOR?"RAW_SENSOR":"YUV_420_888"); report.put("pattern",requestPattern()); report.put("windowNs",windowNs);
            report.put("advertised",false);
            report.put("configured",false);
            report.put("pairedDelivery",false);
            report.put("thermalStatusAtStart",getSystemService(PowerManager.class).getCurrentThermalStatus());
            if (timedShot) {
                report.put("photoMode", photoMode.name());
                report.put("timedCapture", true);
                report.put("stackRecipe", stackRecipe.name());
                if (longNs > 0) report.put("requestedLongExposureNs", longNs);
            }
            CameraManager manager=(CameraManager)getSystemService(CAMERA_SERVICE); id=ch.lkmc.shutterweave.camera.CameraSelector.rearWide(manager);
            if (id==null) { finishRun("No rear camera"); return; }
            CameraCharacteristics c=manager.getCameraCharacteristics(id); cameraCharacteristics=c; Integer orientation=c.get(CameraCharacteristics.SENSOR_ORIENTATION); sensorDegrees=orientation==null?0:orientation; StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            logicalCamera=!c.getPhysicalCameraIds().isEmpty();
            if (logicalCamera && repeating && !repeatLadder &&
                    (handsetStage==HandsetStage.DELIVERY || timedShot && requestedNs==null)) {
                lensWarmup=new LensWarmup();
            }
            Size[] sizes=map == null ? null : map.getOutputSizes(format);
            report.put("advertised",sizes!=null && sizes.length>0);
            report.put("publicCameras", inventory(manager));
            report.put("model",Build.MODEL);
            report.put("firmwareDigest",firmwareDigest());
            report.put("api",Build.VERSION.SDK_INT);
            report.put("abis",new JSONArray(Arrays.asList(Build.SUPPORTED_ABIS)));
            report.put("camera",id);
            if (map!=null) report.put("inventory",streamInventory(c,map));
            android.util.Range<Integer> compRange = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
            report.put("aeCompensationRange", compRange == null ? null : compRange.toString());
            android.util.Rational compStep = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
            report.put("aeCompensationStepEv", compStep == null ? null : compStep.toString());
            boolean supportsCompensation = c.getAvailableCaptureRequestKeys()
                    .contains(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION);
            if (requestedNs == null &&
                    (supportsCompensation && compRange != null ? !compRange.contains(requestedCompensation)
                            : requestedCompensation != 0)) {
                finishRun("AE compensation is outside the advertised range");
                return;
            }
            if (timedAutoBracket) {
                if (handsetStage==HandsetStage.HDR || screen!=null && storedEvidence==null) {
                    if (!supportsCompensation || compRange==null || compRange.getLower().equals(compRange.getUpper()) ||
                            compStep==null || !(compStep.doubleValue()>0) || !Double.isFinite(compStep.doubleValue())) {
                        finishRun("The camera does not advertise usable HDR exposure compensation");
                        return;
                    }
                    int[] bracket=defaultAeBracket(compRange,compStep);
                    shortCompensation=bracket[0];
                    longCompensation=bracket[1];
                }
                if (!supportsCompensation || compRange==null || !compRange.contains(shortCompensation) || !compRange.contains(longCompensation)) {
                    finishRun("AE bracket steps are outside the range advertised by the camera");
                    return;
                }
                timedAeBrackets=new TimedAeBrackets(shortCompensation,longCompensation,recipe);
                trial.shortRequest=1;
                trial.longRequest=2;
                trial.usesCompensation=true;
                trial.compensationBase=shortCompensation;
                trial.recipe=recipe;
            } else if(aeLadder) {
                if(!supportsCompensation || compRange==null || compRange.getLower().equals(compRange.getUpper())) { finishRun("AE compensation steps unavailable"); return; }
                int low=compRange.clamp(-3), high=compRange.clamp(3), base=compRange.clamp(0);
                if (handsetStage == HandsetStage.COMPENSATION) {
                    handsetAeLadder = new HandsetAeLadder(base, low, high);
                    report.put("aeMinimumSettlingNs", HandsetAeLadder.MIN_SETTLING_NS);
                    report.put("aeMaximumSettlingNs", HandsetAeLadder.MAX_SETTLING_NS);
                    report.put("aeSamplesPerStep", HandsetAeLadder.SAMPLES_PER_STEP);
                } else {
                    aeSchedule=new ArrayList<>();
                    int[] levels={base,low,high,base}; for(int level:levels) for(int i=0;i<5;i++) aeSchedule.add(level);
                }
            }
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
                if (timedShot && ladder) {
                    Long maxFrame = c.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION);
                    if (!expRange.contains(longNs) || (maxFrame != null && longNs > maxFrame)) {
                        finishRun("Long exposure is outside the camera's advertised range");
                        return;
                    }
                    timedBrackets = new TimedBrackets(requestedNs, longNs, requestedIso, recipe, 4, 1);
                    trial.shortRequest = requestedNs;
                    trial.longRequest = longNs;
                    trial.recipe = recipe;
                } else if (ladder) { Long maxFrame=c.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION); long ladderMax=Math.min(expRange.getUpper(),1_000_000_000L); if(maxFrame!=null) ladderMax=Math.min(ladderMax,maxFrame); if(switchTest) { if (burstSwitch) ladderMax=Math.min(ladderMax,50_000_000L); long longer=requestedNs<=ladderMax/2?requestedNs*2:ladderMax; if(longer<=requestedNs) { finishRun("Exposure switch test needs two distinct in-range values"); return; } ladderSchedule=ch.lkmc.shutterweave.core.ExposureScheduleKt.exposureSwitchSchedule(requestedNs,longer,requestedIso); } else ladderSchedule=ch.lkmc.shutterweave.core.ExposureScheduleKt.exposureLadder(expRange.getLower(),ladderMax,requestedNs,requestedIso,4,1); if(trial!=null && trial.useHdr) { trial.shortRequest=requestedNs; trial.longRequest=requestedNs; for(ch.lkmc.shutterweave.core.ExposureRequest item:ladderSchedule) trial.longRequest=Math.max(trial.longRequest,item.getExposureNs()); if(trial.longRequest==trial.shortRequest) { finishRun("HDR trial needs two distinct advertised exposures"); return; } } }
            }

            report.put("hardwareLevel",c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)); report.put("timestampSource",c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)); report.put("syncMaxLatency",c.get(CameraCharacteristics.SYNC_MAX_LATENCY)); report.put("pipelineMaxDepth",c.get(CameraCharacteristics.REQUEST_PIPELINE_MAX_DEPTH)); report.put("exposureRange",String.valueOf(c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE))); report.put("sensitivityRange",String.valueOf(c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)));
            if (sizes==null || sizes.length==0) { finishRun("Format not advertised"); return; }
            // Probe guaranteed maximum RAW or a small advertised YUV stream.
            Comparator<Size> byArea=Comparator.comparingLong(s -> (long)s.getWidth()*s.getHeight()); Size size;
            if (sizeOption==4 && storedEvidence!=null) {
                ProfileKey key=storedEvidence.getKey();
                Size exact=new Size(key.getWidth(),key.getHeight());
                if (!Arrays.asList(sizes).contains(exact)) {
                    finishRun("The qualified stream size is no longer advertised");
                    return;
                }
                size=exact;
            } else if(sizeOption==3 || (sizeOption==0 && format==ImageFormat.RAW_SENSOR && !timedShot)) size=Collections.max(Arrays.asList(sizes),byArea);
            else if(sizeOption==0) size=Collections.min(Arrays.asList(sizes),byArea);
            else { long cap=sizeOption==1?400_000L:2_000_000L; size=CameraSelector.boundedSize(sizes,cap); }
            shotSize=size;
            if (trial!=null) trial.hasRaw = format == ImageFormat.RAW_SENSOR;
            if(trial!=null && !trial.hasRaw && (long)size.getWidth()*size.getHeight()>(trial.useTrails || trial.useHdr ? 400_000L : 2_000_000L)) { finishRun("Selected stream exceeds the experimental processor's bounded size; choose a smaller size."); return; }
            report.put("sizeSelection",sizeOption==0?"baseline":sizeOption==1?"up_to_0.4MP":sizeOption==2?"up_to_2MP":sizeOption==4?"qualified":"maximum"); report.put("width",size.getWidth()); report.put("height",size.getHeight()); report.put("minimumFrameDurationNs",map.getOutputMinFrameDuration(format,size)); report.put("stallDurationNs",map.getOutputStallDuration(format,size));
            if (previewSize!=null) { report.put("previewWidth",previewSize.getWidth()); report.put("previewHeight",previewSize.getHeight()); }
            if (requestedNs!=null) { long minDuration=map.getOutputMinFrameDuration(format,size); if(previewSize!=null) minDuration=Math.max(minDuration,map.getOutputMinFrameDuration(android.graphics.SurfaceTexture.class,previewSize)); long candidate=Math.max(frameOverride,Math.max(minDuration,requestedNs)); Long maxDuration=c.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION); if(maxDuration!=null && candidate>maxDuration) { finishRun("Required frame duration exceeds advertised sensor limit"); return; } requestedFrameNs=candidate; report.put("requestedFrameDurationNs",candidate); } report.put("cfaArrangement",c.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)); report.put("staticWhiteLevel",c.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL)); android.hardware.camera2.params.BlackLevelPattern black=c.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN); if(black!=null) { int[] codes=new int[4]; black.copyTo(codes,0); JSONArray b=new JSONArray(); for(int code:codes) b.put(code); report.put("staticBlackLevel",b); } report.put("physicalCameraIds",new JSONArray(c.getPhysicalCameraIds()));

            profileKey=new ch.lkmc.shutterweave.core.ProfileKey(Build.MODEL,firmwareDigest(),id,format==ImageFormat.RAW_SENSOR?"RAW_SENSOR":"YUV_420_888",size.getWidth(),size.getHeight(),previewSurface!=null,
                (requestPattern()) + ":exp=" + requestedNs + ":iso=" + requestedIso + ":frame=" + requestedFrameNs + ":ae=" + requestedCompensation + ":preview=" + previewSize + ":window=" + windowNs + ":injectImage=" + fakeImageLoss + ":injectResult=" + fakeResultLoss + ":slow=" + fakeSlowConsumer + ":fastDrain=" + drainOnly + ":trial=" + (trial==null?"none":trial.useHdr?"hdr":trial.useTrails?"trails":"average"));
            if (timedShot) {
                String values = timedAutoBracket ? ":shortAE="+shortCompensation+":longAE="+longCompensation+TimedAeBrackets.PROFILE_MARKER :
                        ":short="+requestedNs+":long="+longNs+":iso="+requestedIso+":frame="+requestedFrameNs;
                String pattern = "photo-v1:" + photoMode + ":" + stackRecipe + values + ":preview=" + previewSize;
                if (lensWarmup!=null) pattern+=LensWarmup.PROFILE_MARKER;
                if (trial.useTrails) {
                    pattern+=":threshold="+threshold+":registration=tripod-v1"+
                            ch.lkmc.shutterweave.core.LightTrailAccumulator.PROFILE_MARKER;
                    report.put("trailThreshold",threshold);
                }
                profileKey = new ProfileKey(Build.MODEL, ReleaseProfileStore.firmwareDigest(), id,
                        format==ImageFormat.RAW_SENSOR?"RAW_SENSOR":"YUV_420_888", size.getWidth(), size.getHeight(),
                        previewSurface!=null, pattern);
                if (storedRawCandidate!=null && storedRawCandidate.matches(profileKey)) {
                    trial.rawCandidate=storedRawCandidate;
                    pattern+=":cal="+storedRawCandidate.getCalibrationDigest();
                    profileKey=new ProfileKey(profileKey.getModel(),profileKey.getFirmware(),profileKey.getCamera(),
                            profileKey.getFormat(),profileKey.getWidth(),profileKey.getHeight(),profileKey.getPreview(),pattern);
                }
                trial.collection = new CaptureWindow(windowNs);
                if (timedAutoBracket && stackRecipe==StackRecipe.BRACKETED) {
                    trial.shortCollection=new CaptureWindow(windowNs);
                }
                report.put("evidenceId", trial.evidenceId);
                report.put("profileIdentity", ReleaseProfileStore.identity(profileKey));
                if (storedEvidence != null && matchesConfiguration(profileKey, storedEvidence.getKey())) {
                    shotEvidence = storedEvidence;
                    trial.evidence = storedEvidence;
                }
            }
            JSONArray availableSizes = new JSONArray(); for (Size available : sizes) availableSizes.put(available.toString()); report.put("advertisedSizes",availableSizes);
            reader=ImageReader.newInstance(size.getWidth(),size.getHeight(),format,3);
            reader.setOnImageAvailableListener(r -> { Image image=null; try { while ((image=r.acquireNextImage())!=null) { long timestamp=image.getTimestamp(); Sample owned; long sampleBegin=SystemClock.elapsedRealtimeNanos(); try { if (g!=generation || metering || ((timedShot || lensWarmup!=null) && firstStartNs==null && timedAeBrackets==null) ||
                    ((timedShot || lensWarmup!=null) && firstStartNs!=null && timestamp<firstStartNs)) continue; if(fakeImageLoss) { injectedImages++; continue; } owned=drainOnly || timedShot ? layoutOnly(image) : sample(image); long sampled=SystemClock.elapsedRealtimeNanos(); maxDrainNs=Math.max(maxDrainNs,sampled-sampleBegin); if ((retainSample || trial != null) && canCopyPixels()) { copySample(image, owned); maxCopyNs=Math.max(maxCopyNs,SystemClock.elapsedRealtimeNanos()-sampled); if(owned.ownsPixels()) ownedHighWater=Math.max(ownedHighWater,owned.yuvSlot<0?1:yuvOwned); } } finally { image.close(); maxSampleNs=Math.max(maxSampleNs,SystemClock.elapsedRealtimeNanos()-sampleBegin); } if (g==generation) {
                owned.sensorTime=timestamp;
                pairer.image(g, timestamp, SystemClock.elapsedRealtimeNanos(), owned);
            } } } catch (IllegalStateException e) { failures++; } },worker);
            final ch.lkmc.shutterweave.camera.ProbeCameraOwner owner=new ch.lkmc.shutterweave.camera.ProbeCameraOwner(this,worker); cameraOwner=owner;
            owner.open(id,previewSurface==null ? Collections.singletonList(reader.getSurface()) : Arrays.asList(reader.getSurface(),previewSurface),new ch.lkmc.shutterweave.camera.ProbeCameraOwner.Listener() {
                public void ready(CameraDevice d, CameraCaptureSession s) { if(g!=generation || draining) { owner.close(); return; } device=d; session=s; configure(g); }
                public void failed(String reason) { if(g==generation) finishRun(reason); }
            });
            worker.postDelayed(() -> checkProgress(g), 12000L);
        } catch(Exception e) { finishRun("Setup failed: " + e); }
    }
    private static boolean matchesConfiguration(ProfileKey current, ProfileKey verified) {
        return current.getModel().equals(verified.getModel()) &&
                current.getFirmware().equals(verified.getFirmware()) &&
                current.getCamera().equals(verified.getCamera()) &&
                current.getFormat().equals(verified.getFormat()) &&
                current.getWidth()==verified.getWidth() && current.getHeight()==verified.getHeight() &&
                current.getPreview()==verified.getPreview() &&
                verified.getRequestPattern().startsWith(current.getRequestPattern()+":physical=");
    }

    private static JSONArray inventory(CameraManager manager) throws CameraAccessException, JSONException {
        JSONArray cameras=new JSONArray(); for(String id:manager.getCameraIdList()) {
            CameraCharacteristics c=manager.getCameraCharacteristics(id); JSONObject item=new JSONObject();
            item.put("id",id); item.put("facing",c.get(CameraCharacteristics.LENS_FACING)); item.put("hardwareLevel",c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL));
            item.put("physicalIds",new JSONArray(c.getPhysicalCameraIds())); JSONArray focals=new JSONArray(); float[] f=c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS); if(f!=null) for(float focal:f) if(Float.isFinite(focal)) focals.put((double)focal); item.put("focalLengthsMm",focals);
            JSONArray capabilities=new JSONArray(); int[] caps=c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES); if(caps!=null) for(int capability:caps) capabilities.put(capability); item.put("capabilities",capabilities); cameras.put(item);
        } return cameras;
    }
    private static JSONObject streamInventory(CameraCharacteristics c, StreamConfigurationMap map) throws JSONException {
        JSONObject info = new JSONObject();
        info.put("timestampSource", c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE));
        info.put("syncMaxLatency", c.get(CameraCharacteristics.SYNC_MAX_LATENCY));
        info.put("pipelineMaxDepth", c.get(CameraCharacteristics.REQUEST_PIPELINE_MAX_DEPTH));
        info.put("maximumFrameDurationNs", c.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION));
        info.put("exposureRangeNs", Objects.toString(c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE), null));
        info.put("sensitivityRange", Objects.toString(c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE), null));
        info.put("logicalPhysicalIds", new JSONArray(c.getPhysicalCameraIds()));
        JSONArray requestKeys = new JSONArray(), resultKeys = new JSONArray();
        for (CaptureRequest.Key<?> key : c.getAvailableCaptureRequestKeys()) requestKeys.put(key.getName());
        for (CaptureResult.Key<?> key : c.getAvailableCaptureResultKeys()) resultKeys.put(key.getName());
        info.put("requestKeys", requestKeys);
        info.put("resultKeys", resultKeys);
        info.put("defaultSensorMode", outputInventory(map));
        if (Build.VERSION.SDK_INT>=31) {
            StreamConfigurationMap maximum = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION);
            if (maximum != null) info.put("maximumResolutionSensorMode", outputInventory(maximum));
            info.put("socModel", Build.SOC_MODEL);
        }
        return info;
    }

    private static JSONArray outputInventory(StreamConfigurationMap map) throws JSONException {
        JSONArray values = new JSONArray();
        for (int format : new int[]{ImageFormat.RAW_SENSOR, ImageFormat.YUV_420_888}) {
            Size[] sizes = map.getOutputSizes(format);
            if (sizes == null) continue;
            for (Size size : sizes) {
                values.put(new JSONObject().put("format", format).put("size", size.toString())
                        .put("minFrameNs", map.getOutputMinFrameDuration(format,size))
                        .put("stallNs", map.getOutputStallDuration(format,size)));
            }
        }
        return values;
    }

    private static String firmwareDigest() throws java.security.NoSuchAlgorithmException {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(Build.FINGERPRINT.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder text = new StringBuilder(); for (byte b : digest) text.append(String.format(java.util.Locale.ROOT, "%02x", b & 255)); return text.toString();
    }
    private void configure(int g) { CameraCaptureSession s=session; try { report.put("configured",true); CaptureRequest.Builder b=device.createCaptureRequest(repeating?CameraDevice.TEMPLATE_PREVIEW:CameraDevice.TEMPLATE_STILL_CAPTURE); b.addTarget(reader.getSurface()); if (previewSurface != null) b.addTarget(previewSurface); applyBaseline(b); if (requestedNs != null) { b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF); b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,requestedNs); b.set(CaptureRequest.SENSOR_SENSITIVITY,requestedIso); if(requestedFrameNs!=null) b.set(CaptureRequest.SENSOR_FRAME_DURATION,requestedFrameNs); } else if (cameraCharacteristics.getAvailableCaptureRequestKeys().contains(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION)) { b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, requestedCompensation); } b.setTag(repeating?"repeat":"still"); CameraCaptureSession.CaptureCallback cb=new CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureStarted(CameraCaptureSession ss, CaptureRequest request, long timestamp, long frameNumber) {
                if(g!=generation || metering) return;
                if (firstStartNs==null && timedAeBrackets==null) {
                    firstStartNs=timestamp;
                    firstReceiptNs=SystemClock.elapsedRealtimeNanos();
                    if (handsetStage==HandsetStage.EARLY_STOP) {
                        worker.postDelayed(() -> stopAndDrain(g,true), HANDSET_EARLY_STOP_MS);
                    } else if (repeating || timedShot) {
                        worker.postDelayed(() -> stopAndDrain(g,false),windowNs/1_000_000L);
                    }
                }
                started++;
                if(!draining) {
                    outstandingStarts.add(frameNumber);
                    if(outstandingStarts.size()>512) {
                        outstandingStarts.remove(outstandingStarts.iterator().next());
                        startLedgerEvictions++;
                    }
                }
                starts.put(frameNumber, timestamp);
                if (starts.size()>64) starts.remove(starts.keySet().iterator().next());
            }
            @Override public void onCaptureSequenceCompleted(CameraCaptureSession ss, int sequenceId, long frameNumber) { if(g==generation) completedSequences++; }
            @Override public void onCaptureSequenceAborted(CameraCaptureSession ss, int sequenceId) { if(g==generation) abortedSequences++; }
            @Override public void onCaptureCompleted(CameraCaptureSession ss, CaptureRequest request, TotalCaptureResult result) {
                if (g!=generation) return;
                if (metering) {
                    if (!draining && observeLens(result)) startHandsetDeliveryMeasurement(g);
                    return;
                }
                if (fakeResultLoss) { injectedResults++; return; }
                Long timestamp=result.get(CaptureResult.SENSOR_TIMESTAMP);
                if (timestamp==null) { failures++; return; }
                if (lensWarmup!=null && (firstStartNs==null || timestamp<firstStartNs)) return;
                long received=SystemClock.elapsedRealtimeNanos();
                pairer.result(g,timestamp,received,new ResultSample(result,received,starts.remove(result.getFrameNumber())));
            }
            @Override public void onCaptureFailed(CameraCaptureSession ss,CaptureRequest request,CaptureFailure failure) { if(g==generation && !metering) { failures++; settleLostFrame(failure.getFrameNumber()); if(ladder && !repeatLadder) finishRun("Exposure ladder capture failed; partial report"); } }
            @Override public void onCaptureBufferLost(CameraCaptureSession ss, CaptureRequest request, android.view.Surface target, long frameNumber) { if(g==generation && !metering && reader != null && target.equals(reader.getSurface())) {
                bufferLost++;
                settleLostFrame(frameNumber);
            } }
        };
            captureCallback=cb;
            if (handsetStage==HandsetStage.DELIVERY && lensWarmup!=null) {
                metering=true;
                showHandsetProgress("Waiting for the active lens to settle.");
                s.setRepeatingRequest(b.build(),cb,worker);
                worker.postDelayed(() -> startHandsetDeliveryMeasurement(g),LENS_WARMUP_DEADLINE_MS);
            } else if(timedShot && repeating && requestedNs==null) meterRepeating(g,b,cb);
            else if (repeatLadder) submitRepeatingLadder(g);
            else if (burstSwitch) submitExposureBurst();
            else if (timedAeBrackets!=null) {
                submitLadder(g);
                worker.postDelayed(() -> {
                    if (g==generation && running && !draining && firstStartNs==null) {
                        finishRun("Exposure did not settle. Try a smaller compensation or a brighter scene");
                    }
                }, 5_000);
            } else if(ladder) submitLadder(g); else if(repeating) { s.setRepeatingRequest(b.build(),cb,worker); } else s.capture(b.build(),cb,worker);
        } catch(Exception e) { finishRun("Request failed: " + e); } }
    private boolean observeLens(TotalCaptureResult result) {
        if (lensWarmup==null) return true;
        Long timestamp=result.get(CaptureResult.SENSOR_TIMESTAMP);
        return timestamp!=null && lensWarmup.observe(timestamp,result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID));
    }

    private void startHandsetDeliveryMeasurement(int token) {
        if (token!=generation || !metering || draining || handsetStage!=HandsetStage.DELIVERY) return;
        lensWarmupTimedOut=!lensWarmup.getSettled();
        // Leave the request in place. Restarting it can cause a second lens selection.
        metering=false;
        showHandsetProgress("Measuring matched frames.");
    }

    private void meterRepeating(int token, CaptureRequest.Builder request,
            CameraCaptureSession.CaptureCallback callback) throws CameraAccessException {
        reportMeteringState("metering");
        metering = true;
        boolean aeLock = Boolean.TRUE.equals(cameraCharacteristics.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE));
        boolean awbLock = Boolean.TRUE.equals(cameraCharacteristics.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE));
        request.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
        CameraCaptureSession.CaptureCallback warmup = new CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult result) {
                if (token!=generation || !metering || draining) return;
                boolean lensReady=observeLens(result);
                Integer ae = result.get(CaptureResult.CONTROL_AE_STATE);
                Integer awb = result.get(CaptureResult.CONTROL_AWB_STATE);
                boolean aeReady = !aeLock || Objects.equals(ae, CaptureResult.CONTROL_AE_STATE_CONVERGED);
                boolean awbReady = !awbLock || Objects.equals(awb, CaptureResult.CONTROL_AWB_STATE_CONVERGED);
                if (lensReady && aeReady && awbReady) startMeteredCapture(token, request, callback, aeLock, awbLock);
            }
        };
        session.setRepeatingRequest(request.build(), warmup, worker);
        worker.postDelayed(() -> startMeteredCapture(token, request, callback, false, false),
                lensWarmup==null ? 1500 : LENS_WARMUP_DEADLINE_MS);
    }

    private void reportMeteringState(String state) {
        try { report.put("metering", state); } catch (JSONException ignored) {}
    }

    private void startMeteredCapture(int token, CaptureRequest.Builder request,
            CameraCaptureSession.CaptureCallback callback, boolean aeLock, boolean awbLock) {
        if (token != generation || !metering || draining) return;
        lensWarmupTimedOut=lensWarmup!=null && !lensWarmup.getSettled();
        metering = false;
        try {
            if (aeLock) request.set(CaptureRequest.CONTROL_AE_LOCK, true);
            if (awbLock) request.set(CaptureRequest.CONTROL_AWB_LOCK, true);
            reportMeteringState("aeLock=" + aeLock + ",awbLock=" + awbLock);
            session.setRepeatingRequest(request.build(), callback, worker);
        } catch (CameraAccessException | IllegalStateException e) {
            finishRun("Metering failed: " + e.getMessage());
        }
    }

    private String requestPattern() {
        if (burstSwitch) return "burst_switch";
        if (repeatLadder) return aeLadder ? "repeating_ae_ladder" : "repeating_manual_ladder";
        if (!ladder) return repeating ? "repeating" : "still";
        if (aeLadder) return "ae_ladder";
        return switchTest ? "sequential_switch" : "manual_ladder";
    }

    private CaptureRequest ladderRequest(ch.lkmc.shutterweave.core.ExposureRequest item, Integer aeStep,
            String tag, int template) throws CameraAccessException {
        CaptureRequest.Builder builder = device.createCaptureRequest(template);
        builder.addTarget(reader.getSurface());
        if (previewSurface!=null) builder.addTarget(previewSurface);
        applyBaseline(builder);
        if (aeStep != null) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, aeStep);
        } else {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF);
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, item.getExposureNs());
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, item.getIso());
            builder.set(CaptureRequest.SENSOR_FRAME_DURATION, Math.max(requestedFrameNs,item.getExposureNs()));
        }
        builder.setTag(tag);
        return builder.build();
    }

    private void applyBaseline(CaptureRequest.Builder builder) {
        builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF);
        if (screen!=null && storedEvidence==null && getIntent().hasExtra("meterX")) {
            Rect sensor=cameraCharacteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            if (sensor!=null && sensor.width()>=4 && sensor.height()>=4) {
                android.hardware.camera2.params.MeteringRectangle[] region={PreviewController.region(
                        sensor,shotSize,getIntent().getFloatExtra("meterX",.5f),getIntent().getFloatExtra("meterY",.5f))};
                Integer ae=cameraCharacteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE);
                Integer af=cameraCharacteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF);
                if (ae!=null && ae>0) builder.set(CaptureRequest.CONTROL_AE_REGIONS,region);
                if (af!=null && af>0) builder.set(CaptureRequest.CONTROL_AF_REGIONS,region);
            }
        }
        List<CaptureRequest.Key<?>> keys = cameraCharacteristics.getAvailableCaptureRequestKeys();
        if (keys.contains(CaptureRequest.CONTROL_ENABLE_ZSL)) builder.set(CaptureRequest.CONTROL_ENABLE_ZSL, false);
        if (requestedNs != null && keys.contains(CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST)) {
            builder.set(CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST, 100);
        }
    }

    private void submitLadder(int g) {
        if (g!=generation || !running || draining) return;
        try {
            CaptureRequest next;
            if (timedAeBrackets != null) {
                next=ladderRequest(null,timedAeBrackets.getCompensation(),timedAeBrackets.getRequestTag(),
                        CameraDevice.TEMPLATE_STILL_CAPTURE);
            } else if (handsetAeLadder != null) {
                next = ladderRequest(null, handsetAeLadder.getCompensation(),
                        handsetAeLadder.getRequestTag(), CameraDevice.TEMPLATE_STILL_CAPTURE);
            } else if (aeLadder) {
                int index=ladderIndex++;
                int step=aeSchedule.get(index);
                String tag="ae-block-"+(index/5)+"-step-"+step+(index%5==0?":settling":":sample");
                next=ladderRequest(null, step, tag, CameraDevice.TEMPLATE_STILL_CAPTURE);
            } else {
                ch.lkmc.shutterweave.core.ExposureRequest item = timedBrackets==null ? ladderSchedule.get(ladderIndex++) : timedBrackets.next();
                next=ladderRequest(item, null, item.getTag()+(item.getDiscardForSettling()?":settling":":sample"),
                        CameraDevice.TEMPLATE_STILL_CAPTURE);
            }
            session.capture(next,captureCallback,worker);
        } catch (Exception e) {
            finishRun("Exposure ladder request failed: " + e.getMessage());
        }
    }

    private void submitRepeatingLadder(int g) {
        if (g!=generation || !running || draining) return;
        int index=repeatBlock*5;
        int count=aeLadder ? aeSchedule.size() : ladderSchedule.size();
        if (index>=count) {
            stopAndDrain(g,false);
            return;
        }
        repeatBlockPairs=0;
        acceptedStageFrames=0;
        try {
            Integer step=aeLadder ? aeSchedule.get(index) : null;
            ch.lkmc.shutterweave.core.ExposureRequest exposure=aeLadder ? null : ladderSchedule.get(index);
            CaptureRequest request=ladderRequest(exposure, step,"repeating-block-"+repeatBlock,CameraDevice.TEMPLATE_PREVIEW);
            session.setRepeatingRequest(request,captureCallback,worker);
        } catch (Exception e) {
            finishRun("Repeating ladder request failed: " + e.getMessage());
        }
    }

    private void submitExposureBurst() throws CameraAccessException {
        ArrayList<CaptureRequest> requests=new ArrayList<>();
        for (ch.lkmc.shutterweave.core.ExposureRequest item : ladderSchedule) {
            requests.add(ladderRequest(item,null,item.getTag()+(item.getDiscardForSettling()?":settling":":sample"),
                    CameraDevice.TEMPLATE_STILL_CAPTURE));
        }
        burstFrameCount=requests.size();
        session.captureBurst(requests,captureCallback,worker);
    }

    private String reportTag(TotalCaptureResult result, long timestampNs, boolean hasGrid) {
        String tag=String.valueOf(result.getRequest().getTag());
        if (timedAeBrackets != null || handsetAeLadder != null) {
            Integer compensation=result.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION);
            Integer state=result.get(CaptureResult.CONTROL_AE_STATE);
            Boolean ready=state==null ? null : state==CaptureResult.CONTROL_AE_STATE_CONVERGED ||
                    state==CaptureResult.CONTROL_AE_STATE_LOCKED;
            Long exposure=result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
            Integer iso=result.get(CaptureResult.SENSOR_SENSITIVITY);
            if (handsetAeLadder != null) {
                return handsetAeLadder.record(timestampNs,compensation,ready,exposure,iso,hasGrid);
            }
            boolean usable=timedAeBrackets.record(timestampNs,compensation,ready,exposure,iso);
            return tag+(usable ? ":sample" : ":settling");
        }
        if (!repeatLadder) return tag;
        String block="repeating-block-"+repeatBlock;
        if (!tag.equals(block)) return tag+":tail";
        int frame=repeatBlockPairs++;
        if (frame>=5) return tag+":tail";
        if (frame>0) acceptedStageFrames++;
        return "block-"+repeatBlock+"-frame-"+frame+(frame==0?":settling":":sample");
    }

    private void settleLostFrame(long frame) {
        starts.remove(frame);
        outstandingStarts.remove(frame);
        if (lifecycle.frameSettled(frame)) completeDrainAfterCallback();
    }

    private void settleLostTimestamp(long sensorTime) {
        Long expired=null;
        for (Map.Entry<Long,Long> start : starts.entrySet()) {
            if (start.getValue()==sensorTime) {
                expired=start.getKey();
                break;
            }
        }
        if (expired!=null) settleLostFrame(expired);
    }

    private void checkProgress(int g) {
        if (g!=generation || !running || draining) return;
        ch.lkmc.shutterweave.core.CaptureAction action=lifecycle.tick(SystemClock.elapsedRealtimeNanos());
        if(action==ch.lkmc.shutterweave.core.CaptureAction.ABORT) abortAndRetire(g,"Camera timed out; partial or empty result");
        else worker.postDelayed(() -> checkProgress(g),3000);
    }
    private void abortAndRetire(int g, String message) {
        draining=true;
        if (collectionStoppedAt==0) collectionStoppedAt=SystemClock.elapsedRealtimeNanos();
        show("Camera is draining or aborting…");
        try { if(session!=null) session.abortCaptures(); } catch(CameraAccessException | IllegalStateException ignored) { }
        worker.postDelayed(() -> { if(g==generation && running) { lifecycle.tick(SystemClock.elapsedRealtimeNanos()); finishRun(message); } },2000);
    }
    private void stopAndDrain(int g, boolean userStopped) {
        if (g!=generation || !running || draining) return;
        if(lifecycle.stop(SystemClock.elapsedRealtimeNanos(),outstandingStarts)!=CaptureAction.STOP_REPEATING) return;
        collectionStoppedAt=SystemClock.elapsedRealtimeNanos();
        drainOutcome=userStopped ? "Stopped early; partial result" : "Capture window complete";
        if (screen!=null) runOnUiThread(screen::processing);
        if (handsetStage != null) showHandsetProgress("Draining in-flight frames.");
        else show("Stopping; draining in-flight frames…");
        draining=true;
        if (session!=null) try { if (repeating) session.stopRepeating(); } catch (CameraAccessException | IllegalStateException ignored) { }
        completeDrainAfterCallback();
        worker.postDelayed(() -> {
            if (g!=generation || !running || drainOutcome==null) return;
            pairer.expire(SystemClock.elapsedRealtimeNanos());
            completeDrain(g);
        }, DRAIN_TIMEOUT_MS+1); // Handler scheduling rounds down to whole milliseconds.
    }

    private void completeDrainAfterCallback() {
        if (drainOutcome==null || lifecycle.getPendingDrainFrames()!=0) return;
        int token=generation;
        worker.post(() -> completeDrain(token));
    }

    private void completeDrain(int token) {
        if (token!=generation || !running || drainOutcome==null) return;
        CaptureAction action=lifecycle.drainComplete(token,SystemClock.elapsedRealtimeNanos());
        if (action==CaptureAction.NONE) return;
        String outcome=drainOutcome;
        drainOutcome=null;
        if (action==CaptureAction.CLOSE) finishRun(outcome);
        else if (action==CaptureAction.ABORT) abortAndRetire(token,outcome+"; drain deadline reached");
    }
    private Sample layoutOnly(Image image) {
        Image.Plane p=image.getPlanes()[0]; Rect crop=image.getCropRect(); Sample value=new Sample(SystemClock.elapsedRealtimeNanos(),0,new double[0],p.getRowStride(),p.getPixelStride(),crop); value.imageWidth=image.getWidth(); value.imageHeight=image.getHeight(); value.rotation=(sensorDegrees-displayDegrees+360)%360; return value;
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
        Sample sample=new Sample(SystemClock.elapsedRealtimeNanos(),count==0?0:(double)sum/count,means,row,pixel,c); sample.imageWidth=image.getWidth(); sample.imageHeight=image.getHeight(); sample.patchSites=patchStats(b,c,row,pixel,base,format==ImageFormat.RAW_SENSOR);
        boolean sampleGrid = handsetAeLadder == null ? pairs < 256 : handsetAeLadder.needsGrid(image.getTimestamp());
        if (ladder && !timedShot && sampleGrid) sample.gridPatchSites=gridPatchStats(b,c,row,pixel,base,format==ImageFormat.RAW_SENSOR);
        sample.rotation=(sensorDegrees-displayDegrees+360)%360; return sample;
    }
    private boolean canCopyPixels() {
        if (trial==null || trial.hasRaw) return !sampleReserved;
        int slots=repeating && !fakeSlowConsumer ? yuvPool.length : 1;
        return yuvOwned<slots;
    }

    private void releasePixels(Sample sample) {
        if (sample.yuvSlot>=0) {
            yuvInUse[sample.yuvSlot]=false;
            sample.yuvSlot=-1;
            yuvOwned--;
        } else if (sample.ownsPixels()) {
            sampleReserved=false;
        }
    }

    private void copySample(Image image, Sample sample) {
        try {
            if (trial != null && trial.hasRaw) {
                reusableQuads = RawQuads.copy(image, reusableQuads);
                sample.quads = reusableQuads;
                sampleReserved = true;
                return;
            }
            Image.Plane[] planes=image.getPlanes();
            Rect crop=image.getCropRect();
            int slot=trial==null ? -1 : yuvInUse[0] ? 1 : 0;
            byte[][] data=slot<0 ? null : yuvPool[slot];
            if (data==null || data.length!=planes.length) data=new byte[planes.length][];
            JSONArray layouts=trial==null ? new JSONArray() : null; long total=0;
            for (int i=0;i<planes.length;i++) {
                boolean chroma=format==ImageFormat.YUV_420_888 && i>0;
                int left=chroma ? crop.left/2 : crop.left, top=chroma ? crop.top/2 : crop.top;
                int right=chroma ? (crop.right+1)/2 : crop.right, bottom=chroma ? (crop.bottom+1)/2 : crop.bottom;
                int width=right-left, height=bottom-top, bytes=format==ImageFormat.RAW_SENSOR ? 2 : 1;
                long size=(long)width*height*bytes; total+=size; if (size<=0 || total>64L*1024*1024) return;
                if (data[i]==null || data[i].length!=size) data[i]=new byte[(int)size]; Image.Plane plane=planes[i];
                ch.lkmc.shutterweave.core.PlaneCopy.copy(plane.getBuffer(),plane.getRowStride(),plane.getPixelStride(),bytes,left,top,width,height,data[i]);
                if (layouts==null) continue;
                JSONObject layout=new JSONObject(); layout.put("plane",i); layout.put("left",left); layout.put("top",top); layout.put("width",width); layout.put("height",height); layout.put("bytesPerSample",bytes); layout.put("sourceRowStride",plane.getRowStride()); layout.put("sourcePixelStride",plane.getPixelStride()); layouts.put(layout);
            }
            if (layouts==null) {
                yuvPool[slot]=data;
                yuvInUse[slot]=true;
                yuvOwned++;
                sample.yuvSlot=slot;
                sample.planes=data;
                return;
            }
            JSONObject metadata=new JSONObject(); metadata.put("schema",1); metadata.put("format",format==ImageFormat.RAW_SENSOR?"RAW_SENSOR":"YUV_420_888"); metadata.put("cropLeft",crop.left); metadata.put("cropTop",crop.top); metadata.put("cropRight",crop.right); metadata.put("cropBottom",crop.bottom); metadata.put("raw16ByteOrder",java.nio.ByteOrder.nativeOrder().toString()); metadata.put("planes",layouts);
            sample.planes=data; sample.layout=metadata; sampleReserved=true;
        } catch (RuntimeException | JSONException e) { sample.planes=null; sample.layout=null; }
    }
    private void advanceLadderOrFinish(int g) {
        worker.post(() -> {
            if (g != generation || !running || draining) return;
            if (handsetAeLadder != null) {
                if (handsetAeLadder.getFinished()) {
                    int timedOut=handsetAeLadder.getTimedOutBlocks();
                    finishRun(timedOut==0 ? "Exposure ladder complete; response remains unverified" :
                            "Exposure ladder complete; "+timedOut+" compensation levels failed to settle");
                }
                else submitLadder(g);
            } else if (timedShot && firstReceiptNs!=0 && SystemClock.elapsedRealtimeNanos() - firstReceiptNs >= windowNs) {
                stopAndDrain(g, false);
            } else if (timedBrackets != null || timedAeBrackets != null || ladder && ladderIndex < (aeLadder ? aeSchedule.size() : ladderSchedule.size())) {
                submitLadder(g);
            } else {
                finishRun(ladder ? "Exposure ladder complete; response remains unverified" : "Still pair received");
            }
        });
    }
    private void submitTrial(long sensorStart, Sample image, Trial owner, int g, ResultSample metadata) {
        if (!owner.hasRaw && (image.planes.length != 3 || (long)image.width*image.height > ((owner.useTrails || owner.useHdr) ? 400_000L : 2_000_000L))) { releasePixels(image); owner.skipped++; if(owner.useHdr) advanceLadderOrFinish(g); return; }
        Handler callback=worker;
        CameraCharacteristics shotCharacteristics=cameraCharacteristics;
        long anchor=firstStartNs==null ? sensorStart : firstStartNs;
        owner.executor.execute(() -> {
            long processingStart=SystemClock.elapsedRealtimeNanos(); long previewNs=0;
            try {
                if (owner.qualificationIssue != null) return;
                Long verified = null;
                Long reported = metadata.result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
                if (owner.evidence != null && owner.evidence.getIntegrationRequired()) {
                    if (reported != null) verified = owner.evidence.effectiveExposure(reported);
                    if (verified == null) {
                        owner.qualificationIssue = "Applied shutter duration was outside the verified levels";
                        return;
                    }
                }
                if (verified==null && reported!=null && owner.rawCandidate!=null) {
                    for (ch.lkmc.shutterweave.core.ExposureWitness witness : owner.rawCandidate.getWitnesses()) {
                        if (witness.getReportedNs()==reported) verified=witness.getEffectiveNs();
                    }
                }
                if (owner.collection != null) {
                    if (!owner.collectionAnchored) {
                        owner.collection.anchor(anchor);
                        if (owner.shortCollection!=null) owner.shortCollection.anchor(anchor);
                        owner.collectionAnchored=true;
                    }
                    long offset=sensorStart-anchor;
                    if (offset<0 || offset>=windowNs || (verified!=null && verified>windowNs-offset)) return;
                }
                int shortBefore=owner.hdr==null ? 0 : owner.hdr.getShortCount();
                int before = owner.useHdr ? owner.bracketFrameCount() :
                        owner.useTrails ? (owner.trails==null?0:owner.trails.getFrames()) :
                        (owner.accumulator==null?0:owner.accumulator.getFrames());
                if(fakeSlowConsumer) try { Thread.sleep(500); } catch(InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException("Trial processing interrupted",e); }
                if(owner.accumulator==null && owner.trails==null && owner.hdr==null && owner.raw==null) { owner.width=image.width; owner.height=image.height; owner.rotation=image.rotation; if (owner.hasRaw) {
                    owner.width=image.quads.width;
                    owner.height=image.quads.height;
                    owner.raw=new RawHdrTrial(shotCharacteristics,image.quads,owner.shortRequest,owner.longRequest,requestedIso,owner.recipe,
                            owner.rawCandidate==null ? Collections.emptyList() : owner.rawCandidate.getLevels());
                } else if(owner.useHdr) owner.hdr=new ch.lkmc.shutterweave.core.CreativeHdrTrial(image.width,image.height,image.left,image.top,owner.shortRequest,owner.longRequest,owner.recipe,owner.usesCompensation); else if(owner.useTrails) owner.trails=new ch.lkmc.shutterweave.core.CreativeTrails(image.width,image.height,image.left,image.top,ch.lkmc.shutterweave.core.YuvRange.LIMITED,owner.trailThreshold); else owner.accumulator=new ch.lkmc.shutterweave.core.CreativeAverage(image.width,image.height,image.left,image.top,ch.lkmc.shutterweave.core.YuvRange.LIMITED); }
                if (owner.useHdr) {
                    CaptureRequest request=metadata.result.getRequest();
                    Long requested=request.get(CaptureRequest.SENSOR_EXPOSURE_TIME);
                    Integer iso=metadata.result.get(CaptureResult.SENSOR_SENSITIVITY);
                    if (owner.usesCompensation) {
                        Integer step=request.get(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION);
                        if (step!=null) requested=step==owner.compensationBase ? 1L : 2L;
                    }
                    if (requested!=null && reported!=null && iso!=null) {
                        if (owner.hasRaw) owner.raw.add(image.quads,metadata.result,requested,verified);
                        else owner.hdr.add(image.planes[0],image.planes[1],image.planes[2],requested,
                                verified==null ? reported : verified,iso);
                    }
                } else if (owner.useTrails) {
                    owner.trails.add(image.planes[0],image.planes[1],image.planes[2]);
                } else {
                    owner.accumulator.add(image.planes[0],image.planes[1],image.planes[2],
                            verified==null ? 1.0 : verified.doubleValue());
                }
                int after = owner.useHdr ? owner.bracketFrameCount() :
                        owner.useTrails ? owner.trails.getFrames() : owner.accumulator.getFrames();
                if (owner.collection != null && after>before) {
                    owner.collection.accept(sensorStart,verified);
                    if (owner.shortCollection!=null && owner.hdr.getShortCount()>shortBefore) {
                        owner.shortCollection.accept(sensorStart,verified);
                    }
                    owner.verifiedNs=owner.collection.verifiedIntegrationNs();
                }
                long now=SystemClock.elapsedRealtimeNanos();
                if((!owner.useHdr || owner.bracketFrameCount()>0) && now-owner.lastPreviewNs>=1_000_000_000L && owner.previewPending.compareAndSet(false,true)) {
                    owner.lastPreviewNs=now; long previewStart=SystemClock.elapsedRealtimeNanos();
                    try {
                        byte[] render=owner.useHdr ? owner.bracketPreview() : owner.useTrails ? owner.trails.render() : owner.accumulator.render(); android.graphics.Bitmap thumbnail=makeThumbnail(render,owner.width,owner.height,owner.rotation);
                        long offsetMs = (sensorStart - anchor) / 1_000_000L;
                        runOnUiThread(() -> {
                            try {
                                if (trial != owner || !running || isDestroyed()) return;
                                if (screen != null) screen.preview(thumbnail, offsetMs);
                                else resultPreview.setImageBitmap(thumbnail);
                            } finally { owner.previewPending.set(false); }
                        });
                    } catch(RuntimeException e) { owner.previewPending.set(false); } finally { previewNs=SystemClock.elapsedRealtimeNanos()-previewStart; }
                }
            } catch (RuntimeException e) { owner.error=e; }
            finally { long processing=SystemClock.elapsedRealtimeNanos()-processingStart-previewNs; owner.totalPreviewNs+=previewNs; owner.totalProcessingNs+=processing; owner.maxProcessingNs=Math.max(owner.maxProcessingNs,processing); callback.post(() -> { if(g==generation && trial==owner) { releasePixels(image); if(owner.useHdr && !draining) advanceLadderOrFinish(g); } }); }
        });
    }
    private void finishTrial(Trial owner) {
        HandsetStage testStage=handsetStage;
        String stem=testStage==null ? null : stageStem(testStage);
        Handler resultHandler=worker;
        int startedInWindow=started-outsideWindow-aeWarmupPairs;
        owner.executor.execute(() -> {
            if (owner.renderExpired) return;
            if (owner.collection != null) owner.collection.freeze();
            if (owner.shortCollection!=null) owner.shortCollection.freeze();
            boolean mayUseShortStack=owner.shortCollection!=null && owner.hdr!=null && owner.hdr.getShortCount()>0;
            boolean empty=owner.useHdr ? !owner.hasBrackets() && !mayUseShortStack : owner.useTrails ?
                    owner.trails==null || owner.trails.getFrames()<2 : owner.accumulator==null || owner.accumulator.getFrames()==0;
            if (empty) {
                int registered=owner.trails==null ? owner.bracketFrameCount() : owner.trails.getFrames();
                int rejected=owner.trails!=null ? owner.trails.getRejected() :
                        owner.raw!=null ? owner.raw.getRejected() : owner.hdr!=null ? owner.hdr.getRejected() : 0;
                String problem=owner.qualificationIssue!=null ? owner.qualificationIssue :
                        owner.error!=null ? String.valueOf(owner.error.getMessage()) :
                        owner.useHdr ? "Required HDR bracket missing. Registered frames: "+registered+", rejected: "+rejected :
                        owner.useTrails && registered==1 ?
                                "Only one frame aligned. Use a tripod and include a steady background with visible detail" :
                                "No usable frames reached the processor";
                owner.accumulator=null;
                owner.trails=null;
                owner.hdr=null;
                owner.raw=null;
                finishFailedTrial(testStage,resultHandler,owner,problem,registered,rejected);
                return;
            }
            try (ch.lkmc.shutterweave.diagnostics.ResourceSampler renderResources=new ch.lkmc.shutterweave.diagnostics.ResourceSampler()) {
                long finishStart=SystemClock.elapsedRealtimeNanos();
                ch.lkmc.shutterweave.core.BracketPlan metered=owner.useHdr && owner.recipe!=StackRecipe.LONG_ONLY ?
                        owner.meterBrackets() : null;
                ch.lkmc.shutterweave.core.CreativeHdrTrial.Fusion fusion=mayUseShortStack ? owner.hdr.fuseBrackets() : null;
                ch.lkmc.shutterweave.core.HdrIntents merged=fusion==null ? null : fusion.getIntents();
                boolean shortFallback=mayUseShortStack && merged==null;
                CaptureWindow outputCollection=shortFallback ? owner.shortCollection : owner.collection;
                if (shortFallback) {
                    owner.qualificationIssue="Brackets could not be merged. This result uses the short stack";
                    owner.verifiedNs=outputCollection.verifiedIntegrationNs();
                } else if (owner.useHdr && owner.evidence!=null && (metered==null ||
                        owner.recipe==StackRecipe.BRACKETED && metered.getLong()==null)) {
                    owner.qualificationIssue="Scene exceeds the tested bracket's highlight or shadow range";
                }
                ch.lkmc.shutterweave.core.HdrIntents intents=shortFallback ? owner.hdr.renderShortIntents() :
                        merged!=null ? merged : owner.useHdr ? owner.finishBrackets() : null;
                byte[] rgb=owner.useHdr ? intents.getSdr() : owner.useTrails ? owner.trails.render() : owner.accumulator.render();
                int shortFrames=owner.hdr==null ? 0 : owner.hdr.getShortCount();
                int longFrames=owner.hdr==null ? 0 : owner.hdr.getLongCount();
                int count=shortFallback ? owner.hdr.getShortCount() : owner.useHdr ? owner.bracketFrameCount() :
                        owner.useTrails ? owner.trails.getFrames() : owner.accumulator.getFrames();
                int registrationRejected=owner.useTrails ? owner.trails.getRejected() :
                        owner.raw!=null ? owner.raw.getRejected() : owner.hdr!=null ? owner.hdr.getRejected() : 0;
                int trailPixels=owner.useTrails ? owner.trails.getTrailPixels() : 0;
                int trailSearches=owner.useTrails ? owner.trails.getSearchedFrames() : 0;
                int trailTranslations=owner.useTrails ? owner.trails.getTranslatedFrames() : 0;
                owner.accumulator=null;
                owner.trails=null;
                owner.hdr=null;
                owner.raw=null;
                android.graphics.Bitmap thumbnail=makeThumbnail(rgb,owner.width,owner.height,owner.rotation);
                owner.finishRenderNs=SystemClock.elapsedRealtimeNanos()-finishStart;
                owner.peakPssKb=Math.max(owner.peakPssKb,renderResources.maxPssKb());
                if (testStage!=null) {
                    thumbnail.recycle();
                    if (owner.renderExpired) return;
                    JSONObject measurements=new JSONObject();
                    putTrialMeasurements(measurements,owner,count,registrationRejected,startedInWindow,shortFallback,metered,fusion,outputCollection);
                    if (owner.useHdr) {
                        measurements.put("registeredShortFrames",shortFrames);
                        measurements.put("registeredLongFrames",longFrames);
                    }
                    if (owner.useTrails) {
                        measurements.put("trailPixels",trailPixels);
                        measurements.put("trailRegistrationSearches",trailSearches);
                        measurements.put("trailTranslatedFrames",trailTranslations);
                    }
                    long encodeStart=SystemClock.elapsedRealtimeNanos();
                    byte[] jpeg=encodeJpeg(rgb,owner.width,owner.height,owner.rotation);
                    measurements.put("archiveJpeg",stem+".jpg");
                    measurements.put("jpegEncodeMeasurement",new JSONObject()
                            .put("elapsedNs",SystemClock.elapsedRealtimeNanos()-encodeStart)
                            .put("observedMaxPssKb",renderResources.maxPssKb()));
                    byte[] ultraHdr=null;
                    if (intents!=null) {
                        long hdrStart=SystemClock.elapsedRealtimeNanos();
                        try {
                            ultraHdr=encodeUltraHdrJpeg(jpeg,intents,owner.rotation,null);
                        } catch (RuntimeException | LinkageError e) {
                            measurements.put("ultraHdrEncodeFailure",e.toString());
                        }
                        if (ultraHdr!=null) measurements.put("archiveUltraHdrJpeg",stem+"-ultra-hdr.jpg");
                        measurements.put("ultraHdrEncodeMeasurement",new JSONObject()
                                .put("elapsedNs",SystemClock.elapsedRealtimeNanos()-hdrStart)
                                .put("observedMaxPssKb",renderResources.maxPssKb()));
                    }
                    byte[] hdrJpeg=ultraHdr;
                    resultHandler.post(() -> finishHandsetPhoto(testStage,owner,measurements,jpeg,hdrJpeg,
                            comparing && intents!=null ? intents.getLinearReference() : null));
                    return;
                }
                runOnUiThread(() -> { if(trial==owner && !isDestroyed()) { if (run!=null) run.setEnabled(true);
                    if (owner.renderExpired) { thumbnail.recycle(); return; }
                    if (screen == null) resultPreview.setImageBitmap(thumbnail);
                    trialRgb=rgb;
                    hdrIntents=intents;
                    trialWidth=owner.width;
                    trialHeight=owner.height;
                    trialRotation=owner.rotation;
                    try {
                        if (report!=null) putTrialMeasurements(report,owner,count,registrationRejected,startedInWindow,shortFallback,metered,fusion,outputCollection);
                    } catch (JSONException ignored) {}
                    boolean qualified = owner.evidence != null && owner.completedWindow &&
                            owner.qualificationIssue == null && owner.error == null &&
                        count >= Math.max(1, Math.ceil(owner.evidence.getLimits().getMinimumFrames()*windowNs/60_000_000_000.0)) &&
                        (double) Math.max(0,startedInWindow-count)/Math.max(1,startedInWindow) <= owner.evidence.getLimits().getMaximumDropFraction() &&
                        owner.peakPssKb <= owner.evidence.getLimits().getMaximumPssKb() &&
                        owner.finishRenderNs <= owner.evidence.getLimits().getMaximumFinishNs();
                    Long maxGap=outputCollection==null ? null : outputCollection.largestAcceptedGapNs();
                    if (qualified && owner.evidence.getTrail()!=null && (maxGap==null ||
                            maxGap>owner.evidence.getTrail().getMaximumGapNs())) {
                        qualified=false;
                        owner.qualificationIssue="Accepted frame gaps exceeded the tested trail limit";
                    }
                    String integration = owner.verifiedNs==null ? "unverified" :
                            String.format(Locale.ROOT,"%.2f s",owner.verifiedNs/1_000_000_000.0);
                    if (owner.evidence != null && !qualified) shotEvidence=null;
                    if (hdrExportButton!=null && qualified && owner.evidence.getUltraHdrFileAndDisplayPassed()) {
                        hdrExportButton.setText("Save Ultra HDR JPEG");
                    }
                    try {
                        report.put("qualification", qualified ? "qualified" : "unverified");
                    } catch (JSONException ignored) {}
                    if (screen!=null) {
                        reviewPhoto(owner,count,shortFallback,qualified);
                        return;
                    }
                    show(owner.outcome + ". " + (qualified ? "Qualified " : "Trial ") + (owner.useHdr ? "HDR" : owner.useTrails ? "trails" : "average") + ": " + count + " frames, " + owner.skipped + " without a copy, " + registrationRejected + " registration failures. Elapsed " + String.format(Locale.ROOT,"%.1f s",owner.elapsedCaptureNs/1e9) +
                            ". Verified integration: " + integration + "." +
                            (owner.qualificationIssue==null ? "" : " " + owner.qualificationIssue + ".") +
                            (owner.error!=null?" Processing errors occurred.":"")); } });
            } catch (RuntimeException | java.io.IOException | JSONException e) {
                owner.accumulator=null;
                owner.trails=null;
                owner.hdr=null;
                owner.raw=null;
                finishFailedTrial(testStage,resultHandler,owner,String.valueOf(e.getMessage()),0,0);
            }
        });
        owner.executor.shutdown();
    }

    private static void putTrialMeasurements(JSONObject target, Trial owner, int count, int rejected,
            int startedInWindow, boolean shortFallback, ch.lkmc.shutterweave.core.BracketPlan metered,
            ch.lkmc.shutterweave.core.CreativeHdrTrial.Fusion fusion, CaptureWindow outputCollection) throws JSONException {
        target.put("outputWidth",owner.width);
        target.put("outputHeight",owner.height);
        if (owner.useHdr) {
            target.put("outputRecipe",shortFallback ? StackRecipe.SHORT_ONLY.name() : owner.recipe.name());
            target.put("shortStackFallback",shortFallback);
            target.put("highlightSafeShort",metered!=null);
            target.put("longShadowOverlap",metered!=null && metered.getLong()!=null);
            if (owner.measurement!=null) {
                target.put("shortClippedFraction",owner.measurement.getClipped());
                target.put("longShadowP10",owner.measurement.getShadowSignal());
                target.put("usableOverlapFraction",owner.measurement.getOverlap());
            }
            if (fusion!=null) {
                target.put("hdrFusionStatus",fusion.getStatus().name());
                target.put("hdrMaximumExposureProductRatio",fusion.getExposureProductRatio());
            }
        }
        target.put("creativeFrames",count);
        target.put("verifiedIntegrationNs",owner.verifiedNs);
        if (outputCollection!=null) {
            target.put("maxAcceptedInternalGapNs",outputCollection.largestAcceptedGapNs());
            CaptureWindow.Cadence cadence=outputCollection.acceptedCadence();
            if (cadence!=null) {
                target.put("acceptedFrameCadence",new JSONObject()
                        .put("medianStartIntervalNs",cadence.getMedianStartIntervalNs())
                        .put("maxStartIntervalNs",cadence.getMaxStartIntervalNs()));
            }
        }
        target.put("completedWindow",owner.completedWindow);
        target.put("droppedForOutput",Math.max(0,startedInWindow-count));
        target.put("peakMeasuredPssKb",owner.peakPssKb);
        target.put("creativeFramesWithoutCopy",owner.skipped);
        target.put("creativeProcessingErrors",owner.error!=null);
        target.put("creativeProcessingTotalNs",owner.totalProcessingNs);
        target.put("creativeProcessingMaxNs",owner.maxProcessingNs);
        target.put("previewRenderTotalNs",owner.totalPreviewNs);
        target.put("finishRenderNs",owner.finishRenderNs);
        target.put("registrationRejected",rejected);
        target.put("trialRecipe",owner.useHdr ? "experimental_hdr" : owner.useTrails ? "experimental_trails" : "experimental_average");
    }

    private void finishFailedTrial(HandsetStage stage, Handler resultHandler, Trial owner, String problem, int registered, int rejected) {
        JSONObject measurements=new JSONObject();
        try {
            measurements.put("trialRenderFailure",problem);
            measurements.put("creativeFrames",registered);
            measurements.put("registrationRejected",rejected);
        } catch (JSONException ignored) {}
        if (stage!=null) {
            resultHandler.post(() -> finishHandsetPhoto(stage,owner,measurements,null,null,null));
        } else {
            runOnUiThread(() -> {
                if (trial!=owner || isDestroyed() || owner.renderExpired) return;
                if (screen!=null) {
                    screen.failed(owner.elapsedCaptureNs==0 ? owner.outcome : problem);
                    return;
                }
                run.setEnabled(true);
                mergeMeasurements(report,measurements);
                show(owner.outcome+". Empty result. "+problem+".");
            });
        }
    }

    private static void mergeMeasurements(JSONObject target, JSONObject measurements) {
        if (target==null) return;
        try {
            Iterator<String> keys=measurements.keys();
            while (keys.hasNext()) {
                String key=keys.next();
                target.put(key,measurements.get(key));
            }
        } catch (JSONException ignored) {}
    }

    private void finishHandsetPhoto(HandsetStage stage, Trial owner, JSONObject measurements,
            byte[] jpeg, byte[] ultraHdrJpeg, LinearFrame linear) {
        if (handsetStage!=stage || trial!=owner || owner.renderExpired) return;
        mergeMeasurements(report,measurements);
        if (comparing && "FUSED".equals(measurements.optString("hdrFusionStatus"))) comparisonMerges++;
        if (linear!=null) {
            try {
                comparisons.stage(stageStem(stage)+".zip",linear,report.toString());
            } catch (java.io.IOException | RuntimeException e) {
                try { report.put("linearExportFailure",e.toString()); } catch (JSONException ignored) {}
                handsetInterrupted=true;
            }
        }
        handsetReports.put(stageStem(stage)+".json",report.toString());
        if (jpeg!=null) handsetPhotos.put(stageStem(stage)+".jpg",jpeg);
        if (ultraHdrJpeg!=null) handsetPhotos.put(stageStem(stage)+"-ultra-hdr.jpg",ultraHdrJpeg);
        advanceHandsetStage(stage);
    }

    private static byte[] encodeJpeg(byte[] rgb, int width, int height, int rotation) throws java.io.IOException {
        android.graphics.Bitmap image=makeBitmap(rgb,width,height,rotation,1f);
        try {
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
            if (!image.compress(android.graphics.Bitmap.CompressFormat.JPEG,95,bytes)) {
                throw new java.io.IOException("Could not encode the SDR JPEG");
            }
            return bytes.toByteArray();
        } finally {
            image.recycle();
        }
    }

    private static android.graphics.Bitmap makeThumbnail(byte[] rgb,int width,int height,int rotation) {
        return makeBitmap(rgb,width,height,rotation,Math.min(1f,512f/Math.max(width,height)));
    }

    private static android.graphics.Bitmap makeBitmap(byte[] rgb,int width,int height,int rotation,float scale) {
        int[] pixels=new int[width*height]; for(int i=0;i<pixels.length;i++) pixels[i]=0xff000000|((rgb[i*3]&255)<<16)|((rgb[i*3+1]&255)<<8)|(rgb[i*3+2]&255);
        android.graphics.Bitmap full=android.graphics.Bitmap.createBitmap(pixels,width,height,android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Matrix matrix=new android.graphics.Matrix(); matrix.postScale(scale,scale); matrix.postRotate(rotation);
        android.graphics.Bitmap thumbnail=android.graphics.Bitmap.createBitmap(full,0,0,width,height,matrix,true); if(thumbnail!=full) full.recycle(); return thumbnail;
    }
    private void publishRgb(byte[] rgb, int width, int height, int rotation, android.os.CancellationSignal cancel) {
        ch.lkmc.shutterweave.diagnostics.ResourceSampler sampler=new ch.lkmc.shutterweave.diagnostics.ResourceSampler(); JSONObject target=report; armExportDeadline(cancel);
        android.graphics.Bitmap bitmap=null, oriented=null;
        try {
            cancel.throwIfCanceled(); int[] pixels=new int[width*height]; for (int i=0;i<pixels.length;i++) pixels[i]=0xff000000 | ((rgb[3*i]&255)<<16) | ((rgb[3*i+1]&255)<<8) | (rgb[3*i+2]&255);
            bitmap=android.graphics.Bitmap.createBitmap(pixels,width,height,android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Matrix matrix=new android.graphics.Matrix(); matrix.postRotate(rotation); oriented=android.graphics.Bitmap.createBitmap(bitmap,0,0,width,height,matrix,true);
            Uri result=ch.lkmc.shutterweave.export.JpegPublisher.publish(getContentResolver(),oriented,"Shutterweave-test-"+System.currentTimeMillis()+".jpg",cancel);
            boolean qualified=shotEvidence!=null;
            runOnUiThread(() -> {
                lastPhoto=result;
                try { if (target!=null) target.put("sdrPublished",true); } catch (JSONException ignored) {}
                show(qualified ? "SDR JPEG saved to Pictures/Shutterweave." :
                        "Trial SDR JPEG saved. Color and physical integration remain unverified.");
            });
        } catch (Exception e) { show("Test JPEG export failed: " + e.getMessage()); }
        finally { if (oriented!=null && oriented!=bitmap) oriented.recycle(); if(bitmap!=null) bitmap.recycle(); sampler.close(); recordExportMetrics(target,sampler); exportCancellation=null; exportingPhoto.set(false); runOnUiThread(this::refreshPhotoActions); }
    }
    private static ch.lkmc.shutterweave.core.HdrIntents generatedFixture() {
        int w=64,h=48; byte[] sdr=new byte[w*h*3]; float[] linear=new float[w*h*3]; boolean[] valid=new boolean[w*h]; java.util.Arrays.fill(valid,true);
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) { int p=y*w+x; for(int c=0;c<3;c++) { int code=(x<10 && y<10)?(c==0?220:c==1?90:40):188; sdr[p*3+c]=(byte)code; linear[p*3+c]=(float)ch.lkmc.shutterweave.core.SdrTransferKt.srgbToLinear(code/255.0); } if(x>=24 && x<40 && y>=16 && y<32) for(int c=0;c<3;c++) linear[p*3+c]=2f; }
        ch.lkmc.shutterweave.core.HdrIntents encoded=ch.lkmc.shutterweave.core.HdrIntentKt.makeHdrIntents(new ch.lkmc.shutterweave.core.LinearFrame(w,h,linear,valid),4f);
        return new ch.lkmc.shutterweave.core.HdrIntents(w,h,sdr,encoded.getRgbaHalf());
    }
    private void armExportDeadline(android.os.CancellationSignal cancel) {
        new Handler(getMainLooper()).postDelayed(() -> { if(exportCancellation==cancel && !cancel.isCanceled()) { cancel.cancel(); show("Export deadline reached; cancelling publication."); } },30_000);
    }
    private void recordExportMetrics(JSONObject target,ch.lkmc.shutterweave.diagnostics.ResourceSampler sampler) {
        long elapsed=sampler.elapsedNs(), javaBytes=sampler.maxJavaBytes(), pssKb=sampler.maxPssKb();
        runOnUiThread(() -> { if(target!=null && target==report) try { JSONObject stats=new JSONObject(); stats.put("elapsedNs",elapsed); stats.put("observedMaxJavaBytes",javaBytes); stats.put("observedMaxPssKb",pssKb); stats.put("sampleIntervalMs",100); report.put("lastExportMeasurement",stats); } catch(JSONException ignored) {} });
    }
    private static byte[] encodeUltraHdrJpeg(byte[] base, ch.lkmc.shutterweave.core.HdrIntents intents,
            int rotation, android.os.CancellationSignal cancel) {
        int width=intents.getWidth(), height=intents.getHeight();
        boolean swapAxes=rotation==90 || rotation==270;
        if (cancel!=null) cancel.throwIfCanceled();
        ByteBuffer aligned=ch.lkmc.shutterweave.core.HdrIntentKt.rotateRgbaHalf(intents.getRgbaHalf(),width,height,rotation);
        if (cancel!=null) cancel.throwIfCanceled();
        byte[] encoded=ch.lkmc.shutterweave.export.UltraHdrCodec.INSTANCE.encode(base,aligned,
                swapAxes ? height : width,swapAxes ? width : height,4f);
        if (cancel!=null) cancel.throwIfCanceled();
        return encoded;
    }

    private void exportExperimentalHdr(ch.lkmc.shutterweave.core.HdrIntents intents,int rotation,android.os.CancellationSignal cancel) {
        ch.lkmc.shutterweave.diagnostics.ResourceSampler sampler=new ch.lkmc.shutterweave.diagnostics.ResourceSampler(); JSONObject target=report; armExportDeadline(cancel);
        try {
            cancel.throwIfCanceled();
            byte[] base=encodeJpeg(intents.getSdr(),intents.getWidth(),intents.getHeight(),rotation);
            byte[] encoded=encodeUltraHdrJpeg(base,intents,rotation,cancel);
            Uri result=ch.lkmc.shutterweave.export.JpegPublisher.publishEncoded(getContentResolver(),encoded,"Shutterweave-experimental-HDR-"+System.currentTimeMillis()+".jpg",cancel);
            boolean qualified=photoMode!=null && shotEvidence!=null && shotEvidence.getUltraHdrFileAndDisplayPassed();
            runOnUiThread(() -> {
                lastPhoto=result;
                show(qualified ? "Ultra HDR JPEG saved to Pictures/Shutterweave." :
                        "Ultra HDR test JPEG saved. Viewer behavior remains unverified.");
            });
        } catch(Exception | LinkageError e) { show("Experimental Ultra HDR export failed: " + e.getMessage()); }
        finally { sampler.close(); recordExportMetrics(target,sampler); exportCancellation=null; exportingPhoto.set(false); runOnUiThread(this::refreshPhotoActions); }
    }
    private void witnessDialog() {
        if(running || report==null) { show("Finish a probe first, then record the moving-light measurements."); return; }
        LinearLayout fields=new LinearLayout(this); fields.setOrientation(LinearLayout.VERTICAL);
        String[] labels={"Blur length (output pixels)","Speed (output pixels/second)","Blur uncertainty (pixels)","Speed uncertainty (pixels/second)","Frame start interval (milliseconds)"};
        EditText[] entries=new EditText[labels.length];
        for(int i=0;i<labels.length;i++) { entries[i]=new EditText(this); entries[i].setHint(labels[i]); entries[i].setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL); fields.addView(entries[i]); }
        new android.app.AlertDialog.Builder(this).setTitle("Moving-light witness").setMessage("Enter independently measured values from a steady unsaturated light. This calculation alone does not qualify a mode.").setView(fields).setNegativeButton("Cancel",null).setPositiveButton("Record",(dialog,which) -> {
            try {
                double length=Double.parseDouble(entries[0].getText().toString()), speed=Double.parseDouble(entries[1].getText().toString()), lengthError=Double.parseDouble(entries[2].getText().toString()), speedError=Double.parseDouble(entries[3].getText().toString()), intervalMs=Double.parseDouble(entries[4].getText().toString());
                if(!Double.isFinite(intervalMs) || intervalMs<0 || intervalMs>60000) throw new IllegalArgumentException("Invalid frame interval");
                ch.lkmc.shutterweave.core.ShutterWitness measured=ch.lkmc.shutterweave.core.TrailTimingKt.shutterWitness(length,speed,lengthError,speedError);
                double exposure=measured.getExposureSeconds(), uncertainty=measured.getUncertaintySeconds(); double gap=ch.lkmc.shutterweave.core.TrailTimingKt.predictedTrailGapPixels(Math.round(intervalMs*1_000_000),Math.max(1,Math.round(exposure*1_000_000_000)),speed);
                JSONObject data=new JSONObject(); data.put("blurPixels",length); data.put("speedPixelsPerSecond",speed); data.put("blurUncertaintyPixels",lengthError); data.put("speedUncertaintyPixelsPerSecond",speedError); data.put("frameStartIntervalMs",intervalMs); data.put("witnessExposureSeconds",exposure); data.put("uncertaintySeconds",uncertainty); data.put("predictedFirstRowGapPixels",gap); data.put("qualification","unverified"); report.put("movingLightWitness",data);
                show(String.format(java.util.Locale.ROOT,"Witness: %.4f ± %.4f s; predicted first-row gap %.2f px. Verify image-space breaks and uncertainty before qualifying.",exposure,uncertainty,gap));
            } catch(Exception e) { show("Could not record witness: " + e.getMessage()); }
        }).show();
    }
    private void runCodecSmoke() {
        android.graphics.Bitmap base=null, decodedBase=null, decodedOutput=null;
        try {
            if(!ch.lkmc.shutterweave.export.UltraHdrCodec.INSTANCE.available()) throw new java.io.IOException("Native codec unavailable for this ABI");
            int[] pixels=new int[64*64]; java.util.Arrays.fill(pixels,0xffbcbcbc); base=android.graphics.Bitmap.createBitmap(pixels,64,64,android.graphics.Bitmap.Config.ARGB_8888);
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream(); if(!base.compress(android.graphics.Bitmap.CompressFormat.JPEG,95,bytes)) throw new java.io.IOException("Base JPEG encoding failed"); byte[] jpeg=bytes.toByteArray();
            ByteBuffer hdr=ByteBuffer.allocateDirect(64*64*8).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            for(int y=0;y<64;y++) for(int x=0;x<64;x++) { short value=(short)((x>=20 && x<44 && y>=20 && y<44)?0x4000:0x3800); hdr.putShort(value).putShort(value).putShort(value).putShort((short)0x3c00); } hdr.flip();
            byte[] output=ch.lkmc.shutterweave.export.UltraHdrCodec.INSTANCE.encode(jpeg,hdr,64,64,4f);
            decodedBase=android.graphics.BitmapFactory.decodeByteArray(jpeg,0,jpeg.length); decodedOutput=android.graphics.BitmapFactory.decodeByteArray(output,0,output.length);
            if(decodedBase==null || decodedOutput==null || decodedOutput.getWidth()!=64 || decodedOutput.getHeight()!=64) throw new java.io.IOException("Ordinary JPEG decoder rejected output");
            int[] a=new int[64*64], b=new int[64*64]; decodedBase.getPixels(a,0,64,0,0,64,64); decodedOutput.getPixels(b,0,64,0,0,64,64); if(!java.util.Arrays.equals(a,b)) throw new java.io.IOException("Decoded SDR base changed");
            codecSmoke=output; show("Offline codec smoke passed and SDR base pixels match. Gain-map conformance and visible HDR are unverified.");
        } catch(Exception | LinkageError e) { codecSmoke=null; show("Codec smoke failed: " + e.getMessage()); }
        finally { if(base!=null) base.recycle(); if(decodedBase!=null) decodedBase.recycle(); if(decodedOutput!=null) decodedOutput.recycle(); codecRunning.set(false); }
    }
    private void exportTestPhoto(Sample captured, int rotation, android.os.CancellationSignal cancel) {
        ch.lkmc.shutterweave.diagnostics.ResourceSampler sampler=new ch.lkmc.shutterweave.diagnostics.ResourceSampler(); JSONObject target=report; armExportDeadline(cancel);
        android.graphics.Bitmap bitmap=null, oriented=null;
        try {
            cancel.throwIfCanceled(); int width=captured.width, height=captured.height;
            if ((long)width*height > 8_000_000L) throw new IllegalArgumentException("Sample is too large for the test renderer");
            byte[] rgb=ch.lkmc.shutterweave.core.Yuv420Kt.yuv420ToRgb(width,height,captured.left,captured.top,captured.planes[0],captured.planes[1],captured.planes[2],ch.lkmc.shutterweave.core.YuvRange.LIMITED);
            cancel.throwIfCanceled(); int[] pixels=new int[width*height]; for (int i=0;i<pixels.length;i++) pixels[i]=0xff000000 | ((rgb[3*i]&255)<<16) | ((rgb[3*i+1]&255)<<8) | (rgb[3*i+2]&255);
            bitmap=android.graphics.Bitmap.createBitmap(pixels,width,height,android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Matrix matrix=new android.graphics.Matrix(); matrix.postRotate(rotation);
            oriented=android.graphics.Bitmap.createBitmap(bitmap,0,0,width,height,matrix,true);
            Uri result=ch.lkmc.shutterweave.export.JpegPublisher.publish(getContentResolver(),oriented,"Shutterweave-test-"+System.currentTimeMillis()+".jpg",cancel);
            runOnUiThread(() -> { lastPhoto=result; show("Test JPEG saved. BT.601 limited-range color is assumed and unverified."); });
        } catch (Exception e) { show("Test JPEG export failed: " + e.getMessage()); }
        finally { if (oriented!=null && oriented!=bitmap) oriented.recycle(); if(bitmap!=null) bitmap.recycle(); sampler.close(); recordExportMetrics(target,sampler); exportCancellation=null; exportingPhoto.set(false); }
    }
    private void exportDng(Uri uri,Sample sample,TotalCaptureResult result,CameraCharacteristics characteristics,android.os.CancellationSignal cancel) {
        boolean success=false; armExportDeadline(cancel);
        try {
            if(sample.left!=0 || sample.top!=0 || sample.width!=sample.imageWidth || sample.height!=sample.imageHeight) throw new java.io.IOException("DNG requires an uncropped RAW buffer; export the sample ZIP instead");
            int orientation=sample.rotation==90?android.media.ExifInterface.ORIENTATION_ROTATE_90:sample.rotation==180?android.media.ExifInterface.ORIENTATION_ROTATE_180:sample.rotation==270?android.media.ExifInterface.ORIENTATION_ROTATE_270:android.media.ExifInterface.ORIENTATION_NORMAL;
            try (android.hardware.camera2.DngCreator dng=new android.hardware.camera2.DngCreator(characteristics,result); java.io.OutputStream out=getContentResolver().openOutputStream(uri)) {
                if(out==null) throw new java.io.IOException("Could not open destination");
                java.io.OutputStream checked=new java.io.FilterOutputStream(out) { @Override public void write(int b) throws java.io.IOException { cancel.throwIfCanceled(); this.out.write(b); } @Override public void write(byte[] b,int offset,int count) throws java.io.IOException { cancel.throwIfCanceled(); this.out.write(b,offset,count); } };
                cancel.throwIfCanceled(); dng.setOrientation(orientation); dng.writeByteBuffer(checked,new Size(sample.width,sample.height),ByteBuffer.wrap(sample.planes[0]).order(java.nio.ByteOrder.nativeOrder()),0); checked.flush(); cancel.throwIfCanceled();
            }
            success=true; show("Matched RAW DNG exported. Validate CFA, dimensions and calibration in an independent reader.");
        } catch(Exception e) { show("DNG export failed: " + e.getMessage() + ". Export the sample ZIP instead."); }
        finally { if(!success) try { getContentResolver().delete(uri,null,null); } catch(RuntimeException ignored) {} exportCancellation=null; exportingPhoto.set(false); }
    }
    private static void writeSample(java.io.OutputStream out, Sample captured) throws java.io.IOException {
        try (java.util.zip.ZipOutputStream zip=new java.util.zip.ZipOutputStream(out)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("layout.json"));
            zip.write(captured.layout.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
            for (int i=0;i<captured.planes.length;i++) {
                zip.putNextEntry(new java.util.zip.ZipEntry("plane"+i+".bin"));
                byte[] bytes=captured.planes[i];
                for (int offset=0;offset<bytes.length;offset+=65536)
                    zip.write(bytes,offset,Math.min(65536,bytes.length-offset));
                zip.closeEntry();
            }
        }
    }
    private static JSONArray patchStats(ByteBuffer bytes,Rect crop,int row,int pixel,int base,boolean raw) {
        java.util.List<java.util.List<Integer>> values=new ArrayList<>(); for(int i=0;i<(raw?4:1);i++) values.add(new ArrayList<>());
        int left=crop.left+crop.width()/4, right=crop.right-crop.width()/4, top=crop.top+crop.height()/4, bottom=crop.bottom-crop.height()/4;
        int step=Math.max(1,Math.min(right-left,bottom-top)/32); if((step&1)==0) step++;
        for(int y=top;y<bottom;y+=step) for(int x=left;x<right;x+=step) { long offset=(long)base+(long)y*row+(long)x*pixel; if(offset<base || offset+(raw?1:0)>=bytes.limit()) continue; int code=raw?(bytes.getShort((int)offset)&65535):(bytes.get((int)offset)&255); values.get(raw?(y&1)*2+(x&1):0).add(code); }
        JSONArray sites=new JSONArray(); for(int i=0;i<values.size();i++) { List<Integer> list=values.get(i); Collections.sort(list); JSONObject item=new JSONObject(); try { item.put("site",i); item.put("count",list.size()); if(!list.isEmpty()) { item.put("min",list.get(0)); item.put("q1",list.get((list.size()-1)/4)); item.put("median",list.get((list.size()-1)/2)); item.put("q3",list.get(3*(list.size()-1)/4)); item.put("max",list.get(list.size()-1)); } } catch(JSONException ignored) {} sites.put(item); } return sites;
    }
    /** Nine bounded spatial samples, with absolute sensor coordinates preserving CFA parity. */
    private static JSONArray gridPatchStats(ByteBuffer bytes,Rect crop,int row,int pixel,int base,boolean raw) {
        JSONArray patches=new JSONArray();
        for(int gy=0;gy<3;gy++) for(int gx=0;gx<3;gx++) {
            int left=crop.left+(int)((long)crop.width()*gx/3), right=crop.left+(int)((long)crop.width()*(gx+1)/3);
            int top=crop.top+(int)((long)crop.height()*gy/3), bottom=crop.top+(int)((long)crop.height()*(gy+1)/3);
            JSONObject patch=new JSONObject();
            try { patch.put("column",gx); patch.put("row",gy); patch.put("left",left); patch.put("top",top); patch.put("width",right-left); patch.put("height",bottom-top); patch.put("sampleLeft",left+(right-left)/4); patch.put("sampleTop",top+(bottom-top)/4); patch.put("sampleRightExclusive",right-(right-left)/4); patch.put("sampleBottomExclusive",bottom-(bottom-top)/4); patch.put("sites",patchStats(bytes,new Rect(left,top,right,bottom),row,pixel,base,raw)); } catch(JSONException ignored) {}
            patches.put(patch);
        }
        return patches;
    }
    private void recordPair(long ts, Sample image, ResultSample sample) { TotalCaptureResult result=sample.result;
        long frameNumber=result.getFrameNumber(); outstandingStarts.remove(frameNumber);
        boolean warmingAe=timedAeBrackets!=null && firstStartNs==null;
        boolean inWindow=warmingAe || !(repeating || timedShot) ||
                (firstStartNs!=null && ts>=firstStartNs && ts-firstStartNs<windowNs);
        boolean admitted=lifecycle.admitMatchedFrame(frameNumber,inWindow);
        if (draining) completeDrainAfterCallback();
        if (!admitted) { outsideWindow++; releasePixels(image); return; }
        long now=SystemClock.elapsedRealtimeNanos(); if(!lifecycle.pair(generation,now)) { releasePixels(image); return; }
        pairs++; maxJavaUsed=Math.max(maxJavaUsed,Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory()); String active=result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID);
        if (shotEvidence != null && !shotEvidence.getKey().getRequestPattern().equals(profileKey.getRequestPattern()+":physical="+physicalLabel(active))) {
            trial.qualificationIssue="Active camera changed or could not be confirmed";
        }
        if (trial!=null && trial.rawCandidate!=null &&
                !trial.rawCandidate.getKey().getRequestPattern().endsWith(":physical="+physicalLabel(active))) {
            trial.qualificationIssue="RAW calibration applies to a different active camera";
        }
        if ((shotEvidence != null || trial!=null && trial.rawCandidate!=null) && (sample.start==null || sample.start.longValue()!=ts)) {
            trial.qualificationIssue="Exposure timestamps disagree";
        } if(active==null) missingPhysicalId=true; else if(activePhysicalIds.size()<16 || activePhysicalIds.contains(active)) activePhysicalIds.add(active); else missingPhysicalId=true;
        if (trial!=null && activePhysicalIds.size()>1) {
            trial.qualificationIssue="The active physical camera changed during this shot";
            releasePixels(image);
            stopAndDrain(generation,true);
            return;
        }
        if(sample.start==null) startMissing++; else if(sample.start.longValue()!=ts) startMismatch++; lastPairNs=now;
        String tag=reportTag(result,ts,image.gridPatchSites!=null);
        if (warmingAe) {
            if (!draining && tag.endsWith(":sample")) {
                firstStartNs=ts;
                firstReceiptNs=now;
                int token=generation;
                worker.postDelayed(() -> stopAndDrain(token,false),windowNs/1_000_000L);
            } else {
                aeWarmupPairs++;
            }
        }
        if (screen!=null && !draining && firstReceiptNs!=0 && now-lastProgressNs>=250_000_000L) {
            long anchor=firstReceiptNs;
            int matched=pairs;
            lastProgressNs=now;
            runOnUiThread(() -> { screen.start(anchor); screen.progress(matched); });
        }
        if (!draining && (repeating || timedShot || handsetAeLadder != null) && now-lastProgressNs >= 1_000_000_000L) { lastProgressNs=now; double elapsed=(now-firstReceiptNs)/1_000_000_000.0; Long integrated=trial==null ? null : trial.verifiedNs;
            String value=integrated==null ? "unverified" : String.format(Locale.ROOT,"%.2f s",integrated/1e9);
            if (handsetStage!=null) showHandsetProgress(timedShot && firstStartNs!=null ?
                    String.format(Locale.ROOT,"%.0f / %d s · %d matched frames",elapsed,handsetStage.seconds,pairs) :
                    pairs + " matched frames.");
            else if (firstStartNs==null) show("Waiting for auto-exposure to settle…");
            else show(String.format(Locale.ROOT,"Elapsed %.1f s; matched %d; dropped or evicted %d. Verified integration: %s.",elapsed,pairs,drops+(trial==null?0:trial.skipped),value)); }
        boolean submitted=firstStartNs!=null && image.ownsPixels() && trial!=null &&
                !(trial.useHdr && tag.endsWith(":settling"));
        if (submitted) submitTrial(ts,image,trial,generation,sample);
        else if (trial!=null) {
            releasePixels(image);
            if (firstStartNs!=null && !tag.endsWith(":settling")) trial.skipped++;
        } if (image.planes != null && retainSample) { try { image.layout.put("sensorTimestampNs",ts); image.layout.put("frameNumber",result.getFrameNumber()); image.layout.put("sequenceId",result.getSequenceId()); } catch (JSONException ignored) {} matchedSample=image; matchedResult=result; matchedCharacteristics=cameraCharacteristics; } try { JSONObject f=new JSONObject(); f.put("timestampNs",ts); f.put("frame",result.getFrameNumber()); f.put("sequenceId",result.getSequenceId()); f.put("captureStartedTimestampNs",sample.start); f.put("resultArrivalElapsedNs",sample.arrival); f.put("rollingShutterSkewNs",result.get(CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW)); f.put("dynamicWhiteLevel",result.get(CaptureResult.SENSOR_DYNAMIC_WHITE_LEVEL)); float[] black=result.get(CaptureResult.SENSOR_DYNAMIC_BLACK_LEVEL); if(black!=null) { JSONArray levels=new JSONArray(); for(float value:black) if(Float.isFinite(value)) levels.put((double)value); else levels.put(JSONObject.NULL); f.put("dynamicBlackLevel",levels); } f.put("tag",tag); f.put("requestedExposureNs",result.getRequest().get(CaptureRequest.SENSOR_EXPOSURE_TIME)); f.put("requestedIso",result.getRequest().get(CaptureRequest.SENSOR_SENSITIVITY)); f.put("requestedAeCompensation",result.getRequest().get(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION)); f.put("imageArrivalElapsedNs",image.arrival); if(!drainOnly && !timedShot) { f.put("sampleMeanCode",image.mean); f.put("centerHalfPatchSites",image.patchSites); if(image.gridPatchSites!=null) f.put("gridPatchSites",image.gridPatchSites); } if (format==ImageFormat.RAW_SENSOR && !drainOnly && !timedShot) { JSONArray siteMeans=new JSONArray(); for (double v : image.cfaMeans) siteMeans.put(v); f.put("sampleCfaSiteMeans",siteMeans); } f.put("output",format==ImageFormat.RAW_SENSOR?"raw":"yuv"); f.put("activePhysicalCamera",result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)); f.put("rowStride",image.row); f.put("pixelStride",image.pixel); f.put("cropLeft",image.left); f.put("cropTop",image.top); f.put("cropWidth",image.width); f.put("cropHeight",image.height); f.put("exposureNs",result.get(CaptureResult.SENSOR_EXPOSURE_TIME)); f.put("sensitivity",result.get(CaptureResult.SENSOR_SENSITIVITY)); f.put("frameDurationNs",result.get(CaptureResult.SENSOR_FRAME_DURATION)); f.put("aeCompensation",result.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION)); f.put("awbMode",result.get(CaptureResult.CONTROL_AWB_MODE)); f.put("aeMode",result.get(CaptureResult.CONTROL_AE_MODE)); f.put("aeState",result.get(CaptureResult.CONTROL_AE_STATE)); f.put("aeLocked",result.get(CaptureResult.CONTROL_AE_LOCK)); f.put("postRawSensitivityBoost",result.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST)); JSONArray frames=report.getJSONArray("frames"); if(frames.length()<4096) frames.put(f); else reportFramesOmitted++; } catch(JSONException ignored) {} if (!draining && repeatLadder && acceptedStageFrames==4) {
            int token=generation;
            repeatBlock++;
            acceptedStageFrames=0;
            worker.post(() -> submitRepeatingLadder(token));
        } else if (!draining && burstSwitch && pairs==burstFrameCount) {
            int token=generation;
            worker.post(() -> { if (token==generation && running) finishRun("Burst switch sequence complete"); });
        } else if (!repeating && !burstSwitch && !draining && !(submitted && trial.useHdr)) {
            advanceLadderOrFinish(generation);
        }
    }
    private static String physicalLabel(String physical) {
        return physical==null ? "unreported" : physical;
    }

    private void finishRun(String message) { running=false;
        if (captureResources != null) {
            captureResources.close();
            if (trial != null) trial.peakPssKb=captureResources.maxPssKb();
            try {
                report.put("captureObservedMaxJavaBytes", captureResources.maxJavaBytes());
                report.put("captureObservedMaxPssKb", captureResources.maxPssKb());
            } catch (JSONException | NullPointerException ignored) {}
            captureResources = null;
        }
        if (lensWarmup!=null && report!=null) {
            try {
                report.put("lensWarmup",new JSONObject()
                        .put("durationNs",lensWarmup.getElapsedNs())
                        .put("results",lensWarmup.getResults())
                        .put("activePhysicalIds",new JSONArray(lensWarmup.getObservedIds()))
                        .put("activePhysicalId",lensWarmup.getActiveId())
                        .put("settled",lensWarmup.getSettled())
                        .put("timedOut",lensWarmupTimedOut));
            } catch (JSONException ignored) {}
        }
        if (handsetAeLadder!=null && report!=null) {
            try { report.put("aeTimedOutBlocks",handsetAeLadder.getTimedOutBlocks()); } catch (JSONException ignored) {}
        }
        if (timedAeBrackets!=null && report!=null) {
            try {
                report.put("longAeTimedOut",timedAeBrackets.getLongTimedOut());
                report.put("aeShortBlockTimeouts",timedAeBrackets.getShortBlockTimeouts());
                report.put("aeSettledDriftRejected",timedAeBrackets.getDriftRejected());
                report.put("aeSettledSeparationRejected",timedAeBrackets.getSeparationRejected());
                report.put("aeWarmupPairs",aeWarmupPairs);
            } catch (JSONException ignored) {}
        }
        Trial finishing=trial;
        if(finishing!=null) {
            finishing.outcome=message;
            long stopped=collectionStoppedAt==0 ? SystemClock.elapsedRealtimeNanos() : collectionStoppedAt;
            finishing.elapsedCaptureNs=firstReceiptNs==0 ? 0 :
                    Math.min(windowNs,Math.max(0,stopped-firstReceiptNs));
            finishing.completedWindow="Capture window complete".equals(message) && startMismatch==0 && activePhysicalIds.size()<=1;
            if (report!=null) try {
                report.put("completedWindow",finishing.completedWindow);
                report.put("elapsedCaptureNs",finishing.elapsedCaptureNs);
            } catch (JSONException ignored) {}
        } try { if(report!=null) { report.put("status",message); report.put("matched",pairs); report.put("pairedDelivery",pairs>0); report.put("unmatchedImages",(pairer==null?0:pairer.pendingImages())); report.put("unmatchedResults",(pairer==null?0:pairer.pendingResults())); report.put("evicted",drops); report.put("failures",failures); report.put("injectedImagesDiscarded",injectedImages); report.put("injectedResultsDiscarded",injectedResults); report.put("debugSlowConsumer",fakeSlowConsumer); report.put("fastDrainOnly",drainOnly); report.put("elapsedAppNs",SystemClock.elapsedRealtimeNanos()-runStartNs); report.put("maxSampleAndCopyNs",maxSampleNs); report.put("maxSamplingWithoutCopyNs",maxDrainNs); report.put("maxOwnedCopyNs",maxCopyNs); report.put("ownedPoolHighWater",ownedHighWater); report.put("maxObservedJavaHeapUsedBytes",maxJavaUsed); report.put("nativeHeapBytesAtFinish",android.os.Debug.getNativeHeapAllocatedSize()); report.put("thermalStatusAtFinish",((android.os.PowerManager)getSystemService(POWER_SERVICE)).getCurrentThermalStatus()); report.put("bufferLost",bufferLost); report.put("frameRecordsOmitted",reportFramesOmitted); report.put("startLedgerEvictions",startLedgerEvictions); report.put("captureStartMissing",startMissing); report.put("captureStartMismatch",startMismatch); report.put("activePhysicalIds",new JSONArray(activePhysicalIds)); report.put("activePhysicalIdMissing",missingPhysicalId); report.put("physicalLensSwitchObserved",activePhysicalIds.size()>1); report.put("outsideWindow",outsideWindow); report.put("firstStartNs",firstStartNs); report.put("integration", "unverified"); report.put("started",started); report.put("sequencesCompleted",completedSequences); report.put("sequencesAborted",abortedSequences); report.put("qualification","unverified"); } } catch(JSONException ignored) {} String summary=message + "\nMatched: " + pairs + "  unmatched images: " + (pairer==null?0:pairer.pendingImages()) + "  unmatched results: " + (pairer==null?0:pairer.pendingResults()) + "  evicted: " + drops + "  failures: " + failures + "\nAll modes remain unverified.";
        if (report!=null && collectionStoppedAt!=0) try {
            report.put("shutdownElapsedNs",SystemClock.elapsedRealtimeNanos()-collectionStoppedAt);
            report.put("unresolvedAtShutdown",lifecycle.getPendingDrainFrames());
        } catch (JSONException ignored) {}
        if (timedShot && profileKey!=null && report!=null) {
            String label=activePhysicalIds.size()==1 && !missingPhysicalId ? physicalLabel(activePhysicalIds.iterator().next()) :
                    activePhysicalIds.isEmpty() && !logicalCamera ? physicalLabel(null) : "mixed";
            ProfileKey measured=new ProfileKey(profileKey.getModel(),profileKey.getFirmware(),profileKey.getCamera(),
                    profileKey.getFormat(),profileKey.getWidth(),profileKey.getHeight(),profileKey.getPreview(),
                    profileKey.getRequestPattern()+":physical="+label);
            try { report.put("profileIdentity",ReleaseProfileStore.identity(measured)); } catch (JSONException ignored) {}
        }
        if (handsetStage!=null) {
            finishHandsetCapture(handsetStage,finishing);
            return;
        }
        closeResources();
        if (!timedShot && profileKey!=null) try {
            java.util.EnumMap<ch.lkmc.shutterweave.core.CaptureMode,ch.lkmc.shutterweave.core.ModeEvidence> evidence=new java.util.EnumMap<>(ch.lkmc.shutterweave.core.CaptureMode.class);
            for(ch.lkmc.shutterweave.core.CaptureMode mode:ch.lkmc.shutterweave.core.CaptureMode.values()) evidence.put(mode,new ch.lkmc.shutterweave.core.ModeEvidence(ch.lkmc.shutterweave.core.QualificationState.UNVERIFIED,"Delivery trial alone does not establish response, timing, or scene acceptance. Complete the device protocol."));
            ch.lkmc.shutterweave.core.ProfileKey base=profileKey;
            String physical=activePhysicalIds.toString()+(missingPhysicalId?"+unreported":"");
            ch.lkmc.shutterweave.core.ProfileKey scoped=new ch.lkmc.shutterweave.core.ProfileKey(base.getModel(),base.getFirmware(),base.getCamera(),base.getFormat(),base.getWidth(),base.getHeight(),base.getPreview(),base.getRequestPattern()+":physical="+physical);
            new ch.lkmc.shutterweave.profile.ProfileStore(this).save(scoped,evidence);
        } catch(Exception e) { summary += "\nCould not save profile: " + e.getMessage(); }
        runOnUiThread(() -> {
            capturingPhoto=false;
            if (screen!=null) screen.processing();
            else if (finishing==null && !running) run.setEnabled(true);
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
        show(summary);
        if(finishing != null) {
            finishTrial(finishing);
            new Handler(getMainLooper()).postDelayed(() -> {
                if (trial==finishing && !finishing.executor.isTerminated()) {
                    finishing.renderExpired=true;
                    if (screen!=null && !isDestroyed()) screen.failed("Processing timed out. Try a shorter duration.");
                    show("Processing exceeded the finish deadline. This result will be discarded.");
                }
            }, FINISH_DEADLINE_MS);
        }
    }

    private void finishHandsetCapture(HandsetStage stage, Trial owner) {
        handsetReports.put(stageStem(stage)+".json",report.toString());
        if (handsetInterrupted) {
            if (owner!=null) owner.executor.shutdown();
            closeResources();
            saveHandsetReports();
            return;
        }
        closeResources(() -> {
            if (handsetStage!=stage) {
                if (owner!=null) owner.executor.shutdown();
                return;
            }
            if (owner==null) {
                advanceHandsetStage(stage);
                return;
            }
            showHandsetProgress("Rendering and encoding the test photo.");
            finishTrial(owner);
            worker.postDelayed(() -> {
                if (handsetStage!=stage || trial!=owner) return;
                owner.renderExpired=true;
                handsetInterrupted=true;
                try { report.put("trialRenderFailure","Rendering exceeded the deadline"); } catch (JSONException ignored) {}
                handsetReports.put(stageStem(stage)+".json",report.toString());
                saveHandsetReports();
            }, FINISH_DEADLINE_MS);
        });
    }

    private void closeResources() { closeResources(null); }

    private void closeResources(Runnable afterClose) {
        generation++;
        if (pairer != null) {
            pairer.reset(generation);
            pairer = null;
        }
        if (cameraOwner != null) {
            if (afterClose == null) cameraOwner.close();
            else cameraOwner.closeThen(afterClose);
            cameraOwner = null;
        } else if (afterClose != null) {
            worker.post(afterClose);
        }
        session = null;
        device = null;
        if (reader != null) {
            reader.close();
            reader = null;
        }
        if (previewSurface != null) {
            previewSurface.release();
            previewSurface = null;
        }
    }
}
