package com.mapcontrol.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class SimModeTest {

    @Test
    public void explicitIdIsParsed() {
        assertEquals(6, SimMode.parseClusterDisplayId("6"));
        assertEquals(5, SimMode.parseClusterDisplayId(" 5 "));
        assertEquals(0, SimMode.parseClusterDisplayId("0"));
    }

    /** Belirtilmemiş ya da geçersiz değer: hiçbir ekran (başka ekrana düşme yok). */
    @Test
    public void missingOrInvalidIdMeansNoDisplay() {
        assertEquals(SimMode.NO_DISPLAY, SimMode.parseClusterDisplayId(null));
        assertEquals(SimMode.NO_DISPLAY, SimMode.parseClusterDisplayId(""));
        assertEquals(SimMode.NO_DISPLAY, SimMode.parseClusterDisplayId("  "));
        assertEquals(SimMode.NO_DISPLAY, SimMode.parseClusterDisplayId("-1"));
        assertEquals(SimMode.NO_DISPLAY, SimMode.parseClusterDisplayId("abc"));
        assertEquals(SimMode.NO_DISPLAY, SimMode.parseClusterDisplayId("5.0"));
    }
}
