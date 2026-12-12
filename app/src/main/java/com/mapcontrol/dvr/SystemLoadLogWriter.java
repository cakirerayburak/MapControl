// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): SystemLoadLogWriter tum sistem yuku
// gunlugu eklendi (sistem-gunlugu.txt + .1..4; dosya basina 5 MB, en fazla 5 dosya). Kayit basinda
// KAYNAK yetenek satiri, ~120 sn'de bir SISTEM ornegi (dvr-record dongusunden requestSample ile,
// zamanlayici yok), kayit durdugunda SON ozeti yazar. Tum okuma/yazma bu gunluge verilen tek iplikli
// executor'dadir (kayit hattindan yalniz O(1) requestSample/close gelir); hedef ornek suresi 50 ms
// civaridir ve her satirin olcum maliyeti (olcumMs/dosya/kuyrukMs) satira yazilir.
// Hicbir Android sinifi kullanmaz (JVM testi gecici klasorle ve kokler enjekte edilerek calisir);
// Android'in verdigi az sayida deger (PSS, yerel yigit, ...) AndroidValues arayuzuyle girer.
// Okunamayan her kaynak "erisilemedi" ya da "yok" yazar (tahmin yok); tabanda okunamayan kaynak her
// ornekte degil her 10. ornekte yeniden denenir. 3 art arda hatada oturum icin kapanir ve tek satir
// onDisable bildirir; kayit surer. Ilk gunlugun (RecDiagLogWriter) bicimi ve davranisi degistirilmez.
// 2026-12-12 denetim duzeltmeleri: termal bolgeler tek kokten okunur (ayna koke bakilmaz), bolge
// adlari sayisal siralanir, eksi sicaklar da yazilir; kaynakSurecStat diger surecleri anlatir;
// ornekte okunan kaynak "ok" durumunu geri kazanir; yazma suresi oncekiYazmaMs/yazmaToplamMs ile
// olculur; CPU yuzdesi mesgul/toplam farkidir (100 = tum cekirdekler dolu); bosluk ayristirma
// regex'siz elle taranir; okuma tamponlari yeniden kullanilir; kendi iplik adi stat'tan okunur.
// 2026-12-12 ikinci tur: surec/iplik yuzdeleri TEK cekirdek kapasitesine gore (islemCpu ile ayni
// tanim, boylece kendi islemimiz ust-8'de de islemCpu'dakiyle ayni sayiyi gosterir); taban zamani
// dvr-log tarafinda tazelenir (ilk aralik uzumu yanlis olmaz); surecOkunan KAYNAK ve SISTEM'de ayni
// anlamda; bosSure yedegi yalniz bir onceki ornege ait taze degerle hesaplanir (eski tabanla
// hesaplandiginda kapaya vuran yanlis deger engellendi); termal yoklamasi ornegin okuyucusuyla
// ayni kok secimini kullanir (ilk kok listelenemese bile siradaki kok denenir).
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
// Bu dosya Apache License 2.0 kosullarina uygun olarak dagitilir; tam metin kok dizindeki LICENSE dosyasindadir.
package com.mapcontrol.dvr;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Tum sistem yuku gunlugu: kayit klasorunde {@link CameraRecorder#SYS_LOG_NAME} (guncel) ve
 * sistem-gunlugu.1..4.txt (eski); dosya basina 5 MB, toplam en fazla 5 dosya, donusum en eskiyi siler.
 * Ilk kayitta (kayit-gunlugu.txt) oldugu gibi yalnizca bu sinifa verilen tek iplikli executor'da dosya
 * I/O yapilir; kayit/GL/hub iplikleri yalniz {@link #requestSample(long)} ve {@link #close()} cagirir.
 *
 * Satir bicimi ilk gunlukle ayni kuralla: "yyyy-MM-dd HH:mm:ss.SSS KIND t=<sn> anahtar=deger ..."
 * (ASCII, degerlerde bosluk yok). KIND: KAYNAK (oturum basi statik bilgi + kaynak yetenekleri),
 * SISTEM (aralik ornegi) ve SON (kapanista oturum ozeti; donusumde ROTATE). Sureler duragan saatten
 * (monoClock: Android'de SystemClock.uptimeMillis), tarih damgasi duvar saatinden (wallClock) gelir.
 *
 * Yuzde tanimlari: tum sistem CPU yuzdeleri (procstat, bosSure/surecler yedekleri) tum cekirdek
 * kapasitesine gore, yani mesgul fark / toplam fark x 100'dur (100 = tum cekirdekler dolu); tum
 * surec ve iplik yuzdeleri (ust-8, cekirdek/diger gruplari, islemCpu, iplik) ise TEK cekirdek
 * kapasitesine gore olur (100'u asabilir); boylece kendi islemimiz ust-8 listesinde de islemCpu'da
 * da ayni sayiyi gosterir.
 * Kaynaklardan okunamayan/olunamayan her deger "erisilemedi" ya da "yok" olarak yazilir; hicbir
 * deger tahmin edilmez.
 *
 * Olcum maliyeti anahtarlari: olcumMs yalniz okuma + bicimleme suresidir (USB'ye ekleme HARIC);
 * ekleme suresi oncekiYazmaMs ile bir sonraki SISTEM satirina yazilir (ilk ornekte yok) ve
 * yazmaToplamMs/maxYazmaMs SON ozetinde verilir; SON ve KAYNAK satirlarinin kendi eklemeleri bu
 * toplamlara girmez (oncekiYazmaMs ilk ornekten itibaren tutulur). dosya= sayaci butun okumalari
 * sayar: buyuk/kucuk dosya okumalari ve her dizin listesi.
 */
final class SystemLoadLogWriter {
    static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
    static final int KEEP_FILES = 5; // guncel + 4 eski
    /** Orneklemeye arasi (aracta "2 dakikada bir"); daha sik istek yine de bu araliktan sik yazmaz. */
    static final long SAMPLE_PERIOD_MS = 120_000;
    /** Iki ornek arasi asgari sure: yurutucu tikismasinda hemen gelen ikinci ornek tamamen atlanir. */
    static final long SKIP_SAMPLE_MS = 60_000;
    /** Zorunlu kapanis ornegi icin asgari aralik: daha kisaysa yalniz SON yazilir. */
    static final long MIN_FINAL_MS = 10_000;
    static final int ANDROID_TICKS_PER_SEC = 100;
    static final int ANDROID_PAGE_BYTES = 4096;
    /** Cekirdek dosyalarindan okunan en fazla bayt (proc/stat, meminfo, time_in_state icin yeterli). */
    static final int READ_CAP_BYTES = 8192;
    /** Surec/iplik stat dosyalari bir kac yuz bayttir; bunlar icin kucuk tampon (yeniden kullanilir). */
    static final int SMALL_READ_BYTES = 1024;
    /** Bir ornekte islenecek en fazla /proc girisi (surec listesi ust siniri). */
    static final int MAX_PROC_ENTRIES = 4000;
    /** Kendi ipliklerimizde taranacak en fazla task girisi (sicak iplikler liste basinda kaybolmasin). */
    static final int MAX_TASK_SCANS = 1024;
    /** Satirda yazilacak en yuksek surec / kendi iplik / cpufreq politika / cekirdek yuzdesi sayisi. */
    static final int MAX_TOP = 8;
    static final int MAX_OWN_THREADS = 6;
    static final int MAX_POLICIES = 8;
    static final int MAX_CORE_LINES = 16;
    /** Okunacak en fazla termal bolge (gercek cihazlarda onlarca bolge olabilir) ve yazilacak en sikalar. */
    static final int MAX_ZONE_READS = 128;
    static final int MAX_ZONE_LINES = 4;
    /** Sicaklik okumasinin "okunamadi" isareti: eksi degerler (-3500 mC) gecerlidir. */
    static final long TEMP_YOK = Long.MIN_VALUE;
    static final int FORMAT_VERSION = 2;
    private static final String ERISILEMEDI = "erisilemedi";
    private static final String YOK = "yok";
    private static final String LOG_NAME = CameraRecorder.SYS_LOG_NAME;

    // Kaynak dizinleri: tabanda bir kez denenir, basarisizlar yalniz her 10. ornekte yeniden denenir.
    static final int SRC_PROCSTAT = 0, SRC_UPTIME = 1, SRC_LOADAVG = 2, SRC_PSI_CPU = 3,
            SRC_PSI_MEM = 4, SRC_PSI_IO = 5, SRC_PROC = 6, SRC_CPUFREQ = 7, SRC_THERMAL = 8,
            SRC_GPU = 9, SRC_MEMINFO = 10, SRC_SELFIO = 11, SRC_COUNT = 12;
    static final int RD_OK = 0, RD_MISSING = 1, RD_DENIED = 2, RD_ERROR = 3;

    /**
     * Android'in sagladigi, proc/sys'ten okunamayan degerler. Varsayilanlar "olculmedi" demektir
     * (-1); JVM testleri varsayilanla, istenirse ezerek calisir. Kayitci sinifinda Context olmadigi
     * icin uretimde yalniz statik Debug cagrilari ve surum metni dolar; bellek yerine /proc/meminfo,
     * sicaklik yerine termal bolgeler okunur.
     */
    interface AndroidValues {
        /** Kendi surecinin PSS'si (bayt, Debug.getPss); olculmediyse -1. */
        default long pssBytes() {
            return -1;
        }

        /** Yerel yigita ayrilan baytlar (Debug.getNativeHeapAllocatedSize); olculmediyse -1. */
        default long nativeHeapBytes() {
            return -1;
        }

        /** Kisa surum metni (Android'de Build.VERSION.RELEASE + SDK); bos olabilir. */
        default String androidVersion() {
            return System.getProperty("os.version", "");
        }
    }

    /** /proc/stat "cpu" satirlarindan bir ornek: mesgul/toplam tikler ve cekirdek basina degerler. */
    static final class CpuSnap {
        final long busy;
        /** user+nice+system+idle+iowait+irq+softirq+steal (guest HARIC: Linux onu user'a katmistir). */
        final long total;
        final long idle; // idle + iowait (RecDiagLogWriter.parseCpuTimes ile ayni tanim)
        final long iowait;
        final long irq;
        final long softirq;
        /** Cekirdek satirlari (cpuN) okunamadiysa null. */
        final long[] coreBusy;
        final long[] coreTotal;

        CpuSnap(long busy, long total, long idle, long iowait, long irq, long softirq,
                long[] coreBusy, long[] coreTotal) {
            this.busy = busy;
            this.total = total;
            this.idle = idle;
            this.iowait = iowait;
            this.irq = irq;
            this.softirq = softirq;
            this.coreBusy = coreBusy;
            this.coreTotal = coreTotal;
        }
    }

    /** Bir surecin stat ozeti: pid, ad (parantez ici), ppid ve harcanan tikler. */
    static final class ProcStat {
        final long pid;
        final String comm;
        final long ppid;
        final long utime;
        final long stime;

        ProcStat(long pid, String comm, long ppid, long utime, long stime) {
            this.pid = pid;
            this.comm = comm;
            this.ppid = ppid;
            this.utime = utime;
            this.stime = stime;
        }
    }

    /** /proc listesindeki bir surecin ozeti; cekirdek isi: ppid == 2 ya da pid == 2 (kthreadd soyu). */
    static final class ProcSnap {
        final String name;
        final boolean kernel;
        final long ticks;

        ProcSnap(String name, boolean kernel, long ticks) {
            this.name = name;
            this.kernel = kernel;
            this.ticks = ticks;
        }
    }

    /** cpufreq stats/time_in_state ozeti: frekans (kHz) ve o frekansta gecen sure (tik) dizileri. */
    static final class TisSnap {
        final String policy;
        final long[] freq;
        final long[] time;

        TisSnap(String policy, long[] freq, long[] time) {
            this.policy = policy;
            this.freq = freq;
            this.time = time;
        }
    }

    /** Gecici siralama kaydi: ad ve tik farki (ust-8 secimi). */
    private static final class TopEntry {
        final String name;
        final long delta;

        TopEntry(String name, long delta) {
            this.name = name;
            this.delta = delta;
        }
    }

    private final File dir;
    private final Executor exec;
    private final long sessionStartMs;
    private final LongSupplier monoClock;
    private final LongSupplier wallClock;
    private final long maxFileBytes;
    private final int ticksPerSec;
    private final int pageSize;
    private final AndroidValues av;
    private final Consumer<String> onDisable;

    /** Kokler testlerde gecici agaca yonlendirilir; masaustunde gercek /proc ve /sys ile de calisir. */
    String procRoot = "/proc";
    String sysRoot = "/sys";

    private final Object schedLock = new Object();
    private long lastRequestMs;  // schedLock: son kuyruklanan ornek zamani (taban: oturum basi)
    private boolean taskPending; // schedLock: kuyrukta calismamis ornek gorevi var (tek gorev kisiti)
    private boolean closed;      // schedLock: close() bir kez isler
    private volatile boolean disabled;
    private volatile String streamFormat; // setStreamFormat (kayit ipligi) -> okuma (dvr-log)

    // ---------- Asagidaki durum yalniz dvr-log executor'unda degisir (tamponlar dahil) ----------
    private boolean headerPending;
    private int failStreak;
    private long lastSnapMs = -1; // son ornek/taban BASLANGIC zamani (aralik bundan hesaplanir)
    private int sampleCount;      // yazilan SISTEM ornek sayisi (kapanis ornegi dahil)
    private final boolean[] srcOk = new boolean[SRC_COUNT];
    private int filesRead;        // son ornekte okunan dosya + listelenen dizin sayisi
    private int procVisible = -1; // son surec numaralandirmasinin sayilari
    private int procRead = -1;    // stat'i okunan toplam surec
    private int procReadOther = 0; // stat'i okunan DIGER surecler (kendi pid'imiz haric)
    private int ownPid = -1;
    private int coreCount = -1;   // bir kez bulunur: cpuN satirlari -> cpuN dizinleri -> JVM

    // Okuma tamponlari: butun okumalar tek iplikli dvr-log'da oldugu icin kilit gerekmez.
    private final byte[] bigBuf = new byte[READ_CAP_BYTES];
    private final byte[] smallBuf = new byte[SMALL_READ_BYTES];
    private long lastAppendDurationMs = -1; // son writeLines suresi (writeLines doldurur)

    // son snapshot degerleri (okunamayanlar -1 / null kalir)
    private CpuSnap lastCpu;
    private long lastUptimeIdleMs = -1;
    private final long[] lastPsi = new long[6]; // cpu/mem/io some+full toplamlari (us)
    private final HashMap<String, ProcSnap> lastProcs = new HashMap<>();
    private long lastSelfTotal = -1;
    private long lastSelfU = -1;
    private long lastSelfS = -1;
    private final HashMap<String, Long> lastThreads = new HashMap<>();
    private final ArrayList<TisSnap> lastTis = new ArrayList<>();
    private long lastGpuBusy = -1;
    private long lastGpuTotal = -1;
    private long lastIoRead = -1;
    private long lastIoWrite = -1;

    // oturum toplamlari (SON/ROTATE satiri)
    private double sumSysPctSec;
    private double sumOwnPctSec;
    private double sumSec;        // sistem yuzdesinin bilindigi araliklarin toplami
    private double sumOwnSec;     // islemCpu'nun bilindigi araliklarin toplami (ayri payda: sistem ortalamasindan farkli)
    private double maxSysPct = -1;
    private double maxOwnPct = -1;
    private long maxSampleMs;
    private long totalSampleMs;
    private int failedSamples;
    private long prevWriteMs = -1;  // onceki SISTEM/SON ekleme suresi (ilk ornekte yok)
    private long sumWriteMs;        // ornek zamanindaki tum eklemeler (SON'un kendisi haric)
    private long maxWriteMs;
    private String firstErrorTxt;   // ilk hatanin "Sinif: mesaj" metni (kapatma nedeni)

    SystemLoadLogWriter(File dir, Executor exec, long sessionStartMs, LongSupplier monoClock,
                        LongSupplier wallClock, AndroidValues android, Consumer<String> onDisable) {
        this(dir, exec, sessionStartMs, monoClock, wallClock, MAX_FILE_BYTES,
                ANDROID_TICKS_PER_SEC, ANDROID_PAGE_BYTES, android, onDisable);
    }

    SystemLoadLogWriter(File dir, Executor exec, long sessionStartMs, LongSupplier monoClock,
                        LongSupplier wallClock, long maxFileBytes, int ticksPerSec, int pageSize,
                        AndroidValues android, Consumer<String> onDisable) {
        this.dir = dir;
        this.exec = exec;
        this.sessionStartMs = sessionStartMs;
        this.monoClock = monoClock != null ? monoClock : System::currentTimeMillis;
        this.wallClock = wallClock != null ? wallClock : System::currentTimeMillis;
        this.maxFileBytes = maxFileBytes;
        this.ticksPerSec = ticksPerSec;
        this.pageSize = pageSize;
        this.av = android != null ? android : new AndroidValues() {
        };
        this.onDisable = onDisable;
        synchronized (schedLock) {
            lastRequestMs = sessionStartMs; // taban okuma oturum basinda; ilk istek +120 sn'de
        }
        try {
            long nowMs = this.monoClock.getAsLong();
            exec.execute(() -> baseline(nowMs));
        } catch (Throwable ignored) {
        }
    }

    boolean isDisabled() {
        return disabled;
    }

    /**
     * Kayit dongusunden (dvr-record) cagrilir: O(1) denetim; son istekten bu yana 120 sn gectiyse ve
     * kuyrukta calismamis bir ornek yoksa tek gorev kuyruklar. Firlatmaz; kayit hattini bekletmez.
     */
    void requestSample(long nowMs) {
        if (disabled) return;
        synchronized (schedLock) {
            if (disabled || closed || taskPending) return;
            if (nowMs - lastRequestMs < SAMPLE_PERIOD_MS) return;
            lastRequestMs = nowMs;
            taskPending = true;
        }
        try {
            exec.execute(() -> {
                synchronized (schedLock) {
                    taskPending = false;
                }
                runSample(nowMs, false);
            });
        } catch (Throwable t) {
            synchronized (schedLock) {
                taskPending = false; // kuyruklanamadi; sonraki istekte yine denenir
            }
        }
    }

    /** Kayit hattindan: muxer'in cikis bicimi (bicim= anahtari); yalniz ilk deger tutulur. */
    void setStreamFormat(String desc) {
        if (desc == null) return;
        String s = RecDiagnostics.sanitize(desc);
        if (streamFormat == null) {
            streamFormat = s;
        }
    }

    /** Kayit durdugunda: son kismi aralik ornegi + SON ozeti kuyruklanir. Ikinci cagri islemez. */
    void close() {
        synchronized (schedLock) {
            if (closed || disabled) return;
            closed = true;
        }
        final long nowMs;
        try {
            nowMs = monoClock.getAsLong();
        } catch (Throwable t) {
            return;
        }
        try {
            exec.execute(() -> runSample(nowMs, true));
        } catch (Throwable ignored) {
        }
    }

    // ---------- dvr-log executor'u ----------

    /** Oturum basi: taban snapshot alinir, kaynaklar denenir ve KAYNAK satiri yazilir. */
    private void baseline(long nowMs) {
        if (disabled) return;
        // saati yurutucu tarafinda tazele: dvr-log bir an mesgelse kurucudaki deger eskimistir ve
        // ilk aralik uzumu yanlis olur; saat okunamazsa kurucudaki deger kullanilir
        long t0 = nowMs;
        try {
            t0 = monoClock.getAsLong();
        } catch (Throwable ignored) {
        }
        boolean ok;
        try {
            takeBaseline(t0); // once sayaclar: KAYNAK yazimi basarisiz olsa da ilk ornek tam olsun
            ok = writeLines(Collections.singletonList(kaynakLine(t0)));
        } catch (Throwable t) {
            noteError(t);
            ok = false;
        }
        if (!ok) {
            noteFailure();
        }
    }

    private void runSample(long nowMs, boolean lastSample) {
        if (disabled) return;
        boolean ok = false;
        try {
            ok = sample(nowMs, lastSample);
        } catch (Throwable t) {
            noteError(t);
            ok = false;
        }
        if (ok) {
            failStreak = 0;
        } else {
            failedSamples++;
            noteFailure();
        }
    }

    private void noteFailure() {
        if (++failStreak >= 3) {
            disable();
        }
    }

    /** Ilk hatanin okunabilir metni; kapatma bildirimi bunu tasir. */
    private void noteError(Throwable t) {
        if (firstErrorTxt == null && t != null) {
            String m = t.getMessage();
            firstErrorTxt = RecDiagnostics.sanitize(t.getClass().getSimpleName()
                    + (m != null && !m.isEmpty() ? ": " + m : ""));
        }
    }

    private void disable() {
        if (disabled) return;
        disabled = true;
        if (onDisable != null) {
            try {
                onDisable.accept(firstErrorTxt != null ? firstErrorTxt : "girisCikisHatasi");
            } catch (Throwable ignored) {
            }
        }
    }

    /** Taban snapshot: tum kaynaklarin ilk degerleri okunur (farklar bundan hesaplanir). */
    private void takeBaseline(long nowMs) {
        lastSnapMs = nowMs;
        // once kendi stat'imiz: ownPid diger surecleri ayirt etmek icin gerekli
        ProcStat self = parseProcStat(readCap(procRoot + "/self/stat"));
        ownPid = self != null ? (int) self.pid : -1;
        lastSelfTotal = self != null ? self.utime + self.stime : -1;
        lastSelfU = self != null ? self.utime : -1;
        lastSelfS = self != null ? self.stime : -1;
        lastCpu = trySource(SRC_PROCSTAT) ? parseCpuStat(readCap(procRoot + "/stat")) : null;
        long[] up = trySource(SRC_UPTIME) ? parseUptimeMs(readCap(procRoot + "/uptime")) : null;
        lastUptimeIdleMs = up != null ? up[1] : -1;
        for (int i = 0; i < lastPsi.length; i++) {
            lastPsi[i] = -1;
        }
        takePsi(0, SRC_PSI_CPU, procRoot + "/pressure/cpu");
        takePsi(2, SRC_PSI_MEM, procRoot + "/pressure/memory");
        takePsi(4, SRC_PSI_IO, procRoot + "/pressure/io");
        HashMap<String, ProcSnap> procs = trySource(SRC_PROC) ? snapshotProcesses() : null;
        if (procs != null) {
            lastProcs.putAll(procs);
        }
        HashMap<String, Long> threads = readOwnThreadTicks(listFilesOf(new File(procRoot, "self/task")));
        if (threads != null) {
            lastThreads.putAll(threads);
        }
        lastTis.clear();
        if (trySource(SRC_CPUFREQ)) {
            // zaman-durum tabani: ilk ornek farki 120 sn sonraki ornekten alabilir
            for (File p : findPolicies()) {
                TisSnap tis = parseTimeInState(p.getName(), readCap(new File(p, "stats/time_in_state").getPath()));
                if (tis != null) {
                    lastTis.add(tis);
                }
            }
        }
        long[] gpu = trySource(SRC_GPU) ? readGpuBusy() : null;
        if (gpu != null) {
            lastGpuBusy = gpu[0];
            lastGpuTotal = gpu[1];
        }
        long[] io = trySource(SRC_SELFIO) ? parseSelfIo(readCap(procRoot + "/self/io")) : null;
        if (io != null) {
            lastIoRead = io[0];
            lastIoWrite = io[1];
        }
    }

    private void takePsi(int slot, int src, String path) {
        if (!trySource(src)) return;
        long[] tot = parsePsiTotal(readCap(path));
        if (tot != null) {
            markOk(src);
            lastPsi[slot] = tot[0];
            lastPsi[slot + 1] = tot[1];
        }
    }

    /** Kaynak tabanda basariliysa her ornekte; degilse yalniz her 10. ornekte yeniden denenir. */
    private boolean trySource(int src) {
        return srcOk[src] || sampleCount % 10 == 0;
    }

    /** Kaynagin bu okumasi basarili: tabandaki basarisizlik unutulur (basari yapiskanir). */
    private void markOk(int src) {
        srcOk[src] = true;
    }

    // ---------- SISTEM ornegi ----------

    /**
     * Bir SISTEM satiri: onceki snapshot ile farklardan yuzdeler, anlik degerler ve olcumun kendi
     * maliyeti tek satirda. lastSample ise SON ozeti de yazilir. true: satirlar yazildi (ya da
     * kural geregi hicbir sey yazilmadi).
     */
    private boolean sample(long nowMs, boolean lastSample) {
        long startMs = monoClock.getAsLong();
        long queueMs = startMs - nowMs;
        if (queueMs < 0) queueMs = 0;
        // aralik yurutucu tarafindaki baslangic saatinden hesaplanir (istek zamani degil)
        long elapsedMs = lastSnapMs < 0 ? -1 : startMs - lastSnapMs;
        if (!lastSample) {
            // yurutucu uzun sure tikistiysa hemen pesinden gelen ikinci ornek: satir ve sayac yok
            if (elapsedMs >= 0 && elapsedMs < SKIP_SAMPLE_MS) return true;
        } else {
            // cok kisa kapanis ya da hic ornek yok: kismi ornek yerine yalniz SON yazilir
            if (elapsedMs < MIN_FINAL_MS) {
                return writeLines(Collections.singletonList(sonLine(startMs)));
            }
        }
        filesRead = 0;
        lastSnapMs = startMs;
        StringBuilder sb = new StringBuilder(1408);
        sb.append(head(startMs, "SISTEM")).append(" aralik=");
        sb.append(elapsedMs > 0 ? one(elapsedMs / 1000.0) : YOK);
        sb.append(" bicim=").append(streamFormat != null ? streamFormat : YOK);

        // --- surec listesi: CPU yedek kaynagi ve ust-8 listesi ayni okumayi kullanir ---
        HashMap<String, ProcSnap> curProcs = null;
        if (trySource(SRC_PROC)) {
            curProcs = snapshotProcesses();
            if (curProcs != null) {
                markOk(SRC_PROC);
                // per-pid stat'larin cogu reddediliyorsa her ornekte ugrasma (10 ornekte bir yeniden deneme)
                if (procVisible > 8 && procReadOther * 4 < procVisible) {
                    srcOk[SRC_PROC] = false;
                }
            }
        }

        // --- /proc/uptime HER ornekte taze okunur (kaynak deneniyorsa): bosSure yedegi yalniz bu
        // araliga ait taze bir onceki degerle hesaplanir; eskimis taban degeri asla kullanilmaz.
        // Okunamayan ya da denenmeyen ornek sayaci -1'e ceker ki sonraki ornek "taze onceki yok"
        // desin, iki araliklik yanlis fark hesaplamasin ---
        long prevUptimeIdleMs = lastUptimeIdleMs;
        long[] upNow = trySource(SRC_UPTIME) ? parseUptimeMs(readCap(procRoot + "/uptime")) : null;
        if (upNow != null) {
            markOk(SRC_UPTIME);
            lastUptimeIdleMs = upNow[1];
        } else {
            lastUptimeIdleMs = -1;
        }

        // --- tum sistem CPU: /proc/stat mesgul/toplam -> /proc/uptime bos sure -> surecler toplami ---
        String kaynak = null;
        double sysPct = -1;
        double ioWaitPct = -1;
        double irqPct = -1;
        double softIrqPct = -1;
        double[] corePct = null;
        CpuSnap curCpu = null;
        if (trySource(SRC_PROCSTAT)) {
            curCpu = parseCpuStat(readCap(procRoot + "/stat"));
            if (curCpu != null) {
                markOk(SRC_PROCSTAT);
                if (lastCpu != null) {
                    // mesgul fark / toplam fark (ilk gunlukteki sistemCpu ile ayni tanim)
                    double p = pctOfTotal(lastCpu.total, curCpu.total, lastCpu.busy, curCpu.busy);
                    if (p >= 0) {
                        sysPct = p;
                        kaynak = "procStat";
                        ioWaitPct = pctOfTotal(lastCpu.total, curCpu.total, lastCpu.iowait, curCpu.iowait);
                        irqPct = pctOfTotal(lastCpu.total, curCpu.total, lastCpu.irq, curCpu.irq);
                        softIrqPct = pctOfTotal(lastCpu.total, curCpu.total, lastCpu.softirq, curCpu.softirq);
                        if (curCpu.coreBusy != null && lastCpu.coreBusy != null
                                && curCpu.coreBusy.length == lastCpu.coreBusy.length) {
                            int n = Math.min(curCpu.coreBusy.length, MAX_CORE_LINES);
                            corePct = new double[n];
                            for (int i = 0; i < n; i++) {
                                corePct[i] = pctOfTotal(lastCpu.coreTotal[i], curCpu.coreTotal[i],
                                        lastCpu.coreBusy[i], curCpu.coreBusy[i]);
                            }
                        }
                    }
                }
                lastCpu = curCpu; // sayaclar sifirlanmis olsa bile yeni taban; sonraki ornek toparlar
            }
        }
        int cekirdek = curCpu != null && curCpu.coreBusy != null
                ? curCpu.coreBusy.length : cores();
        if (sysPct < 0 && upNow != null && prevUptimeIdleMs >= 0) {
            // taze cift: onceki deger bir onceki ornekten, bugunku bu ornekten
            double p = busyFromIdleMs(prevUptimeIdleMs, upNow[1], elapsedMs, cekirdek);
            if (p >= 0) {
                sysPct = p;
                kaynak = "bosSure(yaklasik)";
            }
        }
        if (sysPct < 0 && curProcs != null && !lastProcs.isEmpty() && elapsedMs > 0) {
            // yakinlasik: gorunen sureclerin tik farklari toplami (cekirdek isi ve olcen olmayanlar eksik kalir)
            long sum = 0;
            for (Map.Entry<String, ProcSnap> e : curProcs.entrySet()) {
                ProcSnap prev = lastProcs.get(e.getKey());
                if (prev != null && e.getValue().ticks >= prev.ticks) {
                    sum += e.getValue().ticks - prev.ticks;
                }
            }
            sysPct = pctOfCapacity(0, sum, elapsedMs, cekirdek);
            if (sysPct >= 0) {
                kaynak = "surecler(yaklasik)";
            }
        }
        sb.append(" sistemCpu=").append(pctTxt(sysPct));
        sb.append(" sistemKaynak=").append(kaynak != null ? kaynak : ERISILEMEDI);
        sb.append(" iowait=").append(pctTxt(ioWaitPct));
        sb.append(" irq=").append(pctTxt(irqPct));
        sb.append(" softirq=").append(pctTxt(softIrqPct));
        if (corePct != null) {
            for (int i = 0; i < corePct.length; i++) {
                sb.append(" c").append(i).append('=').append(pctTxt(corePct[i]));
            }
            int extra = curCpu != null && curCpu.coreBusy != null
                    ? curCpu.coreBusy.length - corePct.length : 0;
            if (extra > 0) sb.append(" cArtan=").append(extra);
        } else {
            sb.append(" c=").append(ERISILEMEDI);
        }

        // --- yuk ortalamalari ---
        if (trySource(SRC_LOADAVG)) {
            double[] la = parseLoadavg(readCap(procRoot + "/loadavg"));
            if (la != null) {
                markOk(SRC_LOADAVG);
                sb.append(" yuk1=").append(two(la[0])).append(" yuk5=").append(two(la[1]))
                        .append(" yuk15=").append(two(la[2]));
            } else {
                sb.append(" yuk=").append(ERISILEMEDI);
            }
        } else {
            sb.append(" yuk=").append(ERISILEMEDI);
        }

        // --- baski bilgi (PSI): araliktaki some/full toplamlari farkindan yuzde ---
        appendPsi(sb, elapsedMs, SRC_PSI_CPU, "psiCpu", procRoot + "/pressure/cpu", 0);
        appendPsi(sb, elapsedMs, SRC_PSI_MEM, "psiMem", procRoot + "/pressure/memory", 2);
        appendPsi(sb, elapsedMs, SRC_PSI_IO, "psiIo", procRoot + "/pressure/io", 4);

        // --- cpufreq: politika basina anlik/azami frekans, sinirlama ve zaman-durum ortalamasi ---
        appendCpuFreq(sb);

        // --- sicaklik: en sicak bolgeler (tek kok; eksi sicaklar gecerli) ---
        boolean thermalTried = trySource(SRC_THERMAL);
        boolean hadTemp = false;
        if (thermalTried) {
            ArrayList<String[]> zones = readZonesInto(sb);
            hadTemp = zones != null && !zones.isEmpty();
            if (hadTemp) {
                markOk(SRC_THERMAL);
            }
        } else {
            // kaynagi bu ornekte denemedik (tabanda basarisizdi): okunmadigini yaz
            sb.append(" sicaklik=").append(ERISILEMEDI);
        }

        // --- bellek: /proc/meminfo ---
        appendMemory(sb);

        // --- surecler: ust-8, cekirdek islemleri tek satir, digerleri toplam ---
        appendProcesses(sb, curProcs, elapsedMs);
        if (curProcs != null) {
            lastProcs.clear();
            lastProcs.putAll(curProcs);
        }

        // --- kendi islemimiz: ilk gunlukteki islemCpu tanimi (% tek cekirdek) ---
        // /proc/self/task ornekte TAM BIR KEZ listelenir: dizi hem iplik sayisi hem
        // iplik stat taramasina gecer
        File[] taskDirs = listFilesOf(new File(procRoot, "self/task"));
        double ownPct = appendSelf(sb, elapsedMs, taskDirs);

        // --- GPU (Adreno kgsl): gpubusy farki, frekans, termal guc seviyesi ---
        appendGpu(sb, elapsedMs);

        // --- olcumun kendisinin maliyeti (okuma + bicimleme; USB ekleme haric) ---
        long endMs = monoClock.getAsLong();
        long dur = endMs - startMs;
        sb.append(" olcumMs=").append(dur);
        sb.append(" dosya=").append(filesRead);
        sb.append(" kuyrukMs=").append(queueMs);
        sb.append(" oncekiYazmaMs=").append(prevWriteMs >= 0 ? String.valueOf(prevWriteMs) : YOK);

        if (sysPct >= 0 && elapsedMs > 0) {
            double sec = elapsedMs / 1000.0;
            sumSysPctSec += sysPct * sec;
            sumSec += sec;
            if (sysPct > maxSysPct) maxSysPct = sysPct;
        }
        if (ownPct >= 0 && elapsedMs > 0) {
            double sec = elapsedMs / 1000.0;
            sumOwnPctSec += ownPct * sec;
            sumOwnSec += sec;
            if (ownPct > maxOwnPct) maxOwnPct = ownPct;
        }
        totalSampleMs += dur;
        if (dur > maxSampleMs) maxSampleMs = dur;
        sampleCount++;

        List<String> lines = lastSample
                ? Arrays.asList(sb.toString(), sonLine(startMs))
                : Collections.singletonList(sb.toString());
        boolean ok = writeLines(lines);
        // ekleme suresi (donusum dahil) sonraki satirin oncekiYazmaMs'i ve SON toplamlaridir
        long wDur = lastAppendDurationMs;
        if (wDur >= 0) {
            prevWriteMs = wDur;
            sumWriteMs += wDur;
            if (wDur > maxWriteMs) maxWriteMs = wDur;
        }
        return ok;
    }

    // ---------- SISTEM bolgeleri (dvr-log) ----------

    private void appendPsi(StringBuilder sb, long elapsedMs, int src, String key, String path, int slot) {
        if (!trySource(src)) {
            sb.append(' ').append(key).append('=').append(ERISILEMEDI);
            return;
        }
        long[] tot = parsePsiTotal(readCap(path));
        if (tot == null) {
            lastPsi[slot] = -1;
            lastPsi[slot + 1] = -1;
            sb.append(' ').append(key).append('=').append(ERISILEMEDI);
            return;
        }
        markOk(src);
        sb.append(' ').append(key).append("Some=").append(psiPct(slot, tot[0], elapsedMs));
        sb.append(' ').append(key).append("Full=").append(psiPct(slot + 1, tot[1], elapsedMs));
        lastPsi[slot] = tot[0];
        lastPsi[slot + 1] = tot[1];
    }

    /** PSI toplamlari farkindan aralik yuzdesi: fark (us) / (aralik ms x 1000) x 100. */
    private String psiPct(int slot, long nowUs, long elapsedMs) {
        long prev = lastPsi[slot];
        if (prev < 0 || nowUs < prev || elapsedMs <= 0) return ERISILEMEDI;
        return one((nowUs - prev) * 100.0 / (elapsedMs * 1000.0));
    }

    private void appendCpuFreq(StringBuilder sb) {
        if (!trySource(SRC_CPUFREQ)) {
            sb.append(" frekans=").append(ERISILEMEDI);
            return;
        }
        ArrayList<File> policies = findPolicies();
        if (policies.isEmpty()) {
            sb.append(" frekans=").append(YOK);
            return;
        }
        markOk(SRC_CPUFREQ);
        ArrayList<TisSnap> newTis = new ArrayList<>();
        int written = 0;
        int extra = 0;
        for (File pol : policies) {
            if (written >= MAX_POLICIES) {
                extra++;
                continue;
            }
            String key = pol.getName();
            Long cur = readLongFile(new File(pol, "scaling_cur_freq").getPath());
            Long infoMax = readLongFile(new File(pol, "cpuinfo_max_freq").getPath());
            Long scaleMax = readLongFile(new File(pol, "scaling_max_freq").getPath());
            sb.append(" frek").append(written).append('=').append(numTxt(cur));
            sb.append(" frek").append(written).append("Max=").append(numTxt(infoMax));
            String sinir = "hayir";
            if (scaleMax != null && infoMax != null && scaleMax < infoMax) {
                sinir = String.valueOf(scaleMax); // scaling_max_freq cpuinfo_max_freq'yi kisitliyor
            }
            sb.append(" frek").append(written).append("Sinir=").append(sinir);
            TisSnap tis = parseTimeInState(key, readCap(new File(pol, "stats/time_in_state").getPath()));
            String[] avg = tis != null ? tisAvg(findTis(key), tis) : null;
            sb.append(" frek").append(written).append("Ort=").append(avg != null ? avg[0] : ERISILEMEDI);
            sb.append(" frek").append(written).append("UstT=").append(avg != null ? avg[1] : ERISILEMEDI);
            if (tis != null) {
                newTis.add(tis);
            }
            written++;
        }
        lastTis.clear();
        lastTis.addAll(newTis);
        if (extra > 0) sb.append(" frekArtan=").append(extra);
    }

    private TisSnap findTis(String policy) {
        for (TisSnap t : lastTis) {
            if (t.policy.equals(policy)) return t;
        }
        return null;
    }

    /**
     * Termal bolge listesi TEK kokten gelir: once class/thermal; listelenemiyorsa ya da icinde
     * thermal_zone* yoksa devices/virtual/thermal denenir. Cihazlarda ikincisi birincisinin aynasidir;
     * ikisini de okumak her bolgeyi iki kez sayar. KAYNAK yoklamasi da ayni secimi kullanir; izin[0]
     * true donerse "kok vardi ama listelenemedi" (yoklama bunu erisilemedi(izin) olarak yazar).
     */
    private ArrayList<File> thermalZones(boolean[] izin) {
        File[] roots = {new File(sysRoot, "class/thermal"), new File(sysRoot, "devices/virtual/thermal")};
        for (File kok : roots) {
            String[] adlar = listNames(kok);
            if (adlar == null) {
                if (kok.exists() && izin != null) izin[0] = true;
                continue; // listelenemedi: siradaki koku dene
            }
            ArrayList<File> bolgeler = new ArrayList<>();
            for (String n : adlar) {
                if (n.startsWith("thermal_zone")) bolgeler.add(new File(kok, n));
            }
            if (!bolgeler.isEmpty()) return bolgeler;
        }
        return new ArrayList<>();
    }

    private ArrayList<File> thermalZones() {
        return thermalZones(null);
    }

    /** Sicaklik bolgeleri: en sicak MAX_ZONE_LINES bolge "sicakK=tur:mC" olarak yazilir. */
    private ArrayList<String[]> readZonesInto(StringBuilder sb) {
        boolean[] izin = new boolean[1];
        ArrayList<File> zones = thermalZones(izin);
        if (zones.isEmpty()) {
            // kok vardi ama listelenemedi: "yok" demek yaniltir; KAYNAK yoklamasiyla ayni sonuc yazilir
            sb.append(" sicaklik=").append(izin[0] ? ERISILEMEDI : YOK);
            return null;
        }
        sortZonesNumerically(zones);
        int cap = Math.min(zones.size(), MAX_ZONE_READS);
        int skipped = zones.size() - cap;
        ArrayList<String[]> found = new ArrayList<>();
        for (int i = 0; i < cap; i++) {
            File zone = zones.get(i);
            String type = readCap(new File(zone, "type").getPath());
            // eksi sicaklar gecerli (-3500 mC); okunamadi isareti TEMP_YOK
            long t = parseLongSafe(readCap(new File(zone, "temp").getPath()), TEMP_YOK);
            if (t != TEMP_YOK) {
                found.add(new String[]{RecDiagnostics.sanitize(type != null ? type.trim() : "bolge"),
                        String.valueOf(t)});
            }
        }
        found.sort((a, b) -> Long.compare(Long.parseLong(b[1]), Long.parseLong(a[1])));
        if (found.isEmpty()) {
            sb.append(" sicaklik=").append(ERISILEMEDI);
        } else {
            int n = Math.min(found.size(), MAX_ZONE_LINES);
            for (int k = 0; k < n; k++) {
                sb.append(" sicak").append(k).append('=').append(found.get(k)[0])
                        .append(':').append(found.get(k)[1]);
            }
            int extra = found.size() - n;
            if (extra > 0) sb.append(" sicakArtan=").append(extra);
            if (skipped > 0) sb.append(" sicakSinir=").append(skipped);
        }
        return found;
    }

    private void appendMemory(StringBuilder sb) {
        if (trySource(SRC_MEMINFO)) {
            long[] m = parseMeminfo(readCap(procRoot + "/meminfo"));
            if (m != null) {
                markOk(SRC_MEMINFO);
                sb.append(" belToplamMb=").append(mbTxt(m[0]));
                sb.append(" belMusaitMb=").append(mbTxt(m[2]));
                sb.append(" belBosMb=").append(mbTxt(m[1]));
                long cache = m[3] >= 0 && m[4] >= 0 ? m[3] + m[4] : (m[3] >= 0 ? m[3] : m[4]);
                sb.append(" belOnbellekMb=").append(mbTxt(cache));
                sb.append(" swapToplamMb=").append(mbTxt(m[5]));
                sb.append(" swapBosMb=").append(mbTxt(m[6]));
                return;
            }
        }
        sb.append(" bellek=").append(ERISILEMEDI);
    }

    /**
     * Surec bolumu. Yuzdeler TEK cekirdek kapasitesine gore hesaplanir: islemCpu ve iplik
     * yuzdeleriyle ayni tanim boylece korunur ve kendi islemimiz ust-8 listesinde de islemCpu'da
     * da ayni sayiyi gosterir. (Tum sistem yuzdeleri tum cekirdek kapasitesine gore kalir.)
     */
    private void appendProcesses(StringBuilder sb, HashMap<String, ProcSnap> curProcs, long elapsedMs) {
        if (curProcs == null) {
            sb.append(" surec=").append(ERISILEMEDI);
            return;
        }
        sb.append(" surecGorunen=").append(procVisible).append(" surecOkunan=").append(procRead);
        if (lastProcs.isEmpty() || elapsedMs <= 0) {
            sb.append(" top=").append(ERISILEMEDI).append(" cekirdek=").append(ERISILEMEDI)
                    .append(" diger=").append(ERISILEMEDI);
            return;
        }
        long kernel = 0;
        long totalPos = 0;
        ArrayList<TopEntry> cand = new ArrayList<>();
        for (Map.Entry<String, ProcSnap> e : curProcs.entrySet()) {
            ProcSnap prev = lastProcs.get(e.getKey());
            if (prev == null) continue;
            long d = e.getValue().ticks - prev.ticks;
            if (d < 0) continue; // yeni surec ya da sayac sifirlanmasi
            totalPos += d;
            if (e.getValue().kernel) {
                kernel += d;
            } else {
                cand.add(new TopEntry(e.getValue().name, d));
            }
        }
        cand.sort((a, b) -> Long.compare(b.delta, a.delta));
        int n = Math.min(cand.size(), MAX_TOP);
        long topSum = 0;
        for (int k = 0; k < n; k++) {
            TopEntry t = cand.get(k);
            topSum += t.delta;
            sb.append(" top").append(k + 1).append('=').append(RecDiagnostics.sanitize(t.name))
                    .append(':').append(pctTxt(pctOfCapacity(0, t.delta, elapsedMs, 1)));
        }
        if (n == 0) sb.append(" top=").append(YOK);
        long diger = totalPos - kernel - topSum;
        sb.append(" cekirdek=").append(pctTxt(pctOfCapacity(0, kernel, elapsedMs, 1)));
        sb.append(" diger=").append(pctTxt(diger >= 0 ? pctOfCapacity(0, diger, elapsedMs, 1) : -1));
    }

    /** Kendi islemimiz bolumu; donen deger islemCpu'nun oturum toplamlari icindir (% tek cekirdek, -1: olculmedi). */
    private double appendSelf(StringBuilder sb, long elapsedMs, File[] taskDirs) {
        ProcStat self = parseProcStat(readCap(procRoot + "/self/stat"));
        long totalTicks = self != null ? self.utime + self.stime : -1;
        double ownPct = -1;
        if (totalTicks >= 0 && lastSelfTotal >= 0 && totalTicks >= lastSelfTotal && elapsedMs > 0) {
            ownPct = pctOfCapacity(lastSelfTotal, totalTicks, elapsedMs, 1); // % tek cekirdek
        }
        sb.append(" islemCpu=").append(pctTxt(ownPct));
        double uPct = -1;
        double sPct = -1;
        if (self != null && elapsedMs > 0) {
            if (lastSelfU >= 0 && self.utime >= lastSelfU) {
                uPct = pctOfCapacity(lastSelfU, self.utime, elapsedMs, 1);
            }
            if (lastSelfS >= 0 && self.stime >= lastSelfS) {
                sPct = pctOfCapacity(lastSelfS, self.stime, elapsedMs, 1);
            }
        }
        sb.append(" islemKullanici=").append(pctTxt(uPct));
        sb.append(" islemSistem=").append(pctTxt(sPct));
        if (self != null) {
            lastSelfU = self.utime;
            lastSelfS = self.stime;
        }
        if (totalTicks >= 0) {
            lastSelfTotal = totalTicks;
        }
        sb.append(" pssMb=").append(mbTxt(av.pssBytes()));
        sb.append(" yerlesikMb=").append(mbTxt(residentBytes(readCap(procRoot + "/self/statm"), pageSize)));
        long jMax = Runtime.getRuntime().maxMemory();
        long jUsed = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        sb.append(" yigitJavaMb=").append(jUsed < 0 ? ERISILEMEDI : String.valueOf(jUsed / (1024 * 1024)))
                .append('/').append(jMax <= 0 || jMax > (1L << 42) ? YOK : String.valueOf(jMax / (1024 * 1024)));
        sb.append(" yigitNativeMb=").append(mbTxt(av.nativeHeapBytes()));
        // task listesi tek kez listelenir: thread= sayisi ve iplik okumasi ayni diziyi kullanir
        sb.append(" thread=").append(taskDirs != null ? taskDirs.length : ERISILEMEDI);
        if (trySource(SRC_SELFIO)) {
            long[] io = parseSelfIo(readCap(procRoot + "/self/io"));
            if (io != null) {
                markOk(SRC_SELFIO);
                sb.append(" ioOkuKb=").append(deltaKb(lastIoRead, io[0]));
                sb.append(" ioYazKb=").append(deltaKb(lastIoWrite, io[1]));
                lastIoRead = io[0];
                lastIoWrite = io[1];
            } else {
                lastIoRead = -1;
                lastIoWrite = -1;
                sb.append(" io=").append(ERISILEMEDI);
            }
        } else {
            sb.append(" io=").append(ERISILEMEDI);
        }
        appendOwnThreads(sb, elapsedMs, taskDirs);
        return ownPct;
    }

    /** /proc/self/io farkindan KB (bayt farki / 1024); ilk ornek/sifirlanma: erisilemedi. */
    private static String deltaKb(long prev, long cur) {
        if (prev < 0 || cur < prev) return ERISILEMEDI;
        return String.valueOf((cur - prev) / 1024);
    }

    private void appendOwnThreads(StringBuilder sb, long elapsedMs, File[] taskDirs) {
        HashMap<String, Long> cur = readOwnThreadTicks(taskDirs);
        if (cur == null) {
            sb.append(" iplik=").append(ERISILEMEDI);
            lastThreads.clear();
            return;
        }
        if (taskDirs.length > MAX_TASK_SCANS) {
            // taranamayan iplikler belli olsun
            sb.append(" iplikSinir=").append(taskDirs.length - MAX_TASK_SCANS);
        }
        if (lastThreads.isEmpty() || elapsedMs <= 0) {
            sb.append(" iplik=").append(YOK);
        } else {
            ArrayList<TopEntry> cand = new ArrayList<>();
            for (Map.Entry<String, Long> e : cur.entrySet()) {
                Long prev = lastThreads.get(e.getKey());
                if (prev != null && e.getValue() >= prev) {
                    cand.add(new TopEntry(e.getKey(), e.getValue() - prev));
                }
            }
            cand.sort((a, b) -> Long.compare(b.delta, a.delta));
            int n = Math.min(cand.size(), MAX_OWN_THREADS);
            for (int k = 0; k < n; k++) {
                sb.append(" iplik").append(k + 1).append('=').append(RecDiagnostics.sanitize(cand.get(k).name))
                        .append(':').append(pctTxt(pctOfCapacity(0, cand.get(k).delta, elapsedMs, 1)));
            }
            if (n == 0) sb.append(" iplik=").append(YOK);
        }
        lastThreads.clear();
        lastThreads.putAll(cur);
    }

    /**
     * /proc/self/task: ad -> tik toplami; ad stat'taki comm'den okunur (ayrica comm dosyasi
     * okunmaz, tek okumayla ad ve tikler gelir); en fazla MAX_TASK_SCANS iplik taranir; task
     * listesi yoksa null.
     */
    private HashMap<String, Long> readOwnThreadTicks(File[] tids) {
        if (tids == null) return null;
        HashMap<String, Long> out = new HashMap<>();
        int cap = Math.min(tids.length, MAX_TASK_SCANS);
        for (int i = 0; i < cap; i++) {
            ProcStat ps = parseProcStat(readSmall(new File(tids[i], "stat").getPath()));
            if (ps == null) continue;
            String name = ps.comm.trim();
            Long sum = out.get(name);
            out.put(name, (sum == null ? 0 : sum) + ps.utime + ps.stime);
        }
        return out;
    }

    private void appendGpu(StringBuilder sb, long elapsedMs) {
        if (!trySource(SRC_GPU)) {
            sb.append(" gpu=").append(ERISILEMEDI);
            return;
        }
        File gpu = new File(sysRoot, "class/kgsl/kgsl-3d0");
        if (!gpu.isDirectory()) {
            sb.append(" gpu=").append(YOK);
            return;
        }
        long[] busy = readGpuBusy();
        String busyTxt = ERISILEMEDI;
        if (busy != null && lastGpuBusy >= 0 && lastGpuTotal > 0 && elapsedMs > 0
                && busy[1] > lastGpuTotal && busy[0] >= lastGpuBusy) {
            double p = (busy[0] - lastGpuBusy) * 100.0 / (busy[1] - lastGpuTotal);
            busyTxt = one(Math.max(0.0, Math.min(100.0, p)));
        }
        if (busy != null) {
            markOk(SRC_GPU);
            lastGpuBusy = busy[0];
            lastGpuTotal = busy[1];
        }
        sb.append(" gpuMesgul=").append(busyTxt);
        sb.append(" gpuFrekans=").append(numTxt(readLongFile(new File(gpu, "gpuclk").getPath())));
        Long pwr = readLongFile(new File(gpu, "thermal_pwrlevel").getPath());
        Long maxPwr = readLongFile(new File(gpu, "max_pwrlevel").getPath());
        sb.append(" gpuSeviye=").append(pwr != null && maxPwr != null
                ? pwr + "/" + maxPwr : ERISILEMEDI);
    }

    private long[] readGpuBusy() {
        return parseGpuBusy(readCap(new File(sysRoot, "class/kgsl/kgsl-3d0/gpubusy").getPath()));
    }

    // ---------- Satirlar ----------

    private String head(long stampMs, String kind) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date(wallClock.getAsLong()))
                + ' ' + kind + " t=" + one((stampMs - sessionStartMs) / 1000.0);
    }

    /** KAYNAK satiri: statik bilgi + birim/aciklama anahtarlari + kaynak yetenekleri. */
    private String kaynakLine(long nowMs) {
        StringBuilder sb = new StringBuilder(640);
        sb.append(head(nowMs, "KAYNAK"));
        sb.append(" surum=").append(FORMAT_VERSION);
        sb.append(" cekirdek=").append(cores());
        sb.append(" tik=").append(ticksPerSec);
        sb.append(" sayfa=").append(pageSize);
        String ver = av.androidVersion();
        sb.append(" android=").append(ver == null || ver.isEmpty() ? YOK : RecDiagnostics.sanitize(ver));
        sb.append(" bicim=").append(streamFormat != null ? streamFormat : YOK);
        sb.append(" pid=").append(ownPid >= 0 ? String.valueOf(ownPid) : ERISILEMEDI);
        // yuzde tanimlari: tum sistem = tum cekirdekler (100 = hepsi dolu); islemCpu = tek cekirdek
        sb.append(" cpuTanim=sistemTumCekirdekIslemTekCekirdek");
        sb.append(" birimSicaklik=mC");
        sb.append(" birimFrekans=kHz");
        sb.append(" yukTanim=yukOrt1_5_15dk");
        int st = readState(procRoot + "/stat");
        srcOk[SRC_PROCSTAT] = st == RD_OK;
        sb.append(" kaynakProcStat=").append(stateTxt(st));
        st = readState(procRoot + "/uptime");
        srcOk[SRC_UPTIME] = st == RD_OK;
        sb.append(" kaynakUpTime=").append(stateTxt(st));
        st = readState(procRoot + "/loadavg");
        srcOk[SRC_LOADAVG] = st == RD_OK;
        sb.append(" kaynakLoadAvg=").append(stateTxt(st));
        st = readState(procRoot + "/pressure/cpu");
        srcOk[SRC_PSI_CPU] = st == RD_OK;
        sb.append(" kaynakPsiCpu=").append(stateTxt(st));
        st = readState(procRoot + "/pressure/memory");
        srcOk[SRC_PSI_MEM] = st == RD_OK;
        sb.append(" kaynakPsiMem=").append(stateTxt(st));
        st = readState(procRoot + "/pressure/io");
        srcOk[SRC_PSI_IO] = st == RD_OK;
        sb.append(" kaynakPsiIo=").append(stateTxt(st));
        // yetenek DIGER surecleri anlatir (kendi stat'imiz okunsa bile baskalari reddedilebilir);
        // surecOkunan= ise SISTEM satirindakiyle ayni anlamdadir: butun okunabilen stat'lar
        boolean digerOkunur = procReadOther > 0;
        srcOk[SRC_PROC] = digerOkunur;
        sb.append(" kaynakSurecStat=").append(digerOkunur ? "ok" : "erisilemedi(izin)");
        sb.append(" surecGorunen=").append(Math.max(procVisible, 0));
        sb.append(" surecOkunan=").append(procRead);
        ArrayList<File> pol = findPolicies();
        srcOk[SRC_CPUFREQ] = false;
        String frekDurum;
        if (!pol.isEmpty()) {
            for (File p : pol) {
                if (readState(new File(p, "scaling_cur_freq").getPath()) == RD_OK) {
                    srcOk[SRC_CPUFREQ] = true;
                    break;
                }
            }
            frekDurum = srcOk[SRC_CPUFREQ] ? "ok(" + pol.size() + ")" : "erisilemedi(izin)";
        } else {
            // politika dizini yok: kok hic yok mu, yoksa listeleme mi reddedildi
            File cpuRoot = new File(sysRoot, "devices/system/cpu");
            frekDurum = listNames(cpuRoot) == null
                    ? (cpuRoot.exists() ? "erisilemedi(izin)" : "erisilemedi(yok)")
                    : "erisilemedi(yok)";
        }
        sb.append(" kaynakCpuFrek=").append(frekDurum);
        String termal = probeThermal();
        srcOk[SRC_THERMAL] = "ok".equals(termal);
        sb.append(" kaynakTermal=").append(termal);
        File gpu = new File(sysRoot, "class/kgsl/kgsl-3d0");
        if (!gpu.isDirectory()) {
            srcOk[SRC_GPU] = false;
            sb.append(" kaynakGpu=").append(YOK);
        } else {
            st = readState(new File(gpu, "gpubusy").getPath());
            srcOk[SRC_GPU] = st == RD_OK;
            sb.append(" kaynakGpu=").append(stateTxt(st));
        }
        st = readState(procRoot + "/meminfo");
        srcOk[SRC_MEMINFO] = st == RD_OK;
        sb.append(" kaynakMemInfo=").append(stateTxt(st));
        st = readState(procRoot + "/self/io");
        srcOk[SRC_SELFIO] = st == RD_OK;
        sb.append(" kaynakSelfIo=").append(stateTxt(st));
        return sb.toString();
    }

    /**
     * Termal kaynak durumu, ornegin okuyucusuyla ayni kok secimiyle: kok hic yok ya da bolge
     * yok -> yok; kok vardi ama listelenemedi ya da hicbir sicaklik okunamadi -> erisilemedi(izin);
     * en az bir sicaklik okundu -> ok.
     */
    private String probeThermal() {
        boolean[] izin = new boolean[1];
        ArrayList<File> zones = thermalZones(izin);
        if (zones.isEmpty()) {
            return izin[0] ? "erisilemedi(izin)" : YOK;
        }
        sortZonesNumerically(zones);
        int cap = Math.min(zones.size(), MAX_ZONE_READS);
        for (int i = 0; i < cap; i++) {
            if (readState(new File(zones.get(i), "temp").getPath()) == RD_OK) return "ok";
        }
        return "erisilemedi(izin)";
    }

    /** SON satiri: ornek sayisi, aralikla agirlikli ortalamalar, tepe degerler, olcum/ekleme maliyeti. */
    private String sonLine(long stampMs) {
        return head(stampMs, "SON") + totalsSuffix();
    }

    private String totalsSuffix() {
        return " ornek=" + sampleCount
                + " ortSistem=" + (sumSec > 0 ? one(sumSysPctSec / sumSec) : ERISILEMEDI)
                + " ortIslem=" + (sumOwnSec > 0 ? one(sumOwnPctSec / sumOwnSec) : ERISILEMEDI)
                + " maxSistem=" + (maxSysPct >= 0 ? one(maxSysPct) : ERISILEMEDI)
                + " maxIslem=" + (maxOwnPct >= 0 ? one(maxOwnPct) : ERISILEMEDI)
                + " maxOlcumMs=" + maxSampleMs
                + " olcumToplamMs=" + totalSampleMs
                + " yazmaToplamMs=" + sumWriteMs
                + " maxYazmaMs=" + maxWriteMs
                + " hataliOrnek=" + failedSamples;
    }

    // ---------- Dosya yazma ve donusum (yalniz dvr-log) ----------

    /** Satirlari tek yazmada dosyaya ekler; boyut asilacaksa once donusum, ROTATE basligi yazilir. */
    private boolean writeLines(List<String> lines) {
        long t0 = monoClock.getAsLong();
        boolean ok;
        try {
            File cur = new File(dir, LOG_NAME);
            long bytes = 64;
            for (String l : lines) bytes += l.length() + 1;
            if (cur.length() > 0 && cur.length() + bytes > maxFileBytes) {
                rotate(cur);
                headerPending = true;
            }
            StringBuilder out = new StringBuilder((int) Math.min(bytes + 512, 1 << 20));
            if (headerPending) {
                out.append(head(monoClock.getAsLong(), "ROTATE")).append(totalsSuffix()).append('\n');
                headerPending = false;
            }
            for (String l : lines) {
                out.append(l).append('\n');
            }
            try (FileOutputStream fos = new FileOutputStream(cur, true)) {
                fos.write(out.toString().getBytes(StandardCharsets.UTF_8));
            }
            ok = true;
        } catch (IOException | RuntimeException e) {
            noteError(e);
            ok = false;
        }
        lastAppendDurationMs = monoClock.getAsLong() - t0; // donusum dahil olculur
        return ok;
    }

    /** Yalniz bes sabit dosya adiyla calisir: en eskiyi siler, digerlerini bir kaydirir. */
    private void rotate(File cur) {
        File oldest = new File(dir, name(KEEP_FILES - 1));
        //noinspection ResultOfMethodCallIgnored
        oldest.delete();
        for (int i = KEEP_FILES - 2; i >= 1; i--) {
            File from = new File(dir, name(i));
            if (!move(from, new File(dir, name(i + 1)))) {
                // Tasinmayan eski gunluk feda edilir: donup kalan dosya boyut sinirini bozar.
                //noinspection ResultOfMethodCallIgnored
                from.delete();
            }
        }
        // Guncel dosya tasinamazsa feda edilmez (en yeni bilgi): kaldigi yerden surer.
        move(cur, new File(dir, name(1)));
    }

    /** renameTo; olmuyorsa hedef silinip yeniden denenir. true: kaynak artik hedef adiyla duruyor. */
    static boolean move(File from, File to) {
        if (!from.exists() || from.renameTo(to)) {
            return true;
        }
        //noinspection ResultOfMethodCallIgnored
        to.delete();
        return from.renameTo(to);
    }

    /** i = 0: guncel dosya; 1..4: eski dosyalar. */
    static String name(int i) {
        return i == 0 ? LOG_NAME : "sistem-gunlugu." + i + ".txt";
    }

    // ---------- Okuma ve ayristirma yardimcilari ----------

    /**
     * Cekirdek dosyasini en fazla READ_CAP_BYTES bayt okur; yoksa/okunamazsa null (dosya sayaci).
     * Tampon yeniden kullanilir: butun okumalar tek iplikli dvr-log'da oldugu icin kilit gerekmez.
     */
    private String readCap(String path) {
        filesRead++;
        return readInto(path, bigBuf);
    }

    /** Kucuk tamponla okuma (surec/iplik stat'lari); dosya sayacina girer. */
    private String readSmall(String path) {
        filesRead++;
        return readInto(path, smallBuf);
    }

    private String readInto(String path, byte[] buf) {
        try (FileInputStream in = new FileInputStream(path)) {
            int n = 0;
            while (n < buf.length) {
                int r = in.read(buf, n, buf.length - n);
                if (r <= 0) break;
                n += r;
            }
            return n <= 0 ? null : new String(buf, 0, n, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Dizin listesi (her listeleme bir okumadir, dosya sayacina girer); listelenemedi: null. */
    private String[] listNames(File d) {
        filesRead++;
        return d.list();
    }

    private File[] listFilesOf(File d) {
        filesRead++;
        return d.listFiles();
    }

    /** Kaynak yok: yok; izin yok: erisilemedi(izin); baska okuma hatasi: erisilemedi(okuma). */
    static int readState(String path) {
        File f = new File(path);
        if (f.isDirectory()) return RD_ERROR; // klasor okunamaz: "yok" demek yaniltir
        try (FileInputStream in = new FileInputStream(f)) {
            return in.read() < 0 ? RD_MISSING : RD_OK; // tamamen bos dosya "yok" sayilir
        } catch (FileNotFoundException e) {
            String m = e.getMessage();
            return m != null && (m.contains("Permission") || m.contains("Access")) ? RD_DENIED : RD_MISSING;
        } catch (IOException | RuntimeException e) {
            return RD_ERROR;
        }
    }

    static String stateTxt(int state) {
        switch (state) {
            case RD_OK:
                return "ok";
            case RD_MISSING:
                return YOK;
            case RD_DENIED:
                return "erisilemedi(izin)";
            default:
                return "erisilemedi(okuma)";
        }
    }

    /** /proc/stat: "cpu" ve "cpuN" satirlarindan ornek; yok/bozuk: null. */
    static CpuSnap parseCpuStat(String procStat) {
        if (procStat == null) return null;
        long[] agg = null;
        ArrayList<long[]> coreList = new ArrayList<>();
        for (String line : procStat.split("\n")) {
            String t = line.trim();
            if (!t.startsWith("cpu")) continue;
            if (t.length() > 3 && t.charAt(3) >= '0' && t.charAt(3) <= '9') {
                long[] f = cpuFields(t);
                if (f != null) coreList.add(f);
            } else if (agg == null) {
                agg = cpuFields(t); // "cpu  ..." toplam satiri (bosluk sayisi degisken)
            }
        }
        if (agg == null) return null;
        long total = 0;
        for (long v : agg) total += v;
        if (total <= 0) return null;
        long[] cb = null;
        long[] ct = null;
        if (!coreList.isEmpty()) {
            cb = new long[coreList.size()];
            ct = new long[coreList.size()];
            for (int i = 0; i < coreList.size(); i++) {
                long[] c = coreList.get(i);
                long t2 = 0;
                for (long v : c) t2 += v;
                ct[i] = t2;
                cb[i] = t2 - c[3] - c[4];
            }
        }
        return new CpuSnap(total - agg[3] - agg[4], total, agg[3] + agg[4], agg[4], agg[5], agg[6], cb, ct);
    }

    /** "cpu ..." satirinin sayi alanlari: {user,nice,system,idle,iowait,irq,softirq,steal}; eksikler 0, bozuk: null. */
    private static long[] cpuFields(String line) {
        int i = 0;
        int n = line.length();
        while (i < n && line.charAt(i) > ' ') i++; // "cpu" / "cpuN" etiketini atla
        long[] v = new long[8];
        int got = 0;
        for (int k = 0; k < 8; k++) {
            int st = tokenStart(line, i, k);
            if (st < 0) break;
            long val = longAt(line, st);
            if (val == Long.MIN_VALUE) return null;
            v[k] = val;
            got++;
        }
        return got >= 4 ? v : null; // user nice system idle en az
    }

    /** /proc/uptime: {calisma ms, bos ms}; bozuk: null. */
    static long[] parseUptimeMs(String uptime) {
        if (uptime == null) return null;
        String t = uptime.trim();
        double a = dblTok(t, 0);
        double b = dblTok(t, tokenStart(t, 0, 1));
        if (Double.isNaN(a) || Double.isNaN(b)) return null;
        return new long[]{(long) (a * 1000), (long) (b * 1000)};
    }

    /** /proc/loadavg: {1dk, 5dk, 15dk}; bozuk: null. */
    static double[] parseLoadavg(String loadavg) {
        if (loadavg == null) return null;
        String t = loadavg.trim();
        double a = dblTok(t, 0);
        double b = dblTok(t, tokenStart(t, 0, 1));
        double c = dblTok(t, tokenStart(t, 0, 2));
        if (Double.isNaN(a) || Double.isNaN(b) || Double.isNaN(c)) return null;
        return new double[]{a, b, c};
    }

    /** /proc/pressure/...: {some toplami (us), full toplami (-1: satir yok)}; some yoksa: null. */
    static long[] parsePsiTotal(String psi) {
        if (psi == null) return null;
        long some = -1;
        long full = -1;
        for (String line : psi.split("\n")) {
            String t = line.trim();
            if (t.startsWith("some ")) {
                some = psiTotal(t);
            } else if (t.startsWith("full ")) {
                full = psiTotal(t);
            }
        }
        return some >= 0 ? new long[]{some, full} : null;
    }

    /** "avg10=0.00 ... total=123" satirindaki toplam (us); yoksa -1. */
    private static long psiTotal(String line) {
        int i = line.indexOf("total=");
        if (i < 0) return -1;
        try {
            return Long.parseLong(line.substring(i + 6).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * /proc/<pid>/stat: pid, ad (parantez ici; bosluk/parantez icerebilir: son ')' kadar), ppid,
     * utime ve stime. Bozuk: null. cmdline/environ/maps hicbir surecte okunmaz.
     */
    static ProcStat parseProcStat(String stat) {
        if (stat == null) return null;
        int open = stat.indexOf('(');
        int close = stat.lastIndexOf(')');
        if (open < 0 || close < open) return null;
        int base = close + 1;
        int ppidAt = tokenStart(stat, base, 1);
        int utimeAt = tokenStart(stat, base, 11);
        int stimeAt = tokenStart(stat, base, 12);
        long ppid = longAt(stat, ppidAt);
        long utime = longAt(stat, utimeAt);
        long stime = longAt(stat, stimeAt);
        long pid = longAt(stat, 0);
        if (ppid == Long.MIN_VALUE || utime == Long.MIN_VALUE || stime == Long.MIN_VALUE
                || pid == Long.MIN_VALUE) {
            return null;
        }
        return new ProcStat(pid, stat.substring(open + 1, close), ppid, utime, stime);
    }

    /** /proc/meminfo: {MemTotal, MemFree, MemAvailable, Cached, Buffers, SwapTotal, SwapFree} bayt; eksik: -1. */
    static long[] parseMeminfo(String meminfo) {
        if (meminfo == null) return null;
        long[] out = {-1, -1, -1, -1, -1, -1, -1};
        String[] keys = {"MemTotal:", "MemFree:", "MemAvailable:", "Cached:", "Buffers:",
                "SwapTotal:", "SwapFree:"};
        for (String line : meminfo.split("\n")) {
            String t = line.trim();
            for (int i = 0; i < keys.length; i++) {
                if (out[i] < 0 && t.startsWith(keys[i])) {
                    out[i] = kBValue(t);
                }
            }
        }
        return out;
    }

    /** "MemTotal:       123 kB" -> 123 x 1024 bayt; bozuk: -1. */
    private static long kBValue(String line) {
        long v = longAt(line, tokenStart(line, 0, 1)); // anahtardan sonraki sayi
        return v == Long.MIN_VALUE ? -1 : v * 1024;
    }

    /** /proc/self/io: {read_bytes, write_bytes}; bozuk: null. */
    static long[] parseSelfIo(String io) {
        if (io == null) return null;
        long r = -1;
        long w = -1;
        for (String line : io.split("\n")) {
            if (line.startsWith("read_bytes:")) {
                r = colonValue(line);
            } else if (line.startsWith("write_bytes:")) {
                w = colonValue(line);
            }
        }
        return r >= 0 && w >= 0 ? new long[]{r, w} : null;
    }

    private static long colonValue(String line) {
        int i = line.indexOf(':');
        if (i < 0) return -1;
        try {
            return Long.parseLong(line.substring(i + 1).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** cpufreq stats/time_in_state: {frekans kHz, sure tik} dizileri; bos: null (bozuk satirlar atlanir). */
    static TisSnap parseTimeInState(String policy, String text) {
        if (text == null) return null;
        ArrayList<Long> freqs = new ArrayList<>();
        ArrayList<Long> times = new ArrayList<>();
        for (String line : text.split("\n")) {
            String t = line.trim();
            long freq = longAt(t, tokenStart(t, 0, 0));
            long time = longAt(t, tokenStart(t, 0, 1));
            if (freq == Long.MIN_VALUE || time == Long.MIN_VALUE) continue; // bozuk satir
            if (freq >= 0 && time >= 0) {
                freqs.add(freq);
                times.add(time);
            }
        }
        int n = freqs.size();
        if (n == 0) return null;
        long[] f = new long[n];
        long[] t = new long[n];
        for (int i = 0; i < n; i++) {
            f[i] = freqs.get(i);
            t[i] = times.get(i);
        }
        return new TisSnap(policy, f, t);
    }

    /** kgsl gpubusy: {mesgul, toplam}; bozuk: null. */
    static long[] parseGpuBusy(String text) {
        if (text == null) return null;
        String t = text.trim();
        long a = longAt(t, tokenStart(t, 0, 0));
        long b = longAt(t, tokenStart(t, 0, 1));
        if (a == Long.MIN_VALUE || b == Long.MIN_VALUE) return null;
        return new long[]{a, b};
    }

    /** Zaman-durum farkindan {ortalama frekans kHz, en yuksek frekansta gecen zaman %}; olculmediyse null. */
    static String[] tisAvg(TisSnap prev, TisSnap cur) {
        if (prev == null || cur == null || prev.freq.length != cur.freq.length) return null;
        long sumT = 0;
        double sumFT = 0;
        long maxT = 0;
        long maxF = 0;
        for (long f : cur.freq) {
            if (f > maxF) maxF = f;
        }
        for (int i = 0; i < cur.freq.length; i++) {
            long dt = cur.time[i] - prev.time[i];
            if (dt < 0) return null; // sifirlanma
            sumT += dt;
            sumFT += (double) cur.freq[i] * dt;
            if (cur.freq[i] == maxF) maxT += dt;
        }
        if (sumT <= 0 || maxF <= 0) return null;
        return new String[]{String.valueOf(Math.round(sumFT / sumT)), one(maxT * 100.0 / sumT)};
    }

    /**
     * /proc listesindeki sureclerin stat ozetleri; liste okunamadiysa null. procVisible: sayisal
     * giriler; procRead: stat'i okunanlar (kendi pid'imiz dahil); procReadOther: kendi pid'imiz
     * haric okunanlar (yetenek karari buna gore verilir).
     */
    private HashMap<String, ProcSnap> snapshotProcesses() {
        procVisible = -1;
        procRead = 0;
        procReadOther = 0;
        File[] entries = listFilesOf(new File(procRoot));
        if (entries == null) return null;
        Arrays.sort(entries);
        HashMap<String, ProcSnap> out = new HashMap<>();
        int counted = 0;
        for (File e : entries) {
            if (out.size() >= MAX_PROC_ENTRIES) break;
            String n = e.getName();
            if (!isNumeric(n)) continue;
            counted++;
            ProcStat ps = parseProcStat(readSmall(new File(e, "stat").getPath()));
            if (ps != null) {
                out.put(n, new ProcSnap(ps.comm, ps.ppid == 2 || "2".equals(n), ps.utime + ps.stime));
                if (ps.pid != ownPid) {
                    procReadOther++;
                }
            }
        }
        procVisible = counted;
        procRead = out.size();
        return out;
    }

    private static boolean isNumeric(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        }
        return true;
    }

    /** "policy10" -> 10, "cpu4" -> 4; sayisal olmayan: -1 (sozluk siralamasi yerine sayisal sira). */
    private static int nameNum(String n, int from) {
        if (n == null || n.length() <= from) return -1;
        int v = 0;
        for (int i = from; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c < '0' || c > '9') return -1;
            v = v * 10 + (c - '0');
        }
        return v;
    }

    /** "thermal_zone12" -> 12; bolgeler kapaya girmeden once sayisal siralanir. */
    private static void sortZonesNumerically(ArrayList<File> zones) {
        zones.sort((a, b) -> Integer.compare(nameNum(a.getName(), 12), nameNum(b.getName(), 12)));
    }

    /**
     * cpufreq politika dizinleri: /sys/devices/system/cpu altinda once policyN (SAYISAL sira:
     * policy2, policy10'dan once gelir), sonra policy ile kapanmayan cpuN'lerin cpufreq yedekleri;
     * toplam MAX_POLICIES ile sinirlidir.
     */
    private ArrayList<File> findPolicies() {
        File[] entries = listFilesOf(new File(sysRoot, "devices/system/cpu"));
        ArrayList<File> out = new ArrayList<>();
        if (entries == null) return out;
        TreeMap<Integer, File> policyDirs = new TreeMap<>();
        TreeMap<Integer, File> cpuDirs = new TreeMap<>();
        for (File e : entries) {
            String n = e.getName();
            if (n.startsWith("policy") && e.isDirectory()) {
                int num = nameNum(n, 6);
                if (num >= 0) policyDirs.put(num, e);
            } else if (n.startsWith("cpu") && isNumeric(n.substring(3))) {
                File cf = new File(e, "cpufreq");
                if (cf.isDirectory()) cpuDirs.put(nameNum(n, 3), cf);
            }
        }
        for (File d : policyDirs.values()) {
            out.add(d);
            if (out.size() >= MAX_POLICIES) return out;
        }
        for (File d : cpuDirs.values()) {
            out.add(d);
            if (out.size() >= MAX_POLICIES) return out;
        }
        return out;
    }

    /** Kapasite yuzdesi: tik farki / (gecen sn x cekirdek) x 100; ilk ornek/sifirlanma: -1. */
    private double pctOfCapacity(long prevTicks, long curTicks, long elapsedMs, int coreCount) {
        if (prevTicks < 0 || curTicks < prevTicks || elapsedMs <= 0 || ticksPerSec <= 0 || coreCount <= 0) {
            return -1;
        }
        return (curTicks - prevTicks) * 100_000.0 / (elapsedMs * (double) ticksPerSec * coreCount);
    }

    /** Iki anlik toplamdan yuzde: deger farki x 100 / toplam farki; sifirlanma/0 payda: -1. */
    private static double pctOfTotal(long prevTotal, long curTotal, long prevVal, long curVal) {
        if (prevTotal < 0 || curTotal < prevTotal || prevVal < 0 || curVal < prevVal) return -1;
        long dt = curTotal - prevTotal;
        if (dt <= 0) return -1;
        return (curVal - prevVal) * 100.0 / dt;
    }

    /** Bos sure (ms) farkindan mesgul yuzde: 100 - bos/(gecen ms x cekirdek) x 100; 0..100'e sinirlidir. */
    private static double busyFromIdleMs(long prevIdleMs, long curIdleMs, long elapsedMs, int coreCount) {
        if (prevIdleMs < 0 || curIdleMs < prevIdleMs || elapsedMs <= 0 || coreCount <= 0) return -1;
        double idlePct = (curIdleMs - prevIdleMs) * 100.0 / ((double) elapsedMs * coreCount);
        return Math.max(0.0, Math.min(100.0, 100.0 - idlePct));
    }

    /**
     * Cekirdek sayisi: once /proc/stat'taki cpuN satirlari, sonra <sys>/devices/system/cpu'daki
     * cpuN dizinleri, en son JVM'in gordugu deger. dvr-log'da bir kez bulunur ve cache'lenir.
     */
    private int cores() {
        if (coreCount > 0) return coreCount;
        int n = countCpuStatLines();
        if (n <= 0) n = countCpuDirs();
        if (n <= 0) n = Runtime.getRuntime().availableProcessors();
        coreCount = n > 0 ? n : 1;
        return coreCount;
    }

    private int countCpuStatLines() {
        String st = readCap(procRoot + "/stat");
        if (st == null) return 0;
        int n = 0;
        for (String line : st.split("\n")) {
            String t = line.trim();
            if (t.length() > 3 && t.startsWith("cpu") && t.charAt(3) >= '0' && t.charAt(3) <= '9') {
                n++;
            }
        }
        return n;
    }

    private int countCpuDirs() {
        File[] entries = listFilesOf(new File(sysRoot, "devices/system/cpu"));
        if (entries == null) return 0;
        int n = 0;
        for (File e : entries) {
            String name = e.getName();
            if (name.length() > 3 && name.startsWith("cpu") && isNumeric(name.substring(3))) {
                n++;
            }
        }
        return n;
    }

    /** /proc/self/statm 2. alan (yerlesik sayfa) x sayfa boyu = bayt; hata: -1 (ilk gunlukle ayni). */
    static long residentBytes(String statm, int pageBytes) {
        if (statm == null || pageBytes <= 0) return -1;
        long v = longAt(statm.trim(), tokenStart(statm.trim(), 0, 1));
        return v == Long.MIN_VALUE ? -1 : v * pageBytes;
    }

    // ---------- Bosluk ayristirma (regex/Pattern yok, elle tarama) ----------

    /** from'dan itibaren index. boslukla ayrilmis animin baslangici; dizi yoksa -1. */
    private static int tokenStart(String s, int from, int index) {
        int i = Math.max(from, 0);
        int n = s.length();
        int t = -1;
        while (i < n) {
            while (i < n && s.charAt(i) <= ' ') i++;
            if (i >= n) break;
            t++;
            if (t == index) return i;
            while (i < n && s.charAt(i) > ' ') i++;
        }
        return -1;
    }

    /** Dizinin sonu: bastan itibaren ilk bosluk (<= ' ') karakteri. */
    private static int tokenEnd(String s, int start) {
        int i = Math.max(start, 0);
        while (i < s.length() && s.charAt(i) > ' ') i++;
        return i;
    }

    /** Dizideki long; sayi degil/parca yoksa Long.MIN_VALUE (CpuSnap sayaclarinda gecerli olmayan). */
    private static long longAt(String s, int start) {
        if (start < 0 || start >= s.length()) return Long.MIN_VALUE;
        int i = start;
        boolean neg = false;
        if (s.charAt(i) == '-') {
            neg = true;
            i++;
        }
        int n = s.length();
        long v = 0;
        boolean any = false;
        while (i < n) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') break;
            int d = c - '0';
            if (v > (Long.MAX_VALUE - d) / 10) return Long.MIN_VALUE; // tasma: bozuk say
            v = v * 10 + d;
            any = true;
            i++;
        }
        if (!any) return Long.MIN_VALUE;
        return neg ? -v : v;
    }

    /** Dizideki double (uptime/loadavg); bozuk: NaN. */
    private static double dblTok(String s, int start) {
        if (start < 0 || start >= s.length()) return Double.NaN;
        try {
            return Double.parseDouble(s.substring(start, tokenEnd(s, start)));
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static String numTxt(Long v) {
        return v != null ? String.valueOf(v) : ERISILEMEDI;
    }

    /** Metindeki long; bozuk: verilen isaret (sicaklik icin TEMP_YOK: eksi degerler gecerli). */
    private static long parseLongSafe(String text, long notParsed) {
        if (text == null) return notParsed;
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            return notParsed;
        }
    }

    private Long readLongFile(String path) {
        String s = readSmall(path);
        if (s == null) return null;
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String mbTxt(long bytes) {
        return bytes < 0 ? ERISILEMEDI : String.valueOf(bytes / (1024 * 1024));
    }

    private static String pctTxt(double pct) {
        return pct < 0 ? ERISILEMEDI : one(pct);
    }

    private static String one(double v) {
        return String.format(Locale.US, "%.1f", v);
    }

    private static String two(double v) {
        return String.format(Locale.US, "%.2f", v);
    }
}
