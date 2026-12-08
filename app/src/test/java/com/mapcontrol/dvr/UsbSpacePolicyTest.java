// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): Harici USB bellek %10 bos alan rezervi,
// histerezis esikleri (stop < trigger < target < startMin) ve umutsuz surucude sifir silme
// politikasi icin saf JVM birim testleri.
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
package com.mapcontrol.dvr;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UsbSpacePolicyTest {

    private static final long GB = 1_000_000_000L;

    @Test
    public void reserveAndThresholdOrderingAcrossDriveSizes() {
        long[] drives = {2L * GB, 16L * GB, 32L * GB, 61_850_000_000L, 128L * GB, 256L * GB};
        long[] bpms = {
                CameraRecorder.bytesPerMinute(640, 200, false),   // 7.5 MB/dk
                CameraRecorder.bytesPerMinute(1280, 400, false),  // 30 MB/dk
                CameraRecorder.bytesPerMinute(1920, 600, false),  // 67.5 MB/dk
                CameraRecorder.bytesPerMinute(2560, 800, false),  // 90 MB/dk
                CameraRecorder.bytesPerMinute(1600, 1000, false)  // 93.75 MB/dk
        };
        for (long total : drives) {
            long reserve = DvrController.usbReserveBytes(total);
            assertEquals(total / 10L, reserve);
            for (long bpm : bpms) {
                long stop = DvrController.usbStopThresholdBytes(total, bpm);
                long trigger = DvrController.usbDeleteTriggerBytes(total, bpm);
                long target = DvrController.usbDeleteTargetBytes(total, bpm);
                long startMin = DvrController.usbStartRequiredBytes(total, bpm);

                assertTrue("reserve < stop", reserve < stop);
                assertTrue("stop < trigger", stop < trigger);
                assertTrue("trigger < target", trigger < target);
                assertTrue("target < startMin", target < startMin);
                // Tetik ile durdurma arasi her zaman tam 2 dk tampon
                assertEquals(2L * bpm, trigger - stop);
                // Hedef ile tetik arasi her zaman tam 1 dk histerezis
                assertEquals(bpm, target - trigger);
            }
        }
    }

    @Test
    public void usableBytesAndStartGateFor64GbUsb() {
        long total = 61_850_000_000L; // ~57.6 GiB / 61.85 GB (Kingston DTX/64GB)
        long reserve = DvrController.usbReserveBytes(total);
        assertEquals(6_185_000_000L, reserve);

        long bpmUltraPlus = CameraRecorder.bytesPerMinute(2560, 800, false); // 90 MB/dk
        // Bos = 6.5 GB, reclaim = 0 -> usable = 315 MB (< 900 MB = 10 dk) -> baslamaz
        assertEquals(315_000_000L, DvrController.usbUsableBytes(total, 6_500_000_000L, 0L));
        assertFalse(DvrController.usbCanFitStart(total, 6_500_000_000L, 0L, bpmUltraPlus));

        // Reclaimable 1 GB varsa usable = 1.315 GB (>= 900 MB) -> baslayabilir
        assertTrue(DvrController.usbCanFitStart(total, 6_500_000_000L, 1_000_000_000L, bpmUltraPlus));

        // Dolu yabanci dosyalarla umutsuz USB (bos 6.2 GB, reclaim 200 MB -> usable 215 MB < 900 MB):
        // start kapisi false doner, boylece eski klipler bos yere silinmez.
        assertFalse(DvrController.usbCanFitStart(total, 6_200_000_000L, 200_000_000L, bpmUltraPlus));

        DvrController.UsbStorageInfo info = new DvrController.UsbStorageInfo(null, total, 55_000_000_000L, 6_000_000_000L);
        assertEquals(reserve, info.reserveBytes);
        assertEquals(55_000_000_000L + 6_000_000_000L - reserve, info.usableBytes);
    }

    @Test
    public void guardsAgainstNegativeOrZeroStatFsValues() {
        assertEquals(0L, DvrController.usbReserveBytes(0L));
        assertEquals(0L, DvrController.usbReserveBytes(-1L));
        assertEquals(0L, DvrController.usbUsableBytes(0L, 10_000_000_000L, 0L));
        assertEquals(0L, DvrController.usbUsableBytes(64L * GB, -1L, 10_000_000_000L));
        assertFalse(DvrController.usbCanFitStart(0L, 10_000_000_000L, 0L, 90_000_000L));
        assertFalse(DvrController.usbCanFitStart(64L * GB, -1L, 10_000_000_000L, 90_000_000L));
        assertFalse(DvrController.usbCanFitStart(64L * GB, 50L * GB, 0L, 0L));
    }
}
