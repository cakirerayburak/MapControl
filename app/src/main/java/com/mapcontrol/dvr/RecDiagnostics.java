// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): RecDiagnostics kayit oturumu performans
// sayaclari eklendi; kamera/cizim/swap/yazma gecikmeleri, hata anahtarlari ve PERF/RES/STALL/... ozet
// satirlari Android sinifi kullanmadan toplanir (JVM testleriyle korunur; saatleri cagiran gonderir).
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
// Bu dosya Apache License 2.0 kosullarina uygun olarak dagitilir; tam metin kok dizindeki LICENSE dosyasindadir.
package com.mapcontrol.dvr;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Kayit oturumu performans sayaclari (oturum basina bir nesne). Android sinifi kullanmaz: saatleri
 * cagiran taraf gonderir. Sicak yolda bellek ayrilmaz (onceden ayrilmis diziler, long halkalari);
 * uretim metotlari birkac thread'den cagrilabilir, kritik bolgeler kucuktur ve satir bicimleme
 * kilit disinda yapilir. Hicbir metot firlatmaz. Satir bicimi sabit:
 * "yyyy-MM-dd HH:mm:ss.SSS KIND t=<sn> anahtar=deger ..." (ASCII, degerlerde bosluk yok).
 *
 * Saat: nowMs parametreleri DURAGAN saattir (Android'de SystemClock.uptimeMillis); oturum suresi,
 * pencere ve t= bundan hesaplanir. Aracin saati ag saati gelince atlayabildigi icin duvar saati
 * yalniz satir basindaki tarih damgasi icin kullanilir (wallClock; kayit hattini etkilemez).
 *
 * Pencere/toplam: PERF satiri onceki ozetten beri 10 sn'lik pencereyi verir ve pencereyi sifirlar;
 * toplam sayclar SEGMENT, ROTATE ve END satirlarinda okunur.
 *
 * Gecikmeler (cizimMs/swapMs/yazMs) son {@link #RING_SIZE} ornek uzerinde min/ort/max/p95/p99 (ms).
 * Araliklar ve yazma gecikmeleri esik gruplarinda sayilir (bir olay yalniz gectigi en yuksek esikte):
 * ara80/ara200/ara1000 (> 80/200/1000 ms), t100 / t500 / t1000 (> 100 / 500 / 1000 ms).
 * Tam 1 sn ve daha uzun bir yazma ayrica STALL satiri tetikler.
 */
public final class RecDiagnostics {
    /** Gunluk bicim surumu; bicim degisirse artir. */
    public static final int FORMAT_VERSION = 1;
    /** Gecikme ornekleri: metrik basina tutulan en son ornek sayisi. */
    static final int RING_SIZE = 256;
    /** Ayri kayitta en fazla kamera kadar cikis (kodlayici + muxer). */
    static final int MAX_STREAMS = 4;
    /** Kayit kare araligi (25 fps -> 40 ms). */
    static final long RECORD_FRAME_NS = 1_000_000_000L / CameraRecorder.FPS;
    /** Cizim planlanan zamandan bundan fazla gec baslarsa "gec" sayilir. */
    static final long LATE_NS = 20_000_000L;
    static final long GAP80_NS = 80_000_000L;
    static final long GAP200_NS = 200_000_000L;
    static final long GAP1000_NS = 1_000_000_000L;
    static final long WRITE100_NS = 100_000_000L;
    static final long WRITE500_NS = 500_000_000L;
    static final long WRITE1000_NS = 1_000_000_000L;
    /** STALL satiri en fazla bu arayla yazilir. */
    static final long STALL_LINE_PERIOD_MS = 10_000;
    /** Ayni hata anahtari en fazla bu arayla yeniden loglanir. */
    static final long ERROR_RELOG_MS = 60_000;
    static final long PERF_PERIOD_MS = 10_000;
    static final long RES_PERIOD_MS = 30_000;
    /** Ayri tutulan hata anahtari sayisi; fazlasi tek kovada ("diger") sayilir. */
    static final int MAX_ERROR_KEYS = 8;
    private static final int CAMS = 4; // CameraHub.CAM_COUNT (sabit; Android sinifi yuklenmesin)
    private static final long NS_PER_MS = 1_000_000L;
    private static final String YOK = "yok";

    // Sayac indeksleri; adlarla kullanilir.
    static final int DRAWS = 0, DUP = 1, PARTIAL = 2, LATE = 3, SKIPPED = 4, TEMPO = 5,
            GAP80 = 6, GAP200 = 7, GAP1000 = 8, WRITES = 9, KEYFRAMES = 10, BYTES = 11,
            T100 = 12, T500 = 13, T1000 = 14, NCTR = 15;
    /** SEGMENT satirinda cikis basina verilen sayclar. */
    private static final int[] SEG_KEYS = {WRITES, BYTES, T100, T500, T1000};

    /** Pencere + oturum toplami (w PERF ile sifirlanir, c asla). */
    private static final class Ctr {
        long w;
        long c;

        void inc() {
            w++;
            c++;
        }

        void add(long v) {
            w += v;
            c += v;
        }

        /** Pencere degerini verir ve pencereyi sifirlar. */
        void take(long[] out, int i) {
            out[i] = w;
            w = 0;
        }
    }

    /** Gecikme ornekleri: en son RING_SIZE ornek; bicimleme kilit disinda kopyadan yapilir. */
    private static final class Ring {
        final long[] a = new long[RING_SIZE];
        int n;
        int pos;

        void add(long v) {
            a[pos] = v;
            pos = (pos + 1) & (RING_SIZE - 1);
            if (n < RING_SIZE) n++;
        }

        /** Ornekleri eski -> yeni sirayla kopyalar; adet doner. */
        int copyInto(long[] out) {
            for (int i = 0; i < n; i++) {
                out[i] = a[(pos - n + i) & (RING_SIZE - 1)];
            }
            return n;
        }
    }

    /** Hata anahtari: ilk mesaj saklanir, tekrarlar yalniz sayilir. */
    private static final class Err {
        final String key;
        String msg;
        long count;
        long lastLogMs = -1;

        Err(String key) {
            this.key = key;
        }
    }

    private final Consumer<String> emitter; // "log simdi" denilen satiri yazan taraf
    private final LongSupplier wallClock;   // duvar saati: yalniz tarih damgasi
    private final Object lock = new Object();
    private final long t0Ms;

    // kamera kareleri (cam-hub thread'leri)
    private final Ctr[] camFrames = new Ctr[CAMS];
    private final long[] camGaps80 = new long[CAMS];
    private final long[] camMaxGapNs = new long[CAMS];
    private final long[] camPrevNs = new long[CAMS];

    // kayit karesi (cam-gl; CPU yolunda kare kodlayiciya verilirken ayni metot)
    private final Ctr[] c = new Ctr[NCTR];
    private final Ring drawRing = new Ring();
    private final Ring swapRing = new Ring();
    private long winGapMaxNs;
    private long sessionGapMaxNs;

    // yazma + kodlayici (dvr-record)
    private final Ring writeRing = new Ring();
    private boolean stallFlag;
    private long stallMaxNs;
    private long sessionWriteMaxNs; // oturumun en uzun tek yazmasi (END satiri)
    private long lastStallLineMs = -1;
    private long firstOutputMs = -1;
    private String outFormatDesc;
    // cikis basina (ayri kayit) toplamlar [sayac][cikis]; SEGMENT onceki segment satirindan farki verir
    private final long[][] sTot = new long[NCTR][MAX_STREAMS];
    private final long[][] segBase = new long[NCTR][MAX_STREAMS];

    // hata anahtarlari + periyotlar
    private final Err[] errs = new Err[MAX_ERROR_KEYS + 1]; // son kova: tasanlar
    private long lastPerfMs;
    private long lastResMs;
    private long winStartMs;

    /**
     * sessionStartMs: duragan saatle oturum baslangici. wallClock: satir basindaki tarih damgasi
     * (null ise duvar saati). emitter: "log simdi" denilen satiri yazan taraf (null olabilir;
     * sayclar yine tutulur).
     */
    public RecDiagnostics(long sessionStartMs, LongSupplier wallClock, Consumer<String> emitter) {
        t0Ms = sessionStartMs;
        this.wallClock = wallClock != null ? wallClock : System::currentTimeMillis;
        this.emitter = emitter;
        for (int i = 0; i < CAMS; i++) {
            camFrames[i] = new Ctr();
            camPrevNs[i] = Long.MIN_VALUE; // henuz kare gelmedi
        }
        for (int i = 0; i < NCTR; i++) {
            c[i] = new Ctr();
        }
        lastPerfMs = sessionStartMs;
        lastResMs = sessionStartMs;
        winStartMs = sessionStartMs;
    }

    // ---------- Sicak yol ----------

    /** Bir kamera karesi geldi (CameraGlEngine.onFrame; kayda girmeyen kameralar dahil). */
    public void onCamFrame(int cam, long nowNs) {
        if (cam < 0 || cam >= CAMS) return;
        synchronized (lock) {
            camFrames[cam].inc();
            long prev = camPrevNs[cam];
            if (prev != Long.MIN_VALUE) {
                long gap = nowNs - prev;
                if (gap > camMaxGapNs[cam]) camMaxGapNs[cam] = gap;
                if (gap > GAP80_NS) camGaps80[cam]++;
            }
            camPrevNs[cam] = nowNs;
        }
    }

    /**
     * Bir kayit karesi kodlayiciya verildi (GL yolunda cizim; ayri kayitta oturum basina diger hedeflerin
     * toplami, CPU yolunda kare: draw/swap 0, gecikme ornegi tutulmaz). freshMask: son kayit karesinden
     * beri yeni kare gelen kaydedilen kameralar, liveMask: kaydedilen ve canli kameralar (bit i = kamera i).
     * sincePrevNs: onceki kayit karesinden geecen sure, lateNs: planlanan zamandan gecikme.
     */
    public void onRecord(long drawNs, long swapNs, int freshMask, int liveMask,
                         long sincePrevNs, long lateNs, boolean tempoReset) {
        synchronized (lock) {
            c[DRAWS].inc();
            int freshLive = freshMask & liveMask;
            if (freshLive == 0 && liveMask != 0) {
                c[DUP].inc(); // canli kayit kamerasinin hicbirinde yeni kare yok
            } else if (freshLive != liveMask) {
                c[PARTIAL].inc(); // bazi canli kameralar yeni kare vermedi
            }
            if (lateNs > LATE_NS) c[LATE].inc();
            if (sincePrevNs > 0) {
                long missed = sincePrevNs / RECORD_FRAME_NS - 1;
                if (missed > 0) c[SKIPPED].add(missed);
                if (sincePrevNs > GAP1000_NS) c[GAP1000].inc();
                else if (sincePrevNs > GAP200_NS) c[GAP200].inc();
                else if (sincePrevNs > GAP80_NS) c[GAP80].inc();
                if (sincePrevNs > winGapMaxNs) winGapMaxNs = sincePrevNs;
                if (sincePrevNs > sessionGapMaxNs) sessionGapMaxNs = sincePrevNs;
            }
            if (tempoReset) c[TEMPO].inc();
            if (drawNs > 0) drawRing.add(drawNs); // CPU yolunda draw/swap 0: gecikme ornegi yok sayilir
            if (swapNs > 0) swapRing.add(swapNs);
        }
    }

    /**
     * Bir writeSampleData bitti (stream: cikis sirasi, 0 = tek dosya). t100/t500/t1000: yazma
     * gecikmesinin 100/500/1000 ms esiklerini asma sayisi (her yazma yalniz gectigi en yuksek esikte).
     */
    public void onWrite(int stream, long writeNs, int writeBytes, boolean keyframe) {
        int s = stream >= 0 && stream < MAX_STREAMS ? stream : 0;
        synchronized (lock) {
            c[WRITES].inc();
            c[BYTES].add(writeBytes);
            sTot[WRITES][s]++;
            sTot[BYTES][s] += writeBytes;
            if (keyframe) c[KEYFRAMES].inc();
            writeRing.add(writeNs);
            if (writeNs > sessionWriteMaxNs) sessionWriteMaxNs = writeNs;
            if (writeNs > WRITE1000_NS) {
                c[T1000].inc();
                sTot[T1000][s]++;
            } else if (writeNs > WRITE500_NS) {
                c[T500].inc();
                sTot[T500][s]++;
            } else if (writeNs > WRITE100_NS) {
                c[T100].inc();
                sTot[T100][s]++;
            }
            if (writeNs >= WRITE1000_NS) { // tam 1 sn ve ustu: STALL satiri
                stallFlag = true;
                if (writeNs > stallMaxNs) stallMaxNs = writeNs;
            }
        }
    }

    /**
     * Tam 1 sn ve daha uzun surdukleri icin STALL satiri; en fazla 10 sn'de bir satir (aradaki yalniz
     * sayilir). Satir yoksa null (sicak yolda bellek ayirmaz). Sayclar her durumda tamdir.
     */
    public String takeStallLine(long nowMs) {
        long maxNs;
        long n100;
        long n500;
        long n1000;
        synchronized (lock) {
            if (!stallFlag) return null;
            stallFlag = false;
            if (lastStallLineMs >= 0 && nowMs - lastStallLineMs < STALL_LINE_PERIOD_MS) return null;
            lastStallLineMs = nowMs;
            maxNs = stallMaxNs;
            stallMaxNs = 0;
            n100 = c[T100].c;
            n500 = c[T500].c;
            n1000 = c[T1000].c;
        }
        return head(nowMs, "STALL") + " yazmaMs=" + ms(maxNs)
                + " t100=" + n100 + " t500=" + n500 + " t1000=" + n1000;
    }

    /**
     * Hata anahtari: ilk gorunum hemen loglanir; sonrakiler yalniz sayilir ve anahtar basina en fazla
     * 60 sn'de bir (tekrar sayisiyla) yeniden loglanir. En fazla {@link #MAX_ERROR_KEYS} ayri anahtar;
     * fazlasi "diger" kovasinda sayilir (asil anahtar mesajda). Satir emitter'a verilir; firlatmaz.
     */
    public void error(long nowMs, String key, String message) {
        String k = key != null ? key : "bilinmeyen";
        String loggedKey;
        String loggedMsg;
        long count;
        synchronized (lock) {
            Err e = findErr(k);
            e.count++;
            if (e.lastLogMs >= 0 && nowMs - e.lastLogMs < ERROR_RELOG_MS) return;
            e.lastLogMs = nowMs;
            if (e.msg == null) e.msg = e.key.equals(k) ? message : k + ":" + message;
            loggedKey = e.key;
            loggedMsg = e.msg;
            count = e.count;
        }
        String line = head(nowMs, "ERROR") + " hata=" + sanitize(loggedKey) + " tekrar=" + count
                + " mesaj=" + sanitize(truncate(loggedMsg, 160));
        Consumer<String> em = emitter;
        if (em != null) {
            try {
                em.accept(line);
            } catch (Throwable ignored) {
                // tani kaydi kaydi bozamaz
            }
        }
    }

    /** Kodlayicidan ilk ciktinin oturum baslangicindan gecikmesi (ms); yalniz ilk deger tutulur. */
    public void firstOutput(long delayMs) {
        synchronized (lock) {
            if (firstOutputMs < 0) firstOutputMs = delayMs;
        }
    }

    /** Kodlayici cikis bicimi (cagiranin verdigi aciklama); yalniz ilk deger tutulur. */
    public void outFormat(String desc) {
        if (desc == null) return;
        synchronized (lock) {
            if (outFormatDesc == null) outFormatDesc = truncate(desc, 120);
        }
    }

    /** Dongu ucu: bit 1 = 10 sn'lik PERF ozeti vakti geldi, bit 2 = 30 sn'lik RES ornegi vakti geldi. */
    public int tick(long nowMs) {
        int due = 0;
        synchronized (lock) {
            if (nowMs - lastPerfMs >= PERF_PERIOD_MS) {
                lastPerfMs = nowMs;
                due |= 1;
            }
            if (nowMs - lastResMs >= RES_PERIOD_MS) {
                lastResMs = nowMs;
                due |= 2;
            }
        }
        return due;
    }

    // ---------- Ozet satirlari ----------

    /** 10 sn'lik performans satiri; pencere sayclarini sifirlar. */
    public String perfLine(long nowMs) {
        try {
            return buildPerf(nowMs);
        } catch (Throwable t) {
            return null; // tani kaydi kaydi bozamaz
        }
    }

    private String buildPerf(long nowMs) {
        long winMs;
        long gapMax;
        long[] w = new long[NCTR];
        long[] camF = new long[CAMS];
        long[] drawLat = new long[RING_SIZE];
        long[] swapLat = new long[RING_SIZE];
        long[] writeLat = new long[RING_SIZE];
        int drawN;
        int swapN;
        int writeN;
        synchronized (lock) {
            winMs = Math.max(1, nowMs - winStartMs);
            winStartMs = nowMs;
            gapMax = winGapMaxNs;
            winGapMaxNs = 0;
            for (int i = 0; i < CAMS; i++) camFrames[i].take(camF, i);
            for (int i = 0; i < NCTR; i++) c[i].take(w, i);
            drawN = drawRing.copyInto(drawLat);
            swapN = swapRing.copyInto(swapLat);
            writeN = writeRing.copyInto(writeLat);
        }
        StringBuilder sb = new StringBuilder(352);
        sb.append(head(nowMs, "PERF"));
        for (int i = 0; i < CAMS; i++) {
            sb.append(" cam").append(i).append('=').append(one(camF[i] * 1000.0 / winMs)).append("fps");
        }
        sb.append(totals(w, null)); // pencere degerleri
        sb.append(" araMax=").append(ms(gapMax)).append("ms");
        sb.append(" cizimMs=").append(lat(drawLat, drawN));
        sb.append(" swapMs=").append(lat(swapLat, swapN));
        sb.append(" yazMs=").append(lat(writeLat, writeN));
        return sb.toString();
    }

    /**
     * Kapanan klip (segment): cikis basina kare/bayt/tikaniklik sayilari (onceki segment satirindan
     * fark) ve muxer kapatma/acma sureleri.
     */
    public String segment(long nowMs, int stream, String fileName, long durationMs, long stopMs, long openMs) {
        try {
            int s = stream >= 0 && stream < MAX_STREAMS ? stream : 0;
            long[] seg = new long[SEG_KEYS.length];
            synchronized (lock) {
                for (int i = 0; i < SEG_KEYS.length; i++) {
                    int k = SEG_KEYS[i];
                    seg[i] = sTot[k][s] - segBase[k][s];
                    segBase[k][s] = sTot[k][s];
                }
            }
            return head(nowMs, "SEGMENT") + " dosya=" + sanitize(fileName)
                    + " sure=" + one(durationMs / 1000.0) + "s"
                    + " kare=" + seg[0] + " mb=" + two(seg[1] / 1048576.0)
                    + " t100=" + seg[2] + " t500=" + seg[3] + " t1000=" + seg[4]
                    + " kapatMs=" + one(stopMs) + " acMs=" + one(openMs);
        } catch (Throwable t) {
            return null; // tani kaydi kaydi bozamaz
        }
    }

    /** Donusum basligi: gunluk dosyasi donerken oturum toplamlari yeni dosyaya tasinir. */
    public String rotateHeader(long nowMs) {
        try {
            long[] t = new long[NCTR];
            String errors;
            synchronized (lock) {
                for (int i = 0; i < NCTR; i++) t[i] = c[i].c;
                errors = errCountsLocked();
            }
            return head(nowMs, "ROTATE") + totals(t, errors);
        } catch (Throwable t) {
            return null; // tani kaydi kaydi bozamaz
        }
    }

    /** START satiri: secilen kodlayici, cozunurluk, mod, yol ve olculen/olculmeyen metrikler. */
    public String startLine(long nowMs, String codec, int width, int height, int kbps, String mode,
                            int rows, boolean glPath, boolean zeroCopy, String copyDemand,
                            boolean strict, String outDirPath) {
        try {
            return head(nowMs, "START")
                    + " codec=" + sanitize(codec)
                    + " cozunurluk=" + width + "x" + height
                    + " kbps=" + kbps
                    + " mod=" + sanitize(mode)
                    + " satir=" + rows
                    + " yol=" + (glPath ? "GL" : "CPU")
                    + " sifirKopya=" + (zeroCopy ? "acik" : "kapali")
                    + " kopya=" + sanitize(copyDemand)
                    + " kati=" + (strict ? "evet" : "hayir")
                    + " dizin=" + sanitize(outDirPath)
                    + " surum=" + FORMAT_VERSION
                    + " metrik=kamera,cizim,swap,yazma,kodlayici,kaynak"
                    + " eksik=gpu"
                    + " gpu=yok";
        } catch (Throwable t) {
            return null; // tani kaydi kaydi bozamaz
        }
    }

    /** END satiri: neden, son asama, sure, toplamlar ve ortalamalar, motor durumu. */
    public String endLine(long nowMs, String reason, String stage, boolean engineAlive) {
        try {
            long secMs = Math.max(1, nowMs - t0Ms);
            long[] t = new long[NCTR];
            long[] camF = new long[CAMS];
            long[] camGaps = new long[CAMS];
            long[] camMax = new long[CAMS];
            long[] writeLat = new long[RING_SIZE];
            long sessionGapMax;
            long firstOut;
            long writeMax;
            String fmt;
            String errors;
            int writeN;
            synchronized (lock) {
                for (int i = 0; i < NCTR; i++) t[i] = c[i].c;
                for (int i = 0; i < CAMS; i++) {
                    camF[i] = camFrames[i].c;
                    camGaps[i] = camGaps80[i];
                    camMax[i] = camMaxGapNs[i];
                }
                sessionGapMax = sessionGapMaxNs;
                firstOut = firstOutputMs;
                fmt = outFormatDesc;
                writeMax = sessionWriteMaxNs;
                errors = errCountsLocked();
                writeN = writeRing.copyInto(writeLat);
            }
            double sec = secMs / 1000.0;
            StringBuilder sb = new StringBuilder(448);
            sb.append(head(nowMs, "END"));
            sb.append(" neden=").append(sanitize(reason)).append(" asama=").append(sanitize(stage));
            sb.append(" sure=").append(one(sec)).append("s");
            for (int i = 0; i < CAMS; i++) {
                // kamera basina: ortanca fps / 80 ms'den uzun aralik / en uzun aralik
                sb.append(" cam").append(i).append('=').append(one(camF[i] / sec)).append("fps/")
                        .append(camGaps[i]).append('/').append(ms(camMax[i])).append("ms");
            }
            sb.append(totals(t, errors));
            sb.append(" araMax=").append(ms(sessionGapMax)).append("ms");
            sb.append(" yazMs=").append(lat(writeLat, writeN));
            sb.append(" yazMax=").append(writeMax > 0 ? ms(writeMax) + "ms" : YOK); // oturumun en uzun yazmasi
            sb.append(" ilkCikti=").append(firstOut < 0 ? YOK : one(firstOut) + "ms");
            sb.append(" bicim=").append(fmt != null ? sanitize(fmt) : YOK);
            sb.append(" motor=").append(engineAlive ? "canli" : "kapali");
            return sb.toString();
        } catch (Throwable t) {
            return null; // tani kaydi kaydi bozamaz
        }
    }

    // ---------- Yardimcilar ----------

    private Err findErr(String k) {
        for (Err e : errs) {
            if (e != null && e.key.equals(k)) return e;
        }
        for (int i = 0; i < MAX_ERROR_KEYS; i++) {
            if (errs[i] == null) {
                errs[i] = new Err(k);
                return errs[i];
            }
        }
        if (errs[MAX_ERROR_KEYS] == null) errs[MAX_ERROR_KEYS] = new Err("diger");
        return errs[MAX_ERROR_KEYS];
    }

    /** "anahtar:sayi,anahtar:sayi" ya da "yok"; cagiran lock'u tutar. */
    private String errCountsLocked() {
        StringBuilder sb = new StringBuilder(64);
        boolean first = true;
        for (Err e : errs) {
            if (e == null) continue;
            if (!first) sb.append(',');
            sb.append(e.key).append(':').append(e.count);
            first = false;
        }
        return first ? YOK : sb.toString();
    }

    /** PERF (pencere), ROTATE ve END (oturum toplami, errors dolu)'in ortak govdesi. */
    private static String totals(long[] t, String errors) {
        boolean session = errors != null;
        return " cizim=" + t[DRAWS] + (session ? " dusen=" + (t[DRAWS] - t[WRITES]) : "")
                + " tekrar=" + t[DUP] + " kismi=" + t[PARTIAL]
                + " gec=" + t[LATE] + " atlanan=" + t[SKIPPED] + " tempo=" + t[TEMPO]
                + " ara80=" + t[GAP80] + " ara200=" + t[GAP200] + " ara1000=" + t[GAP1000]
                + " t100=" + t[T100] + " t500=" + t[T500] + " t1000=" + t[T1000]
                + " kodlanan=" + t[WRITES] + " kf=" + t[KEYFRAMES] + " mb=" + two(t[BYTES] / 1048576.0)
                + (session ? " hata=" + errors : "");
    }

    private String head(long nowMs, String kind) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date(wallClock.getAsLong()))
                + ' ' + kind + " t=" + one((nowMs - t0Ms) / 1000.0);
    }

    /** min/ort/max/p95/p99 (ms); persantil = sirali ornekte ceil(p*n/100)-1 indeksi. */
    private static String lat(long[] a, int n) {
        if (n <= 0) return YOK;
        Arrays.sort(a, 0, n);
        double avg = 0;
        for (int i = 0; i < n; i++) avg += a[i];
        avg /= n;
        return ms(a[0]) + '/' + one(avg / NS_PER_MS) + '/' + ms(a[n - 1]) + '/'
                + ms(a[pctIdx(n, 95)]) + '/' + ms(a[pctIdx(n, 99)]);
    }

    /** Persantil indeksi: ceil(p*n/100)-1, sinirlara cekilir. */
    static int pctIdx(int n, int p) {
        int idx = (int) Math.ceil(p * (double) n / 100.0) - 1;
        return idx < 0 ? 0 : Math.min(idx, n - 1);
    }

    /** ns -> ms metni (tek hane). */
    private static String ms(long ns) {
        return one(ns / (double) NS_PER_MS);
    }

    /**
     * Degeri tek sozcuk yapar: bosluk, "=" ve diger ayiraclar '_', ASCII disi '_'; boylece her parca
     * "anahtar=deger" olarak ayristirilabilir.
     */
    static String sanitize(String v) {
        if (v == null) return YOK;
        StringBuilder sb = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9')
                    || ch == '.' || ch == '_' || ch == '/' || ch == ':' || ch == '+' || ch == '-' || ch == ',';
            sb.append(ok ? ch : '_');
        }
        return sb.toString();
    }

    private static String truncate(String s, int max) {
        return s != null && s.length() > max ? s.substring(0, max) : s;
    }

    private static String one(double v) {
        return String.format(Locale.US, "%.1f", v);
    }

    private static String two(double v) {
        return String.format(Locale.US, "%.2f", v);
    }
}
