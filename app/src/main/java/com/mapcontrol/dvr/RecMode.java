// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): FRONT_REAR (On + Arka) kayit modu ile
// Ultra / Ultra+ profil tablolari, geriye uyumlu 0..4 kalite esleme, bit hizi gecersiz kilma,
// 5 parametreli recordCopyMode ve saf JVM on-denetim yardimcilari eklendi. FOUR_CAMERAS korunur.
// 2026-12-09 (arac): On + Arka Ultra/Ultra+'ta Zero-Copy zorunlulugu kaldirildi (requiresZeroCopy); aracin
// GPU surucusu EGL_EXT_image_dma_buf_import sunmuyor. Donanimsal kodlayici/geometri kosullari ve 4 kamera Ultra aynen.
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
// Bu dosya Apache License 2.0 kosullarina uygun olarak dagitilir; tam metin kok dizindeki LICENSE dosyasindadir.
package com.mapcontrol.dvr;

/**
 * Kayit mozaigi modu: klasik 2x2 dort kamera ya da tek sirada On(0) + Arka(3).
 * Android sinifi kullanmaz; motor/kaydedici/denetleyici buradaki saf mantigi cagirir,
 * boylece birim testler JVM'de calisir.
 */
public enum RecMode {
    FOUR_CAMERAS, FRONT_REAR;

    /** Tercih kalite indeksleri: mevcut 0..2 degerleri korunur, 3/4 eklenir (sifir migrasyon). */
    public static final int RES_HIGH = 0;
    public static final int RES_MEDIUM = 1;
    public static final int RES_LOW = 2;
    public static final int RES_ULTRA = 3;
    public static final int RES_ULTRA_PLUS = 4;
    public static final int MAX_RES_INDEX = RES_ULTRA_PLUS;

    /** Kayit kalite profili (tercih kimligi, cikis boyutu ve hedef bit hizi). */
    public static final class Profile {
        public final int resId;
        public final int width;
        public final int height;
        public final int bitrate;

        public Profile(int resId, int width, int height, int bitrate) {
            this.resId = resId;
            this.width = width;
            this.height = height;
            this.bitrate = bitrate;
        }
    }

    private static final Profile[] FRONT_REAR_PROFILES = {
            new Profile(RES_LOW, 640, 200, 1_000_000),
            new Profile(RES_MEDIUM, 960, 300, 2_200_000),
            new Profile(RES_HIGH, 1280, 400, 4_000_000),
            new Profile(RES_ULTRA, 1920, 600, 9_000_000),
            new Profile(RES_ULTRA_PLUS, 2560, 800, 12_000_000)
    };

    private static final Profile[] FOUR_CAM_PROFILES = {
            new Profile(RES_LOW, 640, 400, 2_000_000),
            new Profile(RES_MEDIUM, 960, 600, 4_500_000),
            new Profile(RES_HIGH, 1280, 800, 8_000_000),
            new Profile(RES_ULTRA, 1600, 1000, 12_500_000)
    };

    private static final Profile[] SEPARATE_PROFILES = {
            new Profile(RES_LOW, 640, 400, 2_000_000),
            new Profile(RES_MEDIUM, 960, 600, 4_500_000),
            new Profile(RES_HIGH, 1280, 800, 8_000_000)
    };

    /** Izgara sirasi (satir satir): On(0), Arka(3), Sol(2), Sag(1). CameraGlEngine.GRID_ORDER bunu gosterir. */
    public static final int[] GRID_ORDER = {0, 3, 2, 1};

    /** Kayit kopya talebi maskesi: bit i = kamera i. */
    public int mask() {
        return this == FOUR_CAMERAS ? 0b1111 : 0b1001;
    }

    /** Mozaik satir sayisi. */
    public int rows() {
        return this == FOUR_CAMERAS ? 2 : 1;
    }

    /** Kamera indeksleri artan sirada; her cagride yeni dizi. */
    public int[] cams() {
        return this == FOUR_CAMERAS ? new int[]{0, 1, 2, 3} : new int[]{0, 3};
    }

    /** Tek tuval modunun kullanilabilir profilleri (dusukten yuksege); her cagride yeni dizi. */
    public Profile[] profiles() {
        return (this == FOUR_CAMERAS ? FOUR_CAM_PROFILES : FRONT_REAR_PROFILES).clone();
    }

    /** Ayri dosyalar modunun kullanilabilir profilleri (dusukten yuksege); her cagride yeni dizi. */
    public static Profile[] separateProfiles() {
        return SEPARATE_PROFILES.clone();
    }

    /** USB kaydi icin aktif moda gore profil listesi. */
    public static Profile[] usbProfiles(RecMode mode, boolean separate) {
        if (separate) {
            return separateProfiles();
        }
        return (mode != null ? mode : FOUR_CAMERAS).profiles();
    }

    /**
     * Ham tercih indeksini secili moda gore tahribatsiz olarak gecerli kademeye esler.
     * Gecersiz degerler Yuksek'e (0), 4-Kamera'da Ultra+ Ultra'ya (3), ayri modda Ultra/Ultra+ Yuksek'e (0) iner.
     */
    public static int effectiveResIndex(RecMode mode, boolean separate, int rawResIndex) {
        if (rawResIndex < 0 || rawResIndex > MAX_RES_INDEX) {
            return RES_HIGH;
        }
        if (separate) {
            return rawResIndex >= RES_ULTRA ? RES_HIGH : rawResIndex;
        }
        if (mode == FRONT_REAR) {
            return rawResIndex;
        }
        return rawResIndex == RES_ULTRA_PLUS ? RES_ULTRA : rawResIndex;
    }

    private static Profile findProfile(Profile[] table, int resId) {
        for (Profile p : table) {
            if (p.resId == resId) return p;
        }
        for (Profile p : table) {
            if (p.resId == RES_HIGH) return p;
        }
        return table[0];
    }

    /** Tek tuval kayit cozunurlugu {genislik, yukseklik}; etkin kademeye eslenir. Her cagride yeni dizi. */
    public int[] resolution(int resIndex) {
        int eff = effectiveResIndex(this, false, resIndex);
        Profile p = findProfile(this == FOUR_CAMERAS ? FOUR_CAM_PROFILES : FRONT_REAR_PROFILES, eff);
        return new int[]{p.width, p.height};
    }

    /** Ayri dosyalar modunda kamera basina cozunurluk {genislik, yukseklik}; 3/4 guvenle Yuksek'e iner. */
    public static int[] separateResolution(int resIndex) {
        int eff = effectiveResIndex(FOUR_CAMERAS, true, resIndex);
        Profile p = findProfile(SEPARATE_PROFILES, eff);
        return new int[]{p.width, p.height};
    }

    /** Tanimli bir profilin acik hedef bit hizi (bps); tanimli degilse 0 (dogrusal olcek kullanilir). */
    public static int profileBitrate(int width, int height) {
        for (Profile p : FRONT_REAR_PROFILES) {
            if (p.width == width && p.height == height) return p.bitrate;
        }
        for (Profile p : FOUR_CAM_PROFILES) {
            if (p.width == width && p.height == height) return p.bitrate;
        }
        return 0;
    }

    /** Orta veya Dusuk kademe (yuksekten dusuk ayrinti) mi. Ultra/Ultra+ false doner. */
    public static boolean isReducedDetail(int resId) {
        return resId == RES_MEDIUM || resId == RES_LOW;
    }

    /** Ultra veya Ultra+ kademesi mi. */
    public static boolean isUltra(int resId) {
        return resId == RES_ULTRA || resId == RES_ULTRA_PLUS;
    }

    /**
     * Ultra / Ultra+ tek tuval profili mi (dogrudan donanimsal H.264 + dogrulanmis dogal geometri zorunlu;
     * sessiz CPU veya yazilimsal encoder dususu yasak). Zero-Copy zorunlulugu icin bkz. requiresZeroCopy.
     */
    public static boolean requiresStrictHardwarePath(int width, int height, boolean separate) {
        return !separate && (width > CameraRecorder.WIDTH || height > CameraRecorder.HEIGHT);
    }

    /**
     * Ultra / Ultra+ tek tuval kaydi GPU'nun dogrudan okuma yolunu (Zero-Copy) zorunlu kiliyor mu?
     * On + Arka'da zorunlu degil: kayit kopya yolundan da yapilir (donanimsal kodlayici ve dogal
     * cozunurluk kosullari yine aranir). 4 kamera Ultra'da zorunluluk korunur.
     */
    public static boolean requiresZeroCopy(RecMode mode, boolean separate, int width, int height) {
        return requiresStrictHardwarePath(width, height, separate) && mode != RecMode.FRONT_REAR;
    }

    /** Bir kameraya dusen cikis hucre boyutu {cellW, cellH}. */
    public static int[] requiredCellSize(int width, int height, int rows, boolean separate) {
        if (separate) {
            return new int[]{width, height};
        }
        return new int[]{width / 2, height / Math.max(1, rows)};
    }

    /** Canli kameralarin dogrulanmis en kucuk dogal boyutu hedef hucreyi karsiliyor mu (sahte buyutme yok). */
    public static boolean nativeGeometrySufficient(int liveMinWidth, int liveMinHeight,
                                                   int reqCellWidth, int reqCellHeight) {
        return liveMinWidth > 0 && liveMinHeight > 0
                && liveMinWidth >= reqCellWidth && liveMinHeight >= reqCellHeight;
    }

    /**
     * Verilen kamera listesindeki canli kameralarin dogrulanmis en kucuk dogal boyutunu {minW, minH}
     * hesaplar. Hic canli kamera yoksa veya herhangi bir canli kameranin geometrisi dogrulanmadiysa
     * null doner (varsayilan tahmin edilmez; cevrimdisi kameralar bloklamaz).
     */
    public static int[] computeMinVerifiedGeometry(int[] cams, int[] states, int liveState,
                                                   boolean[] known, int[] widths, int[] heights) {
        if (cams == null || cams.length == 0 || states == null || known == null
                || widths == null || heights == null) {
            return null;
        }
        int minW = Integer.MAX_VALUE;
        int minH = Integer.MAX_VALUE;
        int liveCount = 0;
        for (int cam : cams) {
            if (cam < 0 || cam >= states.length) continue;
            if (states[cam] != liveState) continue;
            if (!known[cam] || widths[cam] <= 0 || heights[cam] <= 0) {
                return null;
            }
            liveCount++;
            if (widths[cam] < minW) minW = widths[cam];
            if (heights[cam] < minH) minH = heights[cam];
        }
        return liveCount > 0 ? new int[]{minW, minH} : null;
    }

    /**
     * Otomatik USB kaydinda Ultra/Ultra+ on-denetimi basarisiz olursa bir alt guvenli kademeyi verir
     * (Ultra+ -> Ultra -> Yuksek); daha fazla dusulemezse -1.
     */
    public static int stepDownResIndex(RecMode mode, boolean separate, int currentResIndex) {
        int eff = effectiveResIndex(mode, separate, currentResIndex);
        if (eff == RES_ULTRA_PLUS) return RES_ULTRA;
        if (eff == RES_ULTRA) return RES_HIGH;
        return -1;
    }

    /** Saf JVM testi icin donanimsal encoder yetenek sorgusu arayuzu. */
    public interface EncoderSupportCheck {
        boolean isHardwareSupported(int width, int height, int bitrate);
    }

    /**
     * Otomatik USB kaydi icin etkin kalite indeksini cozer (ham tercihi ezmeden):
     * Ultra/Ultra+ kosullari (CPU zorunlu olmamasi, donanimsal H.264 encoder, varsa dogrulanmis
     * dogal kamera geometrisi) saglanmazsa 4 -> 3 -> 0 (Yuksek) adimiyla guvenli kademeye iner.
     *
     * @param liveMinWidth  dogrulanmis canli kamera en kucuk genisligi; <=0 ise geometri henuz sorgulanmadi
     * @param liveMinHeight dogrulanmis canli kamera en kucuk yuksekligi; <=0 ise geometri henuz sorgulanmadi
     * @param checkGeometry true ise liveMinWidth/Height hedef hucreyi karsilamak zorundadir
     */
    public static int resolveAutoUsbResIndex(RecMode mode, boolean separate, int rawResIndex,
                                             boolean forceCpu, boolean checkGeometry,
                                             int liveMinWidth, int liveMinHeight,
                                             EncoderSupportCheck encoderCheck) {
        RecMode m = mode != null ? mode : FOUR_CAMERAS;
        int res = effectiveResIndex(m, separate, rawResIndex);
        while (isUltra(res) && !separate) {
            int[] wh = m.resolution(res);
            int br = CameraRecorder.bitrateFor(wh[0], wh[1]);
            int[] cell = requiredCellSize(wh[0], wh[1], m.rows(), false);
            boolean hwOk = !forceCpu && encoderCheck != null
                    && encoderCheck.isHardwareSupported(wh[0], wh[1], br);
            boolean geoOk = !checkGeometry
                    || nativeGeometrySufficient(liveMinWidth, liveMinHeight, cell[0], cell[1]);
            if (hwOk && geoOk) {
                return res;
            }
            int next = stepDownResIndex(m, false, res);
            if (next < 0) break;
            res = next;
        }
        return res;
    }

    /** Arac ici kayit cozunurlugu. */
    public int[] internalResolution() {
        return this == FOUR_CAMERAS ? new int[]{960, 600} : new int[]{960, 300};
    }

    /** Kayitli isimden cozumler; null/gecersiz giriste FOUR_CAMERAS. */
    public static RecMode fromName(String name) {
        if (name != null) {
            try {
                return valueOf(name);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return FOUR_CAMERAS;
    }

    /**
     * Kayit sirasinda kamera basina kopya talebi (geriye uyumlu 4 parametreli imza; mozaikte 2 satir varsayar).
     */
    public static int recordCopyMode(boolean inCams, boolean separate, int recordHeight, int frameHeight) {
        return recordCopyMode(inCams, separate, recordHeight, frameHeight, 2);
    }

    /**
     * Kayit sirasinda kamera basina kopya talebi. Kaydedilmeyen kamera kopyalanmaz;
     * kamera hucre yuksekligi kaynak karenin yarisindan buyukse tam kare, degilse yarim istenir.
     */
    public static int recordCopyMode(boolean inCams, boolean separate, int recordHeight, int frameHeight,
                                     int rows) {
        if (!inCams) {
            return HabNative.COPY_NONE; // kaydedilmeyen kamera kopyalanmaz
        }
        int cellHeight = separate ? recordHeight : recordHeight / Math.max(1, rows);
        return cellHeight > frameHeight / 2
                ? HabNative.COPY_FULL : HabNative.COPY_HALF;
    }

    /**
     * Mozaik hedefinin hucreleri: kamera indeksine gore {x, y, genislik, yukseklik} (piksel, sol ustten).
     * cams icinde olmayan kameranin hucresi null'dur (cizilmez). Hucre: cellW = width/2,
     * cellH = height/rows; konum GRID_ORDER sirasina gore kolon/satir.
     */
    public static int[][] recordCells(int[] cams, int rows, int width, int height) {
        int[][] out = new int[GRID_ORDER.length][];
        int cellW = width / 2;
        int cellH = height / rows;
        for (int pos = 0; pos < GRID_ORDER.length; pos++) {
            int cam = GRID_ORDER[pos];
            if (!CameraRecorder.contains(cams, cam)) {
                continue; // kaydedilmeyen kamera: hucre yok
            }
            int col = pos % 2;
            int row = pos / 2;
            out[cam] = new int[]{col * cellW, row * cellH, cellW, cellH};
        }
        return out;
    }

    /** Kayittaki kamera etiketinin piksel boyu (mozaik hucre yuksekligine gore). */
    public static float recordLabelPx(int frameHeight, int rows, boolean separate) {
        return (frameHeight / rows) / (separate ? 26f : 17f);
    }

    /** Kayittaki bilgi yazisinin (tarih/hiz) piksel boyu. */
    public static float recordInfoPx(int frameHeight, int rows) {
        return (frameHeight / rows) / 14f;
    }

    /** Kayit surerken ya da baslatma beklerken mod degisimi reddedilir. */
    public static boolean changeAllowed(boolean recorderBusy, boolean startPending) {
        return !recorderBusy && !startPending;
    }
}
