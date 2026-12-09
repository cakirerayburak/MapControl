// Degisiklik (MapControl fork, Eray Burak ÇAKIR, 2026-12): hesap/katalog koku resmi FrostNav
// sunucusuna (adbauth.frostnav.com) baglandi; eski vnoisy.dev ucu katalog yerine site sayfasi
// donduruyor. Boylece uygulama yukleme listesi (Google Maps vb.) resmi derlemeyle ayni olur.
// Temel: MapControl (c) Berk Pekatik, Apache License 2.0; orijinal telif ve lisans bildirimleri korundu.
package com.mapcontrol.api;

/** Hesap sunucusu (adbauth.web) kökü. Araç bu sunucuya yalnızca şifreli yükleme ve katalog için çıkar. */
public final class CloudApi {
    public static final String API_ROOT = "https://adbauth.frostnav.com";

    private CloudApi() {
    }
}
