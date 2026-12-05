package com.desaysv.ivi.vdb.utils;

public class VDConfigUtil {
    public static boolean UNIT_TEST_MODE = false;
    /** Simülatör modu (yalnız debug derleme; MapControlApplication açar): true iken hiçbir araç yazması binder'a gitmez (VDConnector.set/setOnce). */
    public static volatile boolean SIM_MODE = false;
}

