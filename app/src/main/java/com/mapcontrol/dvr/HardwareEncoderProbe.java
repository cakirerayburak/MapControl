// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): Ultra / Ultra+ profilleri icin
// API 29+ metadata-only donanimsal H.264 (AVC) encoder dogrulamasi eklendi (deneme MediaCodec
// ornegi acmaz; sessiz yazilimsal encoder dususunu engeller).
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
package com.mapcontrol.dvr;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.util.Log;
import android.util.Range;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Yalnizca MediaCodecList metaverisiyle donanimsal H.264/AVC (COLOR_FormatSurface) kodlayici
 * arar. Deneme MediaCodec ornegi olusturmaz (Qualcomm media.hwcodec HAL cokme zincirini
 * tetiklememek icin) ve sonuclari anahtar bazinda onbellekler.
 */
public final class HardwareEncoderProbe {
    private static final String TAG = "HardwareEncoderProbe";
    private static final String NONE = "";

    private static final Map<String, String> CACHE = Collections.synchronizedMap(new HashMap<>());

    private HardwareEncoderProbe() {
    }

    /** Saf JVM birim testleri icin codec metaverisi ozeti. */
    static final class Candidate {
        final String name;
        final boolean encoder;
        final boolean alias;
        final boolean hardwareAccelerated;
        final boolean softwareOnly;
        final boolean supportsAvc;
        final boolean supportsSurface;
        final boolean sizeAndRateSupported;
        final int minBitrate;
        final int maxBitrate;

        Candidate(String name, boolean encoder, boolean alias,
                  boolean hardwareAccelerated, boolean softwareOnly,
                  boolean supportsAvc, boolean supportsSurface,
                  boolean sizeAndRateSupported, int minBitrate, int maxBitrate) {
            this.name = name;
            this.encoder = encoder;
            this.alias = alias;
            this.hardwareAccelerated = hardwareAccelerated;
            this.softwareOnly = softwareOnly;
            this.supportsAvc = supportsAvc;
            this.supportsSurface = supportsSurface;
            this.sizeAndRateSupported = sizeAndRateSupported;
            this.minBitrate = minBitrate;
            this.maxBitrate = maxBitrate;
        }
    }

    /** Aday listesinden kosullari saglayan ilk donanimsal H.264/Surface kodlayici adini secer. */
    static String selectHardwareEncoder(List<Candidate> candidates, int bitrate) {
        if (candidates == null) return null;
        for (Candidate c : candidates) {
            if (c == null || c.name == null || c.name.isEmpty()) continue;
            if (!c.encoder || c.alias || !c.hardwareAccelerated || c.softwareOnly) continue;
            if (!c.supportsAvc || !c.supportsSurface || !c.sizeAndRateSupported) continue;
            if (bitrate < c.minBitrate || bitrate > c.maxBitrate) continue;
            return c.name;
        }
        return null;
    }

    /**
     * Verilen boyut, kare hizi ve bit hizini donanimsal olarak destekleyen H.264 kodlayici adini
     * dondurur; yoksa null. Sonuc onbelleklenir; ana thread'de baslangicta cagrilmamalidir.
     */
    public static String findHardwareAvcEncoder(int width, int height, int fps, int bitrate) {
        String key = width + "x" + height + "@" + fps + ":" + bitrate;
        String cached = CACHE.get(key);
        if (cached != null) {
            return NONE.equals(cached) ? null : cached;
        }
        String found = probePlatform(width, height, fps, bitrate);
        CACHE.put(key, found != null ? found : NONE);
        return found;
    }

    public static boolean supportsHardwareAvc(int width, int height, int fps, int bitrate) {
        return findHardwareAvcEncoder(width, height, fps, bitrate) != null;
    }

    static void clearCacheForTest() {
        CACHE.clear();
    }

    private static String probePlatform(int width, int height, int fps, int bitrate) {
        MediaCodecInfo[] infos;
        try {
            infos = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
        } catch (Throwable t) {
            logWarn("MediaCodecList okunamadi: " + t.getMessage());
            return null;
        }
        StringBuilder rejectedSummary = null;
        for (MediaCodecInfo info : infos) {
            if (info == null || !info.isEncoder() || info.isAlias()) continue;
            if (!info.isHardwareAccelerated() || info.isSoftwareOnly()) continue;
            if (!supportsType(info, MediaFormat.MIMETYPE_VIDEO_AVC)) continue;
            MediaCodecInfo.CodecCapabilities caps;
            try {
                caps = info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            if (caps == null || !hasColorFormat(caps.colorFormats,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)) {
                continue;
            }
            MediaCodecInfo.VideoCapabilities vc = caps.getVideoCapabilities();
            if (vc == null) continue;
            boolean sizeOk = vc.areSizeAndRateSupported(width, height, fps);
            Range<Integer> br = vc.getBitrateRange();
            boolean brOk = br != null && br.contains(bitrate);
            if (sizeOk && brOk) {
                logInfo("HW H.264 kodlayici dogrulandi: " + info.getName()
                        + " (" + width + "x" + height + "@" + fps + ", " + (bitrate / 1000) + " kbps)");
                return info.getName();
            }
            if (rejectedSummary == null) rejectedSummary = new StringBuilder();
            else rejectedSummary.append("; ");
            rejectedSummary.append(info.getName())
                    .append("[align=").append(vc.getWidthAlignment()).append("x").append(vc.getHeightAlignment())
                    .append(", w=").append(vc.getSupportedWidths())
                    .append(", h=").append(vc.getSupportedHeights())
                    .append(", br=").append(br)
                    .append(", sizeOk=").append(sizeOk).append(", brOk=").append(brOk).append(']');
        }
        if (rejectedSummary != null) {
            logWarn("HW H.264 " + width + "x" + height + "@" + fps + " (" + (bitrate / 1000)
                    + " kbps) desteklenmiyor: " + rejectedSummary);
        } else {
            logWarn("Donanimsal H.264/Surface kodlayici bulunamadi (" + width + "x" + height + ")");
        }
        return null;
    }

    private static boolean supportsType(MediaCodecInfo info, String mime) {
        for (String t : info.getSupportedTypes()) {
            if (mime.equalsIgnoreCase(t)) return true;
        }
        return false;
    }

    private static boolean hasColorFormat(int[] formats, int target) {
        if (formats == null) return false;
        for (int f : formats) {
            if (f == target) return true;
        }
        return false;
    }

    private static void logInfo(String msg) {
        try {
            Log.i(TAG, msg);
        } catch (RuntimeException ignored) {
        }
    }

    private static void logWarn(String msg) {
        try {
            Log.w(TAG, msg);
        } catch (RuntimeException ignored) {
        }
    }
}
