// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): SystemLoadLogWriter birim testleri eklendi
// (proc/sys ayristiricilar ve bosluklu/parantezli komut adi, ilk ornek + sayac sifirlanmasi, sistem CPU
// kaynak sirasi procStat -> bosSure -> surecler, ust-8 surec + cekirdek grubu + diger, sahte saatle
// 120 sn zamanlamasi ve kapanis ornegi, donen dosya siniri, KAYNAK yetenek satiri, cpufreq zaman-durum,
// gpu/termal, hicbir kaynagin okunmadigi izolasyon, hata atan executor, 3 hatada kapanma ve masaustu
// gercek /proc /sys ile ornek satir). Saatler testten verilir; test uyumaz.
// 2026-12-12 denetim testleri: termal tek kok + eksi sicak, diger sureclerin okunamadigi izin durumu,
// kaynak yeniden denemesi (10. ornek) ve basarinin yapiskanligi, oncekiYazmaMs/yazma toplamlari ve
// dosya sayaci, 60 sn alti ornek atlamasi ve 10 sn alti kapanis, mesgul/toplam CPU matematigi,
// ortIslem ayri paydasi, iplik adlarinin stat'tan okunmasi ve taranma siniri notu.
// 2026-12-12 ikinci tur: surec yuzdeleri tek cekirdek kapasitesinda (islemCpu ile ayni sayi),
// bosSure yedegi taze ciftle, termal yoklamasi ornegin okuyucusuyla ayni kokte, sinirli ornek
// dosya= sayaciyla gozlemlenir, test kokleri makineden bagimsiz.
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
// Bu dosya Apache License 2.0 kosullarina uygun olarak dagitilir; tam metin kok dizindeki LICENSE dosyasindadir.
package com.mapcontrol.dvr;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;

/** Tum sistem yuku gunlugu (SystemLoadLogWriter) JVM testleri; Android sinifi kullanilmaz. */
public class SystemLoadLogTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final long T0 = 1_794_416_400_000L; // oturum baslangici (duragan saat, ms)
    private static final long PERIOD = SystemLoadLogWriter.SAMPLE_PERIOD_MS; // 120 sn

    // ---------- Yardimcilar ----------

    /** Tek iplikli executor'un kuyrugu: kurucudaki taban okumasi kokler ayarlandiktan sonra calisir. */
    private static final class TaskQueue implements Executor {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();

        @Override
        public void execute(Runnable r) {
            tasks.addLast(r);
        }

        void drain() {
            Runnable r;
            while ((r = tasks.poll()) != null) {
                r.run();
            }
        }
    }

    private static void write(File f, String text) throws IOException {
        File parent = f.getParentFile();
        assertTrue(parent.isDirectory() || parent.mkdirs());
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static List<String> readLines(File f) throws IOException {
        List<String> out = new ArrayList<>();
        for (String l : new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n")) {
            if (!l.isEmpty()) out.add(l);
        }
        return out;
    }

    private static String kind(String line) {
        return line.split(" ")[2];
    }

    private static List<String> kinds(List<String> lines) {
        List<String> out = new ArrayList<>();
        for (String l : lines) out.add(kind(l));
        return out;
    }

    /** Satirin KIND ve t=... den sonraki "anahtar=deger" parcalarini esleye doldurur. */
    private static Map<String, String> kv(String line) {
        Map<String, String> m = new HashMap<>();
        String[] t = line.split(" ");
        for (int i = 3; i < t.length; i++) {
            int eq = t[i].indexOf('=');
            assertTrue("anahtar=deger bekleniyor: " + t[i], eq > 0);
            m.put(t[i].substring(0, eq), t[i].substring(eq + 1));
        }
        return m;
    }

    /** Bicim sozlesmesi: ASCII, cift bosluk yok, baslik bicimli, her parca anahtar=deger. */
    private static void assertLineFormat(String line) {
        assertNotNull(line);
        for (int i = 0; i < line.length(); i++) {
            assertTrue("ASCII disi karakter: " + line, line.charAt(i) >= 32 && line.charAt(i) <= 126);
        }
        assertFalse("cift bosluk: " + line, line.contains("  "));
        assertTrue("baslik bicimi bozuk: " + line,
                line.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3} [A-Z]+ t=\\d+\\.\\d( \\S+)*"));
        for (Map.Entry<String, String> e : kv(line).entrySet()) {
            assertTrue("anahtar adi gecersiz: " + e.getKey() + " / " + line,
                    e.getKey().matches("[A-Za-z][A-Za-z0-9_.-]*"));
            assertFalse("degerde '=' olmamali: " + line, e.getValue().contains("="));
        }
    }

    private static List<File> logFiles(File dir) {
        List<File> out = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && f.getName().matches("sistem-gunlugu(\\.[1-4])?\\.txt")) {
                    out.add(f);
                }
            }
        }
        return out;
    }

    /** Tek cekirdek kapasitesi yuzdesi bekleneni: tik farki / (gecen sn x tik hizi) x 100 (tek hane). */
    private static String pct(long deltaTicks, long elapsedMs, int ticksPerSec) {
        return String.format(Locale.US, "%.1f", deltaTicks * 100_000.0 / (elapsedMs * (double) ticksPerSec));
    }

    /** Tum cekirdek kapasitesi yuzdesi bekleneni; yalniz surecler(yaklasik) sistem yedegi icin. */
    private static String pctTumCekirdek(long deltaTicks, long elapsedMs, int ticksPerSec) {
        int cores = Runtime.getRuntime().availableProcessors();
        return String.format(Locale.US, "%.1f", deltaTicks * 100_000.0 / (elapsedMs * (double) ticksPerSec * cores));
    }

    // ---------- Ayristiricilar ----------

    @Test
    public void procAyristiricilari_boslukluParantezliAdVeBozukGirdiler() {
        // comm bosluk/parantez icerebilir: pid, son ')' e kadar ad, ppid ve tikler
        SystemLoadLogWriter.ProcStat ps = SystemLoadLogWriter.parseProcStat(
                "105 (my app (v2)) R 1 2 3 4 5 6 7 8 9 10 100 50 0 0\n");
        assertEquals(105, ps.pid);
        assertEquals("my app (v2)", ps.comm);
        assertEquals(1, ps.ppid);
        assertEquals(100, ps.utime);
        assertEquals(50, ps.stime);
        assertNull(SystemLoadLogWriter.parseProcStat(null));
        assertNull(SystemLoadLogWriter.parseProcStat("bozuk"));
        assertNull(SystemLoadLogWriter.parseProcStat("1 (x) R 1 2 3"));
        assertNull(SystemLoadLogWriter.parseProcStat("abc (x) R 1 2 3 4 5 6 7 8 9 10 1 1 0 0")); // pid sayi degil
        assertNull(SystemLoadLogWriter.parseProcStat("105 (x) R 1 2 3 4 5 6 7 8 9 10 ten 1 0 0")); // utime sayi degil
        // coklu bosluk ve satir sonu da ayristirilir (regex'siz tarayici)
        SystemLoadLogWriter.ProcStat bosluklu = SystemLoadLogWriter.parseProcStat(
                "9 (x y) R   1    2   3 4 5 6 7 8 9 10   5  6 0 0\n");
        assertEquals(1, bosluklu.ppid);
        assertEquals(5, bosluklu.utime);
        assertEquals(6, bosluklu.stime);

        // /proc/stat: toplam - idle - iowait = mesgul; cpuN satirlari cekirdek dizisi
        SystemLoadLogWriter.CpuSnap cpu = SystemLoadLogWriter.parseCpuStat(
                "cpu  100 0 0 900 0 0 0 0 0 0\ncpu0 100 0 0 900 0 0 0 0 0 0\nintr 1 2 3\n");
        assertEquals(100, cpu.busy);
        assertEquals(1000, cpu.total);
        assertEquals(900, cpu.idle);
        assertEquals(1, cpu.coreBusy.length);
        assertEquals(100, cpu.coreBusy[0]);
        // guest/guest_nice toplama katilmaz (Linux onu user icine sayar); steal sayilir
        SystemLoadLogWriter.CpuSnap guestlu = SystemLoadLogWriter.parseCpuStat(
                "cpu  100 0 0 900 0 0 100 0 500 600\n");
        assertEquals(1100, guestlu.total);
        assertEquals(200, guestlu.busy);
        assertEquals(100, guestlu.softirq);
        SystemLoadLogWriter.CpuSnap eksik = SystemLoadLogWriter.parseCpuStat("cpu  10 0 10 60 20 0 0 0\n");
        assertEquals(20, eksik.busy); // eksik son alanlar 0 sayilir
        assertEquals(100, eksik.total);
        assertNull(eksik.coreBusy); // cpuN satiri yok
        assertNull(SystemLoadLogWriter.parseCpuStat(null));
        assertNull(SystemLoadLogWriter.parseCpuStat("intr 1 2 3"));
        assertNull(SystemLoadLogWriter.parseCpuStat("cpu  abc 0 0 900 0 0 0"));

        assertArrayEquals(new long[]{600_000, 480_000}, SystemLoadLogWriter.parseUptimeMs("600.00 480.00\n"));
        assertNull(SystemLoadLogWriter.parseUptimeMs("600.00"));
        assertNull(SystemLoadLogWriter.parseUptimeMs("x y"));
        assertArrayEquals(new double[]{1.5, 1.2, 0.9},
                SystemLoadLogWriter.parseLoadavg("1.50 1.20 0.90 2/345 1234\n"), 1e-9);
        assertNull(SystemLoadLogWriter.parseLoadavg("1.5 1.2"));
        assertNull(SystemLoadLogWriter.parseLoadavg("a b c"));

        long[] psi = SystemLoadLogWriter.parsePsiTotal(
                "some avg10=0.00 avg60=0.00 avg300=0.00 total=1000\n"
                        + "full avg10=0.00 avg60=0.00 avg300=0.00 total=250\n");
        assertEquals(1000, psi[0]);
        assertEquals(250, psi[1]);
        long[] psi2 = SystemLoadLogWriter.parsePsiTotal("some avg10=0.00 avg60=0.00 avg300=0.00 total=7\n");
        assertEquals(7, psi2[0]);
        assertEquals(-1, psi2[1]); // cpu PSI'da full satiri yok
        assertNull(SystemLoadLogWriter.parsePsiTotal("full avg10=0 total=5\n"));
        assertNull(SystemLoadLogWriter.parsePsiTotal(null));
        assertNull(SystemLoadLogWriter.parsePsiTotal("some avg10=bozuk total=x\n"));

        // meminfo: eksik alan -1 kalir
        long[] mi = SystemLoadLogWriter.parseMeminfo(
                "MemTotal: 100 kB\nMemFree: 50 kB\nCached: 10 kB\nSwapTotal: 200 kB\n");
        assertArrayEquals(new long[]{100 * 1024, 50 * 1024, -1, 10 * 1024, -1, 200 * 1024, -1}, mi);
        assertNull(SystemLoadLogWriter.parseMeminfo(null));
        // bozuk deger -1 kalir; dosya okundugu icin dizi doner (yok sayilmaz)
        assertArrayEquals(new long[]{-1, -1, -1, -1, -1, -1, -1},
                SystemLoadLogWriter.parseMeminfo("MemTotal: x kB\n"));

        assertArrayEquals(new long[]{4096, 8192}, SystemLoadLogWriter.parseSelfIo(
                "rchar: 100\nwchar: 5\nread_bytes: 4096\nwrite_bytes: 8192\n"));
        assertNull(SystemLoadLogWriter.parseSelfIo("read_bytes: 1\n")); // write_bytes yok
        assertNull(SystemLoadLogWriter.parseSelfIo(null));

        // time_in_state: bozuk satir atlanir
        SystemLoadLogWriter.TisSnap tis = SystemLoadLogWriter.parseTimeInState("policy0",
                "1500000 100\n1958400 900\nbozuk satir\n300000 5\n");
        assertEquals("policy0", tis.policy);
        assertArrayEquals(new long[]{1500000, 1958400, 300000}, tis.freq);
        assertArrayEquals(new long[]{100, 900, 5}, tis.time);
        assertNull(SystemLoadLogWriter.parseTimeInState("policy0", null));
        assertNull(SystemLoadLogWriter.parseTimeInState("policy0", "yeksatir\n"));

        assertArrayEquals(new long[]{1234, 5678}, SystemLoadLogWriter.parseGpuBusy("1234 5678\n"));
        assertNull(SystemLoadLogWriter.parseGpuBusy("1234"));
        assertNull(SystemLoadLogWriter.parseGpuBusy(null));

        assertEquals("ok", SystemLoadLogWriter.stateTxt(SystemLoadLogWriter.RD_OK));
        assertEquals("yok", SystemLoadLogWriter.stateTxt(SystemLoadLogWriter.RD_MISSING));
        assertEquals("erisilemedi(izin)", SystemLoadLogWriter.stateTxt(SystemLoadLogWriter.RD_DENIED));
        assertEquals("erisilemedi(okuma)", SystemLoadLogWriter.stateTxt(SystemLoadLogWriter.RD_ERROR));
    }

    // ---------- Delta / yuzde / ilk ornek / sifirlanma ----------

    @Test
    public void ornekSatiri_deltaYuzdesiIlkOrnekVeSayacSifirlanmasi() throws IOException {
        File dir = tmp.newFolder("delta");
        File proc = tmp.newFolder("proc");
        write(new File(proc, "stat"), "cpu  100 0 0 900 0 0 0 0 0 0\ncpu0 100 0 0 900 0 0 0 0 0 0\n");
        write(new File(proc, "self/stat"), "9 (benim islem) R 1 2 3 4 5 6 7 8 9 10 1000 0 0 0\n");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0,
                5_000_000, 100, 4096, null, null);
        w.procRoot = proc.getAbsolutePath();
        w.sysRoot = "/yok/sys";
        q.drain(); // taban: KAYNAK + ilk snapshot
        File log = new File(dir, SystemLoadLogWriter.name(0));
        assertEquals(1, readLines(log).size());
        // cekirdek sayisi /proc/stat'taki cpuN satirlarindan gelir (JVM degeri degil)
        assertEquals("1", kv(readLines(log).get(0)).get("cekirdek"));

        // +120 sn: mesgul 100 -> 300, toplam 1000 -> 1800; cpu0 mesgul 100 -> 200, toplam 1000 -> 1700
        write(new File(proc, "stat"), "cpu  300 0 0 1500 0 0 0 0 0 0\ncpu0 200 0 0 1500 0 0 0 0 0 0\n");
        write(new File(proc, "self/stat"), "9 (benim islem) R 1 2 3 4 5 6 7 8 9 10 2200 0 0 0\n");
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        Map<String, String> r = kv(readLines(log).get(1));
        assertLineFormat(readLines(log).get(1));
        assertEquals("120.0", r.get("aralik"));
        // mesgul fark / toplam fark x 100 = 200 x 100 / 800
        assertEquals("25.0", r.get("sistemCpu"));
        assertEquals("procStat", r.get("sistemKaynak"));
        assertEquals("0.0", r.get("iowait"));
        assertEquals("0.0", r.get("irq"));
        assertEquals("0.0", r.get("softirq"));
        // per-c ekirdek: ayni kural tek cekirdegin kendi toplamina gore (100 x 100 / 700)
        assertEquals(String.format(Locale.US, "%.1f", 100 * 100.0 / 700.0), r.get("c0"));
        assertEquals("10.0", r.get("islemCpu")); // 1200 tik / (120 sn x 100): % tek cekirdek
        assertEquals("10.0", r.get("islemKullanici")); // utime 1000 -> 2200
        assertEquals("0.0", r.get("islemSistem")); // stime 0 -> 0
        assertEquals("yok", r.get("oncekiYazmaMs")); // ilk ornekten once ekleme olculmez

        // +240 sn: sayaclar sifirlandi (toplam dustu): -1 -> erisilemedi; yeni taban alinir
        write(new File(proc, "stat"), "cpu  10 0 0 20 0 0 0 0 0 0\n");
        write(new File(proc, "self/stat"), "9 (benim islem) R 1 2 3 4 5 6 7 8 9 10 10 0 0 0\n");
        clock[0] = T0 + 2 * PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        List<String> lines = readLines(log);
        r = kv(lines.get(2));
        assertEquals("erisilemedi", r.get("sistemCpu"));
        assertEquals("erisilemedi", r.get("sistemKaynak"));
        assertEquals("erisilemedi", r.get("islemCpu")); // islem tikleri de geri gitti
        assertEquals("erisilemedi", r.get("c")); // cpuN satiri bu ornekte yok: c=erisilemedi
        assertFalse(r.containsKey("c0"));
        assertTrue(Long.parseLong(r.get("oncekiYazmaMs")) >= 0); // Onceki ekleme suresi sayisal
        // toparlanma: +360 sn tikler buyur, artik yeni tabandan fark alinir
        write(new File(proc, "stat"), "cpu  60 0 0 1000 0 0 0 0 0 0\ncpu0 60 0 0 1000 0 0 0 0 0 0\n");
        clock[0] = T0 + 3 * PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        r = kv(readLines(log).get(3));
        // mesgul 10 -> 60, toplam 30 -> 1060: 50 x 100 / 1030
        assertEquals(String.format(Locale.US, "%.1f", 50 * 100.0 / 1030.0), r.get("sistemCpu"));
        assertEquals("procStat", r.get("sistemKaynak"));
    }

    /** Kurucudaki taban gorevi kayboldugunda ilk ornek fark alamaz: aralik=yok, yuzdeler erisilemedi. */
    @Test
    public void ilkOrnek_tabanYoksaFarkYazilmazAnlikDegerlerYazilir() throws IOException {
        File dir = tmp.newFolder("ilk");
        long[] clock = {T0};
        int[] skipped = {0};
        Executor tabaniAtla = r -> {
            if (skipped[0]++ > 0) r.run(); // taban gorevi yutulur
        };
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, tabaniAtla, T0, () -> clock[0], () -> T0,
                5_000_000, 100, 4096, null, null);
        w.procRoot = "/yok/proc";
        w.sysRoot = "/yok/sys";
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]); // dogrudan calisir: taban olmadan ilk ornek
        File log = new File(dir, SystemLoadLogWriter.name(0));
        List<String> lines = readLines(log);
        assertEquals(1, lines.size());
        assertEquals("SISTEM", kind(lines.get(0)));
        Map<String, String> r = kv(lines.get(0));
        assertEquals("yok", r.get("aralik"));
        assertEquals("erisilemedi", r.get("sistemCpu"));
        assertEquals("erisilemedi", r.get("islemCpu"));
        assertEquals("erisilemedi", r.get("bellek"));
        assertEquals("yok", r.get("frekans"));
        assertEquals("yok", r.get("sicaklik"));
        assertFalse(w.isDisabled()); // ornek yazildi: hata degil
    }

    // ---------- Sistem CPU kaynak sirasi ----------

    @Test
    public void sistemCpuKaynakSirasi_bosSureVeSureclerYedekleri() throws IOException {
        // 1) /proc/stat yok, uptime var: bosSure(yaklasik); cekirdek sayisi JVM'den (cpuN dizini de yok)
        File dir1 = tmp.newFolder("s1");
        File proc1 = tmp.newFolder("proc1");
        write(new File(proc1, "uptime"), "100.00 60.00\n");
        TaskQueue q1 = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w1 = new SystemLoadLogWriter(dir1, q1, T0, () -> clock[0], () -> T0, null, null);
        w1.procRoot = proc1.getAbsolutePath();
        w1.sysRoot = "/yok/sys";
        q1.drain();
        write(new File(proc1, "uptime"), "220.00 108.00\n"); // bos sure +48.000 ms
        clock[0] = T0 + PERIOD;
        w1.requestSample(clock[0]);
        q1.drain();
        int cores = Runtime.getRuntime().availableProcessors();
        String expected = String.format(Locale.US, "%.1f",
                Math.max(0.0, 100.0 - 48_000.0 * 100.0 / (PERIOD * cores)));
        Map<String, String> r = kv(readLines(new File(dir1, SystemLoadLogWriter.name(0))).get(1));
        assertEquals("bosSure(yaklasik)", r.get("sistemKaynak"));
        assertEquals(expected, r.get("sistemCpu"));

        // 2) stat ve uptime da yok, surec stat'lari okunuyor: surecler(yaklasik)
        File dir2 = tmp.newFolder("s2");
        File proc2 = tmp.newFolder("proc2");
        write(new File(proc2, "self/stat"), "9 (benim islem) R 1 2 3 4 5 6 7 8 9 10 50 0 0 0\n");
        write(new File(proc2, "100/stat"), "100 (uyg one) R 1 2 3 4 5 6 7 8 9 10 100 0 0 0\n");
        write(new File(proc2, "101/stat"), "101 (uyg two) R 1 2 3 4 5 6 7 8 9 10 30 20 0 0\n");
        TaskQueue q2 = new TaskQueue();
        clock[0] = T0; // 1. agacin zamani geri sarilir: yeni yazicinin tabani T0'da alinir
        SystemLoadLogWriter w2 = new SystemLoadLogWriter(dir2, q2, T0, () -> clock[0], () -> T0, null, null);
        w2.procRoot = proc2.getAbsolutePath();
        w2.sysRoot = "/yok/sys";
        q2.drain();
        write(new File(proc2, "100/stat"), "100 (uyg one) R 1 2 3 4 5 6 7 8 9 10 400 0 0 0\n");   // +300
        write(new File(proc2, "101/stat"), "101 (uyg two) R 1 2 3 4 5 6 7 8 9 10 30 70 0 0\n");   // +50
        write(new File(proc2, "self/stat"), "9 (benim islem) R 1 2 3 4 5 6 7 8 9 10 150 0 0 0\n"); // +100
        clock[0] = T0 + PERIOD;
        w2.requestSample(clock[0]);
        q2.drain();
        r = kv(readLines(new File(dir2, SystemLoadLogWriter.name(0))).get(1));
        assertEquals("surecler(yaklasik)", r.get("sistemKaynak"));
        assertEquals(pctTumCekirdek(350, PERIOD, 100), r.get("sistemCpu")); // 300 + 50 tik, tum cekirdek kapasitesi
        assertEquals("0.8", r.get("islemCpu")); // self/stat 50 -> 150: 100 tik / (120 sn x 100)
    }

    /**
     * bosSure yedegi yalniz bu araliga ait taze ciftle hesaplanir: proc/stat iki ornek boyunca
     * okunur (uptime arka planda tazelenir), sonra kaybolur; ucuncu ornek eskimis tabanla degil
     * onceki ornekle hesaplar. Eskimis taban kullanilsaydi 30 sn'lik bos sure farki 120 sn'lik
     * araliga bolunup kapaya vurur ve akla yakin gorunumlu ama yanlis 0.0 yazilirdi.
     */
    @Test
    public void bosSureYedegi_tazeCiftIleHesaplanirEskiTabanlaDegil() throws IOException {
        File dir = tmp.newFolder("uptaze");
        File proc = tmp.newFolder("proc");
        // cpu0+cpu1: cekirdek sayisi makineden bagimsiz 2 (KAYNAK'tan cache'lenir)
        write(new File(proc, "stat"),
                "cpu  100 0 0 900 0 0 0 0 0 0\ncpu0 50 0 0 450 0 0 0 0 0 0\ncpu1 50 0 0 450 0 0 0 0 0 0\n");
        write(new File(proc, "self/stat"), "7 (benim) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        write(new File(proc, "uptime"), "60.00 30.00\n");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = proc.getAbsolutePath();
        w.sysRoot = "/yok/sys";
        q.drain();
        assertEquals("2", kv(readLines(new File(dir, SystemLoadLogWriter.name(0))).get(0)).get("cekirdek"));
        File log = new File(dir, SystemLoadLogWriter.name(0));
        // ornek 1 ve 2: proc/stat okunuyor -> sistemCpu procStat'tan; uptime yine de her ornekte
        // tazelenir (150 sn, sonra 270 sn bos sure)
        write(new File(proc, "stat"),
                "cpu  200 0 0 1900 0 0 0 0 0 0\ncpu0 100 0 0 950 0 0 0 0 0 0\ncpu1 100 0 0 950 0 0 0 0 0 0\n");
        write(new File(proc, "uptime"), "180.00 150.00\n");
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        assertEquals("procStat", kv(readLines(log).get(1)).get("sistemKaynak"));
        write(new File(proc, "stat"),
                "cpu  300 0 0 2900 0 0 0 0 0 0\ncpu0 150 0 0 1450 0 0 0 0 0 0\ncpu1 150 0 0 1450 0 0 0 0 0 0\n");
        write(new File(proc, "uptime"), "300.00 270.00\n");
        clock[0] = T0 + 2 * PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        assertEquals("procStat", kv(readLines(log).get(2)).get("sistemKaynak"));
        // ornek 3: proc/stat kaybolur; yedek onceki ornege ait taze degerle hesaplanir:
        // bos sure 270 -> 390 sn (120 sn artis, aralik da 120 sn, 2 cekirdek) -> %50 mesgul
        assertTrue(new File(proc, "stat").delete());
        write(new File(proc, "uptime"), "420.00 390.00\n");
        clock[0] = T0 + 3 * PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        Map<String, String> r = kv(readLines(log).get(3));
        assertEquals("bosSure(yaklasik)", r.get("sistemKaynak"));
        assertEquals("50.0", r.get("sistemCpu")); // eski tabanla hesap: (360 sn bos) -> kapaya vurup 0.0
    }

    // ---------- Ust-8 surec, cekirdek grubu, diger ----------

    @Test
    public void enYuksekSurecler_cekirdekGrubuVeDiger() throws IOException {
        File dir = tmp.newFolder("top");
        File proc = tmp.newFolder("proc");
        write(new File(proc, "self/stat"), "9 (benim islem) R 1 2 3 4 5 6 7 8 9 10 10 0 0 0\n");
        write(new File(proc, "2/stat"), "2 (kthreadd) S 0 0 0 0 0 0 0 0 0 0 10 0 0 0\n");        // pid 2: cekirdek isi
        write(new File(proc, "10/stat"), "10 (kworker/0:0) S 2 2 3 4 5 6 7 8 9 10 30 10 0 0\n"); // ppid 2: cekirdek isi
        write(new File(proc, "100/stat"), "100 (my app (v2)) R 1 2 3 4 5 6 7 8 9 10 500 0 0 0\n");
        write(new File(proc, "101/stat"), "101 (uyg-iki) R 1 2 3 4 5 6 7 8 9 10 100 0 0 0\n");
        write(new File(proc, "102/stat"), "102 (uyg-uc) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        write(new File(proc, "103/stat"), "103 (uyg-dort) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        write(new File(proc, "104/stat"), "104 (uyg-bes) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        write(new File(proc, "105/stat"), "105 (uyg-alti) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        write(new File(proc, "106/stat"), "106 (uyg-yedi) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        write(new File(proc, "107/stat"), "107 (uyg-sekiz) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        write(new File(proc, "108/stat"), "108 (uyg-dokuz) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        write(new File(proc, "109/stat"), "109 (uyg-on) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = proc.getAbsolutePath();
        w.sysRoot = "/yok/sys"; // makineden bagimsizlik: gercek /sys'e bakma
        q.drain();
        write(new File(proc, "2/stat"), "2 (kthreadd) S 0 0 0 0 0 0 0 0 0 0 30 0 0 0\n");         // +20
        write(new File(proc, "10/stat"), "10 (kworker/0:0) S 2 2 3 4 5 6 7 8 9 10 80 10 0 0\n");  // +50
        write(new File(proc, "100/stat"), "100 (my app (v2)) R 1 2 3 4 5 6 7 8 9 10 950 0 0 0\n"); // +450
        write(new File(proc, "101/stat"), "101 (uyg-iki) R 1 2 3 4 5 6 7 8 9 10 400 0 0 0\n");   // +300
        write(new File(proc, "102/stat"), "102 (uyg-uc) R 1 2 3 4 5 6 7 8 9 10 200 0 0 0\n");    // +200
        write(new File(proc, "103/stat"), "103 (uyg-dort) R 1 2 3 4 5 6 7 8 9 10 150 0 0 0\n");  // +150
        write(new File(proc, "104/stat"), "104 (uyg-bes) R 1 2 3 4 5 6 7 8 9 10 100 0 0 0\n");   // +100
        write(new File(proc, "105/stat"), "105 (uyg-alti) R 1 2 3 4 5 6 7 8 9 10 50 0 0 0\n");   // +50
        write(new File(proc, "106/stat"), "106 (uyg-yedi) R 1 2 3 4 5 6 7 8 9 10 40 0 0 0\n");   // +40
        write(new File(proc, "107/stat"), "107 (uyg-sekiz) R 1 2 3 4 5 6 7 8 9 10 30 0 0 0\n");  // +30
        write(new File(proc, "108/stat"), "108 (uyg-dokuz) R 1 2 3 4 5 6 7 8 9 10 20 0 0 0\n");  // +20 (diger)
        write(new File(proc, "109/stat"), "109 (uyg-on) R 1 2 3 4 5 6 7 8 9 10 10 0 0 0\n");     // +10 (diger)
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        String line = readLines(new File(dir, SystemLoadLogWriter.name(0))).get(1);
        assertLineFormat(line);
        Map<String, String> r = kv(line);
        assertEquals("12", r.get("surecGorunen"));
        assertEquals("12", r.get("surecOkunan"));
        assertEquals("my_app__v2_:" + pct(450, PERIOD, 100), r.get("top1"));
        assertEquals("uyg-iki:" + pct(300, PERIOD, 100), r.get("top2"));
        assertEquals("uyg-sekiz:" + pct(30, PERIOD, 100), r.get("top8"));
        assertFalse(r.containsKey("top9"));
        assertEquals(pct(70, PERIOD, 100), r.get("cekirdek")); // kthreadd +20, kworker +50
        assertEquals(pct(30, PERIOD, 100), r.get("diger"));    // kalan iki surec +20 +10
        // cekirdek isleri top listesine girmez
        for (Map.Entry<String, String> e : r.entrySet()) {
            if (e.getKey().startsWith("top")) {
                assertFalse("cekirdek isi ust-8'e girmemeli: " + e.getValue(),
                        e.getValue().startsWith("kthreadd:") || e.getValue().startsWith("kworker/0:0:"));
            }
        }
    }

    // ---------- Zamanlama ----------

    @Test
    public void zamanlama_120sndenOnceOrnekYokKapanistaSon() throws IOException {
        File dir = tmp.newFolder("zaman");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = "/yok/proc";
        w.sysRoot = "/yok/sys";
        File log = new File(dir, SystemLoadLogWriter.name(0));
        assertFalse("taban gorevi kuyruktan cikmadan yazilmaz", log.exists());
        q.drain();
        assertEquals(Collections.singletonList("KAYNAK"), kinds(readLines(log)));

        w.requestSample(T0 + PERIOD - 1);
        assertEquals(0, q.tasks.size()); // 120 sn dolmadan gorev yok
        w.requestSample(T0 + PERIOD);
        assertEquals(1, q.tasks.size());
        clock[0] = T0 + PERIOD; // yurutucu saati ornegin baslangicina getir (startMs yurutucu tarafindan)
        q.drain();
        w.requestSample(T0 + PERIOD + 1);
        assertEquals(0, q.tasks.size());
        w.requestSample(T0 + 2 * PERIOD - 1);
        assertEquals(0, q.tasks.size());
        w.requestSample(T0 + 2 * PERIOD);
        assertEquals(1, q.tasks.size());
        w.requestSample(T0 + 2 * PERIOD + 1); // kuyruktaki gorevi calismadan yeni istek: tek gorev kisiti
        assertEquals(1, q.tasks.size());
        clock[0] = T0 + 2 * PERIOD;
        q.drain();

        clock[0] = T0 + 2 * PERIOD + 5000;
        w.close(); // kapanis orneginin araligi 5 sn < 10 sn: yalniz SON yazilir
        assertEquals(1, q.tasks.size());
        q.drain();
        w.close(); // ikinci close islemez
        w.requestSample(clock[0] + PERIOD); // kapali: yeni ornek yok
        assertEquals(0, q.tasks.size());

        List<String> lines = readLines(log);
        assertEquals(Arrays.asList("KAYNAK", "SISTEM", "SISTEM", "SON"), kinds(lines));
        Map<String, String> son = kv(lines.get(3));
        assertEquals("2", son.get("ornek")); // 2 periyodik ornek; kisa kapanis ornegi yazilmadi
        assertEquals("120.0", kv(lines.get(1)).get("aralik"));
        assertEquals("120.0", kv(lines.get(2)).get("aralik"));
        assertEquals("0", son.get("hataliOrnek"));

        // kapanis orneginin araligi >= 10 sn ise kismi SISTEM + SON birlikte yazilir
        File dir2 = tmp.newFolder("zaman2");
        TaskQueue q2 = new TaskQueue();
        clock[0] = T0;
        SystemLoadLogWriter w2 = new SystemLoadLogWriter(dir2, q2, T0, () -> clock[0], () -> T0, null, null);
        w2.procRoot = "/yok/proc";
        w2.sysRoot = "/yok/sys";
        q2.drain();
        clock[0] = T0 + PERIOD;
        w2.requestSample(clock[0]);
        q2.drain();
        clock[0] = T0 + PERIOD + 15000;
        w2.close();
        q2.drain();
        List<String> lines2 = readLines(new File(dir2, SystemLoadLogWriter.name(0)));
        assertEquals(Arrays.asList("KAYNAK", "SISTEM", "SISTEM", "SON"), kinds(lines2));
        assertEquals("15.0", kv(lines2.get(2)).get("aralik")); // kismi ornek: 15 sn'lik aralik
        assertEquals("2", kv(lines2.get(3)).get("ornek"));
    }

    // ---------- Ornek atlamasi (yurutucu tikismasi) ----------

    @Test
    public void surecAtlamasi_60sndenKisaAralikYazilmaz() throws IOException {
        File dir = tmp.newFolder("atla");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = "/yok/proc";
        w.sysRoot = "/yok/sys";
        q.drain();
        File log = new File(dir, SystemLoadLogWriter.name(0));

        // kuyrukta 130 sn bekleyen ornek: yurutucu tarafindan baslar, kuyruk gecikmesi satira yazar
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]);
        clock[0] = T0 + PERIOD + 130_000;
        q.drain();
        Map<String, String> r = kv(readLines(log).get(1));
        assertEquals("130000", r.get("kuyrukMs")); // kuyruk gecikmesi ham ms
        assertEquals("250.0", r.get("aralik"));    // tabandan bu ornegin baslangicina 250 sn

        // onceki ornegin baslamasindan 1 sn sonra gelen istek: 120 sn kapisi gecer ama ornek atlanir
        clock[0] = T0 + PERIOD + 131_000;
        w.requestSample(clock[0]);
        assertEquals(1, q.tasks.size());
        q.drain();
        assertEquals("atlanan ornek satir yazmamali", 2, readLines(log).size());

        // atlama sayaclarla oynamaz: sonraki gercek ornek son yazilan ornekle arasini olcer
        clock[0] = T0 + PERIOD + 251_000;
        w.requestSample(clock[0]);
        q.drain();
        List<String> lines = readLines(log);
        assertEquals(3, lines.size());
        assertEquals("121.0", kv(lines.get(2)).get("aralik")); // 251 sn - 130 sn (atlanan haric)
    }

    // ---------- Donusum ----------

    @Test
    public void donusum_dosyaSiniriBesDosyaBaskaDosyalaraDokunmaz() throws IOException {
        File dir = tmp.newFolder("donusum");
        File notes = new File(dir, "notlar.txt");
        File clip = new File(dir, "s_2026-12-12_10-00-00.mp4");
        File stranger = new File(dir, "sistem-gunlugu.9.txt");
        write(notes, "kullanici notu");
        write(clip, "klip icerigi");
        write(stranger, "bizim dosyamiz degil");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0,
                1200, 100, 4096, null, null); // kucuk sinir: cogu ornek donusum tetikler
        w.procRoot = "/yok/proc";
        w.sysRoot = "/yok/sys";
        q.drain();
        for (int i = 1; i <= 10; i++) {
            clock[0] = T0 + i * PERIOD;
            w.requestSample(clock[0]);
            q.drain();
        }
        List<File> logs = logFiles(dir);
        assertEquals(5, logs.size()); // guncel + 4 eski
        for (int i = 1; i <= 4; i++) {
            List<String> lines = readLines(new File(dir, SystemLoadLogWriter.name(i)));
            assertEquals("ROTATE", kind(lines.get(0))); // donusen dosya oturum ozetiyle baslar
            assertLineFormat(lines.get(0));
            assertTrue("ROTATE satiri ornek sayisini tasimali: " + lines.get(0),
                    kv(lines.get(0)).get("ornek").matches("\\d+"));
            assertTrue("donusum ozetinde yazma toplami olmali: " + lines.get(0),
                    kv(lines.get(0)).containsKey("yazmaToplamMs"));
        }
        assertFalse(readLines(new File(dir, SystemLoadLogWriter.name(0))).isEmpty());
        assertEquals("kullanici notu", new String(Files.readAllBytes(notes.toPath()), StandardCharsets.UTF_8));
        assertEquals("klip icerigi", new String(Files.readAllBytes(clip.toPath()), StandardCharsets.UTF_8));
        assertEquals("bizim dosyamiz degil", new String(Files.readAllBytes(stranger.toPath()), StandardCharsets.UTF_8));
        assertEquals(8, dir.listFiles().length); // 3 korunan + 5 gunluk
    }

    // ---------- KAYNAK yetenek satiri ----------

    @Test
    public void kaynakSatiri_yeteneklerStatikBilgiVeBicim() throws IOException {
        File dir = tmp.newFolder("kaynak");
        File proc = tmp.newFolder("proc");
        File sys = tmp.newFolder("sys");
        write(new File(proc, "stat"), "cpu  100 0 0 900 0 0 0 0 0 0\n");
        write(new File(proc, "meminfo"), "MemTotal: 1000 kB\nMemAvailable: 500 kB\n");
        write(new File(proc, "self/stat"), "4242 (benim islem) R 1 2 3 4 5 6 7 8 9 10 10 0 0 0\n");
        write(new File(proc, "self/io"), "read_bytes: 0\nwrite_bytes: 0\n");
        write(new File(proc, "self/statm"), "1000 250 100 10 0 200 0\n");
        // yetenek DIGER surecleri anlatir; en az bir baska surecin stat'i okunmalidir
        write(new File(proc, "100/stat"), "100 (diger surec) R 1 2 3 4 5 6 7 8 9 10 20 0 0 0\n");
        File statDir = new File(proc, "stat"); // readState dizinde EISDIR -> erisilemedi(okuma) senaryosu icin asagida
        write(new File(sys, "class/thermal/thermal_zone0/type"), "cpu\n");
        write(new File(sys, "class/thermal/thermal_zone0/temp"), "45000\n");
        write(new File(sys, "devices/system/cpu/policy0/scaling_cur_freq"), "1500000\n");
        write(new File(sys, "devices/system/cpu/policy0/cpuinfo_max_freq"), "1958400\n");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = proc.getAbsolutePath();
        w.sysRoot = sys.getAbsolutePath();
        q.drain();
        String kaynak = readLines(new File(dir, SystemLoadLogWriter.name(0))).get(0);
        assertLineFormat(kaynak);
        Map<String, String> r = kv(kaynak);
        assertEquals("KAYNAK", kind(kaynak));
        assertEquals("2", r.get("surum"));
        assertEquals("100", r.get("tik"));
        assertEquals("4096", r.get("sayfa"));
        // cpuN satiri yok, cpuN dizini de yok: JVM'in gordugu cekirdek sayisi
        assertEquals(String.valueOf(Runtime.getRuntime().availableProcessors()), r.get("cekirdek"));
        assertEquals("4242", r.get("pid"));
        assertEquals("yok", r.get("bicim"));
        assertEquals("sistemTumCekirdekIslemTekCekirdek", r.get("cpuTanim"));
        assertEquals("mC", r.get("birimSicaklik"));
        assertEquals("kHz", r.get("birimFrekans"));
        assertEquals("yukOrt1_5_15dk", r.get("yukTanim"));
        assertEquals("ok", r.get("kaynakProcStat"));
        assertEquals("yok", r.get("kaynakUpTime"));
        assertEquals("yok", r.get("kaynakLoadAvg"));
        assertEquals("yok", r.get("kaynakPsiCpu"));
        assertEquals("ok", r.get("kaynakSurecStat"));
        assertEquals("1", r.get("surecGorunen")); // sayisal giriler: yalniz 100 (self dizini sayisal degil)
        assertEquals("1", r.get("surecOkunan"));
        assertEquals("ok(1)", r.get("kaynakCpuFrek")); // politika sayisiyla birlikte
        assertEquals("ok", r.get("kaynakTermal"));
        assertEquals("yok", r.get("kaynakGpu"));
        assertEquals("ok", r.get("kaynakMemInfo"));
        assertEquals("ok", r.get("kaynakSelfIo"));

        // dizin olarak stat: okuma hatasi -> erisilemedi(okuma); bosluklu bicim metni sanitze edilir
        assertTrue(statDir.delete());
        assertTrue(statDir.mkdir());
        File log2 = tmp.newFolder("kaynak2");
        TaskQueue q2 = new TaskQueue();
        SystemLoadLogWriter w2 = new SystemLoadLogWriter(log2, q2, T0, () -> clock[0], () -> T0, null, null);
        w2.procRoot = proc.getAbsolutePath();
        w2.sysRoot = sys.getAbsolutePath();
        q2.drain();
        r = kv(readLines(new File(log2, SystemLoadLogWriter.name(0))).get(0));
        assertEquals("erisilemedi(okuma)", r.get("kaynakProcStat"));
        w2.setStreamFormat("video/avc, 1280x800 kayma");
        clock[0] = T0 + PERIOD;
        w2.requestSample(clock[0]);
        q2.drain();
        r = kv(readLines(new File(log2, SystemLoadLogWriter.name(0))).get(1));
        assertEquals("video/avc,_1280x800_kayma", r.get("bicim"));
    }

    // ---------- Baska hicbir surec okunamadiginda izin raporlanir ----------

    @Test
    public void surecYetkisi_digerSureclerOkunamazsaIzinVeSinirliDeneme() throws IOException {
        File dir = tmp.newFolder("yetki");
        File proc = tmp.newFolder("proc");
        write(new File(proc, "self/stat"), "500 (benim) R 1 2 3 4 5 6 7 8 9 10 10 0 0 0\n");
        // diger kaynaklar okunabilir olsun ki yalnizca surec kaynagi sinirlansin
        write(new File(proc, "stat"), "cpu  100 0 0 900 0 0 0 0 0 0\n");
        write(new File(proc, "uptime"), "100.00 60.00\n");
        write(new File(proc, "loadavg"), "0.10 0.20 0.30 2/345 1234\n");
        write(new File(proc, "pressure/cpu"), "some avg10=0.00 avg60=0.00 avg300=0.00 total=0\n");
        write(new File(proc, "pressure/memory"),
                "some avg10=0.00 avg60=0.00 avg300=0.00 total=0\nfull avg10=0.00 avg60=0.00 avg300=0.00 total=0\n");
        write(new File(proc, "pressure/io"),
                "some avg10=0.00 avg60=0.00 avg300=0.00 total=0\nfull avg10=0.00 avg60=0.00 avg300=0.00 total=0\n");
        write(new File(proc, "meminfo"), "MemTotal: 1000 kB\nMemAvailable: 500 kB\n");
        // 16 sayisal girinin hicbirinde stat yok: per-pid okuma tamamen reddedilmis gibi
        for (int p = 100; p < 116; p++) {
            assertTrue(new File(proc, String.valueOf(p)).mkdirs());
        }
        // tam tur okumasi: stat, uptime, loadavg, 3 PSI, surec listesi, 16 pid stat'i, meminfo,
        // cpu kok listesi, 2 termal kok listesi, self/stat, statm, task listesi, self/io denemesi
        int pidSayisi = 16;
        int tamTur = 1 + 1 + 1 + 3 + 1 + pidSayisi + 1 + 1 + 2 + 1 + 1 + 1 + 1;
        // sinirli ornek: proc listesi + pid stat'lari + cpu kok listesi + termal listeleri +
        // self/io denemesi yapilmaz (kaynaklari kapali); digerleri her ornekte okunur
        int sinirli = tamTur - 1 - pidSayisi - 1 - 2 - 1;
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = proc.getAbsolutePath();
        w.sysRoot = "/yok/sys";
        q.drain();
        Map<String, String> k = kv(readLines(new File(dir, SystemLoadLogWriter.name(0))).get(0));
        assertEquals("erisilemedi(izin)", k.get("kaynakSurecStat")); // kendi stat'imiz okunuyor ama yetmez
        assertEquals("16", k.get("surecGorunen"));
        assertEquals("0", k.get("surecOkunan"));

        File log = new File(dir, SystemLoadLogWriter.name(0));
        // ornek 1: denendi, 16 girinin 0'i okundu (%25 alti) -> sonraki orneklerde denenmez
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        Map<String, String> r = kv(readLines(log).get(1));
        assertEquals("16", r.get("surecGorunen"));
        assertEquals("0", r.get("surecOkunan"));
        assertEquals(tamTur, Integer.parseInt(r.get("dosya")));
        // ornek 2..10: kaynak kapali, surec listesi ve pid stat'lari hic denemez; dosya= farki
        // bunu gozlemlenebilir kilar (cikti tek basina "denenmedi" ile "denendi ve basarisiz"
        // arasinda ayirt edemezdi)
        for (int i = 2; i <= 10; i++) {
            clock[0] = T0 + i * PERIOD;
            w.requestSample(clock[0]);
            q.drain();
            r = kv(readLines(log).get(i));
            assertEquals("ornek " + i + ": listeleme sinirli deneme modunda", "erisilemedi", r.get("surec"));
            assertEquals("ornek " + i + ": sinirli ornek daha az okuma yapmali", sinirli,
                    Integer.parseInt(r.get("dosya")));
        }
        // ornek 11 (sampleCount=10): yeniden deneme turu; yine %25 alti -> mod surer
        clock[0] = T0 + 11 * PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        r = kv(readLines(log).get(11));
        assertEquals("16", r.get("surecGorunen"));
        assertEquals("0", r.get("surecOkunan"));
        assertEquals(tamTur, Integer.parseInt(r.get("dosya")));
        assertFalse(w.isDisabled());
    }

    // ---------- Tabanda basarisiz kaynak 10. ornekte denenir, basari yapiskanir ----------

    @Test
    public void kaynakYenidenDeneme_onuncuOrnekteBasarisiYapiskanir() throws IOException {
        File dir = tmp.newFolder("yeniden");
        File proc = tmp.newFolder("proc");
        // yalniz meminfo eksik olsun: diger kaynaklar okunurken sinirli ornekte tek okuma fark kalsin
        write(new File(proc, "stat"), "cpu  100 0 0 900 0 0 0 0 0 0\n");
        write(new File(proc, "uptime"), "100.00 60.00\n");
        write(new File(proc, "loadavg"), "0.10 0.20 0.30 2/345 1234\n");
        write(new File(proc, "pressure/cpu"), "some avg10=0.00 avg60=0.00 avg300=0.00 total=0\n");
        write(new File(proc, "pressure/memory"),
                "some avg10=0.00 avg60=0.00 avg300=0.00 total=0\nfull avg10=0.00 avg60=0.00 avg300=0.00 total=0\n");
        write(new File(proc, "pressure/io"),
                "some avg10=0.00 avg60=0.00 avg300=0.00 total=0\nfull avg10=0.00 avg60=0.00 avg300=0.00 total=0\n");
        write(new File(proc, "self/stat"), "7 (benim) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        write(new File(proc, "self/io"), "read_bytes: 0\nwrite_bytes: 0\n");
        write(new File(proc, "self/statm"), "1000 250 100 10 0 200 0\n");
        write(new File(proc, "100/stat"), "100 (diger surec) R 1 2 3 4 5 6 7 8 9 10 20 0 0 0\n");
        // tam tur okumasi: stat, uptime, loadavg, 3 PSI, surec listesi, diger surecin stat'i,
        // meminfo, cpu kok listesi, 2 termal kok listesi, self/stat, statm, task listesi, self/io
        int tamTur = 1 + 1 + 1 + 3 + 1 + 1 + 1 + 1 + 2 + 1 + 1 + 1 + 1;
        // sinirli ornek: meminfo ile cpu/termal kok listeleri okunmaz (kaynaklari tabanda
        // basarisizdi); diger her sey her ornekte okunur
        int sinirli = tamTur - 1 - 1 - 2;
        // meminfo geldikten sonra tur olmayan ornek: meminfo okunur, cpu/termal listeleri hala yok
        int meminfoGeldi = sinirli + 1;
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = proc.getAbsolutePath();
        w.sysRoot = "/yok/sys";
        q.drain();
        assertEquals("yok", kv(readLines(new File(dir, SystemLoadLogWriter.name(0))).get(0)).get("kaynakMemInfo"));
        File log = new File(dir, SystemLoadLogWriter.name(0));
        // ornek 1..10: meminfo yok; yalniz ornek 1 (sampleCount=0) yeniden deneme turudur,
        // ornekler 2-10 meminfo'ya hic uzanmaz (tam turdan bir okuma eksik)
        for (int i = 1; i <= 10; i++) {
            clock[0] = T0 + i * PERIOD;
            w.requestSample(clock[0]);
            q.drain();
            assertEquals("ornek " + i, "erisilemedi", kv(readLines(log).get(i)).get("bellek"));
            int beklenen = i == 1 ? tamTur : sinirli;
            assertEquals("ornek " + i + ": meminfo sinirli ornekte okunmamali", beklenen,
                    Integer.parseInt(kv(readLines(log).get(i)).get("dosya")));
        }
        // meminfo gelir; ilk yeniden deneme turu ornek 11'de (sampleCount=10)
        write(new File(proc, "meminfo"), "MemTotal: 2000000 kB\nMemAvailable: 1000000 kB\n");
        clock[0] = T0 + 11 * PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        assertEquals("1953", kv(readLines(log).get(11)).get("belToplamMb")); // 2000000 kB -> 1953 MB
        assertEquals(tamTur, Integer.parseInt(kv(readLines(log).get(11)).get("dosya")));
        // basari yapiskan: sonraki ornek (sampleCount%10 != 0) da okur
        clock[0] = T0 + 12 * PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        assertEquals("1953", kv(readLines(log).get(12)).get("belToplamMb"));
        assertEquals(meminfoGeldi, Integer.parseInt(kv(readLines(log).get(12)).get("dosya")));
    }

    // ---------- cpufreq + GPU + termal: farklar, sayisal politika sirasi, kisitlama notu ----------

    @Test
    public void cpufreq_gpuVeTermalOkunursaYazilir() throws IOException {
        File dir = tmp.newFolder("frekgputerm");
        File sys = tmp.newFolder("sys");
        // iki politika: SAYISAL sira policy2 once, policy10 sonra
        write(new File(sys, "devices/system/cpu/policy2/scaling_cur_freq"), "1500000\n");
        write(new File(sys, "devices/system/cpu/policy2/cpuinfo_max_freq"), "1958400\n");
        write(new File(sys, "devices/system/cpu/policy2/scaling_max_freq"), "1958400\n");
        write(new File(sys, "devices/system/cpu/policy2/stats/time_in_state"), "1500000 100\n1958400 300\n");
        write(new File(sys, "devices/system/cpu/policy10/scaling_cur_freq"), "2457600\n");
        write(new File(sys, "devices/system/cpu/policy10/cpuinfo_max_freq"), "2457600\n");
        write(new File(sys, "devices/system/cpu/policy10/scaling_max_freq"), "1844000\n"); // kisitlama var
        write(new File(sys, "devices/system/cpu/policy10/stats/time_in_state"), "2457600 50\n1844000 25\n");
        write(new File(sys, "class/kgsl/kgsl-3d0/gpubusy"), "100 1000\n");
        write(new File(sys, "class/kgsl/kgsl-3d0/gpuclk"), "305000000\n");
        write(new File(sys, "class/kgsl/kgsl-3d0/thermal_pwrlevel"), "0\n");
        write(new File(sys, "class/kgsl/kgsl-3d0/max_pwrlevel"), "3\n");
        write(new File(sys, "class/thermal/thermal_zone0/type"), "gpu\n");
        write(new File(sys, "class/thermal/thermal_zone0/temp"), "42000\n");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = "/yok/proc";
        w.sysRoot = sys.getAbsolutePath();
        q.drain();
        File log = new File(dir, SystemLoadLogWriter.name(0));
        assertEquals("ok(2)", kv(readLines(log).get(0)).get("kaynakCpuFrek"));
        // ornek 1: frekanslar anlik yazilir; tis ve gpu farklari hiclikten gelir (erisilemedi)
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        Map<String, String> r = kv(readLines(log).get(1));
        assertEquals("1500000", r.get("frek0")); // policy2 (sayisal sira)
        assertEquals("2457600", r.get("frek1")); // policy10
        assertEquals("1958400", r.get("frek0Max"));
        assertEquals("2457600", r.get("frek1Max"));
        assertEquals("hayir", r.get("frek0Sinir"));
        assertEquals("1844000", r.get("frek1Sinir")); // scaling_max < cpuinfo_max: kisit degeri yazilir
        assertEquals("erisilemedi", r.get("frek0Ort")); // tabanla ayni dosya: fark 0
        assertEquals("erisilemedi", r.get("gpuMesgul")); // ilk ornekte gpubusy farki olamaz
        assertEquals("305000000", r.get("gpuFrekans"));
        assertEquals("0/3", r.get("gpuSeviye"));
        assertEquals("gpu:42000", r.get("sicak0"));
        // ornek 2: tis ortalamasi ve gpu mesguliyet farki hesaplanir
        write(new File(sys, "devices/system/cpu/policy2/stats/time_in_state"), "1500000 400\n1958400 800\n");
        write(new File(sys, "devices/system/cpu/policy10/stats/time_in_state"), "2457600 60\n1844000 75\n");
        write(new File(sys, "class/kgsl/kgsl-3d0/gpubusy"), "400 2000\n");
        clock[0] = T0 + 2 * PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        r = kv(readLines(log).get(2));
        // policy2: 300 tik @1.5 MHz + 500 tik @1.9584 MHz -> ort = 1429200000/800 = 1786500 kHz
        assertEquals("1786500", r.get("frek0Ort"));
        assertEquals("62.5", r.get("frek0UstT")); // azami frekansta gecen sure 500/800
        // policy10: 10 tik @2457600 + 50 tik @1844000 -> ort = 116776000/60 = 1946267 kHz
        assertEquals("1946267", r.get("frek1Ort"));
        assertEquals("16.7", r.get("frek1UstT"));
        // gpu: 300/1000 mesgul -> %30.0
        assertEquals("30.0", r.get("gpuMesgul"));
    }

    // ---------- Yazma suresi ve dosya sayaci ----------

    @Test
    public void yazmaMaliyeti_oncekiYazmaVeSonToplamlari() throws IOException {
        File dir = tmp.newFolder("yazma");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = "/yok/proc";
        w.sysRoot = "/yok/sys";
        q.drain();
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        clock[0] = T0 + 2 * PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        clock[0] = T0 + 2 * PERIOD + 20_000;
        w.close(); // 20 sn >= 10 sn: kismi SISTEM + SON
        q.drain();
        List<String> lines = readLines(new File(dir, SystemLoadLogWriter.name(0)));
        assertEquals(Arrays.asList("KAYNAK", "SISTEM", "SISTEM", "SISTEM", "SON"), kinds(lines));
        assertEquals("yok", kv(lines.get(1)).get("oncekiYazmaMs"));
        int ikinci = Integer.parseInt(kv(lines.get(2)).get("oncekiYazmaMs"));
        assertTrue("onceki ekleme suresi sayisal ve olcumlu olmali", ikinci >= 0);
        Map<String, String> son = kv(lines.get(4));
        long toplam = Long.parseLong(son.get("yazmaToplamMs"));
        long enYuksek = Long.parseLong(son.get("maxYazmaMs"));
        assertTrue(toplam >= ikinci);
        assertTrue(enYuksek >= ikinci);
        // dosya= butun okumalari sayar: buyuk/kucuk dosya + dizin listeleri
        // /yok koklerle bir ornekte: stat, uptime, loadavg, 3x PSI, surec listesi, meminfo,
        // cpufreq kok listesi, 2x termal kok listesi, self/stat, statm, task listesi, self/io = 15
        int dosya = Integer.parseInt(kv(lines.get(1)).get("dosya"));
        assertTrue("beklenen 15 okuma, gelen: " + dosya, dosya == 15);
    }

    // ---------- ortIslem kendi paydasiyla ----------

    @Test
    public void sonOrtalamalari_islemAyriPaydaKullanir() throws IOException {
        File dir = tmp.newFolder("payda");
        File proc = tmp.newFolder("proc");
        write(new File(proc, "uptime"), "100.00 60.00\n");
        write(new File(proc, "self/stat"), "7 (benim) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = proc.getAbsolutePath();
        w.sysRoot = "/yok/sys";
        q.drain();
        // aralik 1: sistem + islem yuzdeleri bilinir
        write(new File(proc, "uptime"), "220.00 108.00\n");
        write(new File(proc, "self/stat"), "7 (benim) R 1 2 3 4 5 6 7 8 9 10 1000 0 0 0\n");
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        // aralik 2: sistem bilinir, self/stat silindi -> islem yuzdesi bu aralikta yok
        write(new File(proc, "uptime"), "340.00 156.00\n");
        assertTrue(new File(proc, "self/stat").delete());
        clock[0] = T0 + 2 * PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        clock[0] = T0 + 2 * PERIOD + 1000;
        w.close(); // kisa kapanis: yalniz SON
        q.drain();
        Map<String, String> son = kv(readLines(new File(dir, SystemLoadLogWriter.name(0))).get(3));
        int cores = Runtime.getRuntime().availableProcessors();
        String beklenenSistem = String.format(Locale.US, "%.1f",
                Math.max(0.0, 100.0 - 48_000.0 * 100.0 / (PERIOD * cores)));
        assertEquals(beklenenSistem, son.get("ortSistem")); // iki araligin ortalamasi
        // ortIslem yalniz islem yuzdesinin bilindigi araliktan: 1000 tik / (120 sn x 100) = 8.3
        // (eski payda sumSec olsaydi 1000/240 = 4.2 cikardi)
        assertEquals("8.3", son.get("ortIslem"));
    }

    // ---------- Iplik adlari stat'tan, tarama siniri notu ----------

    @Test
    public void iplikler_statAdindanVeSinirNotu() throws IOException {
        File dir = tmp.newFolder("iplik");
        File proc = tmp.newFolder("proc");
        write(new File(proc, "self/stat"), "9 (benim) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        write(new File(proc, "self/task/11/stat"), "11 (dvr-record) R 1 2 3 4 5 6 7 8 9 10 100 0 0 0\n");
        write(new File(proc, "self/task/22/stat"), "22 (dvr-log) R 1 2 3 4 5 6 7 8 9 10 50 0 0 0\n");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = proc.getAbsolutePath();
        w.sysRoot = "/yok/sys";
        q.drain();
        write(new File(proc, "self/task/11/stat"), "11 (dvr-record) R 1 2 3 4 5 6 7 8 9 10 300 0 0 0\n"); // +200
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        String line = readLines(new File(dir, SystemLoadLogWriter.name(0))).get(1);
        Map<String, String> r = kv(line);
        assertEquals("2", r.get("thread"));
        // adlar yalniz stat'taki comm'den gelir (comm dosyasi hic olusturulmadi)
        assertEquals("dvr-record:" + String.format(Locale.US, "%.1f", 200 * 100_000.0 / (PERIOD * 100.0)),
                r.get("iplik1"));
        assertEquals("dvr-log:0.0", r.get("iplik2"));
        assertFalse(r.containsKey("iplikSinir"));

        // 1026 iplik: taranma sinirinda kalanlar satira not edilir
        File dir2 = tmp.newFolder("iplik2");
        File proc2 = tmp.newFolder("proc2");
        write(new File(proc2, "self/stat"), "9 (benim) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        for (int i = 0; i < SystemLoadLogWriter.MAX_TASK_SCANS + 2; i++) {
            write(new File(proc2, "self/task/" + (1000 + i) + "/stat"),
                    (1000 + i) + " (t) R 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        }
        TaskQueue q2 = new TaskQueue();
        clock[0] = T0;
        SystemLoadLogWriter w2 = new SystemLoadLogWriter(dir2, q2, T0, () -> clock[0], () -> T0, null, null);
        w2.procRoot = proc2.getAbsolutePath();
        w2.sysRoot = "/yok/sys";
        q2.drain();
        clock[0] = T0 + PERIOD;
        w2.requestSample(clock[0]);
        q2.drain();
        Map<String, String> r2 = kv(readLines(new File(dir2, SystemLoadLogWriter.name(0))).get(1));
        assertEquals("2", r2.get("iplikSinir")); // MAX_TASK_SCANS + 2 iplikten taranmayan 2 tanesi
        assertEquals(String.valueOf(SystemLoadLogWriter.MAX_TASK_SCANS + 2), r2.get("thread"));
    }

    // ---------- Termal tek kok, ayna koke bakilmaz, eksi sicaklar gecerli ----------

    @Test
    public void termalTekKokEksiSicakVeAynaOkunmaz() throws IOException {
        File dir = tmp.newFolder("termal");
        File sys = tmp.newFolder("sys");
        write(new File(sys, "class/thermal/thermal_zone0/type"), "cpu_0\n");
        write(new File(sys, "class/thermal/thermal_zone0/temp"), "45000\n");
        write(new File(sys, "class/thermal/thermal_zone1/type"), "gpu\n");
        write(new File(sys, "class/thermal/thermal_zone1/temp"), "63000\n");
        write(new File(sys, "class/thermal/thermal_zone2/type"), "bat\n");
        write(new File(sys, "class/thermal/thermal_zone2/temp"), "-3500\n");
        // ayna kok: ayni bolge adlari baska degerlerle; okunmamali (her bolge bir kez)
        write(new File(sys, "devices/virtual/thermal/thermal_zone0/type"), "sahte\n");
        write(new File(sys, "devices/virtual/thermal/thermal_zone0/temp"), "99999\n");
        write(new File(sys, "devices/virtual/thermal/thermal_zone1/type"), "sahte\n");
        write(new File(sys, "devices/virtual/thermal/thermal_zone1/temp"), "88888\n");
        write(new File(sys, "devices/virtual/thermal/thermal_zone2/type"), "sahte\n");
        write(new File(sys, "devices/virtual/thermal/thermal_zone2/temp"), "77777\n");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = "/yok/proc";
        w.sysRoot = sys.getAbsolutePath();
        q.drain();
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        String line = readLines(new File(dir, SystemLoadLogWriter.name(0))).get(1);
        Map<String, String> r = kv(line);
        assertEquals("gpu:63000", r.get("sicak0"));
        assertEquals("cpu_0:45000", r.get("sicak1"));
        assertEquals("bat:-3500", r.get("sicak2")); // eksi sicak gecerli okumadir
        assertFalse("ayna koke bakilmamali: " + line, line.contains("99999"));
        assertFalse(line.contains("88888"));
        assertFalse(line.contains("77777"));
        assertEquals("ok", kv(readLines(new File(dir, SystemLoadLogWriter.name(0))).get(0)).get("kaynakTermal"));

        // class/thermal hic yokken devices/virtual/thermal yedek kok olarak kullanilir
        File dir2 = tmp.newFolder("termal2");
        File sys2 = tmp.newFolder("sys2");
        write(new File(sys2, "devices/virtual/thermal/thermal_zone0/type"), "modem\n");
        write(new File(sys2, "devices/virtual/thermal/thermal_zone0/temp"), "42000\n");
        TaskQueue q2 = new TaskQueue();
        clock[0] = T0;
        SystemLoadLogWriter w2 = new SystemLoadLogWriter(dir2, q2, T0, () -> clock[0], () -> T0, null, null);
        w2.procRoot = "/yok/proc";
        w2.sysRoot = sys2.getAbsolutePath();
        q2.drain();
        clock[0] = T0 + PERIOD;
        w2.requestSample(clock[0]);
        q2.drain();
        Map<String, String> k2 = kv(readLines(new File(dir2, SystemLoadLogWriter.name(0))).get(0));
        assertEquals("ok", k2.get("kaynakTermal"));
        Map<String, String> r2 = kv(readLines(new File(dir2, SystemLoadLogWriter.name(0))).get(1));
        assertEquals("modem:42000", r2.get("sicak0"));

        // class/thermal bir DOSYA iken (listelenemez) yedek kok kullanilir: KAYNAK yoklamasi da
        // ornegin okuyucusu gibi siradaki koke gecer, erisilemedi(izin) DEMEMELI
        File dir3 = tmp.newFolder("termal3");
        File sys3 = tmp.newFolder("sys3");
        write(new File(sys3, "class/thermal"), "bu bir dosya, dizin degil\n");
        write(new File(sys3, "devices/virtual/thermal/thermal_zone0/type"), "modem\n");
        write(new File(sys3, "devices/virtual/thermal/thermal_zone0/temp"), "44000\n");
        TaskQueue q3 = new TaskQueue();
        clock[0] = T0;
        SystemLoadLogWriter w3 = new SystemLoadLogWriter(dir3, q3, T0, () -> clock[0], () -> T0, null, null);
        w3.procRoot = "/yok/proc";
        w3.sysRoot = sys3.getAbsolutePath();
        q3.drain();
        assertEquals("ok", kv(readLines(new File(dir3, SystemLoadLogWriter.name(0))).get(0)).get("kaynakTermal"));
        clock[0] = T0 + PERIOD;
        w3.requestSample(clock[0]);
        q3.drain();
        assertEquals("modem:44000", kv(readLines(new File(dir3, SystemLoadLogWriter.name(0))).get(1)).get("sicak0"));
    }

    // ---------- Izolasyon ----------

    @Test
    public void izolasyon_hicbirKaynakOkunamazsaSatirlarYineYazilir() throws IOException {
        File dir = tmp.newFolder("izolasyon");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = "/yok/proc";
        w.sysRoot = "/yok/sys";
        q.drain();
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        clock[0] = T0 + PERIOD + 1000;
        w.close(); // kapanis orneginin araligi 1 sn < 10 sn: yalniz SON
        q.drain();
        List<String> lines = readLines(new File(dir, SystemLoadLogWriter.name(0)));
        assertEquals(Arrays.asList("KAYNAK", "SISTEM", "SON"), kinds(lines));
        for (String l : lines) {
            assertLineFormat(l);
        }
        Map<String, String> k = kv(lines.get(0));
        assertEquals("erisilemedi(yok)", k.get("kaynakCpuFrek")); // kok dizini de yok
        Map<String, String> s = kv(lines.get(1));
        assertEquals("erisilemedi", s.get("sistemCpu"));
        assertEquals("erisilemedi", s.get("yuk"));
        assertEquals("erisilemedi", s.get("psiCpu"));
        assertEquals("erisilemedi", s.get("bellek"));
        assertEquals("erisilemedi", s.get("surec"));
        assertEquals("erisilemedi", s.get("iplik"));
        assertEquals("erisilemedi", s.get("io"));
        assertEquals("yok", s.get("gpu")); // ilk ornekte kgsl yolu yok: kaynak yok (erisilemedi degil)
        assertEquals("erisilemedi", s.get("islemCpu"));
        assertEquals("yok", s.get("oncekiYazmaMs")); // ilk ornekten once ekleme yok
        assertFalse(w.isDisabled()); // yazim basarili: hata degil, kaynak yok
        Map<String, String> son = kv(lines.get(2));
        assertEquals("1", son.get("ornek"));
        assertEquals("0", son.get("hataliOrnek"));
    }

    @Test
    public void izolasyon_yurutucuHataAtarsaFirlatmaz() throws IOException {
        File dir = tmp.newFolder("exe");
        Executor kotu = r -> {
            throw new IllegalStateException("kuyruk reddetti");
        };
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, kotu, T0, () -> clock[0], () -> T0, null, null);
        w.procRoot = "/yok/proc"; // makineden bagimsizlik: hicbir gercek kok okunmaz
        w.sysRoot = "/yok/sys";
        assertFalse(w.isDisabled());
        w.requestSample(T0 + PERIOD);
        w.setStreamFormat("x");
        w.close();
        assertFalse(w.isDisabled());
        assertFalse(new File(dir, SystemLoadLogWriter.name(0)).exists());
    }

    @Test
    public void ucArtArdaHataSonrasiOturumIcinKapanir() throws IOException {
        File notDir = tmp.newFile("klasor-degil.txt"); // klasor yerine dosya: her yazma hataya duser
        int[] disabled = {0};
        List<String> reasons = new ArrayList<>();
        long[] clock = {T0};
        // kokler /yok: hicbir kaynak okunmaz; yazim klasor yerine dosya oldugu icin hep basarisizdir.
        // saat ilerletilir ki ornekler atlanmasin: her yazim denemesi bir hata saymalidir
        SystemLoadLogWriter w = new SystemLoadLogWriter(notDir, Runnable::run, T0, () -> clock[0], () -> T0,
                null, reason -> {
            disabled[0]++;
            reasons.add(reason);
        });
        w.procRoot = "/yok/proc";
        w.sysRoot = "/yok/sys";
        assertFalse(w.isDisabled()); // taban yazimi basarisiz: hata 1
        assertEquals(0, disabled[0]);
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]); // hata 2
        assertFalse(w.isDisabled());
        clock[0] = T0 + 2 * PERIOD;
        w.requestSample(clock[0]); // hata 3 -> oturum icin kapanir
        assertTrue(w.isDisabled());
        assertEquals(1, disabled[0]); // tek bildirim
        // bildirim ilk hatanin gercek nedenini tasir (sinif + mesaj)
        assertEquals(1, reasons.size());
        assertNotNull(reasons.get(0));
        assertFalse(reasons.get(0).isEmpty());
        assertTrue("nedende hata sinifi olmali: " + reasons.get(0),
                reasons.get(0).contains("FileNotFoundException"));
        w.requestSample(T0 + 3 * PERIOD);
        w.close();
        assertEquals(1, reasons.size()); // ikinci bildirim yok
    }

    // ---------- Masaustu gercek proc/sys ----------

    /** Liderin masaustunde gercek /proc ve /sys ile calistirma ornegi; Linux olmayan makinede atlanir. */
    @Test
    public void masaustuGercekProcSys_ileOrnekSatir() throws IOException {
        Assume.assumeTrue("ornek yalniz /proc/stat okunabilen makinede", new File("/proc/stat").canRead());
        File dir = tmp.newFolder("gercek");
        TaskQueue q = new TaskQueue();
        long[] clock = {T0};
        SystemLoadLogWriter w = new SystemLoadLogWriter(dir, q, T0, () -> clock[0], () -> clock[0], null, null);
        q.drain();
        clock[0] = T0 + PERIOD;
        w.requestSample(clock[0]);
        q.drain();
        clock[0] = T0 + PERIOD + 5000;
        w.close(); // kapanis orneginin araligi 5 sn < 10 sn: yalniz SON
        q.drain();
        List<String> lines = readLines(new File(dir, SystemLoadLogWriter.name(0)));
        assertEquals(Arrays.asList("KAYNAK", "SISTEM", "SON"), kinds(lines));
        for (String l : lines) {
            assertLineFormat(l);
        }
        Map<String, String> s = kv(lines.get(1));
        assertTrue("gercek procstat ile sistemCpu hesaplanmali", !s.get("sistemCpu").equals("erisilemedi"));
        assertEquals("procStat", s.get("sistemKaynak"));
        // cekirdek sayisi /proc/stat cpuN satirlarindan (masaustunde JVM ile ayni olur)
        assertTrue(Integer.parseInt(kv(lines.get(0)).get("cekirdek")) > 0);
        System.out.println("SystemLoadLogTest ornek KAYNAK satiri:");
        System.out.println(lines.get(0));
        System.out.println("SystemLoadLogTest ornek SISTEM satiri:");
        System.out.println(lines.get(1));
    }
}
