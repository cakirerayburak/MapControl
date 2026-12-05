package com.mapcontrol.util;

import com.mapcontrol.BuildConfig;

/**
 * Simülatör modu: yalnızca debug derlemede ve açıkça istenince ({@code adb shell setprop debug.mapcontrol.sim 1}).
 *
 * Release'te hiçbir sim yolu çalışmaz; çağıranlar {@code BuildConfig.DEBUG && SimMode.ENABLED} ile sorar, release
 * derlemede o dal tamamen silinir.
 *
 * Gösterge ekranı açıkça belirtilir ({@code debug.mapcontrol.cluster_display=<displayId>}). Emülatörde bu ekranı
 * start-simulator.sh scrcpy ile oluşturur ve ID her çalışmada değişebilir; bu yüzden sabit bir ID yoktur. Belirtilmemişse
 * ya da ekran yoksa hiçbir ekrana yönlendirme yapılmaz ({@link #NO_DISPLAY}).
 */
public final class SimMode {
    /** Sim modu anahtarı; süreç başlangıcında bir kez okunur (betik yazdıktan sonra uygulamayı yeniden başlatır). */
    public static final String PROP_ENABLED = "debug.mapcontrol.sim";
    /** Gösterge ekranının displayId'si; her istekte okunur (betik sanal ekranı oluşturduktan sonra yazar). */
    public static final String PROP_CLUSTER_DISPLAY = "debug.mapcontrol.cluster_display";
    /** Geçerli gösterge ekranı yok: hiçbir ekrana yönlendirme yapılmaz. */
    public static final int NO_DISPLAY = -1;

    /** Sim modu bu süreçte açık mı. Release'te hep false. */
    public static final boolean ENABLED = BuildConfig.DEBUG && "1".equals(systemProperty(PROP_ENABLED));

    private SimMode() {}

    /** Açıkça belirtilen gösterge ekranı; sim kapalıysa ya da değer yoksa/geçersizse {@link #NO_DISPLAY}. */
    public static int clusterDisplayId() {
        return ENABLED ? parseClusterDisplayId(systemProperty(PROP_CLUSTER_DISPLAY)) : NO_DISPLAY;
    }

    /** Özellik değeri → displayId; boş, eksi ya da sayı değilse {@link #NO_DISPLAY}. */
    public static int parseClusterDisplayId(String raw) {
        if (raw == null) {
            return NO_DISPLAY;
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return NO_DISPLAY;
        }
        try {
            int id = Integer.parseInt(s);
            return id >= 0 ? id : NO_DISPLAY;
        } catch (NumberFormatException ignored) {
            return NO_DISPLAY;
        }
    }

    private static String systemProperty(String key) {
        try {
            Class<?> cls = Class.forName("android.os.SystemProperties");
            Object v = cls.getMethod("get", String.class, String.class).invoke(null, key, "");
            return v == null ? "" : v.toString().trim();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "";
        }
    }
}
