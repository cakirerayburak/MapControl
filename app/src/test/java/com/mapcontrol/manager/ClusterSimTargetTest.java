package com.mapcontrol.manager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Sim yansıtma hedefi: seçim boş ya da başlatma niyeti yoksa simülasyondaki tek haritaya
 * ({@code com.android.car.mapsplaceholder}) düşer; yer tutucu hedef cluster'da yerinde bırakılır.
 * Production davranışı değişmez (sim=false).
 */
public class ClusterSimTargetTest {

    private static final String PLACEHOLDER = "com.android.car.mapsplaceholder";
    private static final String MAPS = "com.google.android.apps.maps";

    @Test
    public void emptyOrNullSelectionFallsBack() {
        assertEquals(PLACEHOLDER, ClusterDisplayManager.simTargetOrFallback(null, false));
        assertEquals(PLACEHOLDER, ClusterDisplayManager.simTargetOrFallback("", false));
        assertEquals(PLACEHOLDER, ClusterDisplayManager.simTargetOrFallback("   ", false));
    }

    @Test
    public void selectionWithoutLaunchIntentFallsBack() {
        // Emülatörde Google Maps / Yandex kuruludur değil; niyeti olmayan her seçim yer tutucuya düşer.
        assertEquals(PLACEHOLDER, ClusterDisplayManager.simTargetOrFallback("ru.yandex.yandexnavi", false));
        assertEquals(PLACEHOLDER, ClusterDisplayManager.simTargetOrFallback(MAPS, false));
    }

    @Test
    public void launchableSelectionIsKept() {
        assertEquals(MAPS, ClusterDisplayManager.simTargetOrFallback(" " + MAPS + " ", true));
        assertEquals(PLACEHOLDER, ClusterDisplayManager.simTargetOrFallback(PLACEHOLDER, true));
    }

    @Test
    public void simFallbackTargetStaysOnCluster() {
        // Sim: yansıtma açıkken yeniden açılış yer tutucuyu ana ekrana taşıyıp yeniden başlatmamalı.
        assertFalse(ClusterDisplayManager.shouldEvictFromCluster(PLACEHOLDER, PLACEHOLDER, true));
    }

    @Test
    public void simFallbackTargetEvictedWhenDifferentApp() {
        assertTrue(ClusterDisplayManager.shouldEvictFromCluster("ru.yandex.yandexnavi", PLACEHOLDER, true));
    }

    @Test
    public void nonSimBehaviourUnchanged() {
        // sim=false: yer tutucu "yerinde kalır" hedefi değildir (bugünkü davranış).
        assertTrue(ClusterDisplayManager.shouldEvictFromCluster(PLACEHOLDER, PLACEHOLDER, false));
        assertFalse(ClusterDisplayManager.shouldEvictFromCluster(MAPS, MAPS, false));
        // Bizim paket (ClusterSimActivity) hiçbir zaman taşınmaz.
        assertFalse(ClusterDisplayManager.shouldEvictFromCluster("com.mapcontrol", PLACEHOLDER, true));
        assertFalse(ClusterDisplayManager.shouldEvictFromCluster(null, PLACEHOLDER, true));
    }
}
