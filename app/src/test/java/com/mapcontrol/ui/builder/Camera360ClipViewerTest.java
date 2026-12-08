// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): FRONT_REAR (tek sira) mozaik kliplerin
// oynatma catisinda satir sayisi cikarimi icin mosaicRows birim testleri eklendi.
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
// Bu dosya Apache License 2.0 kosullarina uygun olarak dagitilir; tam metin kok dizindeki LICENSE dosyasindadir.
package com.mapcontrol.ui.builder;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Tek dosya (mozaik) klipte video boyutundan mozaik satir sayisi cikarimi (Dongu 4). */
public class Camera360ClipViewerTest {

    @Test
    public void onArkaKlipleriTekSatir() {
        // en >= 3*yukseklik: tek sira (On + Arka yan yana)
        assertEquals(1, Camera360ClipViewer.mosaicRows(1280, 400));
        assertEquals(1, Camera360ClipViewer.mosaicRows(960, 300));
        assertEquals(1, Camera360ClipViewer.mosaicRows(640, 200));
        // Ultra ve Ultra+ On+Arka profilleri
        assertEquals(1, Camera360ClipViewer.mosaicRows(1920, 600));
        assertEquals(1, Camera360ClipViewer.mosaicRows(2560, 800));
    }

    @Test
    public void dortKameraKlipleriIkiSatir() {
        assertEquals(2, Camera360ClipViewer.mosaicRows(1280, 800));
        assertEquals(2, Camera360ClipViewer.mosaicRows(960, 600));
        assertEquals(2, Camera360ClipViewer.mosaicRows(640, 400));
        // 4-Kamera Ultra profili
        assertEquals(2, Camera360ClipViewer.mosaicRows(1600, 1000));
        assertEquals(2, Camera360ClipViewer.mosaicRows(1920, 1080));
    }

    @Test
    public void gecersizBoyutIkiSatir() {
        assertEquals(2, Camera360ClipViewer.mosaicRows(0, 0));
        assertEquals(2, Camera360ClipViewer.mosaicRows(-1, 100));
        assertEquals(2, Camera360ClipViewer.mosaicRows(1280, 0));
    }
}
