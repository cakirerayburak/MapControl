// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): RecDiagnostics ve RecDiagLogWriter birim
// testleri eklendi (persantil, pencere/toplam, dusen, tekrar/kismi, gecikme ve aralik sayaclari,
// tikanma/hata siklastirma, tik, satir bicimi, donen gunluk dosyasi, 1 saatlik taklit kayit, CPU yuzdesi,
// ek yuk olcumu). Saatler testten verilir; test uyumaz.
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
// Bu dosya Apache License 2.0 kosullarina uygun olarak dagitilir; tam metin kok dizindeki LICENSE dosyasindadir.
package com.mapcontrol.dvr;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;

/** Kayit oturumu tani sayaclari ve donen gunluk yazici (JVM; Android sinifi kullanilmaz). */
public class RecDiagnosticsTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final long T0 = 1_794_416_400_000L; // oturum baslangici (duragan saat, ms)
    private static final long MS = 1_000_000L;         // 1 ms (ns)
    private static final long FRAME = 40 * MS;         // 25 fps kare araligi

    // ---------- Yardimcilar ----------

    private static RecDiagnostics diag(List<String> emitted) {
        return new RecDiagnostics(T0, null, emitted != null ? emitted::add : null);
    }

    private static String kind(String line) {
        return line.split(" ")[2];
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

    private static void write(File f, String text) throws IOException {
        File parent = f.getParentFile();
        assertTrue(parent.isDirectory() || parent.mkdirs());
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static List<String> readLines(File f) throws IOException {
        List<String> out = new ArrayList<>();
        for (String l : read(f).split("\n")) {
            if (!l.isEmpty()) out.add(l);
        }
        return out;
    }

    /** Gunluk dosyalari (guncel + .1..4); diger adlar sayilmaz. */
    private static List<File> logFiles(File dir) {
        List<File> out = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && f.getName().matches("kayit-gunlugu(\\.[1-4])?\\.txt")) {
                    out.add(f);
                }
            }
        }
        return out;
    }

    private static void drain(Queue<Runnable> tasks) {
        Runnable r;
        while ((r = tasks.poll()) != null) r.run();
    }

    /** 25 fps'te bir saniyelik nominal akis: 4 kamera + kayit karesi + yazma (her 50. kare anahtar). */
    private static void feedSecond(RecDiagnostics d, long startNs, int firstFrame) {
        for (int f = 0; f < 25; f++) {
            long nowNs = startNs + f * FRAME;
            for (int cam = 0; cam < 4; cam++) d.onCamFrame(cam, nowNs);
            d.onRecord(3_200_000L, 1_100_000L, 0b1111, 0b1111, FRAME, 800_000L, false);
            d.onWrite(0, 500_000L, 40_000, (firstFrame + f) % 50 == 0);
        }
    }

    /** Bicim sozlesmesi: ASCII, cift bosluk yok, her parca anahtar=deger. */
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

    // ---------- Persantil / gecikme ----------

    @Test
    public void persantil_indeksTavanEksiBir() {
        assertEquals(0, RecDiagnostics.pctIdx(1, 95));
        assertEquals(0, RecDiagnostics.pctIdx(1, 99));
        assertEquals(94, RecDiagnostics.pctIdx(100, 95));
        assertEquals(98, RecDiagnostics.pctIdx(100, 99));
        assertEquals(127, RecDiagnostics.pctIdx(256, 50));
        assertEquals(243, RecDiagnostics.pctIdx(256, 95));
        assertEquals(253, RecDiagnostics.pctIdx(256, 99));
    }

    @Test
    public void gecikme_halkaDonunceSon256Ornek() {
        RecDiagnostics d = diag(null);
        for (int i = 0; i < 300; i++) {
            d.onWrite(0, i * MS, 1000, false); // 0..299 ms -> halkada son 256: 44..299
            d.onRecord(i * MS, (299 - i) * MS, 1, 1, FRAME, 0, false);
        }
        Map<String, String> p = kv(d.perfLine(T0 + 10_000));
        assertEquals("44.0/171.5/299.0/287.0/297.0", p.get("yazMs"));
        assertEquals("44.0/171.5/299.0/287.0/297.0", p.get("cizimMs"));
        // swap 299..1 (0 ms ornek tutulmaz): halkada son 256 ornek, sirali 1..256
        assertEquals("1.0/128.5/256.0/244.0/254.0", p.get("swapMs"));
    }

    @Test
    public void gecikme_cpuYolundaSifirSureOrnekSayilmaz() {
        RecDiagnostics d = diag(null);
        d.onRecord(0, 0, 0, 0, 0, 0, false); // CPU yolu: kare verildi, cizim/swap yok
        Map<String, String> p = kv(d.perfLine(T0 + 10_000));
        assertEquals("1", p.get("cizim"));
        assertEquals("yok", p.get("cizimMs"));
        assertEquals("yok", p.get("swapMs"));
        assertEquals("0", p.get("tekrar"));
    }

    @Test
    public void gecikme_ornekYoksa_yok() {
        Map<String, String> p = kv(diag(null).perfLine(T0 + 10_000));
        assertEquals("yok", p.get("yazMs"));
        assertEquals("yok", p.get("cizimMs"));
        assertEquals("yok", p.get("swapMs"));
    }

    @Test
    public void duvarSaatiAtlasaDaSurelerDuraganSaatten() {
        // T0 = 2026-11-11 17:00 UTC; duvar saati ornekleri 12:00 UTC'den baslar (tum saat dilimlerinde ayni gun)
        long[] wall = {T0 - 5 * 3_600_000L};
        RecDiagnostics d = new RecDiagnostics(T0, () -> wall[0], null);
        for (int i = 0; i < 250; i++) d.onCamFrame(0, i * FRAME);
        String perf = d.perfLine(T0 + 10_000);
        assertEquals("t=10.0", perf.split(" ")[3]);
        assertTrue(perf, perf.startsWith("2026-11-11 ")); // tarih damgasi duvar saatinde
        assertEquals("25.0fps", kv(perf).get("cam0"));
        wall[0] += 126_000_000L; // aracin saati kayit sirasinda duzeldi: 3,5 saat ileri atladi
        String perf2 = d.perfLine(T0 + 20_000);
        assertTrue(perf2, !perf2.substring(0, 23).equals(perf.substring(0, 23))); // damga duvar saatini izler
        assertEquals("t=20.0", perf2.split(" ")[3]); // sureler duragan saatten
        assertEquals("0.0fps", kv(perf2).get("cam0"));
        Map<String, String> e = kv(d.endLine(T0 + 20_000, "durdu", "kapanis", true));
        assertEquals("20.0s", e.get("sure"));
        assertEquals("12.5fps/0/40.0ms", e.get("cam0")); // 250 kare / 20 sn
    }

    // ---------- Pencere / toplam / dusen / tekrar ----------

    @Test
    public void pencereSifirlanir_toplamKorunur() {
        RecDiagnostics d = diag(null);
        for (int i = 0; i < 100; i++) d.onWrite(0, MS, 1000, i % 10 == 0);
        Map<String, String> p1 = kv(d.perfLine(T0 + 10_000));
        assertEquals("100", p1.get("kodlanan"));
        assertEquals("10", p1.get("kf"));
        assertEquals("0.10", p1.get("mb"));
        for (int i = 0; i < 50; i++) d.onWrite(0, 2 * MS, 1000, false);
        Map<String, String> p2 = kv(d.perfLine(T0 + 20_000));
        assertEquals("50", p2.get("kodlanan")); // pencere: yalniz son 10 sn
        assertEquals("0", p2.get("kf"));
        assertEquals("0.05", p2.get("mb"));
        Map<String, String> e = kv(d.endLine(T0 + 25_000, "durdu", "kapanis", true));
        assertEquals("150", e.get("kodlanan")); // toplam: oturum boyu
        assertEquals("10", e.get("kf"));
        assertEquals("0.14", e.get("mb"));
        assertEquals("2.0ms", e.get("yazMax"));
    }

    @Test
    public void dusen_gonderilenEksikKodlanan() {
        RecDiagnostics d = diag(null);
        for (int i = 0; i < 10; i++) d.onRecord(MS, MS, 0b11, 0b11, FRAME, 0, false);
        for (int i = 0; i < 7; i++) d.onWrite(0, MS, 1000, false);
        Map<String, String> e = kv(d.endLine(T0 + 5000, "durdu", "kapanis", true));
        assertEquals("10", e.get("cizim"));
        assertEquals("7", e.get("kodlanan"));
        assertEquals("3", e.get("dusen"));
    }

    @Test
    public void tekrarVeKismi_canliKayitKameralarinaGore() {
        RecDiagnostics d = diag(null);
        int live = 0b0011;
        d.onRecord(0, 0, 0b0011, live, 0, 0, false); // hepsi taze
        d.onRecord(0, 0, 0b0000, live, 0, 0, false); // tekrar: canlilardan hicbiri taze degil
        d.onRecord(0, 0, 0b0001, live, 0, 0, false); // kismi: bir canli kare vermedi
        d.onRecord(0, 0, 0b0100, live, 0, 0, false); // kayda girmeyen kamera taze: yine tekrar
        d.onRecord(0, 0, 0b0000, 0, 0, 0, false);    // canli kamera yok: sayilmaz
        d.onRecord(0, 0, 0b1111, live, 0, 0, false); // hepsi taze
        Map<String, String> e = kv(d.endLine(T0 + 1000, "durdu", "kapanis", true));
        assertEquals("6", e.get("cizim"));
        assertEquals("2", e.get("tekrar"));
        assertEquals("1", e.get("kismi"));
    }

    // ---------- Gecikme / atlanan / aralik ----------

    @Test
    public void gecAtlananVeAralikSayaclari() {
        RecDiagnostics d = diag(null);
        d.onRecord(0, 0, 1, 1, 0, 0, false);                 // ilk kare: aralik yok
        d.onRecord(0, 0, 1, 1, FRAME, 20 * MS, false);       // tam 20 ms gecikme: gec sayilmaz
        d.onRecord(0, 0, 1, 1, 80 * MS, 20 * MS + 1, false); // 80 ms: 1 atlanan, gec; tam esik -> ara80 degil
        d.onRecord(0, 0, 1, 1, 80 * MS + 1, 0, false);       // ara80
        d.onRecord(0, 0, 1, 1, 200 * MS + 1, 0, false);      // ara200, 4 atlanan
        d.onRecord(0, 0, 1, 1, 1000 * MS + 1, 0, true);      // ara1000, 24 atlanan, tempo sifirlama
        Map<String, String> p = kv(d.perfLine(T0 + 10_000));
        assertEquals("6", p.get("cizim"));
        assertEquals("1", p.get("gec")); // yalniz 20 ms + 1 ns'lik kare
        assertEquals("30", p.get("atlanan")); // 1 + 1 + 4 + 24
        assertEquals("1", p.get("ara80"));
        assertEquals("1", p.get("ara200"));
        assertEquals("1", p.get("ara1000"));
        assertEquals("1", p.get("tempo"));
        assertEquals("1000.0ms", p.get("araMax"));
        Map<String, String> p2 = kv(d.perfLine(T0 + 20_000)); // pencere bosaldi
        assertEquals("0", p2.get("gec"));
        assertEquals("0", p2.get("atlanan"));
        assertEquals("0", p2.get("ara1000"));
        assertEquals("0.0ms", p2.get("araMax"));
        Map<String, String> e = kv(d.endLine(T0 + 21_000, "durdu", "kapanis", true));
        assertEquals("30", e.get("atlanan"));
        assertEquals("1", e.get("ara1000"));
        assertEquals("1000.0ms", e.get("araMax")); // oturumun en uzun araligi
    }

    @Test
    public void kameraKaresi_fpsVeAralik() {
        RecDiagnostics d = diag(null);
        long t = 0;
        for (int i = 0; i < 249; i++) {
            d.onCamFrame(0, t);
            t += FRAME;
        }
        d.onCamFrame(0, t - FRAME + 120 * MS); // 120 ms'lik bosluk (80 ms esigi asildi)
        Map<String, String> p = kv(d.perfLine(T0 + 10_000));
        assertEquals("25.0fps", p.get("cam0")); // 250 kare / 10 sn
        assertEquals("0.0fps", p.get("cam1"));
        Map<String, String> e = kv(d.endLine(T0 + 10_000, "durdu", "kapanis", true));
        assertEquals("25.0fps/1/120.0ms", e.get("cam0"));
        assertEquals("0.0fps/0/0.0ms", e.get("cam2"));
        d.onCamFrame(-1, 0); // gecersiz indeks yutulur
        d.onCamFrame(4, 0);
    }

    // ---------- Tikanma ----------

    @Test
    public void tikanmaEsikleri_veStallBayragi() {
        RecDiagnostics d = diag(null);
        d.onWrite(0, 100 * MS, 10, false); // tam 100 ms: sayilmaz
        assertNull(d.takeStallLine(T0 + 1000));
        d.onWrite(0, 100 * MS + 1, 10, false);  // t100
        d.onWrite(0, 500 * MS + 1, 10, false);  // t500
        d.onWrite(0, 1000 * MS, 10, true);      // tam 1 sn: t500 (1 sn'den uzun degil), STALL bayragi (>= 1 sn)
        d.onWrite(0, 1100 * MS, 10, false);     // t1000
        Map<String, String> p = kv(d.perfLine(T0 + 2000)); // pencere sayaclari
        assertEquals("1", p.get("t100"));
        assertEquals("2", p.get("t500"));
        assertEquals("1", p.get("t1000"));
        Map<String, String> e = kv(d.endLine(T0 + 5000, "durdu", "kapanis", true));
        assertEquals("1", e.get("t100"));
        assertEquals("2", e.get("t500"));
        assertEquals("1", e.get("t1000"));
        assertEquals("1100.0ms", e.get("yazMax")); // oturumun en uzun tek yazmasi
        String stall = d.takeStallLine(T0 + 6000);
        assertNotNull(stall);
        assertEquals("STALL", kind(stall));
        Map<String, String> s = kv(stall);
        assertEquals("1100.0", s.get("yazmaMs")); // en uzun tikanma
        assertEquals("1", s.get("t1000"));
        assertNull(d.takeStallLine(T0 + 7000)); // bayrak tek kullanimlik
    }

    @Test
    public void stallSatiriHizSinirli_sayclarHerZamanTam() {
        RecDiagnostics d = diag(null);
        d.onWrite(0, 1500 * MS, 10, false);
        String first = d.takeStallLine(T0 + 60_000); // 1. tikanma: satir
        assertNotNull(first);
        assertEquals("1500.0", kv(first).get("yazmaMs"));
        d.onWrite(0, 1200 * MS, 10, false);
        assertNull(d.takeStallLine(T0 + 65_000)); // 5 sn sonra: yalniz sayilir
        d.onWrite(0, 1300 * MS, 10, false);
        assertNull(d.takeStallLine(T0 + 69_999)); // 9.999 sn sonra: yalniz sayilir
        d.onWrite(0, 1400 * MS, 10, false);
        String line = d.takeStallLine(T0 + 70_000); // tam 10 sn: yine satir
        assertNotNull(line);
        Map<String, String> s = kv(line);
        assertEquals("1400.0", s.get("yazmaMs"));
        assertEquals("4", s.get("t1000"));
        Map<String, String> e = kv(d.endLine(T0 + 71_000, "durdu", "kapanis", true));
        assertEquals("4", e.get("t1000")); // satir atlansa da sayac tam
    }

    // ---------- Hata siklastirma ----------

    @Test
    public void hataIlkHemen_sonrasiYalnizSayilir() {
        List<String> emitted = new ArrayList<>();
        RecDiagnostics d = diag(emitted);
        d.error(T0 + 1000, "swap", "egl=0x3001");
        assertEquals(1, emitted.size());
        assertEquals("ERROR", kind(emitted.get(0)));
        assertEquals("1", kv(emitted.get(0)).get("tekrar"));
        d.error(T0 + 31_000, "swap", "egl=0x3002"); // 30 sn sonra
        d.error(T0 + 60_999, "swap", "egl=0x3003"); // 59.999 sn sonra
        assertEquals(1, emitted.size());
        d.error(T0 + 61_000, "swap", "egl=0x3004"); // tam 60 sn: tekrar sayisiyla yeniden loglanir
        assertEquals(2, emitted.size());
        Map<String, String> again = kv(emitted.get(1));
        assertEquals("4", again.get("tekrar"));
        assertEquals("egl_0x3001", again.get("mesaj")); // ilk mesaj korunur
        d.error(T0 + 61_000, "makeCurrent", "yuzey"); // baska anahtar: hemen
        assertEquals(3, emitted.size());
        Map<String, String> e = kv(d.endLine(T0 + 62_000, "hata", "akis", true));
        assertEquals("swap:4,makeCurrent:1", e.get("hata"));
    }

    @Test
    public void hataAnahtarSiniri_fazlasiTekKovadaSayilir() {
        List<String> emitted = new ArrayList<>();
        RecDiagnostics d = diag(emitted);
        for (int i = 1; i <= RecDiagnostics.MAX_ERROR_KEYS; i++) {
            d.error(T0 + i, "k" + i, "m");
        }
        assertEquals(8, emitted.size());
        d.error(T0 + 9, "k9", "dokuz");
        d.error(T0 + 10, "k10", "on");
        d.error(T0 + 11, "k9", "dokuz yine");
        assertEquals(9, emitted.size()); // 9. anahtar "diger" kovasina duser, yalniz ilki loglanir
        Map<String, String> other = kv(emitted.get(8));
        assertEquals("diger", other.get("hata"));
        assertEquals("k9:dokuz", other.get("mesaj"));
        Map<String, String> e = kv(d.endLine(T0 + 20_000, "durdu", "kapanis", true));
        assertEquals("k1:1,k2:1,k3:1,k4:1,k5:1,k6:1,k7:1,k8:1,diger:3", e.get("hata"));
    }

    @Test
    public void hicbirMetotFirlatmaz() {
        RecDiagnostics throwing = new RecDiagnostics(T0, null, s -> {
            throw new IllegalStateException("yazici patladi");
        });
        throwing.error(T0, null, null); // null anahtar/mesaj + patlayan emitter
        throwing.outFormat(null);
        assertNotNull(throwing.perfLine(T0));
        assertNotNull(throwing.segment(T0, 99, null, -1, -1, -1)); // gecersiz cikis 0'a cekilir
        assertNotNull(throwing.rotateHeader(T0));
        assertNotNull(throwing.endLine(T0, null, null, true));
        assertNotNull(throwing.startLine(T0, null, 0, 0, 0, null, 0, true, true, null, false, null));
        new RecDiagnostics(T0, null, null).error(T0, "x", "y"); // emitter yok
    }

    // ---------- Tik ----------

    @Test
    public void tik_10snPerf_30snRes() {
        RecDiagnostics d = diag(null);
        assertEquals(0, d.tick(T0));
        assertEquals(0, d.tick(T0 + 9_999));
        assertEquals(1, d.tick(T0 + 10_000));
        assertEquals(0, d.tick(T0 + 10_001));
        assertEquals(1, d.tick(T0 + 20_000));
        assertEquals(3, d.tick(T0 + 30_000)); // PERF + RES ayni anda
        assertEquals(0, d.tick(T0 + 30_001));
        assertEquals(1, d.tick(T0 + 40_000));
        assertEquals(1, d.tick(T0 + 50_000));
        assertEquals(3, d.tick(T0 + 60_000));
    }

    // ---------- Satir bicimi ----------

    @Test
    public void satirlarAyristirilabilir_asciiVeBosluksuz() {
        List<String> lines = new ArrayList<>();
        RecDiagnostics d = diag(lines);
        d.outFormat("{avg-bitrate=8000000, height=800, width=1280}");
        d.firstOutput(120);
        feedSecond(d, 0, 0);
        d.onWrite(0, 1300 * MS, 10, false);
        d.error(T0 + 4000, "swap", "egl=0x3009 yuzey kaybi"); // [0] ERROR (emitter)
        lines.add(d.startLine(T0 + 500, "OMX.qcom.video.encoder.avc", 1280, 800, 8000,
                "mozaik.FRONT_REAR", 1, true, false, "tam-yarim-yok-yarim", false,
                "/storage/USB Bellek Ç/MapControl/Klipler")); // [1]
        lines.add(d.perfLine(T0 + 10_000)); // [2]
        lines.add(d.takeStallLine(T0 + 10_500)); // [3]
        lines.add(d.segment(T0 + 180_500, 0, "s_2026-12-09 10-00-00 id 1.mp4", 180_000, 210, 95)); // [4]
        lines.add(d.rotateHeader(T0 + 200_000)); // [5]
        lines.add(d.endLine(T0 + 200_500, "hata: klasör", "kapanış", false)); // [6]
        for (String l : lines) {
            assertLineFormat(l);
        }
        assertEquals("ERROR", kind(lines.get(0)));
        assertEquals("egl_0x3009_yuzey_kaybi", kv(lines.get(0)).get("mesaj"));
        Map<String, String> start = kv(lines.get(1));
        assertEquals("START", kind(lines.get(1)));
        assertEquals("OMX.qcom.video.encoder.avc", start.get("codec"));
        assertEquals("1280x800", start.get("cozunurluk"));
        assertEquals("8000", start.get("kbps"));
        assertEquals("mozaik.FRONT_REAR", start.get("mod"));
        assertEquals("1", start.get("satir"));
        assertEquals("GL", start.get("yol"));
        assertEquals("kapali", start.get("sifirKopya"));
        assertEquals("tam-yarim-yok-yarim", start.get("kopya"));
        assertEquals("hayir", start.get("kati"));
        assertEquals("/storage/USB_Bellek__/MapControl/Klipler", start.get("dizin")); // bosluk ve ASCII disi harf -> _
        assertEquals(String.valueOf(RecDiagnostics.FORMAT_VERSION), start.get("surum"));
        assertEquals("gpu", start.get("eksik")); // olculmeyen metrik acikca yazilir
        assertEquals("yok", start.get("gpu"));    // GPU kullanimi hic tahmin edilmez
        assertTrue(start.get("metrik").contains("kamera"));
        assertEquals("0.5", lines.get(1).split(" ")[3].substring(2)); // t= oturum basindan
        Map<String, String> stall = kv(lines.get(3));
        assertEquals("STALL", kind(lines.get(3)));
        assertEquals("1300.0", stall.get("yazmaMs"));
        assertEquals("1", stall.get("t1000"));
        Map<String, String> seg = kv(lines.get(4));
        assertEquals("SEGMENT", kind(lines.get(4)));
        assertEquals("s_2026-12-09_10-00-00_id_1.mp4", seg.get("dosya"));
        assertEquals("180.0s", seg.get("sure"));
        assertEquals("26", seg.get("kare"));
        assertEquals("0.95", seg.get("mb"));
        assertEquals("1", seg.get("t1000"));
        assertEquals("210.0", seg.get("kapatMs"));
        assertEquals("95.0", seg.get("acMs"));
        Map<String, String> end = kv(lines.get(6));
        assertEquals("END", kind(lines.get(6)));
        assertEquals("hata:_klas_r", end.get("neden"));
        assertEquals("kapan__", end.get("asama"));
        assertEquals("120.0ms", end.get("ilkCikti"));
        assertTrue(end.get("bicim").startsWith("_avg-bitrate_8000000"));
        assertEquals("swap:1", end.get("hata"));
        assertEquals("kapali", end.get("motor"));
        assertEquals("26", end.get("kodlanan"));
        assertEquals("ROTATE", kind(lines.get(5)));
        assertEquals("26", kv(lines.get(5)).get("kodlanan"));
    }

    @Test
    public void perfSatiri_yaklasik330Bayt() {
        RecDiagnostics d = diag(null);
        for (int s = 0; s < 10; s++) feedSecond(d, s * 25 * FRAME, s * 25);
        String line = d.perfLine(T0 + 10_000);
        assertLineFormat(line);
        Map<String, String> p = kv(line);
        assertEquals("t=10.0", line.split(" ")[3]);
        assertEquals("25.0fps", p.get("cam0"));
        assertEquals("25.0fps", p.get("cam3"));
        assertEquals("250", p.get("cizim"));
        assertEquals("0", p.get("tekrar"));
        assertEquals("0", p.get("kismi"));
        assertEquals("0", p.get("gec"));
        assertEquals("0", p.get("atlanan"));
        assertEquals("0", p.get("tempo"));
        assertEquals("0", p.get("ara80"));
        assertEquals("0", p.get("ara200"));
        assertEquals("0", p.get("ara1000"));
        assertEquals("40.0ms", p.get("araMax"));
        assertEquals("3.2/3.2/3.2/3.2/3.2", p.get("cizimMs"));
        assertEquals("1.1/1.1/1.1/1.1/1.1", p.get("swapMs"));
        assertEquals("0.5/0.5/0.5/0.5/0.5", p.get("yazMs"));
        assertEquals("0", p.get("t100"));
        assertEquals("0", p.get("t500"));
        assertEquals("0", p.get("t1000"));
        assertEquals("250", p.get("kodlanan"));
        assertEquals("5", p.get("kf"));
        assertEquals("9.54", p.get("mb"));
        assertTrue("PERF satiri ~330 bayt olmali: " + line.length(), line.length() <= 330);
    }

    @Test
    public void segment_cikisBasiToplamTutar() {
        RecDiagnostics d = diag(null);
        for (int i = 0; i < 3; i++) d.onWrite(0, (i == 0 ? 150 : 1) * MS, 1000, false); // cikis 0: 1 x t100
        for (int i = 0; i < 5; i++) d.onWrite(1, 600 * MS, 2000, false);                // cikis 1: 5 x t500
        String s0 = d.segment(T0 + 180_000, 0, "s_1.mp4", 180_000, 210, 95);
        assertLineFormat(s0);
        Map<String, String> m0 = kv(s0);
        assertEquals("s_1.mp4", m0.get("dosya"));
        assertEquals("180.0s", m0.get("sure"));
        assertEquals("3", m0.get("kare"));
        assertEquals("0.00", m0.get("mb"));
        assertEquals("1", m0.get("t100"));
        assertEquals("0", m0.get("t500"));
        assertEquals("0", m0.get("t1000"));
        assertEquals("210.0", m0.get("kapatMs"));
        assertEquals("95.0", m0.get("acMs"));
        Map<String, String> m1 = kv(d.segment(T0 + 180_000, 1, "f_1.mp4", 180_000, 205, 90));
        assertEquals("f_1.mp4", m1.get("dosya"));
        assertEquals("5", m1.get("kare"));
        assertEquals("0.01", m1.get("mb"));
        assertEquals("0", m1.get("t100"));
        assertEquals("5", m1.get("t500"));
        d.onWrite(0, MS, 1000, true); // ikinci segmentte yalniz cikis 0'a yazildi
        Map<String, String> m02 = kv(d.segment(T0 + 360_000, 0, "s_2.mp4", 180_000, 180, 80));
        assertEquals("s_2.mp4", m02.get("dosya"));
        assertEquals("1", m02.get("kare"));
        assertEquals("0", m02.get("t100"));
        Map<String, String> m12 = kv(d.segment(T0 + 360_000, 1, "f_2.mp4", 180_000, 170, 70));
        assertEquals("0", m12.get("kare"));
        assertEquals("0", m12.get("t500"));
        // toplamlar cikislardan bagimsiz: 3 + 5 + 1 = 9 yazma
        assertEquals("9", kv(d.endLine(T0 + 360_001, "durdu", "kapanis", true)).get("kodlanan"));
    }

    // ---------- Donen gunluk yazici ----------

    @Test
    public void satirlarKuyruklanirTekYazmadaEklenir() throws IOException {
        File dir = tmp.newFolder("usb");
        Queue<Runnable> tasks = new ArrayDeque<>();
        RecDiagLogWriter w = new RecDiagLogWriter(dir, tasks::add, T0, () -> T0, null, null);
        File log = new File(dir, CameraRecorder.USB_LOG_NAME);
        w.line("2026-12-09 10:00:00 istendi 1280x800 mozaik FOUR_CAMERAS", true);
        w.line("2026-12-09 10:00:00 kayit basladi (GL yuzey, 1280x800)", true);
        assertFalse("dvr-log gorevi calismadan yazilmaz", log.exists());
        drain(tasks);
        List<String> lines = readLines(log);
        assertEquals(2, lines.size()); // iki kuyruklu satir tek yazmada
        assertTrue(lines.get(1).startsWith("2026-12-09 10:00:00 kayit basladi"));
    }

    @Test
    public void kuyrukDoluncaOpsiyonelSatirlarAtlanir_onemlilerAtlanmaz() throws IOException {
        File dir = tmp.newFolder("usb1");
        Queue<Runnable> tasks = new ArrayDeque<>();
        RecDiagLogWriter w = new RecDiagLogWriter(dir, tasks::add, T0, () -> T0, null, null);
        for (int i = 0; i < 150; i++) w.line("PERF" + i, false);
        w.line("END", true);
        drain(tasks);
        List<String> lines = readLines(new File(dir, CameraRecorder.USB_LOG_NAME));
        assertEquals(101, lines.size()); // 100 opsiyonel + END: 50 opsiyonel satir atlandi
        assertEquals("PERF0 atlandi=50", lines.get(0));
        assertEquals("PERF99", lines.get(99));
        assertEquals("END", lines.get(100));

        File dir2 = tmp.newFolder("usb2");
        tasks.clear();
        RecDiagLogWriter w2 = new RecDiagLogWriter(dir2, tasks::add, T0, () -> T0, null, null);
        for (int i = 0; i < 120; i++) w2.line("ERROR" + i, true); // zorunlu satirlar kuyruk doluyken de yazilir
        drain(tasks);
        assertEquals(120, readLines(new File(dir2, CameraRecorder.USB_LOG_NAME)).size());
    }

    @Test
    public void ucArtArdaIoHatasiSonrasiYaziciKapanir() throws IOException {
        File notDir = tmp.newFile("klasor-degil.txt"); // klasor yerine dosya: her yazma hataya duser
        int[] disabled = {0};
        RecDiagLogWriter w = new RecDiagLogWriter(notDir, Runnable::run, T0, () -> T0, null, () -> disabled[0]++);
        w.line("a", true);
        assertFalse(w.isDisabled());
        w.line("b", true);
        assertFalse(w.isDisabled());
        w.line("c", true);
        assertTrue(w.isDisabled());
        assertEquals(1, disabled[0]); // tek bildirim
        w.line("d", true);
        assertEquals(1, disabled[0]);
    }

    @Test
    public void donusum_besDosyaylaSinirli_baskaDosyalaraDokunmaz() throws IOException {
        File dir = tmp.newFolder("klipler");
        File notes = new File(dir, "notlar.txt");
        File clip = new File(dir, "s_2026-12-09_10-00-00_id_1.mp4");
        File stranger = new File(dir, "kayit-gunlugu.9.txt");
        write(notes, "kullanici notu");
        write(clip, "klip icerigi");
        write(stranger, "bizim dosyamiz degil");
        RecDiagnostics d = diag(null);
        d.onRecord(MS, MS, 0b1111, 0b1111, FRAME, 0, false);
        d.onRecord(MS, MS, 0b1111, 0b1111, FRAME, 0, false);
        d.onWrite(0, MS, 1000, false);
        d.onWrite(0, 1500 * MS, 1000, true);
        d.error(T0 + 5, "swap", "egl");
        RecDiagLogWriter w = new RecDiagLogWriter(dir, Runnable::run, T0, () -> T0, 3000, 100, 4096,
                () -> d.rotateHeader(T0 + 1000), null);
        for (int i = 0; i < 150; i++) {
            StringBuilder line = new StringBuilder(String.format(Locale.US, "PERF%03d", i));
            while (line.length() < 150) line.append('x');
            w.line(line.toString(), true);
        }
        List<File> logs = logFiles(dir);
        assertEquals(5, logs.size()); // guncel + 4 eski
        for (File f : logs) {
            assertTrue("beklenmeyen gunluk adi: " + f.getName(),
                    f.getName().equals(CameraRecorder.USB_LOG_NAME)
                            || f.getName().matches("kayit-gunlugu\\.[1-4]\\.txt"));
        }
        for (int i = 1; i <= 4; i++) { // donusen her dosya ROTATE basligiyla baslar
            String first = readLines(new File(dir, RecDiagLogWriter.name(i))).get(0);
            assertEquals("ROTATE", kind(first));
            assertLineFormat(first);
            Map<String, String> h = kv(first);
            assertEquals("2", h.get("cizim"));
            assertEquals("2", h.get("kodlanan"));
            assertEquals("0", h.get("dusen"));
            assertEquals("1", h.get("t1000"));
            assertEquals("swap:1", h.get("hata"));
        }
        List<String> current = readLines(new File(dir, CameraRecorder.USB_LOG_NAME));
        assertEquals("ROTATE", kind(current.get(0)));
        assertTrue(current.get(current.size() - 1).startsWith("PERF149"));
        // en eski dosyalar silindi: satirlar sirali ve her biri tek kez
        List<Integer> ids = new ArrayList<>();
        int[] order = {4, 3, 2, 1, 0};
        for (int i : order) {
            for (String l : readLines(new File(dir, RecDiagLogWriter.name(i)))) {
                if (l.startsWith("PERF")) ids.add(Integer.parseInt(l.substring(4, 7)));
            }
        }
        for (int k = 1; k < ids.size(); k++) {
            assertEquals(ids.get(k - 1) + 1, (int) ids.get(k));
        }
        assertEquals(149, (int) ids.get(ids.size() - 1));
        assertTrue("en eski dosya silinmeli: " + ids.get(0), ids.get(0) > 0);
        assertEquals(150 - ids.get(0), ids.size()); // ilk kalan satirdan sona kadar hicbiri kaybolmaz
        assertTrue("beklenmedik kalan satir sayisi: " + ids.size(), ids.size() >= 60 && ids.size() <= 100);
        // ilgisiz dosyalar ve klip oldugu gibi
        assertEquals("kullanici notu", read(notes));
        assertEquals("klip icerigi", read(clip));
        assertEquals("bizim dosyamiz degil", read(stranger));
        assertEquals(8, dir.listFiles().length); // 3 korunan + 5 gunluk
    }

    /** Donusumde tasima basarisizsa sinir yine de tutmali; sonucta kayit hataya dusmemeli. */
    @Test
    public void donusum_tasimaOlmazsaHedefSilinipDenenir_kaynakKalir() throws IOException {
        File dir = tmp.newFolder("tasima");
        File from = new File(dir, "kaynak.txt");
        write(from, "eski gunluk");
        File emptyDir = new File(dir, "hedef-bos-klasor");
        assertTrue(emptyDir.mkdir());
        assertTrue(RecDiagLogWriter.move(from, emptyDir)); // renameTo basarisiz -> hedef silindi -> tasindi
        assertEquals("eski gunluk", read(emptyDir));
        assertFalse(from.exists());

        File blocked = new File(dir, "hedef-dolu-klasor");
        assertTrue(blocked.mkdir());
        write(new File(blocked, "ic.txt"), "silinmez");
        File from2 = new File(dir, "kaynak2.txt");
        write(from2, "yerinde kalir");
        assertFalse(RecDiagLogWriter.move(from2, blocked)); // hedef silinemiyor: kaynak karari cagirana ait
        assertEquals("yerinde kalir", read(from2));
        assertEquals("silinmez", read(new File(blocked, "ic.txt")));

        File missing = new File(dir, "yok.txt");
        File newer = new File(dir, "hedef.txt");
        write(newer, "gecerli yeni gunluk");
        assertTrue(RecDiagLogWriter.move(missing, newer)); // kaynak yok: sessizce atla
        assertEquals("gecerli yeni gunluk", read(newer)); // hedef silinmedi
    }

    // ---------- CPU yuzdesi / RES satiri ----------

    @Test
    public void cpuYuzdesi_tikFarkindan() {
        // delta tick / (gecen sn x tick hizi); tick hizi parametre (Android'de 100/sn)
        assertEquals(10.0, RecDiagLogWriter.cpuPercent(0, 300, 30_000, 100), 1e-9);
        assertEquals(12.5, RecDiagLogWriter.cpuPercent(1000, 1375, 30_000, 100), 1e-9);
        assertEquals(50.0, RecDiagLogWriter.cpuPercent(0, 150, 3000, 100), 1e-9);
        assertEquals(200.0, RecDiagLogWriter.cpuPercent(0, 6000, 30_000, 100), 1e-9); // iki cekirdek dolu
        assertEquals(10.0, RecDiagLogWriter.cpuPercent(0, 3000, 30_000, 1000), 1e-9); // baska tick hizi
        // olcum kurulamaz: -1 (ilk ornek, sayac sifirlanmasi, gecersiz parametre) -> erisilemedi
        assertEquals(-1.0, RecDiagLogWriter.cpuPercent(-1, 300, 30_000, 100), 1e-9);
        assertEquals(-1.0, RecDiagLogWriter.cpuPercent(500, 300, 30_000, 100), 1e-9);
        assertEquals(-1.0, RecDiagLogWriter.cpuPercent(0, 300, 0, 100), 1e-9);
        assertEquals(-1.0, RecDiagLogWriter.cpuPercent(0, 300, 30_000, 0), 1e-9);
    }

    @Test
    public void sistemCpuYuzdesi_mesgulVeToplamTick() {
        assertEquals(50.0, RecDiagLogWriter.sysPercent(1000, 2000, 1125, 2250), 1e-9);
        assertEquals(100.0, RecDiagLogWriter.sysPercent(1000, 2000, 1250, 2250), 1e-9); // tam dolu
        assertEquals(-1.0, RecDiagLogWriter.sysPercent(-1, -1, 1125, 2250), 1e-9); // ilk ornek
        assertEquals(-1.0, RecDiagLogWriter.sysPercent(1000, 2000, 1125, 2000), 1e-9); // toplam ilerlemedi
    }

    @Test
    public void procAyristiricilar() {
        // komut adi bosluk ve parantez icerebilir: son ')' dan sonra 12. ve 13. alanlar utime/stime
        assertEquals(150L, RecDiagLogWriter.parseProcStatTicks("4242 (cam x) y) R 1 2 3 4 5 6 7 8 9 10 100 50 0 0\n"));
        assertEquals(-1L, RecDiagLogWriter.parseProcStatTicks(null));
        assertEquals(-1L, RecDiagLogWriter.parseProcStatTicks("bozuk"));
        assertEquals(-1L, RecDiagLogWriter.parseProcStatTicks("1 (x) R 1 2 3"));
        // /proc/stat ilk "cpu" satiri: idle + iowait mesgul sayilmaz
        long[] cpu = RecDiagLogWriter.parseCpuTimes("cpu  100 0 0 900 0 0 0 0 0 0\ncpu0 100 0 0 900 0 0 0 0 0 0\n");
        assertEquals(100L, cpu[0]);
        assertEquals(1000L, cpu[1]);
        long[] cpu2 = RecDiagLogWriter.parseCpuTimes("cpu  50 10 40 800 20 30 20 30 0 0 0\n");
        assertEquals(180L, cpu2[0]);
        assertEquals(1000L, cpu2[1]);
        assertNull(RecDiagLogWriter.parseCpuTimes(null));
        assertNull(RecDiagLogWriter.parseCpuTimes("intr 1 2 3"));
        assertNull(RecDiagLogWriter.parseCpuTimes("cpu  abc"));
        assertEquals(2_097_152L, RecDiagLogWriter.residentBytes("1000 512 100 10 0 200 0\n", 4096));
        assertEquals(-1L, RecDiagLogWriter.residentBytes(null, 4096));
        assertEquals(-1L, RecDiagLogWriter.residentBytes("x", 4096));
        assertEquals(1_572_864_000L, RecDiagLogWriter.memAvailableBytes(
                "MemTotal:       2000000 kB\nMemAvailable:    1536000 kB\n"));
        assertEquals(-1L, RecDiagLogWriter.memAvailableBytes(null));
        assertEquals(-1L, RecDiagLogWriter.memAvailableBytes("MemTotal: 1 kB\n"));
        assertNull(RecDiagLogWriter.readSmall("/boyle/bir/dosya/yok"));
    }

    @Test
    public void resSatiri_okunamayanKaynaklarErisilemedi_gpuYok() throws IOException {
        File dir = tmp.newFolder("cikti");
        RecDiagLogWriter w = new RecDiagLogWriter(dir, Runnable::run, T0, () -> T0, 5_000_000, 100, 4096, null, null);
        w.procRoot = "/yok/proc";
        w.thermalRoot = "/yok/thermal";
        w.writeRes(T0 + 30_000);
        String line = readLines(new File(dir, CameraRecorder.USB_LOG_NAME)).get(0);
        assertLineFormat(line);
        Map<String, String> r = kv(line);
        assertEquals("RES", kind(line));
        assertEquals("t=30.0", line.split(" ")[3]);
        assertEquals("erisilemedi", r.get("islemCpu"));
        assertEquals("erisilemedi", r.get("sistemCpu"));
        assertEquals("erisilemedi", r.get("cam-gl"));
        assertEquals("erisilemedi", r.get("cam-hub-0"));
        assertEquals("erisilemedi", r.get("dvr-record"));
        assertEquals("erisilemedi", r.get("dvr-log")); // gunlugun kendi thread'i de yazilir
        assertEquals("erisilemedi", r.get("yerlesikMb"));
        assertEquals("erisilemedi", r.get("musaitMb"));
        assertEquals("erisilemedi", r.get("tz"));
        assertEquals("yok", r.get("gpu"));
        assertFalse(r.containsKey("cam-hub-ctl")); // bulunmayan thread yazilmaz
    }

    @Test
    public void resSatiri_sahteProcDosyalarindanHesaplanir() throws IOException {
        File proc = tmp.newFolder("proc");
        File self = new File(proc, "self");
        File task = new File(self, "task");
        File thermal = tmp.newFolder("thermal");
        write(new File(self, "statm"), "1000 512 100 10 0 200 0\n");
        write(new File(proc, "meminfo"),
                "MemTotal:       2000000 kB\nMemFree:         1000000 kB\nMemAvailable:     1536000 kB\n");
        write(new File(self, "stat"), "4242 (cam x) y) R 1 2 3 4 5 6 7 8 9 10 100 50 0 0\n");
        write(new File(proc, "stat"), "cpu  100 0 0 900 0 0 0 0 0 0\ncpu0 100 0 0 900 0 0 0 0 0 0\nintr 1 2 3\n");
        write(new File(task, "101/comm"), "cam-hub-0\n");
        write(new File(task, "101/stat"), "101 (cam-hub-0) S 1 2 3 4 5 6 7 8 9 10 60 0 0 0\n");
        write(new File(task, "102/comm"), "Test worker\n"); // istenmeyen thread: yazilmaz
        write(new File(task, "102/stat"), "102 (Test worker) R 1 2 3 4 5 6 7 8 9 10 99999 0 0 0\n");
        write(new File(task, "103/comm"), "cam-hub-ctl\n"); // cam-hub-* jokerine uyar: yazilir
        write(new File(task, "103/stat"), "103 (cam-hub-ctl) S 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        write(new File(task, "104/comm"), "dvr-log\n"); // gunlugun kendi thread'i: ek yukuyu gosterir
        write(new File(task, "104/stat"), "104 (dvr-log) S 1 2 3 4 5 6 7 8 9 10 0 0 0 0\n");
        write(new File(thermal, "thermal_zone1/type"), "xo,therm\n");
        write(new File(thermal, "thermal_zone1/temp"), "43000\n");
        write(new File(thermal, "thermal_zone0/type"), "soc\n"); // temp okunamaz
        for (int i = 2; i <= 8; i++) {
            write(new File(thermal, "thermal_zone" + i + "/type"), "z" + i + "\n");
            write(new File(thermal, "thermal_zone" + i + "/temp"), (40_000 + i) + "\n");
        }
        new File(thermal, "cooling_device0").mkdirs();
        File dir = tmp.newFolder("cikti");
        File log = new File(dir, CameraRecorder.USB_LOG_NAME);
        RecDiagLogWriter w = new RecDiagLogWriter(dir, Runnable::run, T0, () -> T0, 5_000_000, 100, 4096, null, null);
        w.procRoot = proc.getAbsolutePath();
        w.thermalRoot = thermal.getAbsolutePath();
        w.writeRes(T0 + 1000); // ilk ornek: taban
        assertEquals("erisilemedi", kv(readLines(log).get(0)).get("islemCpu"));
        // 30 sn sonra ikinci ornek
        write(new File(self, "stat"), "4242 (cam x) y) R 1 2 3 4 5 6 7 8 9 10 400 50 0 0\n");
        write(new File(proc, "stat"), "cpu  200 0 0 1500 0 0 0 0 0 0\ncpu0 200 0 0 1500 0 0 0 0 0 0\nintr 1 2 3\n");
        write(new File(task, "101/stat"), "101 (cam-hub-0) S 1 2 3 4 5 6 7 8 9 10 90 0 0 0\n");
        write(new File(task, "104/stat"), "104 (dvr-log) S 1 2 3 4 5 6 7 8 9 10 5 0 0 0\n");
        w.writeRes(T0 + 31_000);
        List<String> lines = readLines(log);
        assertEquals(2, lines.size());
        String line = lines.get(1);
        assertLineFormat(line);
        Map<String, String> r = kv(line);
        assertEquals("t=31.0", line.split(" ")[3]);
        assertEquals("10.0", r.get("islemCpu"));      // 300 tick / (30 sn x 100)
        assertEquals("14.3", r.get("sistemCpu"));     // 100 mesgul / 700 toplam tick
        assertEquals("1.0", r.get("cam-hub-0"));      // 30 tick / 3000
        assertEquals("0.0", r.get("cam-hub-ctl"));    // thread var, CPU harcamadi
        assertEquals("0.2", r.get("dvr-log"));        // 5 tick / 3000 = 0.17
        assertEquals("erisilemedi", r.get("cam-gl")); // thread yok
        assertEquals("erisilemedi", r.get("cam-hub-3"));
        assertEquals("erisilemedi", r.get("dvr-record"));
        assertFalse(r.containsKey("Test_worker"));
        assertEquals("2", r.get("yerlesikMb"));  // 512 sayfa x 4096 bayt
        assertEquals("1500", r.get("musaitMb")); // 1536000 kB
        assertEquals("yok", r.get("gpu"));
        assertEquals("erisilemedi", r.get("tz0_soc"));
        assertEquals("43000", r.get("tz1_xo_therm"));
        assertEquals("40002", r.get("tz2_z2"));
        assertEquals("40005", r.get("tz5_z5"));
        assertEquals("3", r.get("tzArtan")); // 9 bolgeden 6'si yazildi
    }

    // ---------- Buyukluk / ek yuk ----------

    @Test
    public void birSaatlikTaklitKayit_1MbAltinda() throws IOException {
        File dir = tmp.newFolder("usb");
        long startMs = System.currentTimeMillis(); // gercek saatten ilerle: RES farklari gercekelsin
        long startNs = System.nanoTime() - 1_000_000_000L;
        RecDiagnostics d = new RecDiagnostics(startMs, null, null);
        RecDiagLogWriter w = new RecDiagLogWriter(dir, Runnable::run, startMs, System::currentTimeMillis,
                () -> d.rotateHeader(startMs), null);
        w.line(d.startLine(startMs, "OMX.qcom.video.encoder.avc", 1280, 800, 8000, "mozaik.FOUR_CAMERAS",
                2, true, false, "tam-tam-tam-tam", false, "/storage/emulated/0/MapControl/Klipler"), true);
        int frame = 0;
        for (int sec = 0; sec < 3600; sec++) {
            feedSecond(d, startNs + sec * 25 * FRAME, frame);
            frame += 25;
            long nowMs = startMs + (sec + 1) * 1000L;
            int due = d.tick(nowMs);
            if ((due & 1) != 0) w.line(d.perfLine(nowMs), false);
            if ((due & 2) != 0) w.writeRes(nowMs);
            if (sec % 180 == 179) { // 3 dakikalik klipler
                w.line(d.segment(nowMs, 0, "s_klip_" + (sec / 180 + 1) + ".mp4", 180_000, 180, 95), true);
            }
        }
        w.line(d.endLine(startMs + 3_600_000L, "durdu", "kapanis", true), true);
        long bytes = 0;
        for (File f : logFiles(dir)) bytes += f.length();
        System.out.println("RecDiagnosticsTest: 1 saatlik taklit kayit gunlugu = " + bytes + " bayt ("
                + logFiles(dir).size() + " dosya)");
        assertTrue("1 saatlik gunluk 1 MB altinda olmali: " + bytes, bytes < 1_000_000L);
    }

    @Test
    public void ekYuk_cagriBasiOrtalama1MikrosaniyeAltinda() {
        RecDiagnostics d = diag(null);
        for (int i = 0; i < 200_000; i++) { // isitma
            d.onCamFrame(i & 3, i * 40L);
            d.onRecord(3_200_000L, 1_100_000L, 0b1111, 0b1111, FRAME, 800_000L, false);
            d.onWrite(i & 3, 500_000L, 40_000, false);
        }
        int n = 1_000_000;
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) d.onCamFrame(i & 3, i * 40L);
        long camNs = (System.nanoTime() - t0) / n;
        t0 = System.nanoTime();
        for (int i = 0; i < n; i++) d.onRecord(3_200_000L, 1_100_000L, 0b1111, 0b1111, FRAME, 800_000L, false);
        long recNs = (System.nanoTime() - t0) / n;
        t0 = System.nanoTime();
        for (int i = 0; i < n; i++) d.onWrite(i & 3, 500_000L, 40_000, false);
        long writeNs = (System.nanoTime() - t0) / n;
        System.out.println("RecDiagnosticsTest: ns/cagri onCamFrame=" + camNs
                + " onRecord=" + recNs + " onWrite=" + writeNs);
        assertTrue("onCamFrame ortalama 1 us altinda olmali: " + camNs, camNs < 1_000);
        assertTrue("onRecord ortalama 1 us altinda olmali: " + recNs, recNs < 1_000);
        assertTrue("onWrite ortalama 1 us altinda olmali: " + writeNs, writeNs < 1_000);
    }
}
