// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): Ultra / Ultra+ on-denetim birim
// testleri — donanimsal H.264 encoder filtresi, canli dogal kamera geometrisi ve AUTO_USB kademe
// dusumu / MANUAL_USB katilik politikasi.
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
package com.mapcontrol.dvr;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class UltraPreflightTest {

    @Test
    public void encoderSelectionRejectsSoftwareAliasDecoderAndOutOfRange() {
        HardwareEncoderProbe.Candidate sw = new HardwareEncoderProbe.Candidate(
                "c2.android.avc.encoder", true, false, false, true, true, true, true, 64_000, 50_000_000);
        HardwareEncoderProbe.Candidate alias = new HardwareEncoderProbe.Candidate(
                "OMX.qcom.video.encoder.avc", true, true, true, false, true, true, true, 64_000, 50_000_000);
        HardwareEncoderProbe.Candidate decoder = new HardwareEncoderProbe.Candidate(
                "c2.qti.avc.decoder", false, false, true, false, true, true, true, 64_000, 50_000_000);
        HardwareEncoderProbe.Candidate noSurface = new HardwareEncoderProbe.Candidate(
                "c2.qti.avc.nosurface", true, false, true, false, true, false, true, 64_000, 50_000_000);
        HardwareEncoderProbe.Candidate badSize = new HardwareEncoderProbe.Candidate(
                "c2.qti.avc.small", true, false, true, false, true, true, false, 64_000, 50_000_000);
        HardwareEncoderProbe.Candidate lowBitrate = new HardwareEncoderProbe.Candidate(
                "c2.qti.avc.lowbr", true, false, true, false, true, true, true, 64_000, 8_000_000);
        HardwareEncoderProbe.Candidate validHw = new HardwareEncoderProbe.Candidate(
                "c2.qti.avc.encoder", true, false, true, false, true, true, true, 64_000, 40_000_000);

        // Yalnizca yazilimsal / alias / decoder / yetersiz adaylar varsa null doner (sessiz SW fallback yok)
        assertNull(HardwareEncoderProbe.selectHardwareEncoder(
                Arrays.asList(sw, alias, decoder, noSurface, badSize, lowBitrate), 12_000_000));

        // Gecerli donanimsal kodlayici secilir
        assertEquals("c2.qti.avc.encoder", HardwareEncoderProbe.selectHardwareEncoder(
                Arrays.asList(sw, alias, lowBitrate, validHw), 12_000_000));

        // Bos liste -> null
        assertNull(HardwareEncoderProbe.selectHardwareEncoder(Collections.emptyList(), 12_000_000));
    }

    @Test
    public void minVerifiedGeometryChecksLiveCamerasOnlyAndRejectsUnverified() {
        int live = 1; // CameraHub.STATE_LIVE
        int noSig = 2; // CameraHub.STATE_NO_SIGNAL

        // 4 kamera canli ve dogrulanmis 1280x800
        int[] all = {0, 1, 2, 3};
        assertArrayEquals(new int[]{1280, 800}, RecMode.computeMinVerifiedGeometry(
                all,
                new int[]{live, live, live, live}, live,
                new boolean[]{true, true, true, true},
                new int[]{1280, 1280, 1280, 1280},
                new int[]{800, 800, 800, 800}));

        // 1 kamera cevrimdisi (SINYAL YOK) ama kalan 3 canli kamera dogrulanmis -> bloklamaz
        assertArrayEquals(new int[]{1280, 800}, RecMode.computeMinVerifiedGeometry(
                all,
                new int[]{live, noSig, live, live}, live,
                new boolean[]{true, false, true, true},
                new int[]{1280, 0, 1280, 1280},
                new int[]{800, 0, 800, 800}));

        // Canli bir kameranin geometrisi henuz dogrulanmamissa (varsayilan tahmin yasak) -> null
        assertNull(RecMode.computeMinVerifiedGeometry(
                new int[]{0, 3},
                new int[]{live, noSig, noSig, live}, live,
                new boolean[]{true, false, false, false},
                new int[]{1280, 1280, 1280, 1280},
                new int[]{800, 800, 800, 800}));

        // Hic canli kamera yoksa -> null
        assertNull(RecMode.computeMinVerifiedGeometry(
                new int[]{0, 3},
                new int[]{noSig, live, live, noSig}, live,
                new boolean[]{true, true, true, true},
                new int[]{1280, 1280, 1280, 1280},
                new int[]{800, 800, 800, 800}));

        // Farkli canli kameralarda en kucuk boyut dondurulur
        assertArrayEquals(new int[]{960, 600}, RecMode.computeMinVerifiedGeometry(
                new int[]{0, 3},
                new int[]{live, noSig, noSig, live}, live,
                new boolean[]{true, false, false, true},
                new int[]{1280, 0, 0, 960},
                new int[]{800, 0, 0, 600}));
    }

    @Test
    public void nativeGeometrySufficiencyBlocksFakeUpscaling() {
        int[] frUltraPlusCell = RecMode.requiredCellSize(2560, 800, 1, false);
        assertArrayEquals(new int[]{1280, 800}, frUltraPlusCell);
        assertTrue(RecMode.nativeGeometrySufficient(1280, 800, frUltraPlusCell[0], frUltraPlusCell[1]));
        assertFalse(RecMode.nativeGeometrySufficient(960, 600, frUltraPlusCell[0], frUltraPlusCell[1]));
        assertFalse(RecMode.nativeGeometrySufficient(640, 400, frUltraPlusCell[0], frUltraPlusCell[1]));
        assertFalse(RecMode.nativeGeometrySufficient(0, 0, frUltraPlusCell[0], frUltraPlusCell[1]));

        int[] frUltraCell = RecMode.requiredCellSize(1920, 600, 1, false);
        assertArrayEquals(new int[]{960, 600}, frUltraCell);
        assertTrue(RecMode.nativeGeometrySufficient(1280, 800, frUltraCell[0], frUltraCell[1]));
        assertTrue(RecMode.nativeGeometrySufficient(960, 600, frUltraCell[0], frUltraCell[1]));
        assertFalse(RecMode.nativeGeometrySufficient(640, 400, frUltraCell[0], frUltraCell[1]));

        int[] fcUltraCell = RecMode.requiredCellSize(1600, 1000, 2, false);
        assertArrayEquals(new int[]{800, 500}, fcUltraCell);
        assertTrue(RecMode.nativeGeometrySufficient(1280, 800, fcUltraCell[0], fcUltraCell[1]));
        assertFalse(RecMode.nativeGeometrySufficient(640, 400, fcUltraCell[0], fcUltraCell[1]));
    }

    @Test
    public void autoUsbStepsDownSafelyWithoutOverwritingPreference() {
        RecMode.EncoderSupportCheck allHw = (w, h, br) -> true;
        RecMode.EncoderSupportCheck noHw = (w, h, br) -> false;
        RecMode.EncoderSupportCheck onlyUpTo1920 = (w, h, br) -> w <= 1920;

        // Tam destekli arac (1280x800 + HW encoder): Ultra+ korunur
        assertEquals(RecMode.RES_ULTRA_PLUS, RecMode.resolveAutoUsbResIndex(
                RecMode.FRONT_REAR, false, RecMode.RES_ULTRA_PLUS, false, true, 1280, 800, allHw));

        // Encoder 2560x800 desteklemiyor ama 1920x600 destekliyor: 4 -> 3 (Ultra)
        assertEquals(RecMode.RES_ULTRA, RecMode.resolveAutoUsbResIndex(
                RecMode.FRONT_REAR, false, RecMode.RES_ULTRA_PLUS, false, true, 1280, 800, onlyUpTo1920));

        // Kamera dogal 960x600: Ultra+ (1280x800) reddedilir, Ultra (960x600) secilir (4 -> 3)
        assertEquals(RecMode.RES_ULTRA, RecMode.resolveAutoUsbResIndex(
                RecMode.FRONT_REAR, false, RecMode.RES_ULTRA_PLUS, false, true, 960, 600, allHw));

        // Kamera dogal 640x400 veya HW encoder yok veya forceCpu=true: 4 -> 3 -> 0 (Yuksek)
        assertEquals(RecMode.RES_HIGH, RecMode.resolveAutoUsbResIndex(
                RecMode.FRONT_REAR, false, RecMode.RES_ULTRA_PLUS, false, true, 640, 400, allHw));
        assertEquals(RecMode.RES_HIGH, RecMode.resolveAutoUsbResIndex(
                RecMode.FRONT_REAR, false, RecMode.RES_ULTRA_PLUS, false, true, 1280, 800, noHw));
        assertEquals(RecMode.RES_HIGH, RecMode.resolveAutoUsbResIndex(
                RecMode.FRONT_REAR, false, RecMode.RES_ULTRA_PLUS, true, true, 1280, 800, allHw));

        // 4-Kamera Ultra -> encoder yoksa Yuksek (3 -> 0)
        assertEquals(RecMode.RES_HIGH, RecMode.resolveAutoUsbResIndex(
                RecMode.FOUR_CAMERAS, false, RecMode.RES_ULTRA, false, true, 1280, 800, noHw));
    }
}
