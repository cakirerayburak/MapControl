// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): RecMode enum'u icin birim testler
// (maske, satir, kamera listesi, cozunurluk tablolari, arac ici cozunurluk, isimden cozumleme).
// 2026-12-09 (arac): requiresZeroCopy testleri eklendi (On + Arka Ultra kopya yolundan kaydeder, 4 kamera ister).
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
// Bu dosya Apache License 2.0 kosullarina uygun olarak dagitilir; tam metin kok dizindeki LICENSE dosyasindadir.
package com.mapcontrol.dvr;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** RecMode: kayit mozaigi modunun Android'siz saf mantigi (Dongu 1). */
public class RecModeTest {

    @Test
    public void maskeler() {
        assertEquals(0b1111, RecMode.FOUR_CAMERAS.mask());
        assertEquals(0b1001, RecMode.FRONT_REAR.mask());
    }

    @Test
    public void satirlar() {
        assertEquals(2, RecMode.FOUR_CAMERAS.rows());
        assertEquals(1, RecMode.FRONT_REAR.rows());
    }

    @Test
    public void kameraListesi() {
        assertArrayEquals(new int[]{0, 1, 2, 3}, RecMode.FOUR_CAMERAS.cams());
        assertArrayEquals(new int[]{0, 3}, RecMode.FRONT_REAR.cams());
        // Her cagride yeni dizi (cagiran degistirebilsin)
        assertNotSame(RecMode.FOUR_CAMERAS.cams(), RecMode.FOUR_CAMERAS.cams());
        assertNotSame(RecMode.FRONT_REAR.cams(), RecMode.FRONT_REAR.cams());
    }

    @Test
    public void dortKameraCozunurlukleri() {
        assertArrayEquals(new int[]{1280, 800}, RecMode.FOUR_CAMERAS.resolution(0));
        assertArrayEquals(new int[]{960, 600}, RecMode.FOUR_CAMERAS.resolution(1));
        assertArrayEquals(new int[]{640, 400}, RecMode.FOUR_CAMERAS.resolution(2));
        assertArrayEquals(new int[]{1600, 1000}, RecMode.FOUR_CAMERAS.resolution(3));
        assertNotSame(RecMode.FOUR_CAMERAS.resolution(0), RecMode.FOUR_CAMERAS.resolution(0));
    }

    @Test
    public void onArkaCozunurlukleri() {
        assertArrayEquals(new int[]{1280, 400}, RecMode.FRONT_REAR.resolution(0));
        assertArrayEquals(new int[]{960, 300}, RecMode.FRONT_REAR.resolution(1));
        assertArrayEquals(new int[]{640, 200}, RecMode.FRONT_REAR.resolution(2));
        assertArrayEquals(new int[]{1920, 600}, RecMode.FRONT_REAR.resolution(3));
        assertArrayEquals(new int[]{2560, 800}, RecMode.FRONT_REAR.resolution(4));
    }

    @Test
    public void cozunurlukIndeksiSinirlanirVeCaprazModEsler() {
        // Gecersiz indeksler Yuksek'e (0) doner
        assertArrayEquals(new int[]{1280, 800}, RecMode.FOUR_CAMERAS.resolution(-3));
        assertArrayEquals(new int[]{1280, 800}, RecMode.FOUR_CAMERAS.resolution(9));
        assertArrayEquals(new int[]{1280, 400}, RecMode.FRONT_REAR.resolution(-1));
        assertArrayEquals(new int[]{1280, 400}, RecMode.FRONT_REAR.resolution(9));
        // 4-Kamera'da Ultra+ (4) -> Ultra (3) tahribatsiz eslenir
        assertArrayEquals(new int[]{1600, 1000}, RecMode.FOUR_CAMERAS.resolution(4));
        assertEquals(RecMode.RES_ULTRA, RecMode.effectiveResIndex(RecMode.FOUR_CAMERAS, false, RecMode.RES_ULTRA_PLUS));
        // Ayri modda Ultra/Ultra+ -> Yuksek (0) eslenir (OOB onlenir)
        assertEquals(RecMode.RES_HIGH, RecMode.effectiveResIndex(RecMode.FRONT_REAR, true, RecMode.RES_ULTRA));
        assertEquals(RecMode.RES_HIGH, RecMode.effectiveResIndex(RecMode.FRONT_REAR, true, RecMode.RES_ULTRA_PLUS));
        assertArrayEquals(new int[]{1280, 800}, RecMode.separateResolution(RecMode.RES_ULTRA));
        assertArrayEquals(new int[]{1280, 800}, RecMode.separateResolution(RecMode.RES_ULTRA_PLUS));
        assertArrayEquals(new int[]{960, 600}, RecMode.separateResolution(RecMode.RES_MEDIUM));
        assertArrayEquals(new int[]{640, 400}, RecMode.separateResolution(RecMode.RES_LOW));
    }

    @Test
    public void profilTablolariVeOranlar() {
        RecMode.Profile[] fr = RecMode.FRONT_REAR.profiles();
        assertEquals(5, fr.length);
        assertEquals(RecMode.RES_LOW, fr[0].resId);
        assertEquals(RecMode.RES_ULTRA_PLUS, fr[4].resId);
        assertEquals(12_000_000, fr[4].bitrate);
        for (RecMode.Profile p : fr) {
            // 2 yan yana 16:10 kamera -> 32:10 = 16:5 (width * 5 == height * 16)
            assertEquals(p.width * 5, p.height * 16);
        }

        RecMode.Profile[] fc = RecMode.FOUR_CAMERAS.profiles();
        assertEquals(4, fc.length);
        assertEquals(RecMode.RES_ULTRA, fc[3].resId);
        assertEquals(12_500_000, fc[3].bitrate);
        for (RecMode.Profile p : fc) {
            // 2x2 16:10 -> 16:10 = 8:5 (width * 5 == height * 8)
            assertEquals(p.width * 5, p.height * 8);
        }

        assertEquals(3, RecMode.separateProfiles().length);
        assertEquals(3, RecMode.usbProfiles(RecMode.FRONT_REAR, true).length);
        assertEquals(5, RecMode.usbProfiles(RecMode.FRONT_REAR, false).length);
        assertEquals(4, RecMode.usbProfiles(RecMode.FOUR_CAMERAS, false).length);
    }

    @Test
    public void kaliteYardimcilariVeAdimDusumu() {
        assertFalse(RecMode.isReducedDetail(RecMode.RES_HIGH));
        assertTrue(RecMode.isReducedDetail(RecMode.RES_MEDIUM));
        assertTrue(RecMode.isReducedDetail(RecMode.RES_LOW));
        assertFalse(RecMode.isReducedDetail(RecMode.RES_ULTRA));
        assertFalse(RecMode.isReducedDetail(RecMode.RES_ULTRA_PLUS));

        assertFalse(RecMode.isUltra(RecMode.RES_HIGH));
        assertTrue(RecMode.isUltra(RecMode.RES_ULTRA));
        assertTrue(RecMode.isUltra(RecMode.RES_ULTRA_PLUS));

        assertFalse(RecMode.requiresStrictHardwarePath(1280, 800, false));
        assertFalse(RecMode.requiresStrictHardwarePath(1280, 400, false));
        assertFalse(RecMode.requiresStrictHardwarePath(1280, 800, true));
        assertTrue(RecMode.requiresStrictHardwarePath(1920, 600, false));
        assertTrue(RecMode.requiresStrictHardwarePath(2560, 800, false));
        assertTrue(RecMode.requiresStrictHardwarePath(1600, 1000, false));

        // On + Arka Ultra/Ultra+ dogrudan okuma yolunu zorunlu kilmaz (aracin GPU surucusu yolu sunmuyor).
        assertFalse(RecMode.requiresZeroCopy(RecMode.FRONT_REAR, false, 1920, 600));
        assertFalse(RecMode.requiresZeroCopy(RecMode.FRONT_REAR, false, 2560, 800));
        // 4 kamera Ultra'da zorunluluk korunur; mod bilinmiyorsa da korunur.
        assertTrue(RecMode.requiresZeroCopy(RecMode.FOUR_CAMERAS, false, 1600, 1000));
        assertTrue(RecMode.requiresZeroCopy(null, false, 1600, 1000));
        // Ultra altindaki kademeler ve ayri kayit zorunlu kilmaz.
        assertFalse(RecMode.requiresZeroCopy(RecMode.FOUR_CAMERAS, false, 1280, 800));
        assertFalse(RecMode.requiresZeroCopy(RecMode.FRONT_REAR, false, 1280, 400));
        assertFalse(RecMode.requiresZeroCopy(RecMode.FRONT_REAR, true, 1280, 800));

        assertEquals(RecMode.RES_ULTRA, RecMode.stepDownResIndex(RecMode.FRONT_REAR, false, RecMode.RES_ULTRA_PLUS));
        assertEquals(RecMode.RES_HIGH, RecMode.stepDownResIndex(RecMode.FRONT_REAR, false, RecMode.RES_ULTRA));
        assertEquals(-1, RecMode.stepDownResIndex(RecMode.FRONT_REAR, false, RecMode.RES_HIGH));
        assertEquals(RecMode.RES_HIGH, RecMode.stepDownResIndex(RecMode.FOUR_CAMERAS, false, RecMode.RES_ULTRA_PLUS));
        assertEquals(-1, RecMode.stepDownResIndex(RecMode.FRONT_REAR, true, RecMode.RES_ULTRA_PLUS));
    }

    @Test
    public void aracIciCozunurluk() {
        assertArrayEquals(new int[]{960, 600}, RecMode.FOUR_CAMERAS.internalResolution());
        assertArrayEquals(new int[]{960, 300}, RecMode.FRONT_REAR.internalResolution());
    }

    @Test
    public void isimdenCozumleme() {
        assertSame(RecMode.FOUR_CAMERAS, RecMode.fromName("FOUR_CAMERAS"));
        assertSame(RecMode.FRONT_REAR, RecMode.fromName("FRONT_REAR"));
        // null / gecersiz -> FOUR_CAMERAS
        assertSame(RecMode.FOUR_CAMERAS, RecMode.fromName(null));
        assertSame(RecMode.FOUR_CAMERAS, RecMode.fromName("yok"));
        assertSame(RecMode.FOUR_CAMERAS, RecMode.fromName("front_rear"));
    }

    // ---------- Dongu 2: kayit kopya talebi ----------

    /** Karakterizasyon: bugunku kural (kayit surerken). */
    @Test
    public void kayitKopyaModu_ayriKural() {
        // Ayri kayit: kaynak kare yarim kareden buyukse tam kare, degilse yarim.
        assertEquals(HabNative.COPY_FULL, RecMode.recordCopyMode(true, true, 800, 800));
        assertEquals(HabNative.COPY_FULL, RecMode.recordCopyMode(true, true, 401, 800));
        assertEquals(HabNative.COPY_HALF, RecMode.recordCopyMode(true, true, 400, 800));
        // Mozaik: hep yarim kare yeterlidir.
        assertEquals(HabNative.COPY_HALF, RecMode.recordCopyMode(true, false, 800, 800));
        assertEquals(HabNative.COPY_HALF, RecMode.recordCopyMode(true, false, 400, 800));
    }

    /** Yeni: maskenin disindaki kamera kopyalanmaz (mozaikte de). */
    @Test
    public void kayitKopyaModu_maskeDisi() {
        assertEquals(HabNative.COPY_NONE, RecMode.recordCopyMode(false, true, 800, 800));
        assertEquals(HabNative.COPY_NONE, RecMode.recordCopyMode(false, false, 800, 800));
        assertEquals(HabNative.COPY_NONE, RecMode.recordCopyMode(false, false, 400, 800));
    }

    // ---------- Dongu 3: yerlesim ve yazi boyutu ----------

    /** Karakterizasyon: izgara sirasi CameraGlEngine'den tasinir (On, Arka, Sol, Sag). */
    @Test
    public void gridSirasi() {
        assertArrayEquals(new int[]{0, 3, 2, 1}, RecMode.GRID_ORDER);
    }

    /** Karakterizasyon: 4 kamera 2x2 (1280x800) - bugunku sabit kodlu yerlesimle birebir. */
    @Test
    public void hucreler_dortKamera() {
        int[][] cells = RecMode.recordCells(new int[]{0, 1, 2, 3}, 2, 1280, 800);
        assertArrayEquals(new int[]{0, 0, 640, 400}, cells[0]);   // On: sol ust
        assertArrayEquals(new int[]{640, 0, 640, 400}, cells[3]); // Arka: sag ust
        assertArrayEquals(new int[]{0, 400, 640, 400}, cells[2]); // Sol: sol alt
        assertArrayEquals(new int[]{640, 400, 640, 400}, cells[1]); // Sag: sag alt
    }

    /** Yeni: On + Arka tek sira (1280x400); Sol ve Sag hucreye sahip degil. */
    @Test
    public void hucreler_onArka() {
        int[][] cells = RecMode.recordCells(new int[]{0, 3}, 1, 1280, 400);
        assertArrayEquals(new int[]{0, 0, 640, 400}, cells[0]);
        assertArrayEquals(new int[]{640, 0, 640, 400}, cells[3]);
        assertEquals(null, cells[1]);
        assertEquals(null, cells[2]);
    }

    /** On + Arka'nin diger cozunurluklerde ayni oran: yarim yukseklik, tam genislik iki hücre. */
    @Test
    public void hucreler_onArka_digerCozunurlukler() {
        int[][] mid = RecMode.recordCells(new int[]{0, 3}, 1, 960, 300);
        assertArrayEquals(new int[]{0, 0, 480, 300}, mid[0]);
        assertArrayEquals(new int[]{480, 0, 480, 300}, mid[3]);
        assertEquals(null, mid[1]);
        assertEquals(null, mid[2]);
        int[][] low = RecMode.recordCells(new int[]{0, 3}, 1, 640, 200);
        assertArrayEquals(new int[]{0, 0, 320, 200}, low[0]);
        assertArrayEquals(new int[]{320, 0, 320, 200}, low[3]);
        assertEquals(null, low[1]);
        assertEquals(null, low[2]);
    }

    /** Karakterizasyon: etiket boyu bugunku ifadeyle ayni (mozaik 800/34, ayri 800/26). */
    @Test
    public void etiketBoyutlari() {
        assertEquals(800f / 34f, RecMode.recordLabelPx(800, 2, false), 0.01f);
        assertEquals(800f / 26f, RecMode.recordLabelPx(800, 1, true), 0.01f);
    }

    /** Karakterizasyon: bilgi yazisi bugunku ifade (mozaik 800/28). */
    @Test
    public void bilgiYazisiBoyutu() {
        assertEquals(800f / 28f, RecMode.recordInfoPx(800, 2), 0.01f);
    }

    /**
     * On + Arka kaydinda etiket kamera hucre yuksekligine gore ayni piksel boyunda kalir
     * (1280x400 tuvalde hucre 640x400 -> 400/17 = bugunku mozaik etiketi 800/34).
     */
    @Test
    public void etiketBoyutu_onArka() {
        assertEquals(800f / 34f, RecMode.recordLabelPx(400, 1, false), 0.01f);
        assertEquals(300f / 17f, RecMode.recordLabelPx(300, 1, false), 0.01f);
    }

    /**
     * On + Arka kaydinda bilgi yazisi (tarih/hiz) kamera hucre yuksekligine gore ayni piksel
     * boyunda kalir (1280x400 tuvalde 400/14 = bugunki 800/28); tuval yariya indigi icin
     * eski "tuval/28" formulu onu iki kat kuculturdu.
     */
    @Test
    public void bilgiYazisiBoyutu_onArka() {
        assertEquals(800f / 28f, RecMode.recordInfoPx(400, 1), 0.01f);
        assertEquals(300f / 14f, RecMode.recordInfoPx(300, 1), 0.01f);
        assertEquals(200f / 14f, RecMode.recordInfoPx(200, 1), 0.01f);
    }

    /** Yeni: Ultra/Ultra+ mozaikte hucre yuksekligi > frameHeight/2 ise COPY_FULL istenir. */
    @Test
    public void kayitKopyaModu_ultraMozaikTamKare() {
        // 4-Kamera Yuksek (1280x800, 2 satir -> hucre 400 <= 400): COPY_HALF
        assertEquals(HabNative.COPY_HALF, RecMode.recordCopyMode(true, false, 800, 800, 2));
        // 4-Kamera Ultra (1600x1000, 2 satir -> hucre 500 > 400): COPY_FULL
        assertEquals(HabNative.COPY_FULL, RecMode.recordCopyMode(true, false, 1000, 800, 2));
        // On+Arka Yuksek (1280x400, 1 satir -> hucre 400 <= 400): COPY_HALF
        assertEquals(HabNative.COPY_HALF, RecMode.recordCopyMode(true, false, 400, 800, 1));
        // On+Arka Ultra (1920x600, 1 satir -> hucre 600 > 400): COPY_FULL
        assertEquals(HabNative.COPY_FULL, RecMode.recordCopyMode(true, false, 600, 800, 1));
        // On+Arka Ultra+ (2560x800, 1 satir -> hucre 800 > 400): COPY_FULL
        assertEquals(HabNative.COPY_FULL, RecMode.recordCopyMode(true, false, 800, 800, 1));
        // Maske disi kamera Ultra'da da COPY_NONE
        assertEquals(HabNative.COPY_NONE, RecMode.recordCopyMode(false, false, 800, 800, 1));
    }

    /** Ultra ve Ultra+ mozaik hucre yerlesimleri. */
    @Test
    public void hucreler_ultraProfiller() {
        int[][] frUltra = RecMode.recordCells(new int[]{0, 3}, 1, 1920, 600);
        assertArrayEquals(new int[]{0, 0, 960, 600}, frUltra[0]);
        assertArrayEquals(new int[]{960, 0, 960, 600}, frUltra[3]);
        assertEquals(null, frUltra[1]);
        assertEquals(null, frUltra[2]);

        int[][] frUltraPlus = RecMode.recordCells(new int[]{0, 3}, 1, 2560, 800);
        assertArrayEquals(new int[]{0, 0, 1280, 800}, frUltraPlus[0]);
        assertArrayEquals(new int[]{1280, 0, 1280, 800}, frUltraPlus[3]);

        int[][] fcUltra = RecMode.recordCells(new int[]{0, 1, 2, 3}, 2, 1600, 1000);
        assertArrayEquals(new int[]{0, 0, 800, 500}, fcUltra[0]);
        assertArrayEquals(new int[]{800, 0, 800, 500}, fcUltra[3]);
        assertArrayEquals(new int[]{0, 500, 800, 500}, fcUltra[2]);
        assertArrayEquals(new int[]{800, 500, 800, 500}, fcUltra[1]);
    }

    // ---------- Dongu 5: mod degisim kilidi ----------

    /** Kayit surerken ya da baslatma beklerken mod degisimi reddedilir. */
    @Test
    public void modKilidi() {
        assertTrue(RecMode.changeAllowed(false, false));
        assertFalse(RecMode.changeAllowed(true, false)); // kayit suruyor
        assertFalse(RecMode.changeAllowed(false, true)); // baslatma bekleniyor
        assertFalse(RecMode.changeAllowed(true, true));
    }
}
