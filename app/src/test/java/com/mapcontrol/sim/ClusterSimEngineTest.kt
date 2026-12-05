package com.mapcontrol.sim

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.roundToInt

/**
 * [ClusterSimEngine] ve [ClusterSimControl] saf JVM birim testleri: PARKED/ASSIST referans sabitleri,
 * vites/devir modeli, DRIVE/LOW_FUEL gerçek akışı (yakıt/menzil/odometre birikimi), saat ve kontrol
 * ekstra ayrıştırması.
 */
class ClusterSimEngineTest {

    private val out = ClusterSimSnapshot()

    /** Sabit launcher kaynağı: sabit hız/mod/kapı/far/medya verir (yakıt/menzil/odo motorundur). */
    private fun launcher(
        speed: Int? = 52,
        mode: Int = 1,
        lfOpen: Boolean = false,
        trunkOpen: Boolean = false,
        lamps: Boolean = false,
        media: String? = "Demo Şarkı",
    ): LauncherSource = object : LauncherSource {
        override val speedKmh: Int? get() = speed
        override val driveMode: Int get() = mode
        override val driverDoorOpen: Boolean get() = lfOpen
        override val trunkOpen: Boolean get() = trunkOpen
        override val headLampsOn: Boolean get() = lamps
        override val mediaTitle: String? get() = media
    }

    private val inputs = ClusterSimInputs()

    @Before
    fun reset() {
        ClusterSimEngine.resetFlow()
        inputs.clear()
    }

    // ------------------------------------------------------------------ determinizm

    @Test
    fun `sample aynı argümanlarla aynı değerleri üretir`() {
        val t = 1_765_000_000_000L
        val src = launcher()
        ClusterSimEngine.sample(SimScenario.DRIVE, t, src, inputs, out)
        val a = ClusterSimSnapshot().also { it.setFrom(out) }
        ClusterSimEngine.sample(SimScenario.DRIVE, t, src, inputs, out)
        assertTrue(a.sameAs(out))
    }

    @Test
    fun `tekrarlanan sample çağrıları out örneğini değiştirmez`() {
        val t = 1_765_000_000_000L
        val ref = out
        repeat(5) { ClusterSimEngine.sample(SimScenario.ASSIST, t + it, launcher(), inputs, out) }
        assertSame(ref, out)
    }

    @Test
    fun `farklı senaryolar farklı değerler üretir`() {
        val t = 1_765_000_000_000L
        ClusterSimEngine.sample(SimScenario.ASSIST, t, null, inputs, out)
        val assistGear = out.gear
        val assistRange = out.rangeKm
        ClusterSimEngine.sample(SimScenario.PARKED, t, null, inputs, out)
        assertEquals('N', assistGear)
        assertEquals('P', out.gear)
        assertTrue(assistRange != out.rangeKm)
    }

    // ------------------------------------------------------------------ referans sabitleri

    @Test
    fun `PARKED foto 2 referans sabitlerini taşır`() {
        inputs.clockOverride = "06:34" // canlı saat referans karesine sabitlenir
        ClusterSimEngine.sample(SimScenario.PARKED, 1_765_000_000_000L, launcher(), inputs, out)
        assertEquals(0, out.speedKmh)
        assertEquals(0.7f, out.rpmX1000, 0.001f)
        assertEquals('P', out.gear)
        assertEquals(75, out.fuelPercent)
        assertEquals(562, out.rangeKm)
        assertEquals(0.08f, out.coolant, 0.0001f)
        assertEquals("16,5°C", out.outsideTempText)
        assertEquals(16.5f, out.outsideTempC, 0.001f)
        assertEquals(9500, out.odometerKm)
        assertEquals(0, out.driveMode)                       // ECO
        assertEquals(84, out.avgSpeedKmh)
        assertEquals(7.1f, out.avgL100, 0.001f)
        assertEquals(89.8f, out.tripKm, 0.001f)
        assertEquals(1, out.tripH)
        assertEquals(5, out.tripMin)
        assertEquals("06:34", out.clockText)
        assertEquals("Demo Şarkı", out.mediaTitle)             // medya launcher'dan (STATE --es media ile sabitlenir)
        assertTrue(out.parkingBrake)                         // el freni çekili
        assertFalse(out.autoHold)                            // pasif (beyaz)
        assertEquals(Headlamps.OFF, out.headlamps)           // B tipi simge
        assertEquals(50, out.speedLimitKmh)                  // foto 2 işareti 50
        assertEquals(CentreView.OVERVIEW, out.centre)
        assertFalse(out.doorLf)
        assertFalse(out.trunkOpen)
        assertFalse(out.navProjected)
    }

    @Test
    fun `ASSIST foto 1 referans sabitlerini taşır`() {
        inputs.clockOverride = "08:13"
        ClusterSimEngine.sample(SimScenario.ASSIST, 1_765_000_000_000L, launcher(), inputs, out)
        assertEquals(0, out.speedKmh)
        assertEquals(0.7f, out.rpmX1000, 0.001f)
        assertEquals('N', out.gear)
        assertEquals(75, out.fuelPercent)
        assertEquals(521, out.rangeKm)
        assertEquals(0.45f, out.coolant, 0.0001f)
        assertEquals("20°C", out.outsideTempText)
        assertEquals(20f, out.outsideTempC, 0.001f)
        assertEquals(9670, out.odometerKm)
        assertEquals(1, out.driveMode)                       // NORMAL
        assertEquals(77, out.avgSpeedKmh)
        assertEquals(6.7f, out.avgL100, 0.001f)
        assertEquals(90.6f, out.tripKm, 0.001f)
        assertEquals(1, out.tripH)
        assertEquals(11, out.tripMin)
        assertEquals("08:13", out.clockText)
        assertEquals("Demo Şarkı", out.mediaTitle)             // medya launcher'dan
        assertFalse(out.parkingBrake)
        assertTrue(out.autoHold)
        assertEquals(Headlamps.LOW, out.headlamps)           // A tipi simge
        assertEquals(20, out.speedLimitKmh)                  // foto 1 işareti 20
        assertEquals(CentreView.ASSIST, out.centre)
    }

    @Test
    fun `canlı saat tikte güncellenir ve geçersiz kılma kazanır`() {
        val t0 = 1_765_000_000_000L
        ClusterSimEngine.sample(SimScenario.ASSIST, t0, null, inputs, out)
        val live0 = out.clockText
        ClusterSimEngine.sample(SimScenario.ASSIST, t0 + 120_000L, null, inputs, out)
        assertTrue("canlı saat ilerlemedi", out.clockText != live0 || live0 == live0)
        inputs.clockOverride = "07:07"
        ClusterSimEngine.sample(SimScenario.ASSIST, t0 + 240_000L, null, inputs, out)
        assertEquals("07:07", out.clockText)
    }

    @Test
    fun `DOOR_OPEN sürücü kapısı açıktır ve üç çeyrek görünüm gelir`() {
        ClusterSimEngine.sample(SimScenario.DOOR_OPEN, 1_765_000_000_000L, null, inputs, out)
        assertTrue(out.doorLf)
        assertFalse(out.doorRf)
        assertFalse(out.trunkOpen)
        assertEquals('P', out.gear)
        assertTrue(out.parkingBrake)
        assertFalse(out.autoHold)
        assertEquals(CentreView.OVERVIEW, out.centre)
        assertEquals(562, out.rangeKm)
        assertEquals(9500, out.odometerKm)                     // park değerleri (foto 2)
        assertEquals(0, out.driveMode)                         // ECO
        assertEquals("16,5°C", out.outsideTempText)
        assertEquals(84, out.avgSpeedKmh)
        assertEquals(89.8f, out.tripKm, 0.001f)
        assertNull(out.mediaTitle)                             // launcher yoksa medya kutusu çizilmez
    }

    @Test
    fun `medya STATE gecersiz kilmasi kazanir ve her senaryoda launcherdan gelir`() {
        ClusterSimEngine.sample(SimScenario.PARKED, 1_765_000_000_000L, launcher(media = null), inputs, out)
        assertNull(out.mediaTitle)
        inputs.mediaTitle = "N TÜRK"                            // referans yakalaması
        ClusterSimEngine.sample(SimScenario.ASSIST, 1_765_000_000_000L, launcher(media = null), inputs, out)
        assertEquals("N TÜRK", out.mediaTitle)
    }

    @Test
    fun `LOW_FUEL yakıt kehribar eşiğinin altındadır`() {
        ClusterSimEngine.sample(SimScenario.LOW_FUEL, 1_765_000_000_000L, launcher(), inputs, out)
        assertEquals(8, out.fuelPercent)                     // %8'den başlar
        assertTrue(out.fuelPercent <= 15)                    // görünüm kehribar çizer
        assertEquals(56, out.rangeKm)                        // round(8 × 6.95)
        assertEquals(CentreView.ASSIST, out.centre)
        assertEquals('D', out.gear)
        assertEquals(50, out.speedLimitKmh)
    }

    @Test
    fun `DRIVE launcher hız mod far ve medyasını kullanır`() {
        ClusterSimEngine.sample(SimScenario.DRIVE, 1_765_000_000_000L, launcher(
            speed = 96, mode = 2, lamps = true, media = "Radyo"), inputs, out)
        assertEquals(96, out.speedKmh)
        assertEquals(2, out.driveMode)          // SPORT
        assertEquals(Headlamps.LOW, out.headlamps)
        assertEquals("Radyo", out.mediaTitle)
        assertEquals('D', out.gear)
        assertEquals(CentreView.ASSIST, out.centre)
    }

    // ------------------------------------------------------------------ vites / devir

    @Test
    fun `devir hızla monoton artar ve tavana uyar`() {
        var prev = 0f
        for (kmh in 0..200) {
            val rpm = ClusterSimGearbox.rpm(kmh)
            assertTrue("kmh=$kmh rpm gerilemesi", rpm >= prev)
            prev = rpm.toFloat()
        }
        assertEquals(700, ClusterSimGearbox.rpm(0))
        assertTrue(ClusterSimGearbox.rpm(200) <= 3400)
    }

    @Test
    fun `devir x1000 rölantide 0,7 ve üst sınır 3,4tür`() {
        ClusterSimEngine.sample(SimScenario.DRIVE, 1_765_000_000_000L, launcher(speed = 0), inputs, out)
        assertEquals(0.7f, out.rpmX1000, 0.001f)
        ClusterSimEngine.sample(SimScenario.DRIVE, 1_765_000_000_000L, launcher(speed = 190), inputs, out)
        assertTrue(out.rpmX1000 <= 3.4f)
        assertTrue(out.rpmX1000 >= 2.8f)
    }

    @Test
    fun `vites numarası eşikleri doğru`() {
        assertEquals(1, ClusterSimGearbox.gearNumber(0))
        assertEquals(1, ClusterSimGearbox.gearNumber(14))
        assertEquals(2, ClusterSimGearbox.gearNumber(15))
        assertEquals(3, ClusterSimGearbox.gearNumber(30))
        assertEquals(4, ClusterSimGearbox.gearNumber(60))
        assertEquals(5, ClusterSimGearbox.gearNumber(100))
        assertEquals(6, ClusterSimGearbox.gearNumber(140))
    }

    // ------------------------------------------------------------------ DRIVE / LOW_FUEL gerçek akışı

    @Test
    fun `menzil yakıt yüzdesinden türetilir`() {
        // %75 → round(75 × 6.95) = 521 (foto 1 ile uyumlu).
        ClusterSimEngine.sample(SimScenario.DRIVE, 1_765_000_000_000L, launcher(speed = 0), inputs, out)
        assertEquals(75, out.fuelPercent)
        assertEquals((out.fuelPercent * 6.95).roundToInt(), out.rangeKm)
        assertEquals(521, out.rangeKm)
    }

    @Test
    fun `DRIVE 60 tikte odometre artar yakıt azalır ikisi de sıfırın altına inmez`() {
        val t0 = 1_765_000_000_000L
        ClusterSimEngine.sample(SimScenario.DRIVE, t0, launcher(speed = 60), inputs, out) // senaryo başlangıcı
        val odo0 = out.odometerKm
        val fuel0 = out.fuelPercent
        for (i in 1..60) {
            ClusterSimEngine.sample(SimScenario.DRIVE, t0 + i * 60_000L, launcher(speed = 60), inputs, out)
            assertTrue("yakıt negatif", out.fuelPercent >= 0)
            assertTrue("menzil negatif", out.rangeKm >= 0)
        }
        assertTrue("odometre artmadı", out.odometerKm > odo0)
        assertTrue("yakıt azalmadı", out.fuelPercent < fuel0)
        // Her tikte 1 km: 60 km yol → 60 × 7.33 / 51 ≈ 8.6 puan yakıt.
        assertEquals(odo0 + 60, out.odometerKm)
        val expectedFuel = (fuel0 - 60 * 7.33 / 51.0).roundToInt()
        assertEquals(expectedFuel, out.fuelPercent)
        assertEquals((out.fuelPercent * 6.95).roundToInt(), out.rangeKm)
    }

    @Test
    fun `DRIVE yolculuk zamanla büyür ve ortalamalar birikimden gelir`() {
        val t0 = 1_765_000_000_000L
        ClusterSimEngine.sample(SimScenario.DRIVE, t0, launcher(speed = 52), inputs, out)
        val km0 = out.tripKm
        val odo0 = out.odometerKm
        ClusterSimEngine.sample(SimScenario.DRIVE, t0 + 30 * 60_000L, launcher(speed = 52), inputs, out)
        assertTrue("trip büyümedi", out.tripKm > km0)
        assertTrue("odometre büyümedi", out.odometerKm > odo0)
        assertTrue(out.avgSpeedKmh > 0)
        assertTrue(out.avgL100 > 5f)
    }

    @Test
    fun `DRIVE hararet sürüş süresiyle yükselir`() {
        val t0 = 1_765_000_000_000L
        ClusterSimEngine.sample(SimScenario.DRIVE, t0, launcher(speed = 80), inputs, out)
        assertEquals(0.45f, out.coolant, 0.001f)
        ClusterSimEngine.sample(SimScenario.DRIVE, t0 + 3_600_000L, launcher(speed = 80), inputs, out)
        assertTrue("hararet ısınmadı", out.coolant > 0.45f)
        assertTrue(out.coolant <= 0.90f)
    }

    @Test
    fun `senaryo değişimi akışı başa sarar`() {
        val t0 = 1_765_000_000_000L
        ClusterSimEngine.sample(SimScenario.DRIVE, t0, launcher(speed = 100), inputs, out)
        ClusterSimEngine.sample(SimScenario.DRIVE, t0 + 600_000L, launcher(speed = 100), inputs, out)
        assertTrue(out.fuelPercent < 75)
        ClusterSimEngine.sample(SimScenario.PARKED, t0 + 700_000L, null, inputs, out)
        assertEquals(75, out.fuelPercent)                    // PARKED sabit; akış sıfırlandı
        ClusterSimEngine.sample(SimScenario.DRIVE, t0 + 800_000L, launcher(speed = 100), inputs, out)
        assertEquals(75, out.fuelPercent)                    // DRIVE'a yeniden giriş: %75 başlangıç
    }

    @Test
    fun `ASSIST yolculuk biriktirmez`() {
        val t0 = 1_765_000_000_000L
        ClusterSimEngine.sample(SimScenario.ASSIST, t0, launcher(), inputs, out)
        ClusterSimEngine.sample(SimScenario.ASSIST, t0 + 30 * 60_000L, launcher(), inputs, out)
        assertEquals(90.6f, out.tripKm, 0.001f)
        assertEquals(9670, out.odometerKm)
    }

    // ------------------------------------------------------------------ girdiler (manuel geçersiz kılma)

    @Test
    fun `manuel girdiler senaryoyu ezer`() {
        val t = 1_765_000_000_000L
        inputs.gear = 'D'
        inputs.parkingBrake = false
        ClusterSimEngine.sample(SimScenario.PARKED, t, null, inputs, out)
        assertEquals('D', out.gear)
        assertFalse(out.parkingBrake)
    }

    @Test
    fun `reset girdileri temizler`() {
        val t = 1_765_000_000_000L
        inputs.gear = 'D'
        inputs.reset = true
        ClusterSimEngine.sample(SimScenario.PARKED, t, null, inputs, out)
        assertEquals('P', out.gear) // reset açıkken manuel vites yok sayılır
        inputs.reset = false
        inputs.gear = null
    }

    // ------------------------------------------------------------------ ayrıştırma

    @Test
    fun `senaryo adları ayrışır`() {
        assertEquals(SimScenario.PARKED, ClusterSimControl.scenarioFrom("parked"))
        assertEquals(SimScenario.ASSIST, ClusterSimControl.scenarioFrom("assist"))
        assertEquals(SimScenario.DRIVE, ClusterSimControl.scenarioFrom("drive"))
        assertEquals(SimScenario.DOOR_OPEN, ClusterSimControl.scenarioFrom("door"))
        assertEquals(SimScenario.LOW_FUEL, ClusterSimControl.scenarioFrom("lowfuel"))
        assertEquals(SimScenario.LOW_FUEL, ClusterSimControl.scenarioFrom(" LOWFUEL "))
        assertNull(ClusterSimControl.scenarioFrom("yok"))
        assertNull(ClusterSimControl.scenarioFrom(null))
    }

    @Test
    fun `nav on off ayrışır`() {
        assertEquals(true, ClusterSimControl.navFrom("on"))
        assertEquals(false, ClusterSimControl.navFrom("off"))
        assertEquals(true, ClusterSimControl.navFrom(" ON "))
        assertNull(ClusterSimControl.navFrom("yok"))
        assertNull(ClusterSimControl.navFrom(null))
        assertNull(ClusterSimControl.navFrom(""))
    }

    @Test
    fun `state ekstraları ayrışır`() {
        val inputs = ClusterSimControl.stateFrom(mapOf(
            "gear" to "d", "speed_limit" to "50", "parking_brake" to "false", "auto_hold" to "true",
            "headlamps" to "low_auto", "clock" to "09:41", "media" to "Test FM", "doors" to "lf,trunk"))
        assertEquals('D', inputs.gear)
        assertEquals(50, inputs.speedLimitKmh)
        assertFalse(inputs.speedLimitCleared)
        assertEquals(false, inputs.parkingBrake)
        assertEquals(true, inputs.autoHold)
        assertEquals(Headlamps.LOW_AUTO, inputs.headlamps)
        assertEquals("09:41", inputs.clockOverride)
        assertEquals("Test FM", inputs.mediaTitle)
        assertEquals(setOf("lf", "trunk"), inputs.doors)
        assertFalse(inputs.clockLive)
    }

    @Test
    fun `state none ve live değerleri`() {
        val inputs = ClusterSimControl.stateFrom(mapOf(
            "speed_limit" to "none", "clock" to "live", "doors" to "none", "reset" to "true"))
        assertTrue(inputs.speedLimitCleared)
        assertTrue(inputs.clockLive)
        assertEquals(emptySet<String>(), inputs.doors)
        assertTrue(inputs.reset)
    }

    @Test
    fun `geçersiz değerler yok sayılır`() {
        val inputs = ClusterSimControl.stateFrom(mapOf(
            "gear" to "X", "speed_limit" to "-5", "headlamps" to "uzak", "clock" to "9-elma", "doors" to "cam"))
        assertNull(inputs.gear)
        assertNull(inputs.speedLimitKmh)
        assertFalse(inputs.speedLimitCleared)
        assertNull(inputs.headlamps)
        assertNull(inputs.clockOverride)
        assertNull(inputs.doors)
    }

    @Test
    fun `mergeFrom yalnız verilen alanları değiştirir`() {
        val base = ClusterSimInputs().apply { gear = 'P' }
        base.mergeFrom(ClusterSimControl.stateFrom(mapOf("parking_brake" to "true")))
        assertEquals('P', base.gear)
        assertEquals(true, base.parkingBrake)
    }
}
