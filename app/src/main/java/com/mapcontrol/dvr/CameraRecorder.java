// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): RecMode alan start overload'u eklendi;
// tek tuvalde kamera listesi ve mozaik satiri moddan gelir, kopya talebi RecMode.recordCopyMode ile,
// CPU yolu frontRear bilgi tasiyan 9 parametreli composeMosaic cagrisiyle calisir.
// 2026-12-09 (arac): ilk kare denetimi eklendi (kodlayici FIRST_OUTPUT_TIMEOUT_MS icinde kare vermezse kayit
// hataya duser; mesaja yol/codec/zero-copy/motor ve cizim sayaclari girer); baslamamis (0 bayt) klip dosyasi
// birakilmaz; kayit olaylari DiagJournal'a ve USB bellekteki kayit-gunlugu.txt'ye yazilir.
// 2026-12-09 (arac): On + Arka Ultra/Ultra+ kopya yolundan da kaydedilir (RecMode.requiresZeroCopy);
// donanimsal kodlayici ve dogal cozunurluk denetimi aynen kalir, 4 kamera Ultra dogrudan okuma yolu ister.
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
package com.mapcontrol.dvr;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Kayit: varsayilan tek MP4 mozaik; istenirse 4 kamera ayri MP4 dosyalarina.
 * Cozunurluk secilebilir (1280x800 / 960x600 / 640x400); bitrate piksel
 * sayisiyla orantili olceklenir, ayri kayitta toplam boyut x4 olur.
 *
 * Birincil yol: {@link CameraGlEngine} mozaigi/yaziyi dogrudan encoder giris
 * yuzeyine cizer (CPU donusumu yok). Yuzey yolu kurulamazsa CPU yoluna duser:
 * hub'in kare kopyalari native olarak I420'ye cevrilip codec giris buffer'ina yazilir.
 * Kareler {@link CameraHub} uzerinden gelir; kayit kendi grab thread'ini acmaz.
 */
public class CameraRecorder {
    private static final String TAG = "CameraRecorder";
    private static final String HUB_TAG = "recorder";
    public static final int WIDTH = 1280;
    public static final int HEIGHT = 800;
    public static final int FPS = 25;
    public static final int BITRATE = 8_000_000; // 1280x800 tek akis: ~60 MB/dk

    /** Kayit cozunurluk secenekleri {genislik, yukseklik}. */
    public static final int[][] RESOLUTIONS = {{1280, 800}, {960, 600}, {640, 400}};
    /** Kamera sirasiyla video etiketleri (0=On,1=Sag,2=Sol,3=Arka). */
    public static final String[] CAM_SUFFIX = {"ON", "SAG", "SOL", "ARKA"};
    /** Tum kameralar, kamera sirasiyla. */
    public static final int[] ALL_CAMS = {0, 1, 2, 3};
    /** Ayri kayitta dosya oneki: aci harfi + "_m_" (f_m_, r_m_, l_m_, b_m_). */
    public static final String[] CAM_FILE_TAG = {"f", "r", "l", "b"};
    public static final String MULTI_TAG = "_m_";
    /** Tek dosya (mozaik) kayit oneki. */
    public static final String SINGLE_PREFIX = "s_";
    public static final String FILE_TIME_PATTERN = "yyyy-MM-dd_HH-mm-ss";
    /** Siralı klip id'si eki: zaman + "_id_N" (arac ici kayit). */
    public static final String ID_TAG = "_id_";
    private static final long OVERLAY_REFRESH_MS = 250;
    private static final long EOS_TIMEOUT_MS = 3000;
    /** Muxer (ilk kodlayici ciktisi) bu sure icinde baslamazsa kayit hataya duser. */
    static final long FIRST_OUTPUT_TIMEOUT_MS = 12_000;
    /** USB bellekteki kayit gunlugu (aracta logcat ~10 dk'da doner; neden bellekle tasinir). */
    static final String USB_LOG_NAME = "kayit-gunlugu.txt";
    static final long USB_LOG_MAX_BYTES = 64 * 1024;

    /** Kayda gomulecek satirlar: [tarih-saat, hiz]. Null donerse yazi yazilmaz. */
    public interface OverlayProvider {
        String[] getLines();
    }

    private volatile OverlayProvider overlayProvider;

    public void setOverlayProvider(OverlayProvider provider) {
        this.overlayProvider = provider;
    }

    public interface Listener {
        void onStarted(File file);
        void onStopped(File file, long elapsedMs);
        void onError(String message);
    }

    private final CameraHub hub = CameraHub.get();
    private final CameraGlEngine engine = CameraGlEngine.get();
    private volatile Thread worker;
    private volatile boolean recording;
    private volatile boolean stopping;
    private volatile boolean abortedByZeroCopyLoss;

    // Aktif kayit yapilandirmasi (start'ta sabitlenir, kayit boyunca degismez)
    private int recWidth = WIDTH;
    private int recHeight = HEIGHT;
    private boolean separateMode;
    /** Ayri kayitta kaydedilen kameralar (kamera sirasi 0=On,1=Sag,2=Sol,3=Arka); her biri bir dosya. */
    private int[] recCams = ALL_CAMS;
    /** Tek tuvalin mozaik modu (FOUR_CAMERAS / FRONT_REAR); start'ta sabitlenir. */
    private RecMode recMode = RecMode.FOUR_CAMERAS;
    /** true: GPU yuzey yolu denenmez, dogrudan CPU yoluyla kodlanir (Gelismis ayarlar). */
    private boolean forceCpu;
    private volatile File outDir;
    /** 0: tek dosya; >0: bu surede bir sonraki anahtar karede yeni dosyaya gecilir. */
    private long segmentMs;
    /** true ise her klip adina DvrClipStore.nextId ile artan "_id_N" eklenir. */
    private boolean sequentialIds;
    private long lastClipId;
    private final List<File> outFiles = new ArrayList<>();
    /** Muxer'a yazilan toplam bayt sayisi (ana thread'de stat/length cagirisi olmadan). */
    private volatile long totalWrittenBytes;
    private long segmentStartMs;
    private List<File> pendingFiles;
    private int rotationsPending;

    /** Kayit veya kapanma suruyorsa (ya da eski kayit thread'i henuz bitmediyse) true. */
    public boolean isBusy() {
        Thread w = worker;
        return recording || stopping || (w != null && w.isAlive());
    }

    private volatile File outFile;
    /** USB kayitlarinda olaylar kayit klasorundeki {@link #USB_LOG_NAME} dosyasina da yazilir. */
    private volatile boolean usbLog;
    /** Bu kayit icin sabitlenen gunluk hedefi: start()'ta usbLog'dan kopyalanir (kapanan eski worker karismasin). */
    private volatile boolean sessionLog;
    private final ExecutorService logExec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "dvr-log");
        t.setDaemon(true);
        return t;
    });
    private long startMs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public boolean isRecording() {
        return recording;
    }

    /** true ise kayit olaylari kayit klasorundeki gunluk dosyasina da yazilir (USB kaynaklari). */
    public void setUsbLog(boolean enabled) {
        usbLog = enabled;
    }

    public boolean isSeparateMode() {
        return separateMode;
    }

    public File getOutDir() {
        return outDir;
    }

    public File getOutFile() {
        return outFile;
    }

    public List<File> getOutFiles() {
        synchronized (outFiles) {
            return new ArrayList<>(outFiles);
        }
    }

    /** Bu kaydin tum segmentlerinde muxer'a yazilan toplam boyut (ana thread'de bloklamaz). */
    public long getTotalBytes() {
        return totalWrittenBytes;
    }

    public long getElapsedMs() {
        return recording ? System.currentTimeMillis() - startMs : 0;
    }

    /** Tek akis icin bitrate: tanimli profilde acik hedef (or. 2560x800 -> 12 Mbps), aksi halde piksel orani. */
    public static int bitrateFor(int width, int height) {
        int explicit = RecMode.profileBitrate(width, height);
        if (explicit > 0) {
            return explicit;
        }
        long br = (long) BITRATE * width * height / ((long) WIDTH * HEIGHT);
        br = Math.max(400_000L, (br / 100_000L) * 100_000L);
        return (int) br;
    }

    /** Yapilandirmaya gore dakikada yaklasik toplam boyut (bayt). */
    public static long bytesPerMinute(int width, int height, boolean separate) {
        return bytesPerMinute(width, height, separate ? ALL_CAMS.length : 1);
    }

    /** streams: es zamanli kodlanan dosya sayisi (mozaik 1, ayri kayitta secili kamera sayisi). */
    public static long bytesPerMinute(int width, int height, int streams) {
        long perStream = bitrateFor(width, height) / 8L * 60L;
        return perStream * Math.max(1, streams);
    }

    /** Suren (veya son) kaydin yapilandirmasina gore dakikada yaklasik boyut. */
    public long currentBytesPerMinute() {
        return bytesPerMinute(recWidth, recHeight, separateMode ? recCams.length : 1);
    }

    public static long estimateFitMinutes(long freeBytes, int width, int height, boolean separate) {
        long bpm = bytesPerMinute(width, height, separate);
        return bpm > 0 ? freeBytes / bpm : 0;
    }

    public static long estimateFitMinutes(long freeBytes, int width, int height, int streams) {
        long bpm = bytesPerMinute(width, height, streams);
        return bpm > 0 ? freeBytes / bpm : 0;
    }

    public static long estimateFitMinutes(long freeBytes) {
        return estimateFitMinutes(freeBytes, WIDTH, HEIGHT, false);
    }

    public void start(File outDir, Listener listener) {
        start(outDir, listener, WIDTH, HEIGHT, false);
    }

    public void start(File outDir, Listener listener, int width, int height, boolean separate) {
        start(outDir, listener, width, height, separate, 0);
    }

    /**
     * @param segmentMs 0 ise tek dosya; aksi halde kayit kesilmeden bu surelik
     *                  kliplere bolunur (her klip bir anahtar kareyle baslar).
     */
    public void start(File outDir, Listener listener, int width, int height, boolean separate,
                      long segmentMs) {
        start(outDir, listener, width, height, separate, segmentMs, false);
    }

    /**
     * @param sequentialIds true ise klip adlarina klasordeki son id'den devam eden "_id_N"
     *                      eklenir (klasorde id'li klip yoksa 1'den baslar).
     */
    public void start(File outDir, Listener listener, int width, int height, boolean separate,
                      long segmentMs, boolean sequentialIds) {
        start(outDir, listener, width, height, separate ? ALL_CAMS : null, segmentMs, sequentialIds, false);
    }

    /**
     * @param cams null ise tek tuval (mozaik, tek dosyada); aksi halde her secili kamera
     *             ayri dosyaya (tek kamera da secilebilir).
     * @param cpuOnly true ise GPU yuzey yolu denenmez.
     */
    public void start(File outDir, Listener listener, int width, int height, int[] cams,
                      long segmentMs, boolean sequentialIds, boolean cpuOnly) {
        start(outDir, listener, width, height, cams, segmentMs, sequentialIds, cpuOnly,
                RecMode.FOUR_CAMERAS);
    }

    /**
     * @param cams null ise tek tuval (mozaik, tek dosyada); aksi halde her secili kamera
     *             ayri dosyaya (tek kamera da secilebilir).
     * @param mode tek tuvalin mozaik modu (4 kamera ya da On + Arka); ayri kayitta yok sayilir.
     */
    public void start(File outDir, Listener listener, int width, int height, int[] cams,
                      long segmentMs, boolean sequentialIds, boolean cpuOnly, RecMode mode) {
        if (mode == null) mode = RecMode.FOUR_CAMERAS;
        boolean separate = cams != null && cams.length > 0;
        if (isBusy()) {
            return;
        }
        sessionLog = usbLog;
        recWidth = width;
        recHeight = height;
        separateMode = separate;
        recMode = mode;
        recCams = separate ? cams.clone() : mode.cams();
        forceCpu = cpuOnly;
        this.outDir = outDir;
        this.segmentMs = Math.max(0, segmentMs);
        this.sequentialIds = sequentialIds;
        lastClipId = 0;
        totalWrittenBytes = 0;
        abortedByZeroCopyLoss = false;
        pendingFiles = null;
        rotationsPending = 0;
        synchronized (outFiles) {
            outFiles.clear();
        }
        outFile = null;
        recording = true;
        startMs = System.currentTimeMillis();
        segmentStartMs = SystemClock.elapsedRealtime();
        worker = new Thread(() -> runRecording(listener), "dvr-record");
        worker.start();
    }

    private List<File> buildFiles(Date when) {
        String time = new SimpleDateFormat(FILE_TIME_PATTERN, Locale.US).format(when);
        if (sequentialIds) {
            lastClipId = Math.max(DvrClipStore.nextId(outDir), lastClipId + 1);
            time += ID_TAG + lastClipId;
        }
        List<File> files = new ArrayList<>();
        if (separateMode) {
            for (int cam : recCams) {
                files.add(new File(outDir, CAM_FILE_TAG[cam] + MULTI_TAG + time + ".mp4"));
            }
        } else {
            files.add(new File(outDir, SINGLE_PREFIX + time + ".mp4"));
        }
        return files;
    }

    static boolean contains(int[] cams, int cam) {
        if (cams == null) return false;
        for (int c : cams) {
            if (c == cam) return true;
        }
        return false;
    }

    /** Kaydi durdurur; dosya kapaninca listener cagrilir. */
    public void stop(Listener listener) {
        if (!recording || stopping) {
            return;
        }
        stopping = true;
        long elapsed = System.currentTimeMillis() - startMs;
        recording = false;
        final Thread w = worker;
        new Thread(() -> {
            if (w != null) {
                while (w.isAlive()) {
                    try {
                        w.join(10_000);
                    } catch (InterruptedException ignored) {
                        break;
                    }
                    if (w.isAlive()) {
                        Log.w(TAG, "kayit thread'i henuz kapanmadi, bekleniyor");
                    }
                }
            }
            final File stoppedFile = outFile;
            stopping = false;
            if (listener != null) {
                mainHandler.post(() -> listener.onStopped(stoppedFile, elapsed));
            }
        }, "dvr-stop").start();
    }

    /** Surec olmeden kaydi bitirir, dosya kapanana ya da sure dolana kadar bekler. Geri cagri yapmaz. */
    void finishForCrash(long timeoutMs) throws InterruptedException {
        final Thread w = worker;
        recording = false;
        if (w != null && w != Thread.currentThread()) {
            w.join(timeoutMs);
        }
    }

    // ---------- Kayit thread'i ----------

    private static class Sink {
        MediaCodec codec;
        MediaMuxer muxer;
        File file;
        Surface inputSurface;
        ByteBuffer frame;
        MediaFormat outFormat;
        int trackIndex = -1;
        boolean muxerStarted;
        boolean eosQueued;
        boolean eosDone;
        /** Segment degisiminde ilk anahtar karede gecilecek dosya. */
        File pendingFile;
        /** Dosyadaki ilk ornegin zamani; her dosya 0'dan baslasin diye cikarilir. */
        long ptsBaseUs = -1;
    }

    private void runRecording(Listener listener) {
        File dir = outDir;
        if (dir == null || (!dir.exists() && !dir.mkdirs())) {
            if (worker == Thread.currentThread()) {
                recording = false;
                worker = null;
            }
            if (!stopping) {
                postError(listener, "Klasor olusturulamadi: " + (dir != null ? dir.getAbsolutePath() : "null"));
            }
            return;
        }
        hub.acquire(HUB_TAG, null);
        List<Sink> sinks = new ArrayList<>();
        boolean glPath = false;
        try {
            note("istendi " + recWidth + "x" + recHeight + " " + (separateMode ? "ayri" : "mozaik " + recMode)
                    + (RecMode.requiresStrictHardwarePath(recWidth, recHeight, separateMode) ? " kati" : "")
                    + (forceCpu ? " CPU" : ""));
            List<File> files = buildFiles(new Date());
            synchronized (outFiles) {
                outFiles.clear();
                outFiles.addAll(files);
            }
            final File startedFile = files.get(0);
            outFile = startedFile;
            boolean strictUltra = RecMode.requiresStrictHardwarePath(recWidth, recHeight, separateMode);
            // On + Arka Ultra kopya yolundan da kaydedilir; 4 kamera Ultra dogrudan okuma yolunu zorunlu kilar.
            boolean needZeroCopy = strictUltra
                    && RecMode.requiresZeroCopy(recMode, separateMode, recWidth, recHeight);
            String hwCodecName = null;
            if (strictUltra) {
                if (forceCpu) {
                    throw new IllegalStateException("Ultra/Ultra+ kaydi CPU modunda desteklenmez");
                }
                int targetBitrate = bitrateFor(recWidth, recHeight);
                hwCodecName = HardwareEncoderProbe.findHardwareAvcEncoder(
                        recWidth, recHeight, FPS, targetBitrate);
                if (hwCodecName == null) {
                    throw new IllegalStateException("Donanimsal H.264 kodlayici "
                            + recWidth + "x" + recHeight + " profilini desteklemiyor");
                }
                int[] minGeo = hub.minVerifiedGeometry(recCams);
                int[] reqCell = RecMode.requiredCellSize(recWidth, recHeight, recMode.rows(), false);
                if (minGeo == null || !RecMode.nativeGeometrySufficient(
                        minGeo[0], minGeo[1], reqCell[0], reqCell[1])) {
                    String actual = minGeo != null ? (minGeo[0] + "x" + minGeo[1]) : "dogrulanmadi";
                    throw new IllegalStateException("Kamera dogal cozunurlugu yetersiz ("
                            + actual + " < " + reqCell[0] + "x" + reqCell[1] + ")");
                }
                for (File f : files) {
                    sinks.add(createSink(f, true, hwCodecName));
                }
                Surface[] surfaces = new Surface[sinks.size()];
                for (int i = 0; i < surfaces.length; i++) {
                    surfaces[i] = sinks.get(i).inputSurface;
                }
                glPath = engine.startRecording(new CameraGlEngine.RecordConfig(surfaces,
                        recWidth, recHeight, false, recCams, CAM_SUFFIX, overlayProvider,
                        recMode.rows(), needZeroCopy, needZeroCopy ? () -> {
                            abortedByZeroCopyLoss = true;
                            recording = false;
                        } : null));
                if (!glPath) {
                    throw new IllegalStateException(needZeroCopy
                            ? "Ultra/Ultra+ icin Zero-Copy GPU yolu kurulamadi"
                            : "Ultra/Ultra+ icin GL kayit yolu kurulamadi");
                }
            } else {
                try {
                    if (forceCpu) {
                        throw new IllegalStateException("CPU yolu secili (Gelismis ayarlar)");
                    }
                    for (File f : files) {
                        sinks.add(createSink(f, true, null));
                    }
                    Surface[] surfaces = new Surface[sinks.size()];
                    for (int i = 0; i < surfaces.length; i++) {
                        surfaces[i] = sinks.get(i).inputSurface;
                    }
                    if (separateMode) {
                        glPath = engine.startRecording(new CameraGlEngine.RecordConfig(surfaces,
                                recWidth, recHeight, separateMode, recCams, CAM_SUFFIX, overlayProvider));
                    } else {
                        // Tek tuval: mozaik satir sayisi moddan gelir (FOUR 2, FRONT_REAR 1).
                        glPath = engine.startRecording(new CameraGlEngine.RecordConfig(surfaces,
                                recWidth, recHeight, separateMode, recCams, CAM_SUFFIX, overlayProvider,
                                recMode.rows()));
                    }
                } catch (Exception e) {
                    if (forceCpu) Log.i(TAG, e.getMessage());
                    else Log.w(TAG, "yuzey encoder kurulamadi", e);
                }
                if (!glPath) {
                    Log.w(TAG, "GL kayit yolu yok, CPU yoluna geciliyor");
                    releaseSinks(sinks);
                    sinks.clear();
                    for (File f : files) {
                        sinks.add(createSink(f, false, null));
                    }
                }
            }
            String activeCodec = !sinks.isEmpty() && sinks.get(0).codec != null
                    ? sinks.get(0).codec.getName() : (hwCodecName != null ? hwCodecName : "unknown");
            String startedLine = "kayit basladi (" + (glPath ? "GL yuzey" : "CPU") + ", "
                    + recWidth + "x" + recHeight + ", " + (bitrateFor(recWidth, recHeight) / 1000) + " kbps, "
                    + "codec=" + activeCodec + ", zeroCopy=" + engine.isZeroCopyActive()
                    + (separateMode
                    ? ", ayri " + java.util.Arrays.toString(recCams)
                    : ", mozaik " + recMode) + ")";
            Log.i(TAG, startedLine);
            note(startedLine);
            if (listener != null) {
                mainHandler.post(() -> listener.onStarted(startedFile));
            }
            if (glPath) {
                runSurfaceLoop(sinks);
                if (abortedByZeroCopyLoss) {
                    throw new IllegalStateException("Zero-Copy akisi kesildi; Ultra/Ultra+ kayit durduruldu");
                }
            } else {
                runBufferLoop(sinks);
            }
        } catch (Exception e) {
            Log.w(TAG, "kayit hata", e);
            recording = false; // or. USB cikarildi: yazma hatasi kaydi bitirir
            if (!stopping) {
                note("hata " + e.getClass().getSimpleName() + ": " + e.getMessage());
                postError(listener, "Kayit hatasi: " + e.getMessage());
            }
        } finally {
            if (glPath) {
                engine.stopRecording();
            }
            int started = 0;
            for (Sink sink : sinks) {
                if (sink.muxerStarted) started++;
            }
            releaseSinks(sinks);
            note("bitti baslayan=" + started + "/" + sinks.size() + ", yazilan=" + totalWrittenBytes + " bayt, motor="
                    + (engine.isEngineAlive() ? "canli" : "kapali") + ", " + engine.recordFaultSummary());
            hub.clearDemand(HUB_TAG);
            hub.release(HUB_TAG);
            if (worker == Thread.currentThread()) {
                recording = false;
                worker = null;
            }
        }
    }

    private Sink createSink(File file, boolean surfaceInput, String requiredCodecName) throws Exception {
        Sink sink = new Sink();
        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, recWidth, recHeight);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, surfaceInput
                ? MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                : MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar);
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrateFor(recWidth, recHeight));
        format.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        try {
            sink.codec = requiredCodecName != null
                    ? MediaCodec.createByCodecName(requiredCodecName)
                    : MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            sink.codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            if (surfaceInput) {
                sink.inputSurface = sink.codec.createInputSurface();
            } else {
                sink.frame = ByteBuffer.allocateDirect(recWidth * recHeight * 3 / 2);
            }
            sink.codec.start();
            sink.file = file;
            sink.muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        } catch (Exception e) {
            releaseSink(sink);
            throw e;
        }
        return sink;
    }

    private static void releaseSinks(List<Sink> sinks) {
        for (Sink sink : sinks) {
            // Muxer hic baslamadiysa dosya bostur (kodlayicidan kare gelmedi): 0 baytlik klip birakma.
            File file = sink.file;
            boolean muxerCreated = sink.muxer != null;
            boolean muxerStarted = sink.muxerStarted;
            releaseSink(sink);
            if (file != null && isEmptyUnstartedClip(muxerStarted, muxerCreated, file.length())) {
                file.delete();
            }
        }
    }

    /** Baslamamis (0 bayt) klip silinsin mi: yalniz muxer kurulup hic baslamamis ve dosya hala bossa. */
    static boolean isEmptyUnstartedClip(boolean muxerStarted, boolean muxerCreated, long lengthBytes) {
        return !muxerStarted && muxerCreated && lengthBytes == 0;
    }

    private static void releaseSink(Sink sink) {
        try {
            if (sink.codec != null) {
                sink.codec.stop();
            }
        } catch (Exception ignored) {
        }
        try {
            if (sink.codec != null) {
                sink.codec.release();
            }
        } catch (Exception ignored) {
        }
        sink.codec = null;
        if (sink.inputSurface != null) {
            sink.inputSurface.release();
            sink.inputSurface = null;
        }
        try {
            if (sink.muxer != null) {
                if (sink.muxerStarted) sink.muxer.stop();
                sink.muxer.release();
            }
        } catch (Exception ignored) {
        }
        sink.muxer = null;
        sink.muxerStarted = false;
    }

    /** Bir sink'in hazir cikislarini muxer'a bosaltir. true: EOS tamamlandi. */
    private boolean drainSink(Sink sink, MediaCodec.BufferInfo info, long timeoutUs) {
        int outIdx = sink.codec.dequeueOutputBuffer(info, timeoutUs);
        if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            sink.outFormat = sink.codec.getOutputFormat();
            if (!sink.muxerStarted) {
                sink.trackIndex = sink.muxer.addTrack(sink.outFormat);
                sink.muxer.start();
                sink.muxerStarted = true;
            }
        } else if (outIdx >= 0) {
            ByteBuffer out = sink.codec.getOutputBuffer(outIdx);
            boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
            boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
            if (sink.pendingFile != null && key && !config && info.size > 0 && sink.outFormat != null) {
                switchMuxer(sink);
            }
            if (out != null && info.size > 0 && sink.muxerStarted && !config) {
                if (sink.ptsBaseUs < 0) {
                    sink.ptsBaseUs = info.presentationTimeUs;
                }
                info.presentationTimeUs = Math.max(0, info.presentationTimeUs - sink.ptsBaseUs);
                out.position(info.offset);
                out.limit(info.offset + info.size);
                sink.muxer.writeSampleData(sink.trackIndex, out, info);
                totalWrittenBytes += info.size;
            }
            sink.codec.releaseOutputBuffer(outIdx, false);
            return (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
        }
        return false;
    }

    /** Segment suresi dolduysa tum encoder'lardan anahtar kare ister; gecis drainSink'te olur. */
    private void maybeStartRotation(List<Sink> sinks) {
        if (segmentMs <= 0 || rotationsPending > 0
                || SystemClock.elapsedRealtime() - segmentStartMs < segmentMs) {
            return;
        }
        segmentStartMs = SystemClock.elapsedRealtime();
        List<File> next = buildFiles(new Date());
        pendingFiles = next;
        rotationsPending = sinks.size();
        android.os.Bundle sync = new android.os.Bundle();
        sync.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
        for (int i = 0; i < sinks.size(); i++) {
            Sink sink = sinks.get(i);
            sink.pendingFile = next.get(i);
            try {
                sink.codec.setParameters(sync);
            } catch (Exception ignored) {
                // Istek desteklenmezse periyodik anahtar kare (2 sn) bekleyecegiz.
            }
        }
    }

    private void switchMuxer(Sink sink) {
        File next = sink.pendingFile;
        sink.pendingFile = null;
        File closed = sink.file;
        try {
            if (sink.muxerStarted) sink.muxer.stop();
        } catch (Exception e) {
            Log.w(TAG, "segment kapatilamadi: " + closed, e);
        }
        try {
            sink.muxer.release();
        } catch (Exception ignored) {
        }
        sink.muxer = null;
        sink.muxerStarted = false;
        try {
            sink.muxer = new MediaMuxer(next.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Yeni klip acilamadi: " + next.getName(), e);
        }
        sink.file = next;
        sink.trackIndex = sink.muxer.addTrack(sink.outFormat);
        sink.muxer.start();
        sink.muxerStarted = true;
        sink.ptsBaseUs = -1;
        if (--rotationsPending <= 0) {
            List<File> files = pendingFiles;
            pendingFiles = null;
            if (files != null) {
                synchronized (outFiles) {
                    outFiles.clear();
                    outFiles.addAll(files);
                }
                outFile = files.get(0);
            }
        }
    }

    /** GL yolu: motor yuzeylere cizer, burada sadece cikis muxer'a yazilir. */
    private void runSurfaceLoop(List<Sink> sinks) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long timeoutUs = sinks.size() > 1 ? 2_500 : 10_000;
        long firstOutputDeadline = SystemClock.uptimeMillis() + FIRST_OUTPUT_TIMEOUT_MS;
        while (recording) {
            maybeStartRotation(sinks);
            for (Sink sink : sinks) {
                drainSink(sink, info, timeoutUs);
            }
            checkFirstOutput(sinks, firstOutputDeadline, "GL yuzey");
        }
        // Yeni kare yazilmasin, sonra EOS
        engine.stopRecording();
        for (Sink sink : sinks) {
            try {
                sink.codec.signalEndOfInputStream();
                sink.eosQueued = true;
            } catch (Exception e) {
                sink.eosDone = true;
            }
        }
        drainUntilEos(sinks, info);
    }

    /**
     * Kamera basina kopya talebi: ayri kayit kaynagin yarisindan yuksekse tam kare,
     * degilse yarim. Kamera yeniden acilinca geometri degisebilir; yalnizca degiseni gonderir.
     */
    private void updateCopyDemand(int[] last) {
        for (int cam = 0; cam < CameraHub.CAM_COUNT; cam++) {
            int mode = RecMode.recordCopyMode(contains(recCams, cam), separateMode,
                    recHeight, hub.getFrameHeight(cam), recMode.rows());
            if (last[cam] != mode) {
                hub.setDemand(HUB_TAG, cam, mode, false);
                last[cam] = mode;
            }
        }
    }

    /** CPU yolu: hub karelerini native olarak I420'ye cevirip codec giris buffer'ina yazar. */
    private void runBufferLoop(List<Sink> sinks) {
        final int[] copyModes = new int[CameraHub.CAM_COUNT];
        updateCopyDemand(copyModes);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        final int frameBytes = recWidth * recHeight * 3 / 2;
        final int[] inIdx = new int[sinks.size()];
        final ByteBuffer[] targets = new ByteBuffer[sinks.size()];
        String[] lines = null;
        long lastOverlayMs = 0;
        long frameIndex = 0;
        long nextFrameUs = System.nanoTime() / 1000;
        long firstOutputDeadline = SystemClock.uptimeMillis() + FIRST_OUTPUT_TIMEOUT_MS;
        while (recording) {
            long nowUs = System.nanoTime() / 1000;
            if (nowUs >= nextFrameUs) {
                long nowMs = SystemClock.uptimeMillis();
                if (nowMs - lastOverlayMs >= OVERLAY_REFRESH_MS) {
                    lastOverlayMs = nowMs;
                    OverlayProvider op = overlayProvider;
                    try {
                        lines = op != null ? op.getLines() : null;
                    } catch (Throwable ignored) {
                        lines = null;
                    }
                }
                final String line1 = lines != null && lines.length > 0 ? lines[0] : null;
                final String line2 = lines != null && lines.length > 1 ? lines[1] : null;
                // Giris buffer'lari kilit disinda alinir; hub kilidi yalnizca donusum suresince tutulur.
                for (int i = 0; i < sinks.size(); i++) {
                    Sink sink = sinks.get(i);
                    inIdx[i] = sink.codec.dequeueInputBuffer(10_000);
                    targets[i] = null;
                    if (inIdx[i] >= 0) {
                        ByteBuffer in = sink.codec.getInputBuffer(inIdx[i]);
                        if (in != null) {
                            in.clear();
                            targets[i] = in.isDirect() && in.capacity() >= frameBytes ? in : sink.frame;
                        }
                    }
                }
                updateCopyDemand(copyModes);
                hub.readFrames((frames, widths, heights) -> {
                    if (separateMode) {
                        for (int i = 0; i < targets.length; i++) {
                            if (targets[i] == null) continue;
                            int c = recCams[i];
                            HabNative.convertSingle(frames[c], widths[c], heights[c], targets[i],
                                    recWidth, recHeight, CAM_SUFFIX[c], line1, line2);
                        }
                    } else if (targets[0] != null) {
                        HabNative.composeMosaic(frames, widths, heights, targets[0],
                                recWidth, recHeight, line1, line2, recMode == RecMode.FRONT_REAR);
                    }
                });
                long ptsUs = frameIndex * 1_000_000L / FPS;
                for (int i = 0; i < sinks.size(); i++) {
                    if (inIdx[i] < 0) continue;
                    Sink sink = sinks.get(i);
                    ByteBuffer in = sink.codec.getInputBuffer(inIdx[i]);
                    int size = 0;
                    if (in != null && targets[i] != null) {
                        if (targets[i] == sink.frame) {
                            in.clear();
                            ByteBuffer src = sink.frame.duplicate();
                            src.position(0);
                            src.limit(Math.min(in.capacity(), frameBytes));
                            in.put(src);
                        }
                        size = Math.min(in.capacity(), frameBytes);
                    }
                    sink.codec.queueInputBuffer(inIdx[i], 0, size, ptsUs, 0);
                }
                frameIndex++;
                nextFrameUs += 1_000_000L / FPS;
                if (nextFrameUs < nowUs - 1_000_000L) {
                    nextFrameUs = nowUs; // cok geri kaldik, tempo sifirla
                }
            }
            maybeStartRotation(sinks);
            for (Sink sink : sinks) {
                drainSink(sink, info, sinks.size() > 1 ? 2_000 : 10_000);
            }
            checkFirstOutput(sinks, firstOutputDeadline, "CPU");
        }
        hub.clearDemand(HUB_TAG);
        if (frameIndex == 0) {
            return; // hic kare yok, EOS cikisi beklenmez
        }
        long ptsUs = frameIndex * 1_000_000L / FPS;
        long deadline = SystemClock.uptimeMillis() + EOS_TIMEOUT_MS;
        while (SystemClock.uptimeMillis() < deadline) {
            boolean allQueued = true;
            for (Sink sink : sinks) {
                if (sink.eosQueued) continue;
                int idx = sink.codec.dequeueInputBuffer(50_000);
                if (idx >= 0) {
                    sink.codec.queueInputBuffer(idx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    sink.eosQueued = true;
                } else {
                    allQueued = false;
                }
                drainSink(sink, info, 2_000);
            }
            if (allQueued) break;
        }
        drainUntilEos(sinks, info);
    }

    private void drainUntilEos(List<Sink> sinks, MediaCodec.BufferInfo info) {
        long deadline = SystemClock.uptimeMillis() + EOS_TIMEOUT_MS;
        while (SystemClock.uptimeMillis() < deadline) {
            boolean all = true;
            for (Sink sink : sinks) {
                if (sink.eosDone || !sink.eosQueued) continue;
                if (drainSink(sink, info, 10_000)) {
                    sink.eosDone = true;
                } else {
                    all = false;
                }
            }
            if (all) return;
        }
        Log.w(TAG, "EOS zaman asimi; dosyalar mevcut haliyle kapatiliyor");
    }

    /**
     * Ilk cikti denetimi: sure dolmus ve hicbir muxer baslamamissa (kodlayici kare vermedi) kaydi nedeniyle
     * bitirir; "kayit suruyor" gorunup 0 baytlik dosya kalmasin.
     */
    private void checkFirstOutput(List<Sink> sinks, long deadlineMs, String path) {
        if (SystemClock.uptimeMillis() < deadlineMs) {
            return;
        }
        for (Sink sink : sinks) {
            if (sink.muxerStarted) return;
        }
        Sink s0 = sinks.isEmpty() ? null : sinks.get(0);
        throw new IllegalStateException("Kodlayicidan " + (FIRST_OUTPUT_TIMEOUT_MS / 1000)
                + " sn icinde kare gelmedi (" + path + ", codec="
                + (s0 != null && s0.codec != null ? s0.codec.getName() : "-")
                + ", zeroCopy=" + engine.isZeroCopyActive()
                + ", motor=" + (engine.isEngineAlive() ? "canli" : "kapali")
                + ", " + engine.recordFaultSummary() + ")");
    }

    /** Olayi kalici gunluge (DiagJournal) ve USB kayitlarinda bellekteki gunluk dosyasina yazirir; firlatmaz. */
    private void note(String msg) {
        try {
            com.mapcontrol.util.DiagJournal.event("kamera", msg);
        } catch (Throwable ignored) {
        }
        final File dir = outDir;
        if (!sessionLog || dir == null) {
            return;
        }
        final String line = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())
                + " " + msg.replace('\n', ' ');
        try {
            logExec.execute(() -> appendUsbLog(dir, line));
        } catch (Throwable ignored) {
        }
    }

    private static void appendUsbLog(File dir, String line) {
        try {
            File f = new File(dir, USB_LOG_NAME);
            if (f.length() > USB_LOG_MAX_BYTES) {
                f.delete(); // sinir asildi: gecmis feda, gunlugun surekli yazilmasi onemli
            }
            try (FileOutputStream out = new FileOutputStream(f, true)) {
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException | RuntimeException ignored) {
            // gunluk kaydin kendisini bozamaz
        }
    }

    private void postError(Listener listener, String msg) {
        if (listener != null) {
            mainHandler.post(() -> listener.onError(msg));
        }
    }
}
