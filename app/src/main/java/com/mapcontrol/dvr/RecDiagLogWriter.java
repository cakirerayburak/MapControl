// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): RecDiagLogWriter donen kayit gunlugu yazici
// eklendi (kayit-gunlugu.txt + .1..4, dosya basina 5 MB, en fazla 5 dosya); kuyrukta 100 satirdan
// fazlasi varsa opsiyonel satirlar atlanir (atlandi=N), 3 art arda IO hatasinda oturum icin kapanir.
// RES kaynak orneklemesi (/proc, /sys/class/thermal; okunamayan kaynak "erisilemedi") yalniz dvr-log
// thread'inde ve burada okunur. Android sinifi kullanmaz (JVM testi gecici klasorle calisir).
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
// Bu dosya Apache License 2.0 kosullarina uygun olarak dagitilir; tam metin kok dizindeki LICENSE dosyasindadir.
package com.mapcontrol.dvr;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Kayit gunlugu yazici: kayit klasorunde kayit-gunlugu.txt (guncel) + kayit-gunlugu.1..4.txt (eski),
 * dosya basina 5 MB, toplam en fazla 5 dosya. Donusum en eskiyi siler, digerlerini kaydirir ve yeni
 * dosyayi oturum toplamlarini tasiyan ROTATE satiriyla acar; baska hicbir dosyaya dokunulmaz.
 *
 * Tum dosya I/O dvr-log thread'indedir; kayit hattini (hub, GL, kayit) besleyen thread'ler yalniz
 * kuyruklar. Kuyrukta {@link #MAX_PENDING} satirdan fazlasi varsa opsiyonel satirlar (PERF) atlanir ve
 * yazilan satira "atlandi=N" notu duser; zorunlu satirlar (olay/ERROR/SEGMENT/END/STALL) asla
 * atlanmaz. 3 art arda I/O hatasinda oturum icin devre disi kalir (kayit surer).
 *
 * Saat: sureler duragan saatle (monoClock: Android'de SystemClock.uptimeMillis) olculur; RES satirinin
 * tarih damgasi yazildigi anda duvar saatinden alinir.
 */
final class RecDiagLogWriter {
    static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
    static final int KEEP_FILES = 5; // guncel + 4 eski
    static final int MAX_PENDING = 100;
    /** RES satirina alinan en fazla termal bolge sayisi. */
    static final int MAX_RES_ZONES = 6;
    /** Android'de /proc clock tick hizi (CLK_TCK) ve sayfa boyu; parametre, JVM testi baska deger verebilir. */
    static final int ANDROID_TICKS_PER_SEC = 100;
    static final int ANDROID_PAGE_BYTES = 4096;
    private static final String USB_LOG = CameraRecorder.USB_LOG_NAME;
    private static final String[] NAMED_THREADS = {"cam-gl", "cam-hub-0", "cam-hub-1",
            "cam-hub-2", "cam-hub-3", "dvr-record", "dvr-log"};
    private static final String ERISILEMEDI = "erisilemedi";

    private final File dir;
    private final Executor exec;
    private final long sessionStartMs;
    private final LongSupplier monoClock; // duragan saat: ilk ornek zamani
    private final long maxFileBytes;
    private final int ticksPerSec;
    private final int pageSize;
    private final Supplier<String> rotateHeader; // ROTATE satiri; null ise yazilmaz
    private final Runnable onDisable;
    private final ArrayDeque<String> queue = new ArrayDeque<>();
    private final Object queueLock = new Object();
    private boolean taskQueued;
    private int droppedLines; // queueLock altinda
    private int failStreak;
    private boolean headerPending;
    private volatile boolean disabled;

    // RES orneklemesi: yalniz dvr-log thread'i degistirir.
    String procRoot = "/proc";
    String thermalRoot = "/sys/class/thermal";
    private long lastResMs = -1;
    private long lastProcTicks = -1;
    private long lastSysBusy = -1;
    private long lastSysTotal = -1;
    private final TreeMap<String, Long> lastThreadTicks = new TreeMap<>();

    RecDiagLogWriter(File dir, Executor exec, long sessionStartMs, LongSupplier monoClock,
                     Supplier<String> rotateHeader, Runnable onDisable) {
        this(dir, exec, sessionStartMs, monoClock, MAX_FILE_BYTES, ANDROID_TICKS_PER_SEC,
                ANDROID_PAGE_BYTES, rotateHeader, onDisable);
    }

    RecDiagLogWriter(File dir, Executor exec, long sessionStartMs, LongSupplier monoClock,
                     long maxFileBytes, int ticksPerSec, int pageSize,
                     Supplier<String> rotateHeader, Runnable onDisable) {
        this.dir = dir;
        this.exec = exec;
        this.sessionStartMs = sessionStartMs;
        this.monoClock = monoClock != null ? monoClock : System::currentTimeMillis;
        this.maxFileBytes = maxFileBytes;
        this.ticksPerSec = ticksPerSec;
        this.pageSize = pageSize;
        this.rotateHeader = rotateHeader;
        this.onDisable = onDisable;
        try {
            // Ilk ornek hemen alinir: 30 sn sonraki ilk RES satiri gercek farki gosterir.
            long nowMs = this.monoClock.getAsLong();
            exec.execute(() -> resample(nowMs));
        } catch (Throwable ignored) {
        }
    }

    boolean isDisabled() {
        return disabled;
    }

    /** dvr-log thread'i: yalniz ornek alir, satir yazmaz (taban). */
    private void resample(long nowMs) {
        if (!disabled) {
            resLine(nowMs);
        }
    }

    /**
     * Satiri kuyruklar. important=false (PERF) kuyruk doluysa atlanir ve sonraki yazilan satira
     * "atlandi=N" olarak not edilir. Zorunlu satirlar hicbir kosulda atlanmaz.
     */
    void line(String s, boolean important) {
        if (disabled || s == null) return;
        synchronized (queueLock) {
            if (disabled) return;
            if (!important && queue.size() >= MAX_PENDING) {
                droppedLines++;
                return;
            }
            queue.addLast(s);
            if (!taskQueued) {
                taskQueued = true;
                try {
                    exec.execute(this::flush);
                } catch (Throwable t) {
                    taskQueued = false; // kuyrukta kalir; sonraki satirda yine denenir
                }
            }
        }
    }

    /** Kuyruktaki satirlari tek yazmada bosaltir (dvr-log thread'i). */
    private void flush() {
        List<String> batch;
        int dropped;
        synchronized (queueLock) {
            taskQueued = false;
            if (queue.isEmpty() || disabled) return;
            batch = new ArrayList<>(queue);
            queue.clear();
            dropped = takeDroppedLocked();
        }
        writeBatch(batch, dropped);
    }

    /** RES satirini olcup yazar; dvr-log thread'inden cagrilir (orneklemeyi kayit dongusunden uzak tutar). */
    void writeRes(long nowMs) {
        if (disabled) return;
        String line = resLine(nowMs);
        int dropped;
        synchronized (queueLock) {
            dropped = takeDroppedLocked();
        }
        writeBatch(Collections.singletonList(line), dropped);
    }

    private int takeDroppedLocked() {
        int n = droppedLines;
        droppedLines = 0;
        return n;
    }

    /** dvr-log thread'i: donusum gerekirse once yapilir, sonra tek acip tek yazma. */
    private void writeBatch(List<String> batch, int dropped) {
        try {
            File cur = new File(dir, USB_LOG);
            long bytes = 64;
            for (String l : batch) bytes += l.length() + 1;
            if (cur.length() > 0 && cur.length() + bytes > maxFileBytes) {
                rotate(cur);
                headerPending = true;
            }
            StringBuilder sb = new StringBuilder((int) Math.min(bytes + 512, 1 << 20));
            if (headerPending && rotateHeader != null) {
                String h = rotateHeader.get();
                if (h != null) sb.append(h).append('\n');
            }
            for (int i = 0; i < batch.size(); i++) {
                sb.append(batch.get(i));
                if (i == 0 && dropped > 0) sb.append(" atlandi=").append(dropped);
                sb.append('\n');
            }
            try (FileOutputStream out = new FileOutputStream(cur, true)) {
                out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
            headerPending = false;
            failStreak = 0;
        } catch (IOException | RuntimeException e) {
            // gunluk kaydin kendisini bozamaz; atlanan sayisi sonraki basarili satira tasinir
            synchronized (queueLock) {
                droppedLines += dropped;
            }
            if (++failStreak >= 3) disable();
        }
    }

    private void disable() {
        if (disabled) return;
        disabled = true;
        synchronized (queueLock) {
            queue.clear();
        }
        if (onDisable != null) {
            try {
                onDisable.run();
            } catch (Throwable ignored) {
            }
        }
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
        return i == 0 ? USB_LOG : "kayit-gunlugu." + i + ".txt";
    }

    // ---------- RES orneklemesi (yalniz dvr-log thread'i) ----------

    /**
     * 30 sn'lik kaynak satiri: islem/sistem/adli thread CPU % (gunlugun kendi thread'i dvr-log dahil),
     * kendi yerlesik bellek, sistemdeki bos bellek, termal bolge sicakliklari. Okunamayan her kaynak
     * "erisilemedi" yazar (tahmin yok); GPU kullanimi hic olculmedigi icin gpu=yok hep yazilir. nowMs
     * duragan saattir; tarih damgasi duvar saatinden (yazma aninda) gelir.
     */
    String resLine(long nowMs) {
        long elapsedMs = lastResMs < 0 ? -1 : nowMs - lastResMs;
        lastResMs = nowMs;
        StringBuilder sb = new StringBuilder(288);
        sb.append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
                        .format(new Date(System.currentTimeMillis())))
                .append(" RES t=").append(String.format(Locale.US, "%.1f", (nowMs - sessionStartMs) / 1000.0));
        long proc = parseProcStatTicks(readSmall(procRoot + "/self/stat"));
        sb.append(" islemCpu=").append(pctTxt(cpuPercent(lastProcTicks, proc, elapsedMs, ticksPerSec)));
        lastProcTicks = proc;
        long[] sys = parseCpuTimes(readSmall(procRoot + "/stat"));
        double sysPct = -1;
        if (sys != null) {
            sysPct = sysPercent(lastSysBusy, lastSysTotal, sys[0], sys[1]);
            lastSysBusy = sys[0];
            lastSysTotal = sys[1];
        }
        sb.append(" sistemCpu=").append(pctTxt(sysPct));
        appendThreadCpu(sb, elapsedMs);
        sb.append(" yerlesikMb=").append(mbTxt(residentBytes(readSmall(procRoot + "/self/statm"), pageSize)));
        sb.append(" musaitMb=").append(mbTxt(memAvailableBytes(readSmall(procRoot + "/meminfo"))));
        sb.append(" gpu=yok");
        appendThermal(sb);
        return sb.toString();
    }

    /**
     * cam-gl, cam-hub-*, dvr-record ve dvr-log (bu gunlugun kendi thread'i): bulunamayan/okunamayan ad
     * "erisilemedi"; diger thread'ler yazilmaz.
     */
    private void appendThreadCpu(StringBuilder sb, long elapsedMs) {
        TreeMap<String, Long> now = new TreeMap<>();
        File[] tids = new File(procRoot, "self/task").listFiles();
        if (tids != null) {
            for (File tid : tids) {
                String comm = readSmall(new File(tid, "comm").getPath());
                if (comm == null) continue;
                comm = comm.trim();
                if (!wantedThread(comm) || now.containsKey(comm)) continue;
                long ticks = parseProcStatTicks(readSmall(new File(tid, "stat").getPath()));
                if (ticks >= 0) now.put(comm, ticks);
            }
        }
        for (String name : NAMED_THREADS) {
            sb.append(' ').append(name).append('=').append(threadPct(name, now, elapsedMs));
        }
        for (String name : now.keySet()) { // diger cam-hub-* thread'leri, ad sirasinda
            if (!isNamedThread(name)) {
                sb.append(' ').append(name).append('=').append(threadPct(name, now, elapsedMs));
            }
        }
        lastThreadTicks.clear();
        lastThreadTicks.putAll(now);
    }

    private String threadPct(String name, TreeMap<String, Long> now, long elapsedMs) {
        Long cur = now.get(name);
        if (cur == null) return ERISILEMEDI;
        Long prev = lastThreadTicks.get(name);
        return pctTxt(cpuPercent(prev == null ? -1 : prev, cur, elapsedMs, ticksPerSec));
    }

    /** Termal bolgeler "tz<no>_<tur>=<mC>" (ad sirasinda); okunamayan sicaklik erisilemedi. */
    private void appendThermal(StringBuilder sb) {
        String[] zones = new File(thermalRoot).list();
        if (zones == null) {
            sb.append(" tz=").append(ERISILEMEDI);
            return;
        }
        Arrays.sort(zones);
        int written = 0;
        int extra = 0;
        for (String zone : zones) {
            if (!zone.startsWith("thermal_zone")) continue;
            if (written >= MAX_RES_ZONES) {
                extra++;
                continue;
            }
            String type = readSmall(new File(new File(thermalRoot, zone), "type").getPath());
            String temp = readSmall(new File(new File(thermalRoot, zone), "temp").getPath());
            sb.append(" tz").append(written).append('_')
                    .append(type == null ? "bolge" : zoneKey(type.trim())).append('=')
                    .append(temp != null ? temp.trim() : ERISILEMEDI);
            written++;
        }
        if (written == 0) sb.append(" tz=yok"); // klasor okunur ama bolge yok
        if (extra > 0) sb.append(" tzArtan=").append(extra);
    }

    /** Bolge turunden anahtar: yalniz harf/rakam/alt cizgi, en fazla 24 karakter. */
    private static String zoneKey(String type) {
        StringBuilder sb = new StringBuilder(Math.min(type.length(), 24));
        for (int i = 0; i < type.length() && sb.length() < 24; i++) {
            char ch = type.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9');
            sb.append(ok ? ch : '_');
        }
        return sb.length() > 0 ? sb.toString() : "bolge";
    }

    // ---------- Saf yardimcilar (JVM testleri) ----------

    private static boolean wantedThread(String comm) {
        return isNamedThread(comm) || comm.startsWith("cam-hub-");
    }

    private static boolean isNamedThread(String comm) {
        for (String n : NAMED_THREADS) {
            if (n.equals(comm)) return true;
        }
        return false;
    }

    /** Kucuk dosyayi okur; yoksa/okunamazsa null. */
    static String readSmall(String path) {
        try (FileInputStream in = new FileInputStream(path)) {
            byte[] buf = new byte[4096];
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

    /** /proc/<pid>/stat: utime + stime (14. ve 15. alan; komut adinda bosluk/parantez olabilir); hata: -1. */
    static long parseProcStatTicks(String stat) {
        if (stat == null) return -1;
        int close = stat.lastIndexOf(')');
        if (close < 0) return -1;
        String[] f = stat.substring(close + 1).trim().split(" +");
        if (f.length < 13) return -1;
        try {
            return Long.parseLong(f[11]) + Long.parseLong(f[12]);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** /proc/stat ilk "cpu" satiri: {mesgul, toplam} tick; hata: null. */
    static long[] parseCpuTimes(String procStat) {
        if (procStat == null) return null;
        int end = procStat.indexOf('\n');
        String line = (end < 0 ? procStat : procStat.substring(0, end)).trim();
        if (!line.startsWith("cpu ")) return null;
        String[] f = line.split(" +");
        long total = 0;
        long idle = 0;
        try {
            // user nice system idle iowait irq softirq steal (guest alanlari user icinde sayilmis gelir)
            for (int i = 1; i <= 8 && i < f.length; i++) {
                long v = Long.parseLong(f[i]);
                total += v;
                if (i == 4 || i == 5) idle += v; // idle + iowait
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return total == 0 ? null : new long[]{total - idle, total};
    }

    /** /proc/self/statm 2. alan (yerlesik sayfa) x sayfa boyu = bayt; hata: -1. */
    static long residentBytes(String statm, int pageBytes) {
        if (statm == null || pageBytes <= 0) return -1;
        String[] f = statm.trim().split(" +");
        if (f.length < 2) return -1;
        try {
            return Long.parseLong(f[1]) * pageBytes;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** /proc/meminfo MemAvailable (kB -> bayt); yoksa/hata: -1. */
    static long memAvailableBytes(String meminfo) {
        if (meminfo == null) return -1;
        for (String line : meminfo.split("\n")) {
            if (!line.startsWith("MemAvailable:")) continue;
            String[] f = line.trim().split(" +");
            if (f.length < 2) return -1;
            try {
                return Long.parseLong(f[1]) * 1024;
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        return -1;
    }

    /**
     * Iki ornek arasi CPU yuzdesi: delta tick / (gecen sn x tick hizi). Ilk ornek (prevTicks < 0),
     * sayac sifirlanmasi ya da gecersiz parametre: -1.
     */
    static double cpuPercent(long prevTicks, long curTicks, long elapsedMs, int ticksPerSec) {
        if (prevTicks < 0 || curTicks < prevTicks || elapsedMs <= 0 || ticksPerSec <= 0) return -1;
        return (curTicks - prevTicks) * 100_000.0 / (elapsedMs * ticksPerSec);
    }

    /** Sistem CPU yuzdesi: mesgul tick artisi / toplam tick artisi; ilk ornek: -1. */
    static double sysPercent(long prevBusy, long prevTotal, long busy, long total) {
        if (prevTotal < 0 || total <= prevTotal) return -1;
        return (busy - prevBusy) * 100.0 / (total - prevTotal);
    }

    private static String pctTxt(double pct) {
        return pct < 0 ? ERISILEMEDI : String.format(Locale.US, "%.1f", pct);
    }

    private static String mbTxt(long bytes) {
        return bytes < 0 ? ERISILEMEDI : String.valueOf(bytes / (1024 * 1024));
    }
}
