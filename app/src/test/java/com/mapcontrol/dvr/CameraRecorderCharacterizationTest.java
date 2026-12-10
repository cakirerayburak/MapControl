// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): FRONT_REAR kayit modu isinden once
// mevcut CameraRecorder/DvrController davranisini sabitleyen karakterizasyon testleri eklendi.
// 2026-12-10 (arac): bos klip temizligi "muxer basladi" degil "kare yazildi" olcutune baglandi.
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
// Bu dosya Apache License 2.0 kosullarina uygun olarak dagitilir; tam metin kok dizindeki LICENSE dosyasindadir.
package com.mapcontrol.dvr;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Karakterizasyon (Dongu 0): FRONT_REAR kayit modu eklenmeden onceki mevcut davranis.
 * Bu testler uretim kodu degistirilmeden yazildi ve yesil koctu; davranis bozulursa kirmiziye doner.
 */
public class CameraRecorderCharacterizationTest {

    @Test
    public void bitrateFor_tablo() {
        assertEquals(8_000_000, CameraRecorder.bitrateFor(1280, 800));
        assertEquals(4_500_000, CameraRecorder.bitrateFor(960, 600));
        assertEquals(2_000_000, CameraRecorder.bitrateFor(640, 400));
        assertEquals(4_000_000, CameraRecorder.bitrateFor(1280, 400));
        assertEquals(2_200_000, CameraRecorder.bitrateFor(960, 300));
        assertEquals(1_000_000, CameraRecorder.bitrateFor(640, 200));
    }

    @Test
    public void bitrateFor_ultraProfiller() {
        assertEquals(9_000_000, CameraRecorder.bitrateFor(1920, 600));
        assertEquals(12_000_000, CameraRecorder.bitrateFor(2560, 800)); // dogrusal 16M yerine acik 12M hedef
        assertEquals(12_500_000, CameraRecorder.bitrateFor(1600, 1000));
        assertEquals(67_500_000L, CameraRecorder.bytesPerMinute(1920, 600, false));
        assertEquals(90_000_000L, CameraRecorder.bytesPerMinute(2560, 800, false));
        assertEquals(93_750_000L, CameraRecorder.bytesPerMinute(1600, 1000, false));
        assertEquals(10L, CameraRecorder.estimateFitMinutes(900_000_000L, 2560, 800, false));
        assertEquals(9L, CameraRecorder.estimateFitMinutes(900_000_000L, 1600, 1000, false));
    }

    @Test
    public void bitrateFor_100kAsagiYuvarlama() {
        // 8 Mbps * (1000*700)/(1280*800) = 5468750 -> 100 kbps asagi yuvarlanir
        assertEquals(5_400_000, CameraRecorder.bitrateFor(1000, 700));
    }

    @Test
    public void bitrateFor_taban() {
        assertEquals(400_000, CameraRecorder.bitrateFor(64, 64));
    }

    @Test
    public void bytesPerMinute_tekAkis() {
        assertEquals(60_000_000L, CameraRecorder.bytesPerMinute(1280, 800, false));
        assertEquals(33_750_000L, CameraRecorder.bytesPerMinute(960, 600, false));
        assertEquals(15_000_000L, CameraRecorder.bytesPerMinute(640, 400, false));
    }

    @Test
    public void bytesPerMinute_ayriDortAkis() {
        assertEquals(240_000_000L, CameraRecorder.bytesPerMinute(1280, 800, true));
        assertEquals(135_000_000L, CameraRecorder.bytesPerMinute(960, 600, true));
    }

    @Test
    public void bytesPerMinute_akisSayili() {
        assertEquals(120_000_000L, CameraRecorder.bytesPerMinute(1280, 800, 2));
        assertEquals(60_000_000L, CameraRecorder.bytesPerMinute(1280, 800, 0)); // en az 1 akis
    }

    @Test
    public void estimateFitMinutes_overloadlar() {
        assertEquals(1L, CameraRecorder.estimateFitMinutes(60_000_000L, 1280, 800, false));
        assertEquals(1L, CameraRecorder.estimateFitMinutes(60_000_000L, 960, 600, false));
        assertEquals(2L, CameraRecorder.estimateFitMinutes(67_500_000L, 960, 600, false));
        assertEquals(0L, CameraRecorder.estimateFitMinutes(1_000_000L, 1280, 800, false));
        assertEquals(1L, CameraRecorder.estimateFitMinutes(60_000_000L));
        assertEquals(0L, CameraRecorder.estimateFitMinutes(60_000_000L, 1280, 800, 2));
        assertEquals(1L, CameraRecorder.estimateFitMinutes(120_000_000L, 1280, 800, 2));
    }

    @Test
    public void sabitler() {
        assertEquals(1280, CameraRecorder.WIDTH);
        assertEquals(800, CameraRecorder.HEIGHT);
        assertEquals(25, CameraRecorder.FPS);
        assertEquals(8_000_000, CameraRecorder.BITRATE);
        assertArrayEquals(new int[][]{{1280, 800}, {960, 600}, {640, 400}}, CameraRecorder.RESOLUTIONS);
        assertArrayEquals(new int[]{0, 1, 2, 3}, CameraRecorder.ALL_CAMS);
        assertArrayEquals(new String[]{"ON", "SAG", "SOL", "ARKA"}, CameraRecorder.CAM_SUFFIX);
        assertArrayEquals(new String[]{"f", "r", "l", "b"}, CameraRecorder.CAM_FILE_TAG);
        assertEquals("_m_", CameraRecorder.MULTI_TAG);
        assertEquals("s_", CameraRecorder.SINGLE_PREFIX);
        assertEquals("_id_", CameraRecorder.ID_TAG);
        assertEquals("yyyy-MM-dd_HH-mm-ss", CameraRecorder.FILE_TIME_PATTERN);
    }

    @Test
    public void contains() {
        assertTrue(CameraRecorder.contains(new int[]{0, 3}, 0));
        assertTrue(CameraRecorder.contains(new int[]{0, 3}, 3));
        assertFalse(CameraRecorder.contains(new int[]{0, 3}, 1));
        assertFalse(CameraRecorder.contains(null, 0));
        assertFalse(CameraRecorder.contains(new int[0], 2));
    }

    /** Deney: DvrController sinif yuklemesi JVM'de "not mocked" verirse bu test kaldirilacak. */
    @Test
    public void camsOf_maskeler() {
        assertArrayEquals(new int[]{0, 1, 2, 3}, DvrController.camsOf(0xF));
        assertArrayEquals(new int[]{0, 3}, DvrController.camsOf(0b1001));
        assertArrayEquals(new int[]{0, 2}, DvrController.camsOf(0b0101));
    }

    /** 2026-12-09 (arac): kodlayicidan kare gelmeyen kayit bos klip birakmamali. */
    @Test
    public void bosKlip_yalnizKareYazilmamisOlanSilinir() {
        // muxer kurulmus, kare yazilmamis, dosya bossa -> sil (muxer baslamis olsa bile)
        assertTrue(CameraRecorder.isEmptyUnwrittenClip(false, true, 0));
        assertTrue(CameraRecorder.isEmptyUnwrittenClip(false, true, 108));
        // kare yazilmis (icerik var) -> silme
        assertFalse(CameraRecorder.isEmptyUnwrittenClip(true, true, 0));
        // muxer kurulamamis (dosyayi biz acmadik) -> silme
        assertFalse(CameraRecorder.isEmptyUnwrittenClip(false, false, 0));
        // kare yazilmamis ama dosyada beklenmedik veri var -> silme
        assertFalse(CameraRecorder.isEmptyUnwrittenClip(false, true, CameraRecorder.EMPTY_CLIP_MAX_BYTES + 1));
    }
}
