package com.mapcontrol.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class AppLaunchHelperTest {

    /** Simülasyon: yalnız belirtilen ve gerçekten var olan ekran. */
    @Test
    public void configuredExistingDisplayIsUsed() {
        assertEquals(6, AppLaunchHelper.simulatedClusterDisplayId(6, new int[]{0, 2, 5, 6}));
        assertEquals(2, AppLaunchHelper.simulatedClusterDisplayId(2, new int[]{0, 2}));
    }

    /** Belirtilen ekran yoksa ya da hiç belirtilmemişse hiçbir ekrana yönlendirilmez. */
    @Test
    public void missingConfiguredDisplayMeansNoRedirect() {
        assertEquals(SimMode.NO_DISPLAY, AppLaunchHelper.simulatedClusterDisplayId(5, new int[]{0, 2, 6}));
        assertEquals(SimMode.NO_DISPLAY, AppLaunchHelper.simulatedClusterDisplayId(6, new int[0]));
        assertEquals(SimMode.NO_DISPLAY, AppLaunchHelper.simulatedClusterDisplayId(SimMode.NO_DISPLAY, new int[]{0, 2}));
    }
}
