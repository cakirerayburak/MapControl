package com.mapcontrol.sim

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Gösterge simülatörünün durum modeli: Android içe aktarması yok (yalnız saf Kotlin), birim testlerinde
 * doğrudan JVM'de çalışır (DESIGN.md §6-§8).
 *
 * [ClusterSimEngine.sample] her çağrıda yeni nesne tahsis etmez (canlı saat için yalnız değer değiştiğinde
 * yeni yazı oluşturulur). PARKED/ASSIST/DOOR_OPEN fotoğraf sabitleridir; DRIVE/LOW_FUEL'de yakıt, menzil,
 * odometre, yol bilgisayarı ve hararet her tikte gerçek akışla birikir (senaryoya girişte başa sarılır,
 * [ClusterSimEngine.resetFlow] ile sıfırlanabilir). Saat varsayılan olarak gerçek cihaz saatidir;
 * STATE --es clock HH:mm ile sabitlenir.
 */

/** Üç senaryo grubunun ortasındaki görünüm: genel görünüm (üç çeyrek araç) / sürüş destek (arka araç + şerit). */
enum class CentreView { OVERVIEW, ASSIST }

/** Far durumu: A tipi (huzme çizgili) LOW/LOW_AUTO, B tipi (çizgisiz) OFF. */
enum class Headlamps { OFF, LOW, LOW_AUTO }

/** Kontrol komutlarıyla seçilen senaryo. */
enum class SimScenario { PARKED, ASSIST, DRIVE, DOOR_OPEN, LOW_FUEL }

/** El freni, Auto Hold, ADAS, şerit ve hız sınırı gibi manuel geçersiz kılmalar (boş alan = senaryo/launcher değeri). */
class ClusterSimInputs {
    var gear: Char? = null            // P/R/N/D
    var speedLimitKmh: Int? = null    // --ei speed_limit 50
    var speedLimitCleared = false     // --es speed_limit none
    var parkingBrake: Boolean? = null
    var autoHold: Boolean? = null
    var headlamps: Headlamps? = null
    var clockOverride: String? = null // HH:mm
    var clockLive = false             // --es clock live
    var mediaTitle: String? = null
    var doors: Set<String>? = null    // lf,rf,lr,rr,trunk; boş küme = hepsi kapalı
    var reset = false                 // tüm geçersiz kılmaları sil

    fun clear() {
        gear = null; speedLimitKmh = null; speedLimitCleared = false; parkingBrake = null; autoHold = null
        headlamps = null; clockOverride = null; clockLive = false; mediaTitle = null; doors = null; reset = false
    }

    /** Gelen geçersiz kılmaları mevcutlerin üstüne uygular (yalnız verilen alanlar değişir). */
    fun mergeFrom(other: ClusterSimInputs) {
        if (other.reset) {
            clear()
            return
        }
        other.gear?.let { gear = it }
        if (other.speedLimitCleared) { speedLimitKmh = null; speedLimitCleared = true }
        other.speedLimitKmh?.let { speedLimitKmh = it; speedLimitCleared = false }
        other.parkingBrake?.let { parkingBrake = it }
        other.autoHold?.let { autoHold = it }
        other.headlamps?.let { headlamps = it }
        if (other.clockLive) { clockLive = true; clockOverride = null }
        other.clockOverride?.let { clockOverride = it; clockLive = false }
        other.mediaTitle?.let { mediaTitle = it }
        other.doors?.let { doors = it }
    }
}

/** Gösterge çizimine giden tam durum (DESIGN.md §6). Tek örneklik, yeniden kullanılır. */
class ClusterSimSnapshot {
    @JvmField var speedKmh = 0
    @JvmField var rpmX1000 = 0.7f
    @JvmField var gear = 'P'
    @JvmField var fuelPercent = 75
    @JvmField var rangeKm = 521
    /** Hararet 0..1 (referans dolgu %8 → 0.08, sıcak → 0.45). */
    @JvmField var coolant = 0.08f
    @JvmField var outsideTempText = "20°C"
    /** Dış sıcaklığın sayısalı (köprü/yol bilgisayarı için; yazıyla aynı değeri taşır). */
    @JvmField var outsideTempC = 20f
    @JvmField var odometerKm = 9670
    /** 0 ECO, 1 NORMAL, 2 SPORT. */
    @JvmField var driveMode = 1
    @JvmField var avgSpeedKmh = 77
    @JvmField var avgL100 = 6.7f
    @JvmField var tripKm = 90.6f
    @JvmField var tripH = 1
    @JvmField var tripMin = 11
    @JvmField var doorLf = false
    @JvmField var doorRf = false
    @JvmField var doorLr = false
    @JvmField var doorRr = false
    @JvmField var trunkOpen = false
    @JvmField var headlamps = Headlamps.LOW
    @JvmField var parkingBrake = false
    @JvmField var autoHold = true
    @JvmField var adasOn = true
    @JvmField var laneAssistOn = true
    @JvmField var accOn = true
    @JvmField var speedLimitKmh: Int? = 20
    @JvmField var mediaTitle: String? = null
    @JvmField var clockText = "08:13"
    @JvmField var centre = CentreView.ASSIST
    @JvmField var navProjected = false

    fun setFrom(o: ClusterSimSnapshot) {
        speedKmh = o.speedKmh; rpmX1000 = o.rpmX1000; gear = o.gear; fuelPercent = o.fuelPercent
        rangeKm = o.rangeKm; coolant = o.coolant; outsideTempText = o.outsideTempText; outsideTempC = o.outsideTempC; odometerKm = o.odometerKm
        driveMode = o.driveMode; avgSpeedKmh = o.avgSpeedKmh; avgL100 = o.avgL100; tripKm = o.tripKm
        tripH = o.tripH; tripMin = o.tripMin
        doorLf = o.doorLf; doorRf = o.doorRf; doorLr = o.doorLr; doorRr = o.doorRr; trunkOpen = o.trunkOpen
        headlamps = o.headlamps; parkingBrake = o.parkingBrake; autoHold = o.autoHold
        adasOn = o.adasOn; laneAssistOn = o.laneAssistOn; accOn = o.accOn; speedLimitKmh = o.speedLimitKmh
        mediaTitle = o.mediaTitle; clockText = o.clockText; centre = o.centre; navProjected = o.navProjected
    }

    /** Görünüm yalnız gerçekten değişen alanlarda invalidate eder. */
    fun sameAs(o: ClusterSimSnapshot): Boolean {
        if (speedKmh != o.speedKmh || rpmX1000 != o.rpmX1000 || gear != o.gear) return false
        if (fuelPercent != o.fuelPercent || rangeKm != o.rangeKm || coolant != o.coolant) return false
        if (outsideTempText != o.outsideTempText || outsideTempC != o.outsideTempC || odometerKm != o.odometerKm || driveMode != o.driveMode) return false
        if (avgSpeedKmh != o.avgSpeedKmh || avgL100 != o.avgL100 || tripKm != o.tripKm) return false
        if (tripH != o.tripH || tripMin != o.tripMin) return false
        if (doorLf != o.doorLf || doorRf != o.doorRf || doorLr != o.doorLr || doorRr != o.doorRr) return false
        if (trunkOpen != o.trunkOpen || headlamps != o.headlamps || parkingBrake != o.parkingBrake) return false
        if (autoHold != o.autoHold || adasOn != o.adasOn || laneAssistOn != o.laneAssistOn || accOn != o.accOn) return false
        if (speedLimitKmh != o.speedLimitKmh || mediaTitle != o.mediaTitle) return false
        if (clockText != o.clockText || centre != o.centre || navProjected != o.navProjected) return false
        return true
    }
}

/** Launcher'ın demo kaynağından (LauncherDemo) göstergeye akan paylaşımlı veri. Uygulaması Activity katmanında.
 *  Yakıt/menzil/odometre bilinçli olarak YOK: onları gösterge motoru hesaplar ve launcher'a simSource ile yansıtır. */
interface LauncherSource {
    /** Gösterge hızı; demo yoksa null (senaryo sabiti kullanılır). */
    val speedKmh: Int?
    /** 0 ECO, 1 NORMAL, 2 SPORT. */
    val driveMode: Int
    val driverDoorOpen: Boolean
    val trunkOpen: Boolean
    val headLampsOn: Boolean
    val mediaTitle: String?
}

/** Vites ve devir modeli (7 ileri DCT'ye yakın eşikler; mevcut ClusterSimActivity/SportDemo ile aynı sınırlar). */
internal object ClusterSimGearbox {
    /** Vites numarası (1..6) hızdan; 15/30/60/100/140 km/sa eşikleri. */
    fun gearNumber(kmh: Int): Int = when {
        kmh < 15 -> 1
        kmh < 30 -> 2
        kmh < 60 -> 3
        kmh < 100 -> 4
        kmh < 140 -> 5
        else -> 6
    }

    /**
     * Devir (dev/dk): rölanti 700; vites eşiklerinde sürekli, hızla artan parça-linear eğri.
     * Eşiklerdeki değerler: 0→700, 15→1400, 30→1800, 60→2200, 100→2600, 140→3000, 160+→3400 (tavan).
     */
    fun rpm(kmh: Int): Int = when {
        kmh <= 0 -> 700
        kmh < 15 -> 700 + kmh * 1400 / 30   // +46.7/kmh
        kmh < 30 -> 1400 + (kmh - 15) * 800 / 30
        kmh < 60 -> 1800 + (kmh - 30) * 400 / 30
        kmh < 100 -> 2200 + (kmh - 60) * 10
        kmh < 140 -> 2600 + (kmh - 100) * 10
        else -> min(3400, 3000 + (kmh - 140) * 20)
    }
}

/**
 * Senaryo → gösterge durumu. `tMillis` epoch milisaniyesidir; yolculuk biriktiricisi ve canlı saat için
 * yalnız günün içi bölümü kullanılır (gün başında sıfır uç davranışı simülatör için önemsizdir).
 */
object ClusterSimEngine {

    const val DAY_MS = 86_400_000L
    /** Sabit Türkiye ofseti (yaz saati yok) — canlı saat için deterministik biçim. */
    const val TZ_OFFSET_MS = 3 * 3_600_000L

    // Senaryo sabitleri (DESIGN.md §7, fotoğraflardan).
    private const val RPM_IDLE = 0.7f
    private const val TEMP_COOL = 0.08f
    private const val TEMP_WARM = 0.45f
    private const val TEMP_HOT = 0.90f

    private const val TEMP_PARKED = "16,5°C"
    private const val TEMP_DEFAULT = "20°C"
    private const val TEMP_PARKED_C = 16.5f
    private const val TEMP_DEFAULT_C = 20f

    private const val FUEL_REF = 75
    private const val FUEL_LOW = 8
    private const val RANGE_PARKED = 562
    private const val RANGE_ASSIST = 521
    private const val ODO_PARKED = 9500
    private const val ODO_DEFAULT = 9670

    private const val MODE_ECO = 0
    private const val MODE_NORMAL = 1

    /** Foto 1 (ASSIST) işareti 20; foto 2 (PARKED) işareti 50 — tablo değil fotoğraf ölçüsü. */
    private const val LIMIT_TOWN = 20
    private const val LIMIT_ROAD = 50

    // ASSIST yolculuk sabitleri (foto 1): 77 km/sa ≈ 90.6 km / 1 h 11 min.
    private const val TRIP_BASE_KM = 90.6f
    private const val TRIP_BASE_H = 1
    private const val TRIP_BASE_MIN = 11
    private const val TRIP_BASE_HOURS = 1f + TRIP_BASE_MIN / 60f

    // --- DRIVE / LOW_FUEL gerçek akışı (kullanıcı kararı #2): her tikte yakıt/odometre/yolculuk birikir.
    private const val TANK_L = 51.0
    private const val CONSUMPTION_L100 = 7.33
    /** Menzil = yakıt% × 6.95 km (%75 → 521). */
    private const val RANGE_KM_PER_PERCENT = 6.95
    /** Hararet ısınma süresi: 0.45 → 0.90 bu süreçte yumuşakça (smoothstep). */
    private const val WARMUP_SECONDS = 600.0
    private const val AVG_L100_BASE = 6.7

    // Akan birikim: senaryo değişince başa sarılır.
    private var flowScenario: SimScenario? = null
    private var lastSeen: SimScenario? = null
    private var flowFuel = FUEL_REF.toDouble()
    private var flowOdo = ODO_DEFAULT.toDouble()
    private var flowTripKm = TRIP_BASE_KM.toDouble()
    private var flowTripHours = TRIP_BASE_HOURS.toDouble()
    private var flowLiters = TRIP_BASE_KM * AVG_L100_BASE / 100.0
    private var flowDriveSeconds = 0.0
    private var flowLastT = 0L
    private var flowRunning = false

    /** Akan birikimi senaryo başlangıcına sarar (senaryo değişimi ve birim testleri için). */
    fun resetFlow() {
        flowScenario = null
        flowRunning = false
    }

    private fun advanceFlow(scenario: SimScenario, tMillis: Long, speedKmh: Int) {
        if (flowScenario != scenario || !flowRunning) {
            flowScenario = scenario
            flowFuel = if (scenario == SimScenario.LOW_FUEL) FUEL_LOW.toDouble() else FUEL_REF.toDouble()
            flowOdo = ODO_DEFAULT.toDouble()
            flowTripKm = TRIP_BASE_KM.toDouble()
            flowTripHours = TRIP_BASE_HOURS.toDouble()
            flowLiters = TRIP_BASE_KM * AVG_L100_BASE / 100.0
            flowDriveSeconds = 0.0
            flowLastT = tMillis
            flowRunning = true
            return
        }
        val dtHours = (tMillis - flowLastT).coerceAtLeast(0L) / 3_600_000.0
        flowLastT = tMillis
        val dk = speedKmh * dtHours
        flowFuel = max(0.0, flowFuel - dk * CONSUMPTION_L100 / TANK_L)
        flowOdo += dk
        flowTripKm += dk
        flowTripHours += dtHours
        flowLiters += dk * CONSUMPTION_L100 / 100.0
        flowDriveSeconds += dtHours * 3600.0
    }

    /** Hararet: sürüş süresiyle 0.45 → 0.90 arasında smoothstep ile yükselir. */
    private fun coolantWarm(seconds: Double): Float {
        val f = min(1.0, seconds / WARMUP_SECONDS)
        val s = f * f * (3.0 - 2.0 * f)
        return (TEMP_WARM + (TEMP_HOT - TEMP_WARM) * s).toFloat()
    }

    // Canlı saat önbelleği: değer değişmediği sürece yeni yazı tahsis edilmez.
    private var clockKey = Long.MIN_VALUE
    private var clockCache = ""

    /**
     * [out] içine senaryonun tam durumunu yazar. Yeni nesne tahsis etmez (canlı saat yazısı hariç, o da
     * yalnız dakika değişince yenilenir).
     */
    fun sample(scenario: SimScenario, tMillis: Long, launcher: LauncherSource?, inputs: ClusterSimInputs, out: ClusterSimSnapshot) {
        val r = inputs.reset
        val inGear = if (r) null else inputs.gear
        val inLimit = if (r) null else inputs.speedLimitKmh
        val limitCleared = if (r) false else inputs.speedLimitCleared
        val inPbrake = if (r) null else inputs.parkingBrake
        val inAutoHold = if (r) null else inputs.autoHold
        val inLamps = if (r) null else inputs.headlamps
        val inClock = if (r) null else inputs.clockOverride
        val inMedia = if (r) null else inputs.mediaTitle
        val inDoors = if (r) null else inputs.doors

        val hasLauncher = launcher != null
        val demoSpeed = if (hasLauncher) launcher!!.speedKmh else null
        val accumulates = scenario == SimScenario.DRIVE
        val flows = accumulates || scenario == SimScenario.LOW_FUEL
        // DOOR_OPEN = park hali + sürücü kapısı açık: foto 2'nin (park) değerlerini taşır.
        val parked = scenario == SimScenario.PARKED || scenario == SimScenario.DOOR_OPEN

        // --- hız, devir, vites ---
        out.speedKmh = if (flows) demoSpeed ?: 0 else 0
        out.rpmX1000 = if (out.speedKmh > 0) rpmX1000(out.speedKmh) else RPM_IDLE
        out.gear = inGear ?: scenarioDefaultGear(scenario)

        // --- yakıt / menzil / odometre: motor kaynağı; DRIVE/LOW_FUEL'de her tikte gerçek akış ---
        if (lastSeen != scenario) {
            resetFlow() // senaryo değişimi: birikim başa sarılır (statik senaryolarda da)
            lastSeen = scenario
        }
        if (flows) advanceFlow(scenario, tMillis, out.speedKmh)
        out.fuelPercent = if (flows) flowFuel.roundToInt() else FUEL_REF
        out.rangeKm = when {
            flows -> max(0, (out.fuelPercent * RANGE_KM_PER_PERCENT).roundToInt()) // gösterilen % üzerinden
            parked -> RANGE_PARKED
            else -> RANGE_ASSIST
        }

        // --- hararet / sıcaklık / mod ---
        out.coolant = when {
            flows -> coolantWarm(flowDriveSeconds)
            parked -> TEMP_COOL
            else -> TEMP_WARM
        }
        out.outsideTempText = if (parked) TEMP_PARKED else TEMP_DEFAULT
        out.outsideTempC = if (parked) TEMP_PARKED_C else TEMP_DEFAULT_C
        out.driveMode = when {
            flows && hasLauncher -> min(2, max(0, launcher!!.driveMode))
            parked -> MODE_ECO
            else -> MODE_NORMAL
        }

        // --- yol bilgisayarı ---
        if (flows) {
            out.tripKm = flowTripKm.toFloat()
            out.tripH = flowTripHours.toInt()
            out.tripMin = ((flowTripHours - out.tripH) * 60.0).roundToInt()
            if (out.tripMin == 60) { out.tripH += 1; out.tripMin = 0 }
            out.avgSpeedKmh = if (flowTripHours > 0.01) (flowTripKm / flowTripHours).roundToInt() else 0
            out.avgL100 = if (flowTripKm > 0.5) (flowLiters / flowTripKm * 100.0).toFloat() else AVG_L100_BASE.toFloat()
            out.odometerKm = flowOdo.roundToInt()
        } else if (parked) {
            out.avgSpeedKmh = 84; out.avgL100 = 7.1f; out.tripKm = 89.8f; out.tripH = 1; out.tripMin = 5
            out.odometerKm = ODO_PARKED
        } else {
            out.avgSpeedKmh = 77; out.avgL100 = 6.7f; out.tripKm = TRIP_BASE_KM; out.tripH = TRIP_BASE_H; out.tripMin = TRIP_BASE_MIN
            out.odometerKm = ODO_DEFAULT
        }

        // --- kapı/bagaj, far, uyarılar ---
        val launcherDoors: Set<String>? = if (hasLauncher && (accumulates || scenario == SimScenario.LOW_FUEL)) {
            buildLauncherDoors(launcher!!)
        } else {
            null
        }
        val doors = inDoors ?: launcherDoors
        out.doorLf = doors != null && "lf" in doors
        out.doorRf = doors != null && "rf" in doors
        out.doorLr = doors != null && "lr" in doors
        out.doorRr = doors != null && "rr" in doors
        out.trunkOpen = doors != null && "trunk" in doors

        out.headlamps = when {
            inLamps != null -> inLamps
            hasLauncher && (accumulates || scenario == SimScenario.LOW_FUEL) && launcher!!.headLampsOn -> Headlamps.LOW
            parked -> Headlamps.OFF
            else -> Headlamps.LOW
        }
        out.parkingBrake = inPbrake ?: parked
        out.autoHold = inAutoHold ?: !parked
        out.adasOn = true
        out.laneAssistOn = true
        out.accOn = true
        out.speedLimitKmh = when {
            limitCleared -> null
            inLimit != null -> inLimit
            scenario == SimScenario.ASSIST -> LIMIT_TOWN
            else -> LIMIT_ROAD
        }
        out.centre = if (parked) CentreView.OVERVIEW else CentreView.ASSIST
        out.navProjected = false

        // --- medya ve saat ---
        // Medya her senaryoda launcher'ındır (iki ekran aynı şarkıyı gösterir); launcher'da medya yoksa kutu çizilmez.
        // Fotoğraftaki "N TÜRK" / "104.4" referans yakalamalarında STATE --es media ile verilir.
        out.mediaTitle = inMedia ?: launcher?.mediaTitle
        // Saat: gerçek cihaz saati (HH:mm, 24 s) her tikte; referans karşılaştırması için
        // STATE --es clock HH:mm ile sabitlenebilir.
        out.clockText = inClock ?: liveClock(tMillis)

        // DOOR_OPEN senaryosu: sürücü kapısı açık (lf); P viteste kalır.
        if (scenario == SimScenario.DOOR_OPEN && inDoors == null) {
            out.doorLf = true
        }
    }

    /** Launcher kapı seti: her çağrıda yeni küme tahsisini önlemek için küçük önbellek (değer aynıysa aynı küme). */
    private var cachedDoors: Set<String>? = null

    private fun buildLauncherDoors(launcher: LauncherSource): Set<String> {
        val n = (if (launcher.driverDoorOpen) 1 else 0) + (if (launcher.trunkOpen) 2 else 0)
        val cached = cachedDoors
        if (cached != null && matches(cached, n)) return cached
        val created: Set<String> = when (n) {
            0 -> emptySet()
            1 -> setOf("lf")
            2 -> setOf("trunk")
            else -> setOf("lf", "trunk")
        }
        cachedDoors = created
        return created
    }

    private fun matches(doors: Set<String>, n: Int): Boolean = when (n) {
        0 -> doors.isEmpty()
        1 -> doors.size == 1 && "lf" in doors
        2 -> doors.size == 1 && "trunk" in doors
        else -> doors.size == 2 && "lf" in doors && "trunk" in doors
    }

    private fun scenarioDefaultGear(scenario: SimScenario): Char = when (scenario) {
        SimScenario.PARKED, SimScenario.DOOR_OPEN -> 'P'
        SimScenario.ASSIST -> 'N'
        else -> 'D'
    }

    /** Devir x1000 (tek ondalık): 700 dev/dk → 0.7. */
    private fun rpmX1000(kmh: Int): Float = ClusterSimGearbox.rpm(kmh) / 1000f

    /** Canlı saat HH:mm; yalnız dakika değişince yeni yazı oluşturur. */
    private fun liveClock(tMillis: Long): String {
        if (tMillis == clockKey) return clockCache
        clockKey = tMillis
        val ms = Math.floorMod(tMillis + TZ_OFFSET_MS, DAY_MS)
        val h = (ms / 3_600_000L).toInt()
        val m = (ms % 3_600_000L / 60_000L).toInt()
        clockCache = (if (h < 10) "0" else "").toString() + h + ":" + (if (m < 10) "0" else "") + m
        return clockCache
    }
}

/**
 * Kontrol yayınlarının SAF ayrıştırması (SCENARIO / STATE). Alıcı, Intent ekstra değerlerini
 * düzleştirilmiş bir Map<String,String?> olarak buraya verir; birim testleri aynı yolu kullanır.
 */
object ClusterSimControl {
    const val ACTION_SCENARIO = "com.mapcontrol.sim.SCENARIO"
    const val ACTION_STATE = "com.mapcontrol.sim.STATE"
    const val ACTION_CAPTURE = "com.mapcontrol.sim.CAPTURE"
    const val ACTION_NAV = "com.mapcontrol.sim.NAV"

    const val EXTRA_NAME = "name"
    const val EXTRA_NAV = "nav"
    const val EXTRA_GEAR = "gear"
    const val EXTRA_SPEED_LIMIT = "speed_limit"
    const val EXTRA_PARKING_BRAKE = "parking_brake"
    const val EXTRA_AUTO_HOLD = "auto_hold"
    const val EXTRA_HEADLAMPS = "headlamps"
    const val EXTRA_CLOCK = "clock"
    const val EXTRA_MEDIA = "media"
    const val EXTRA_DOORS = "doors"
    const val EXTRA_RESET = "reset"

    /** parked|assist|drive|door|lowfuel → senaryo; bilinmeyen/boş → null. */
    fun scenarioFrom(raw: String?): SimScenario? = when (raw?.trim()?.lowercase()) {
        "parked" -> SimScenario.PARKED
        "assist" -> SimScenario.ASSIST
        "drive" -> SimScenario.DRIVE
        "door" -> SimScenario.DOOR_OPEN
        "lowfuel" -> SimScenario.LOW_FUEL
        else -> null
    }

    /** on|off → yansıtma isteği; bilinmeyen/boş → null. */
    fun navFrom(raw: String?): Boolean? = when (raw?.trim()?.lowercase()) {
        "on" -> true
        "off" -> false
        else -> null
    }

    /** Düzleştirilmiş ekstralar → geçersiz kılmalar; bilinmeyen anahtar/ değerler sessizce yok sayılır. */
    fun stateFrom(extras: Map<String, String?>): ClusterSimInputs {
        val inputs = ClusterSimInputs()
        val gear = extras[EXTRA_GEAR]?.trim()?.uppercase()?.getOrNull(0)
        if (gear != null && gear in "PRND") inputs.gear = gear
        when (val limit = extras[EXTRA_SPEED_LIMIT]?.trim()?.lowercase()) {
            "none" -> inputs.speedLimitCleared = true
            else -> limit?.toIntOrNull()?.takeIf { it > 0 }?.let { inputs.speedLimitKmh = it }
        }
        parseBool(extras[EXTRA_PARKING_BRAKE])?.let { inputs.parkingBrake = it }
        parseBool(extras[EXTRA_AUTO_HOLD])?.let { inputs.autoHold = it }
        when (extras[EXTRA_HEADLAMPS]?.trim()?.lowercase()) {
            "off" -> inputs.headlamps = Headlamps.OFF
            "low" -> inputs.headlamps = Headlamps.LOW
            "low_auto", "lowauto", "auto" -> inputs.headlamps = Headlamps.LOW_AUTO
        }
        when (val clock = extras[EXTRA_CLOCK]?.trim()?.lowercase()) {
            "live" -> inputs.clockLive = true
            null -> {}
            else -> {
                val colon = clock.indexOf(':')
                val ok = colon in 1..2 && clock.length == colon + 3 &&
                    clock.take(colon).all { it.isDigit() } && clock.substring(colon + 1).all { it.isDigit() }
                if (ok) inputs.clockOverride = clock
            }
        }
        extras[EXTRA_MEDIA]?.takeIf { it.isNotEmpty() }?.let { inputs.mediaTitle = it }
        when (val doors = extras[EXTRA_DOORS]?.trim()?.lowercase()) {
            "none" -> inputs.doors = emptySet()
            null -> {}
            else -> {
                val parts = doors.split(',').map { it.trim() }.filter { it in DOOR_KEYS }
                if (parts.isNotEmpty()) inputs.doors = parts.toSet()
            }
        }
        parseBool(extras[EXTRA_RESET])?.let { inputs.reset = it }
        return inputs
    }

    /** STATE komutunun bilinen kapı/bagaj anahtarları. */
    val DOOR_KEYS = setOf("lf", "rf", "lr", "rr", "trunk")

    private fun parseBool(raw: String?): Boolean? = when (raw?.trim()?.lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }
}
