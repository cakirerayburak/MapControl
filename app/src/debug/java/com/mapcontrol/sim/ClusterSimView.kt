package com.mapcontrol.sim

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.drawable.Drawable
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.roundToInt

/**
 * Gösterge dinamik katmanı: saydam arka planlı, statik görünümün üstünde [render] ile gelen anlık durumu çizer.
 * Yalnız snapshot gerçekten değiştiğinde invalidate edilir; `onDraw` tahsis yapmaz (Paint/Path/RectF/yazı
 * tamponlarının tamamı önceden kuruludur), bitmap oluşturmaz, animasyon döngüsü yoktur.
 *
 * Çizim sırası (DESIGN.md §4): ufuk yayı + parlamalar (yalnız ASSIST) → orta simgeler → sol blok →
 * sağ blok → üst şerit → alt bar; hız rakamı ve birimi her zaman en son çizilir (üzerinden hiçbir
 * çizgi geçmez). Araç bitmap'i + geçiş animasyonu ayrı [ClusterSimCarView]'dadır (z-düzeyi: yay ile
 * sol blok arasında). Medya kutusu yalnız medya başlığı doluyken çizilir.
 *
 * Simgeler ADLA yüklenir (`resources.getIdentifier`); varlık henüz yazılmamışsa (id 0) aynı kutuya ince beyaz
 * bir yer tutucu çizilir — böylece yerleşim varlıklar gelmeden de gözden geçirilebilir.
 */
class ClusterSimView(context: Context) : View(context) {

    private val cur = ClusterSimSnapshot()
    private val prev = ClusterSimSnapshot()
    private var hasPrev = false

    // --- çizim durumu (hepsi önceden tahsisli) ---
    private val frame = RectF()
    private val path = android.graphics.Path()
    private val zero = android.graphics.Path()
    private val mediaClip = android.graphics.Path()

    private val iconIds = IntArray(ICONS.size)
    private val iconDrawables = arrayOfNulls<Drawable>(ICONS.size)
    private var idsResolved = false

    // Yazı biçimlendirme önbelleği: değer değişmedikçe yeni dizge oluşturulmaz.
    private val sbGear = StringBuilder(2)
    private var gearKey = ' '
    private val sbSpeed = StringBuilder(4)
    private var speedKey = Int.MIN_VALUE
    private val sbRpm = StringBuilder(6)
    private var rpmKey = Float.MIN_VALUE
    private val sbSign = StringBuilder(4)
    private var signKey = Int.MIN_VALUE
    private val sbRange = StringBuilder(12)
    private var rangeKey = Int.MIN_VALUE
    private val sbOdo = StringBuilder(14)
    private var odoKey = Int.MIN_VALUE
    private val sbAvg = StringBuilder(5)
    private var avgKey = Int.MIN_VALUE
    private val sbAvgL = StringBuilder(6)
    private var avgLKey = Float.MIN_VALUE
    private val sbTrip = StringBuilder(7)
    private var tripKey = Float.MIN_VALUE
    private val sbTripH = StringBuilder(3)
    private var tripHKey = Int.MIN_VALUE
    private val sbTripMin = StringBuilder(3)
    private var tripMinKey = Int.MIN_VALUE
    private val sbMedia = StringBuilder(48)
    private var mediaKey: String? = null

    private var resReady = false
    private lateinit var modeTexts: Array<String>
    private lateinit var rowLabels: Array<String>
    private lateinit var unitSpeed: String
    private lateinit var unitL100: String
    private lateinit var unitKm: String
    private lateinit var unitH: String
    private lateinit var unitMin: String
    private lateinit var tripTitleText: String

    init {
        ClusterSimArt.Paints.ensure(context)
    }

    /**
     * Yeni durum alır; öncekiyle alan alan karşılaştırır ve yalnız değişiklik varsa yeniden çizim ister.
     */
    fun render(s: ClusterSimSnapshot) {
        primeStrings()
        val changed = !hasPrev || !s.sameAs(prev)
        cur.setFrom(s)
        prev.setFrom(s)
        hasPrev = true
        if (changed) invalidate()
    }

    /** Kaynak dizgeleri bir kez okur (onDraw içinde tahsis olmasın). */
    private fun primeStrings() {
        if (resReady) return
        resReady = true
        val res = resources
        modeTexts = arrayOf(
            res.getString(com.mapcontrol.R.string.cluster_mode_eco),
            res.getString(com.mapcontrol.R.string.cluster_mode_normal),
            res.getString(com.mapcontrol.R.string.cluster_mode_sport))
        rowLabels = arrayOf(
            res.getString(com.mapcontrol.R.string.cluster_row_avs),
            res.getString(com.mapcontrol.R.string.cluster_row_avg_fuel),
            res.getString(com.mapcontrol.R.string.cluster_row_trip),
            res.getString(com.mapcontrol.R.string.cluster_row_date))
        unitSpeed = res.getString(com.mapcontrol.R.string.cluster_unit_kmh)
        unitL100 = res.getString(com.mapcontrol.R.string.cluster_unit_l100)
        unitKm = res.getString(com.mapcontrol.R.string.cluster_unit_km)
        unitH = res.getString(com.mapcontrol.R.string.cluster_unit_h)
        unitMin = res.getString(com.mapcontrol.R.string.cluster_unit_min)
        tripTitleText = res.getString(com.mapcontrol.R.string.cluster_trip_prefix) + "  " +
            res.getString(com.mapcontrol.R.string.cluster_trip_title)
    }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width / ClusterSimArt.W, height / ClusterSimArt.H)
        if (s <= 0f) return
        canvas.save()
        canvas.translate((width - ClusterSimArt.W * s) / 2f, (height - ClusterSimArt.H * s) / 2f)
        canvas.scale(s, s)
        drawArc(canvas)
        drawCentreIcons(canvas)
        drawLeftBlock(canvas)
        drawRightBlock(canvas)
        drawTopStrip(canvas)
        drawBottomBar(canvas)
        drawSpeed(canvas) // hız rakamı + birimi: her zaman en son
        canvas.restore()
    }

    // ---------------------------------------------------------------- üst şerit

    private fun drawTopStrip(c: Canvas) {
        val P = ClusterSimArt.Paints
        if (cur.adasOn) drawIcon(c, ADAS, ClusterSimArt.ADAS_X, ClusterSimArt.ADAS_Y, ClusterSimArt.ADAS_W, ClusterSimArt.ADAS_H, P.filterGreen)
        val lamp = if (cur.headlamps == Headlamps.OFF) HEADLAMP_B else HEADLAMP_A
        drawIcon(c, lamp, ClusterSimArt.LAMP_X, ClusterSimArt.LAMP_Y, ClusterSimArt.LAMP_W, ClusterSimArt.LAMP_H, P.filterGreen)

        c.drawText(cur.clockText, ClusterSimArt.CLOCK_X, ClusterSimArt.CLOCK_BASE, P.clock)

        if (cur.gear != gearKey) {
            gearKey = cur.gear
            sbGear.setLength(0)
            sbGear.append(gearKey)
        }
        c.drawText(sbGear, 0, sbGear.length, ClusterSimArt.GEAR_CX, ClusterSimArt.GEAR_BASE, P.gear)

        c.drawText(cur.outsideTempText, ClusterSimArt.TEMP_X, ClusterSimArt.TEMP_BASE, P.temp)

        drawIcon(c, AUTOHOLD, ClusterSimArt.AHOLD_X, ClusterSimArt.AHOLD_Y, ClusterSimArt.AHOLD_W, ClusterSimArt.AHOLD_H,
            if (cur.autoHold) P.filterGreen else P.filterWhite)
        if (cur.parkingBrake) {
            drawIcon(c, PBRAKE, ClusterSimArt.PBRAKE_X, ClusterSimArt.PBRAKE_Y, ClusterSimArt.PBRAKE_W, ClusterSimArt.PBRAKE_H, P.filterRed)
        }
    }

    // ---------------------------------------------------------------- sol blok

    /** Hız rakamı + "km/h" birimi — her zaman en sonda çizilir (üzerinden çizgi geçmez, §4). */
    private fun drawSpeed(c: Canvas) {
        val P = ClusterSimArt.Paints
        val speed = cur.speedKmh
        if (speed == 0) {
            // Referans "0": yumuşak radyal hale + yuvarlatılmış kare halka.
            c.drawCircle(ClusterSimArt.SPEED_ZERO_X + ClusterSimArt.SPEED_ZERO_W / 2f,
                ClusterSimArt.SPEED_ZERO_Y + ClusterSimArt.SPEED_ZERO_H / 2f, 128f, P.zeroHalo)
            ClusterSimArt.zeroPath(zero)
            c.save()
            c.translate(ClusterSimArt.SPEED_ZERO_X, ClusterSimArt.SPEED_ZERO_Y)
            c.drawPath(zero, P.zeroCore)
            c.restore()
        } else {
            if (speed != speedKey) {
                speedKey = speed
                sbSpeed.setLength(0)
                sbSpeed.append(speed)
            }
            val w = P.speedDigits.measureText(sbSpeed, 0, sbSpeed.length)
            c.drawText(sbSpeed, 0, sbSpeed.length, ClusterSimArt.SPEED_CX - w / 2f, ClusterSimArt.SPEED_ZERO_Y + ClusterSimArt.SPEED_DIGIT_H, P.speedDigits)
        }
        c.drawText(unitSpeed, ClusterSimArt.UNIT_CX, ClusterSimArt.UNIT_BASE, P.unit)
    }

    private fun drawLeftBlock(c: Canvas) {
        val P = ClusterSimArt.Paints
        if (cur.rpmX1000 != rpmKey) {
            rpmKey = cur.rpmX1000
            sbRpm.setLength(0)
            fmtFloat1(sbRpm, cur.rpmX1000)
        }
        c.drawText(sbRpm, 0, sbRpm.length, ClusterSimArt.RPM_RIGHT, ClusterSimArt.RPM_BASE, P.rpm)
        c.drawText("x1000rpm", ClusterSimArt.RPM_UNIT_X, ClusterSimArt.RPM_UNIT_BASE, P.rpmUnit)

        val mode = modeTexts[cur.driveMode.coerceIn(0, 2)]
        P.mode.color = when (cur.driveMode) {
            0 -> ClusterSimArt.ECO_GREEN
            2 -> ClusterSimArt.SPORT_ORANGE
            else -> ClusterSimArt.CYAN
        }
        c.drawText(mode, ClusterSimArt.MODE_CX, ClusterSimArt.MODE_BASE, P.mode)

        drawIcon(c, LANE, ClusterSimArt.LANEI_X, ClusterSimArt.LANEI_Y, ClusterSimArt.LANEI_W, ClusterSimArt.LANEI_H, P.filterWhite)
        drawIcon(c, BELT, ClusterSimArt.BELT_X, ClusterSimArt.BELT_Y, ClusterSimArt.BELT_W, ClusterSimArt.BELT_H, P.filterWhite)

        // Yeşil küçük "0" + minik km/h.
        ClusterSimArt.zeroPath(zero)
        c.save()
        c.translate(ClusterSimArt.GREEN_X, ClusterSimArt.GREEN_Y)
        c.scale(ClusterSimArt.GREEN_W / ClusterSimArt.SPEED_ZERO_W, ClusterSimArt.GREEN_H / ClusterSimArt.SPEED_ZERO_H)
        c.drawPath(zero, P.gearDigitTint)
        c.restore()
        c.drawText(unitSpeed, ClusterSimArt.GREEN_TXT_X, ClusterSimArt.GREEN_TXT_Y + 12f, P.greenUnit)
    }

    // ---------------------------------------------------------------- orta blok

    /** Ufuk yayı + yay altı parlama — yalnız ASSIST merkezinde; uçlarda alfa sıfıra iner (§4 arc). */
    private fun drawArc(c: Canvas) {
        if (cur.centre != CentreView.ASSIST) return
        val P = ClusterSimArt.Paints
        c.save()
        c.translate(960f, 338f)
        c.scale(1f, 0.20f)
        c.drawCircle(0f, 0f, 420f, P.underArcGlow)
        c.restore()
        ClusterSimArt.arcPath(path)
        c.drawPath(path, P.arcGlowWide)
        c.drawPath(path, P.arcGlowTight)
        c.drawPath(path, P.arcCore)
    }

    /** Orta blok simgeleri: ACC/LKA simgeleri, hız sınırı işareti, kapı açık simgesi. Araç bitmap'i
     *  [ClusterSimCarView]'da çizildiği için burada yoktur (§4 çizim sırası). */
    private fun drawCentreIcons(c: Canvas) {
        val P = ClusterSimArt.Paints
        if (cur.accOn) drawIcon(c, CAR_LANE, ClusterSimArt.CARLANE_X, ClusterSimArt.CARLANE_Y, ClusterSimArt.CARLANE_W, ClusterSimArt.CARLANE_H, P.filterWhite)
        if (cur.laneAssistOn) drawIcon(c, STEER, ClusterSimArt.STEER_X, ClusterSimArt.STEER_Y, ClusterSimArt.STEER_W, ClusterSimArt.STEER_H, P.filterWhite)

        // Hız sınırı işareti.
        val limit = cur.speedLimitKmh
        if (limit != null) {
            c.drawCircle(ClusterSimArt.SIGN_CX, ClusterSimArt.SIGN_CY, ClusterSimArt.SIGN_R, P.signFill)
            c.drawCircle(ClusterSimArt.SIGN_CX, ClusterSimArt.SIGN_CY,
                ClusterSimArt.SIGN_R - ClusterSimArt.SIGN_RING / 2f, P.signRing)
            if (limit != signKey) {
                signKey = limit
                sbSign.setLength(0)
                sbSign.append(limit)
            }
            c.drawText(sbSign, 0, sbSign.length, ClusterSimArt.SIGN_CX, ClusterSimArt.SIGN_CY + P.signText.textSize * 0.35f, P.signText)
        }

        if (cur.doorLf || cur.doorRf || cur.doorLr || cur.doorRr || cur.trunkOpen) {
            drawIcon(c, DOOR_AJAR, ClusterSimArt.DOOR_X, ClusterSimArt.DOOR_Y, ClusterSimArt.DOOR_W, ClusterSimArt.DOOR_H, P.filterWhite)
        }
    }

    // ---------------------------------------------------------------- sağ blok

    private fun drawRightBlock(c: Canvas) {
        val P = ClusterSimArt.Paints
        val title = cur.mediaTitle ?: ""
        // Başlık: "TripA  Yolculuk A Bilgileri".
        c.drawText(tripTitleText, ClusterSimArt.TITLE_X, ClusterSimArt.TITLE_BASE, P.title)

        // 4 satır: A.V.S. / OrtYak.Tük / Yolculuk / Tarih.
        if (cur.avgSpeedKmh != avgKey) {
            avgKey = cur.avgSpeedKmh
            sbAvg.setLength(0)
            sbAvg.append(avgKey)
        }
        if (cur.avgL100 != avgLKey) {
            avgLKey = cur.avgL100
            sbAvgL.setLength(0)
            fmtFloat1(sbAvgL, cur.avgL100)
        }
        if (cur.tripKm != tripKey) {
            tripKey = cur.tripKm
            sbTrip.setLength(0)
            fmtFloat1(sbTrip, cur.tripKm)
        }
        if (cur.tripH != tripHKey) {
            tripHKey = cur.tripH
            sbTripH.setLength(0)
            sbTripH.append(tripHKey)
        }
        if (cur.tripMin != tripMinKey) {
            tripMinKey = cur.tripMin
            sbTripMin.setLength(0)
            sbTripMin.append(tripMinKey)
        }
        val b = ClusterSimArt.ROW_BASES
        val lbl = ClusterSimArt.ROW_LABEL_OFFSET
        val un = ClusterSimArt.ROW_UNIT_OFFSET
        c.drawText(rowLabels[0], ClusterSimArt.ROW_LBL_X, b[0] - lbl, P.rowLabel)
        c.drawText(sbAvg, 0, sbAvg.length, ClusterSimArt.ROW_VAL_X, b[0], P.rowValue)
        c.drawText(unitSpeed, ClusterSimArt.ROW_UNIT_X, b[0] - un, P.rowUnit)
        c.drawText(rowLabels[1], ClusterSimArt.ROW_LBL_X, b[1] - lbl, P.rowLabel)
        c.drawText(sbAvgL, 0, sbAvgL.length, ClusterSimArt.ROW_VAL_X, b[1], P.rowValue)
        c.drawText(unitL100, ClusterSimArt.ROW_UNIT_X, b[1] - un, P.rowUnit)
        c.drawText(rowLabels[2], ClusterSimArt.ROW_LBL_X, b[2] - lbl, P.rowLabel)
        c.drawText(sbTrip, 0, sbTrip.length, ClusterSimArt.ROW_VAL_X, b[2], P.rowValue)
        c.drawText(unitKm, ClusterSimArt.ROW_UNIT_X, b[2] - un, P.rowUnit)
        c.drawText(rowLabels[3], ClusterSimArt.ROW_LBL_X, b[3] - lbl, P.rowLabel)
        c.drawText(sbTripH, 0, sbTripH.length, ClusterSimArt.ROW_VAL_X, b[3], P.rowValue)
        c.drawText(unitH, ClusterSimArt.ROW4_H_X, b[3] - un, P.rowUnit)
        c.drawText(sbTripMin, 0, sbTripMin.length, ClusterSimArt.ROW4_MIN_X, b[3], P.rowValueLeft)
        c.drawText(unitMin, ClusterSimArt.ROW4_MINUNIT_X, b[3] - un, P.rowUnit)

        // Medya kutusu: yalnız medya başlığı doluyken (§4 media — boşsa kutu/simge/çizgi hiç çizilmez).
        if (title.isNotEmpty()) {
            drawMediaBox(c, title, P)
        }
    }

    /** Medya kutusu: gradyan gövde + sanat parıltısı + beyaz daire + radyo simgesi + metin + "-" göstergesi. */
    private fun drawMediaBox(c: Canvas, title: String, P: ClusterSimArt.Paints) {
        val A = ClusterSimArt
        frame.set(A.MEDIA_X, A.MEDIA_Y, A.MEDIA_X + A.MEDIA_W, A.MEDIA_Y + A.MEDIA_H)
        mediaClip.reset()
        mediaClip.addRoundRect(frame, A.MEDIA_R, A.MEDIA_R, android.graphics.Path.Direction.CW)
        val save = c.save()
        c.clipPath(mediaClip)
        c.drawRect(frame, P.mediaBg)
        c.drawRect(frame, P.mediaArtA)
        c.drawRect(frame, P.mediaArtB)
        c.restoreToCount(save)

        c.drawCircle(A.MCIRCLE_CX, A.MCIRCLE_CY, A.MCIRCLE_R, P.mediaCircle)
        val r = A.MCIRCLE_R * 0.62f
        drawIcon(c, RADIO, A.MCIRCLE_CX - r, A.MCIRCLE_CY - r, r * 2f, r * 2f, P.filterDark)

        if (title != mediaKey) {
            mediaKey = title
            sbMedia.setLength(0)
            sbMedia.append(title)
            ellipsize(sbMedia, P.mediaText, MDASH_LIMIT)
        }
        c.drawText(sbMedia, 0, sbMedia.length, A.MTXT_X, A.MTXT_BASE, P.mediaText)
        c.drawText("-", A.MDASH_X, A.MDASH_BASE, P.mediaText)
    }

    // ---------------------------------------------------------------- alt bar

    private fun drawBottomBar(c: Canvas) {
        val P = ClusterSimArt.Paints
        if (cur.rangeKm != rangeKey) {
            rangeKey = cur.rangeKm
            sbRange.setLength(0)
            sbRange.append(rangeKey)
            sbRange.append(' ')
            sbRange.append(unitKm)
        }
        c.drawText(sbRange, 0, sbRange.length, ClusterSimArt.RANGE_X, ClusterSimArt.RANGE_BASE, P.bottomBar)

        val lowFuel = cur.fuelPercent <= 15 // §4 fuelGauge: %≤15 kehribar
        drawIcon(c, FUEL, ClusterSimArt.FUELI_X, ClusterSimArt.FUELI_Y, ClusterSimArt.FUELI_W, ClusterSimArt.FUELI_H,
            if (lowFuel) P.filterAmber else P.filterWhite)
        c.drawText("E", ClusterSimArt.E_X, ClusterSimArt.E_BASE, P.efPaint)
        c.drawText("F", ClusterSimArt.F_X, ClusterSimArt.E_BASE, P.efPaint)
        gauge(c, ClusterSimArt.FUEL_G_X, ClusterSimArt.FUEL_G_Y, ClusterSimArt.FUEL_G_W, ClusterSimArt.FUEL_G_H,
            cur.fuelPercent.coerceIn(0, 100) / 100f,
            if (lowFuel) P.gaugeFillAmber else P.gaugeFillFuel, P.gaugeTrack)

        c.drawText("C", ClusterSimArt.C_X, ClusterSimArt.E_BASE, P.efPaint)
        c.drawText("H", ClusterSimArt.H_X, ClusterSimArt.E_BASE, P.efPaint)
        gauge(c, ClusterSimArt.TEMP_G_X, ClusterSimArt.TEMP_G_Y, ClusterSimArt.TEMP_G_W, ClusterSimArt.TEMP_G_H,
            cur.coolant.coerceIn(0f, 1f), P.gaugeFillCoolant, P.gaugeTrack)

        drawIcon(c, TEMP, ClusterSimArt.TEMPI_X, ClusterSimArt.TEMPI_Y, ClusterSimArt.TEMPI_W, ClusterSimArt.TEMPI_H, P.filterWhite)
        drawIcon(c, ODO, ClusterSimArt.ODOI_X, ClusterSimArt.ODOI_Y, ClusterSimArt.ODOI_W, ClusterSimArt.ODOI_H, P.filterWhite)

        if (cur.odometerKm != odoKey) {
            odoKey = cur.odometerKm
            sbOdo.setLength(0)
            sbOdo.append(odoKey)
            sbOdo.append(' ')
            sbOdo.append(unitKm)
        }
        c.drawText(sbOdo, 0, sbOdo.length, ClusterSimArt.ODO_X, ClusterSimArt.ODO_BASE, P.odoText)
    }

    /** Eğik gösterge: track + içine kırpılmış dolgu (kesir 0..1). */
    private fun gauge(c: Canvas, x: Float, y: Float, w: Float, h: Float, frac: Float, fill: Paint, track: Paint) {
        ClusterSimArt.gaugePath(path, x, y, w, h)
        c.drawPath(path, track)
        if (frac > 0f) {
            val save = c.save()
            c.clipPath(path)
            c.drawRect(x, y - 1f, x + ClusterSimArt.GAUGE_SKEW + w * frac, y + h + 1f, fill)
            c.restoreToCount(save)
        }
    }

    // ---------------------------------------------------------------- yardımcılar

    private fun ellipsize(sb: StringBuilder, paint: Paint, maxW: Float) {
        if (paint.measureText(sb, 0, sb.length) <= maxW) return
        while (sb.length > 1 && paint.measureText(sb, 0, sb.length) > maxW) {
            sb.setLength(sb.length - 1)
        }
        sb.append('…')
    }

    private fun drawIcon(c: Canvas, index: Int, x: Float, y: Float, w: Float, h: Float, filter: ColorFilter?) {
        if (!idsResolved) {
            idsResolved = true
            for (i in ICONS.indices) iconIds[i] = resources.getIdentifier(ICONS[i], "drawable", context.packageName)
        }
        val id = iconIds[index]
        if (id == 0) {
            // Varlık henüz yazılmamış (baska ajan yazıyor): ince beyaz kutu yer tutucu.
            frame.set(x, y, x + w, y + h)
            c.drawRect(frame, ClusterSimArt.Paints.placeholder)
            return
        }
        val d = iconDrawables[index] ?: context.getDrawable(id)?.also { iconDrawables[index] = it }
        if (d == null) {
            frame.set(x, y, x + w, y + h)
            c.drawRect(frame, ClusterSimArt.Paints.placeholder)
            return
        }
        d.setBounds(x.roundToInt(), y.roundToInt(), (x + w).roundToInt(), (y + h).roundToInt())
        d.colorFilter = filter
        d.draw(c)
    }

    /** Tek ondalıklı sayıyı nokta ayraçla yazar (OEM gibi: 6.7, 90.6). */
    private fun fmtFloat1(sb: StringBuilder, v: Float) {
        val scaled = (v * 10f).roundToInt()
        sb.append(scaled / 10).append('.').append(scaled % 10)
    }

    companion object {
        private const val MDASH_LIMIT = 140f

        // Simgelerin ad sırası (resources.getIdentifier ile yüklenir). Araç bitmap'leri
        // ClusterSimCarView'da R ile yüklenir; şerit çizgileri v2 ile kaldırıldı.
        private val ICONS = arrayOf(
            "cluster_ic_adas",          // ADAS
            "cluster_ic_headlamp_a",    // far A (huzmeli)
            "cluster_ic_headlamp_b",    // far B (huzmesiz)
            "cluster_ic_autohold",      // (A)
            "cluster_ic_parkingbrake",  // (P)
            "cluster_ic_car_lane",      // şerit üstünde araç (ACC)
            "cluster_ic_steer_lane",    // direksiyon + şerit (LKA)
            "cluster_ic_lane",          // araç + şerit (sol blok)
            "cluster_ic_belt",          // emniyet kemeri
            "cluster_ic_fuel",          // yakıt pompası
            "cluster_ic_temp",          // hararet
            "cluster_ic_odo",           // odometre
            "cluster_ic_radio",         // medya kutusu radyo
            "cluster_ic_door_ajar",     // kapı/bagaj açık
        )
        private const val ADAS = 0
        private const val HEADLAMP_A = 1
        private const val HEADLAMP_B = 2
        private const val AUTOHOLD = 3
        private const val PBRAKE = 4
        private const val CAR_LANE = 5
        private const val STEER = 6
        private const val LANE = 7
        private const val BELT = 8
        private const val FUEL = 9
        private const val TEMP = 10
        private const val ODO = 11
        private const val RADIO = 12
        private const val DOOR_AJAR = 13
    }
}
