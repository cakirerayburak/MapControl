package com.mapcontrol.launcher

import com.mapcontrol.launcher.LauncherDemo.SimSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Gösterge simülatörünün launcher'a ters yönü ([LauncherDemo.simSource]): alan alan geçersiz kılma. Kaynak null iken
 * launcher'ın bugünkü demo değerleri aynen döner; senaryo değerleri yalnızca verilen alanları değiştirir.
 * LauncherDemo.vehicle()/trip() saf olduğundan JVM'de çalışır (Android çerçevesi gerekmez).
 */
class LauncherSimOverrideTest {

    /** Testte senaryo değerlerini tek tek vermek için en küçük kaynak. */
    private class Fixed(
        override val scenarioName: String? = null,
        override val fuelTenths: Int? = null,
        override val rangeTenths: Int? = null,
        override val odometerKm: Int? = null,
        override val openParts: Set<String>? = null,
        override val still: Boolean? = null,
        override val driveMode: Int? = null,
        override val tripKmTenths: Int? = null,
        override val tripMinutes: Int? = null,
        override val avgSpeedKmh: Int? = null,
        override val avgL100Tenths: Int? = null,
        override val outsideCTenths: Int? = null,
    ) : SimSource

    @After
    fun restore() {
        LauncherDemo.simSource = null
    }

    @Test
    fun nullKaynakBugünküDeğerleriVerir() {
        LauncherDemo.simSource = null
        val v = LauncherDemo.vehicle()
        assertEquals(18_420, v.odoKm)
        assertEquals(620, v.fuelPercent)
        assertEquals(540, v.rangeKm)
        assertEquals(0, v.doorLf)
        assertEquals(0, v.trunk)
        assertTrue(LauncherDemo.LOCKED)
    }

    @Test
    fun senaryoDeğerleriTekTekGeçersizKılar() {
        LauncherDemo.simSource = Fixed(
            scenarioName = "parked",
            fuelTenths = 80,           // %8 (LOW_FUEL benzeri)
            rangeTenths = 4_500,       // 450 km
            odometerKm = 9_500,
            openParts = setOf("lf"),   // sürücü kapısı açık (DOOR_OPEN ters yönü)
            still = true,              // senaryo PARKED/ASSIST/DOOR_OPEN: araç duruyor
            driveMode = 0,             // senaryo kılmış (PARKED → Eko)
        )
        val v = LauncherDemo.vehicle()
        assertEquals(9_500, v.odoKm)
        assertEquals(80, v.fuelPercent)
        assertEquals(450, v.rangeKm)
        assertEquals(0, v.driveMode)
        assertEquals(1, v.doorLf)
        assertEquals(0, v.doorRf)
        assertFalse(LauncherDemo.LOCKED)  // kapı açıkken kilitli görünmez
        // Duran senaryo: trip durur (hız 0, hareket yok, anlık tüketim yok).
        val trip = LauncherDemo.trip()
        assertEquals(false, trip.moving)
        assertEquals(0, trip.speedKmh)
        assertEquals(null, trip.instantL100)
        // Bagaj sim kaynağından kapalı kalır (yalnız "lf" verilmiş).
        assertEquals(0, LauncherDemo.comfort().trunk?.latchOpen)
    }

    @Test
    fun bagajKilmiDriveComfortOkur() {
        LauncherDemo.simSource = Fixed(openParts = setOf("lf", "trunk"))
        assertEquals(1, LauncherDemo.comfort().trunk?.latchOpen)
        assertFalse(LauncherDemo.LOCKED)
    }

    @Test
    fun nullAlanlarLauncherDemoDeğerindeKalır() {
        // DRIVE benzeri: gösterge launcher'dan okur, kaynak yalnız senaryo adını verir.
        LauncherDemo.simSource = Fixed(scenarioName = "drive")
        val v = LauncherDemo.vehicle()
        assertEquals(18_420, v.odoKm)
        assertEquals(620, v.fuelPercent)
        assertEquals(540, v.rangeKm)
        assertEquals(0, v.doorLf)
        // Yol bilgisayarı/sıcaklık alanları da null: demo değerleri aynen.
        val trip = LauncherDemo.trip()
        assertEquals(53.8, trip.tripKm!!, 0.001)
        assertEquals(7.9, trip.avgL100!!, 0.001)
        assertEquals(45, trip.avgSpeedKmh)
        assertEquals(17.0, trip.outsideC!!, 0.001)
        assertEquals(18_420, trip.totalKm)
        assertEquals(47, trip.drivingRunMin)
    }

    @Test
    fun yolBilgisayarıVeSıcaklıkGöstergeMotorundanGelir() {
        // Gösterge motoru her senaryoda yol bilgisayarı/sıcaklık kaynağıdır (DRIVE'da orada birikir);
        // onda bir birimler (90,6 km → 906, 6,7 → 67, 16,5 °C → 165) launcher TripData'ya ondalıklı çevrilir.
        LauncherDemo.simSource = Fixed(
            scenarioName = "drive",
            odometerKm = 9_670,
            tripKmTenths = 906,
            tripMinutes = 71,
            avgSpeedKmh = 77,
            avgL100Tenths = 67,
            outsideCTenths = 165,
        )
        val trip = LauncherDemo.trip()
        assertEquals(90.6, trip.tripKm!!, 0.001)
        assertEquals(6.7, trip.avgL100!!, 0.001)
        assertEquals(77, trip.avgSpeedKmh)
        assertEquals(16.5, trip.outsideC!!, 0.001)
        assertEquals(9_670, trip.totalKm)     // "Toplam Yol" satırı gösterge odometresini izler
        assertEquals(71, trip.drivingRunMin)  // süre seçiminde birincil alan: 1 sa 11 dk
        // Dış sıcaklık header'ın da kaynağıdır; TripData dışındaki alanlar demo değerinde kalır.
        assertEquals(14.1, trip.batteryV!!, 0.001)
    }

    @Test
    fun simModÇevrimiHamDeğerlerdeDöner() {
        LauncherDemo.simSource = null
        val first = LauncherDemo.cycleSimDriveMode()
        val second = LauncherDemo.cycleSimDriveMode()
        val third = LauncherDemo.cycleSimDriveMode()
        // Herhangi bir başlangıçtan üç adım 0 Eko → 1 Normal → 2 Spor kümesini dolaşır.
        assertEquals(setOf(0, 1, 2), setOf(first, second, third))
    }
}
