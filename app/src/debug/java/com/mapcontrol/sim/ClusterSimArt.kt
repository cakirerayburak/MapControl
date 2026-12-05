package com.mapcontrol.sim

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.content.res.ResourcesCompat

/**
 * Gösterge geometri sabitleri, renk sabitleri (DESIGN.md §3-§4), yol oluşturucular ve ortak Paint önbelleği.
 * Tüm koordinatlar 1920×720 tasarım tuvali pikselidir; görünümler canvas ölçeğiyle (s = min(w/1920, h/720)) uygular.
 */
object ClusterSimArt {

    const val W = 1920f
    const val H = 720f

    // --- renkler (§3) ---
    const val NAVY_TOP = 0xFF0F2138.toInt()
    const val NAVY_MID = 0xFF12284A.toInt()
    const val NAVY_LOW = 0xFF112C57.toInt()
    const val NAVY_RIGHT = 0xFF091B38.toInt()
    const val NAVY_CORNER = 0xFF0B1424.toInt()
    const val DOME_HI = 0xFF314B77.toInt()
    const val DOME_LO = 0xFF233E6A.toInt()
    const val HORIZON_HI = 0xFF8FB4E6.toInt()
    const val HORIZON_FADE = 0xFF1F4175.toInt()
    const val GLOW_UNDER = 0xFF2B5A9B.toInt()
    const val GLOW_UNDER_EDGE = 0xFF0F315B.toInt()
    const val RECESS_TOP = 0xFF566A87.toInt()
    const val RECESS_BOTTOM = 0xFF8B9FC2.toInt()
    const val RECESS_SHADOW_A = 0xFF526A90.toInt()
    const val RECESS_SHADOW_B = 0xFF3A4C6A.toInt()
    const val RECESS_UNDER = 0xFF2D4265.toInt()
    const val RECESS_EDGE = 0xFFB9C6DE.toInt()
    const val BAR_TOP = 0xFF7E99C4.toInt()
    const val BAR_MID = 0xFF6F88BC.toInt()
    const val BAR_BOTTOM = 0xFF4F6CA4.toInt()
    const val BAR_EDGE_BRIGHT = 0xFFDCE8FA.toInt()
    const val BAR_EDGE_SHADOW = 0xFF0A1730.toInt()
    const val SHELF_LIP = 0xFF7A9FDA.toInt()
    const val SHELF_DARK = 0xFF1A1C2A.toInt()
    const val SHELF_GLOW = 0xFF28497C.toInt()
    const val MEDIA_TOP = 0xFF99A7D0.toInt()
    const val MEDIA_BOTTOM = 0xFF1E3F6B.toInt()
    const val MEDIA_ART_TOP = 0xFF727AB1.toInt()
    const val MEDIA_ART_BLUE = 0xFF5A78F5.toInt()
    const val TEXT = 0xFFFFFFFF.toInt()
    const val CYAN = 0xFF8EEBFB.toInt()
    const val ECO_GREEN = 0xFF2ECC40.toInt()
    const val SPORT_ORANGE = 0xFFFF7A1A.toInt() // SPORT etiketi: referansta yok → varsayım (raporlanacak)
    const val ICON_GREEN = 0xFF00DD22.toInt()
    const val RED = 0xFFF0323F.toInt()
    const val SIGN_RED = 0xFFE0252A.toInt()
    const val FUEL_FILL_A = 0xFFB5F2FA.toInt()
    const val FUEL_FILL_B = 0xFF2FB9E8.toInt()
    const val FUEL_TRACK_A = 0xFFDDE6FF.toInt()
    const val FUEL_TRACK_B = 0xFF9FB3E6.toInt()
    const val COOLANT_FILL = 0xFFD6ECFF.toInt()
    const val AMBER = 0xFFFFB020.toInt()

    // --- yerleşim (§4) — üst şerit (saat/sıcaklık ölçüleri referans karelerinden) ---
    const val ADAS_X = 118f; const val ADAS_Y = 92f; const val ADAS_W = 46f; const val ADAS_H = 40f
    const val LAMP_X = 518f; const val LAMP_Y = 36f; const val LAMP_W = 64f; const val LAMP_H = 34f
    const val CLOCK_X = 699f; const val CLOCK_BASE = 70f; const val CLOCK_SIZE = 46f
    const val GEAR_CX = 976f; const val GEAR_BASE = 76f; const val GEAR_SIZE = 48f
    const val TEMP_X = 1152f; const val TEMP_BASE = 76f; const val TEMP_SIZE = 36f
    const val AHOLD_X = 1392f; const val AHOLD_Y = 108f; const val AHOLD_W = 54f; const val AHOLD_H = 40f
    const val PBRAKE_X = 1520f; const val PBRAKE_Y = 48f; const val PBRAKE_W = 56f; const val PBRAKE_H = 40f

    // --- sol blok ---
    const val SPEED_ZERO_X = 238f; const val SPEED_ZERO_Y = 251f; const val SPEED_ZERO_W = 107f; const val SPEED_ZERO_H = 108f
    const val SPEED_CX = 291f; const val SPEED_DIGIT_H = 114f
    const val UNIT_CX = 292f; const val UNIT_BASE = 414f; const val UNIT_SIZE = 28f
    const val RPM_RIGHT = 236f; const val RPM_BASE = 502f; const val RPM_SIZE = 48f
    const val RPM_UNIT_X = 262f; const val RPM_UNIT_BASE = 497f; const val RPM_UNIT_SIZE = 34f
    const val MODE_CX = 294f; const val MODE_BASE = 552f; const val MODE_SIZE = 34f
    const val LANEI_X = 170f; const val LANEI_Y = 612f; const val LANEI_W = 62f; const val LANEI_H = 40f
    const val BELT_X = 248f; const val BELT_Y = 606f; const val BELT_W = 40f; const val BELT_H = 46f
    const val GREEN_X = 310f; const val GREEN_Y = 604f; const val GREEN_W = 40f; const val GREEN_H = 46f
    const val GREEN_TXT_X = 354f; const val GREEN_TXT_Y = 618f

    // --- orta blok (araç bitmap'leri ClusterSimCarView'da) ---
    // Araç yerleşimi (kullanıcının kendi paketi: pearl_white_black): dört ayar sayısı tek yerde.
    // En/boy oranı WebPCarArt.draw içinde korunur; W değerleri bilgi amaçlı (fit sonrası fiilî genişlik).
    const val CAR_PARKED_H = 290f; const val CAR_PARKED_BOTTOM = 590f; const val CAR_PARKED_W = 553f
    const val CAR_DRIVING_H = 270f; const val CAR_DRIVING_BOTTOM = 645f; const val CAR_DRIVING_W = 325f

    const val CARLANE_X = 494f; const val CARLANE_Y = 326f; const val CARLANE_W = 42f; const val CARLANE_H = 36f
    const val STEER_X = 558f; const val STEER_Y = 320f; const val STEER_W = 46f; const val STEER_H = 46f
    const val SIGN_CX = 780f; const val SIGN_CY = 270f; const val SIGN_R = 28f; const val SIGN_RING = 5f; const val SIGN_TXT = 30f
    const val ARC_X0 = 640f; const val ARC_Y0 = 274f; const val ARC_X1 = 960f; const val ARC_Y1 = 262f; const val ARC_X2 = 1330f; const val ARC_Y2 = 288f
    const val DOOR_X = 630f; const val DOOR_Y = 155f; const val DOOR_W = 36f; const val DOOR_H = 55f

    // --- sağ blok (sütun konumları referans ölçümünden: değerler solda x=1580 hizalı) ---
    const val TITLE_X = 1428f; const val TITLE_BASE = 210f; const val TITLE_SIZE = 36f
    const val ROW_LBL_X = 1430f; const val ROW_VAL_X = 1580f; const val ROW_UNIT_X = 1698f
    const val ROW_SIZE_LBL = 25f; const val ROW_SIZE_VAL = 38f; const val ROW_SIZE_UNIT = 28f
    /** Değer satırı tabanları; etiket -7, birim -3 ofsetli (referans ölçümü). */
    val ROW_BASES = floatArrayOf(298f, 352f, 406f, 465f)
    const val ROW_LABEL_OFFSET = 7f
    const val ROW_UNIT_OFFSET = 3f
    const val ROW4_H_X = 1648f; const val ROW4_MIN_X = 1688f; const val ROW4_MINUNIT_X = 1748f
    const val MEDIA_X = 1461f; const val MEDIA_Y = 492f; const val MEDIA_W = 278f; const val MEDIA_H = 104f; const val MEDIA_R = 13f
    const val MCIRCLE_CX = 1506f; const val MCIRCLE_CY = 545f; const val MCIRCLE_R = 27f
    const val MTXT_X = 1565f; const val MTXT_BASE = 556f; const val MTXT_SIZE = 30f
    const val MDASH_X = 1712f; const val MDASH_BASE = 542f

    // --- alt bar (§4) ---
    const val RANGE_X = 112f; const val RANGE_BASE = 704f; const val RANGE_SIZE = 28f
    const val FUELI_X = 288f; const val FUELI_Y = 676f; const val FUELI_W = 34f; const val FUELI_H = 30f
    const val E_X = 352f; const val F_X = 552f; const val E_BASE = 702f; const val EF_SIZE = 24f
    const val FUEL_G_X = 382f; const val FUEL_G_Y = 680f; const val FUEL_G_W = 140f; const val FUEL_G_H = 20f
    const val C_X = 1352f; const val H_X = 1582f
    const val TEMP_G_X = 1380f; const val TEMP_G_Y = 682f; const val TEMP_G_W = 150f; const val TEMP_G_H = 20f
    const val TEMPI_X = 1628f; const val TEMPI_Y = 680f; const val TEMPI_W = 28f; const val TEMPI_H = 24f
    const val ODOI_X = 1676f; const val ODOI_Y = 682f; const val ODOI_W = 30f; const val ODOI_H = 20f
    const val ODO_X = 1722f; const val ODO_BASE = 712f; const val ODO_SIZE = 30f
    const val GAUGE_SKEW = 6f; const val GAUGE_R = 4f
    const val FUEL_REF_FILL = 0.75f; const val COOLANT_REF_FILL = 0.08f

    // --- ivme/recess ---
    const val RECESS_TOP_L = 816f; const val RECESS_TOP_R = 1104f
    const val RECESS_BOT_L = 860f; const val RECESS_BOT_R = 1060f; const val RECESS_BOT_Y = 92f

    /** Vites yuvası "dili": sığ dalga; kenarlar yumuşak S ile alta iner (referans karesi gibi). */
    fun recessPath(out: Path) {
        out.reset()
        out.moveTo(RECESS_TOP_L, 0f)
        out.lineTo(RECESS_TOP_R, 0f)
        out.cubicTo(1094f, 24f, 1072f, 56f, RECESS_BOT_R, RECESS_BOT_Y)
        out.lineTo(RECESS_BOT_L, RECESS_BOT_Y)
        out.cubicTo(848f, 56f, 826f, 24f, RECESS_TOP_L, 0f)
        out.close()
    }

    /** Vites yuvasının sol kenarı (parlak çizgi izlenir). */
    fun recessLeftEdge(out: Path) {
        out.reset()
        out.moveTo(RECESS_TOP_L, 0f)
        out.cubicTo(826f, 24f, 848f, 56f, RECESS_BOT_L, RECESS_BOT_Y)
    }

    /** Alt barın üst kenarı (parlak çizgi + gölge). */
    fun barTopEdge(out: Path) {
        out.reset()
        out.moveTo(100f, 659f)
        out.lineTo(636f, 659f)
        out.cubicTo(668f, 659f, 672f, 687f, 704f, 687f)
        out.lineTo(1237f, 691f)
        out.cubicTo(1272f, 691f, 1276f, 664f, 1305f, 664f)
        out.lineTo(1825f, 668f)
    }

    /** Üst kenarın sol yarısı: referansta parlak olan bölüm (sağ segment daha sönük). */
    fun barTopEdgeLeft(out: Path) {
        out.reset()
        out.moveTo(100f, 659f)
        out.lineTo(636f, 659f)
        out.cubicTo(668f, 659f, 672f, 687f, 704f, 687f)
        out.lineTo(1237f, 691f)
    }

    /** Alt bar gövdesi: tek parça, orta raf alçak (§4). */
    fun bottomBarPath(out: Path) {
        out.reset()
        out.moveTo(15f, 720f)
        out.lineTo(100f, 659f)
        out.lineTo(636f, 659f)
        out.cubicTo(668f, 659f, 672f, 687f, 704f, 687f)
        out.lineTo(1237f, 691f)
        out.cubicTo(1272f, 691f, 1276f, 664f, 1305f, 664f)
        out.lineTo(1825f, 668f)
        out.lineTo(1890f, 720f)
        out.close()
    }

    /** Ufuk yayı: referansta neredeyse yatay — (640,274) → kontrol (980,270) → (1330,288). */
    fun arcPath(out: Path) {
        out.reset()
        out.moveTo(ARC_X0, ARC_Y0)
        out.quadTo(980f, 270f, ARC_X2, ARC_Y2)
    }

    /** Referans "0": yuvarlatılmış kare halka (dış 107×108, r34; çizgi 20 → iç pay 20, r15). */
    fun zeroPath(out: Path) {
        out.reset()
        out.fillType = Path.FillType.EVEN_ODD
        val outerR = 34f
        val inset = 20f
        val innerR = 15f
        out.addRoundRect(0f, 0f, SPEED_ZERO_W, SPEED_ZERO_H, outerR, outerR, Path.Direction.CW)
        out.addRoundRect(inset, inset, SPEED_ZERO_W - inset, SPEED_ZERO_H - inset, innerR, innerR, Path.Direction.CW)
    }

    /** Paralelkenar gösterge (üst kenar sağa 6 px kaymış). */
    fun gaugePath(out: Path, x: Float, y: Float, w: Float, h: Float) {
        out.reset()
        out.moveTo(x + GAUGE_SKEW, y)
        out.lineTo(x + w + GAUGE_SKEW, y)
        out.lineTo(x + w, y + h)
        out.lineTo(x, y + h)
        out.close()
    }

    /** Ortak Paint kataloğu: ilk erişimde kurulur, sonrasında hiçbir şey tahsis etmez. */
    object Paints {
        private var ready = false

        lateinit var clock: Paint
        lateinit var gear: Paint
        lateinit var temp: Paint
        lateinit var unit: Paint          // "km/h" 28 medium
        lateinit var rpm: Paint           // "0.7" 48 medium
        lateinit var rpmUnit: Paint       // 34 regular
        lateinit var mode: Paint          // 34 bold
        lateinit var greenDigit: Paint
        lateinit var greenUnit: Paint
        lateinit var title: Paint         // 34 bold 0.86
        lateinit var rowLabel: Paint      // 24 semibold 0.86
        lateinit var rowValue: Paint      // 37 regular, sola hizalı (değer sütunu x=1580)
        lateinit var rowValueLeft: Paint  // rowValue ile aynı ("Tarih" dakikası)
        lateinit var rowUnit: Paint       // 24 semibold 0.86
        lateinit var mediaText: Paint     // 30 bold
        lateinit var bottomBar: Paint     // 28 bold 0.86
        lateinit var efPaint: Paint       // 24 bold 0.86
        lateinit var signText: Paint      // 30 bold siyah
        lateinit var speedDigits: Paint   // manrope medium, ölçüde height-normalize edilir
        lateinit var whiteFill: Paint
        lateinit var glowFill: Paint
        lateinit var iconPaint: Paint
        lateinit var placeholder: Paint
        lateinit var underArcGlow: Paint
        lateinit var arcCore: Paint
        lateinit var arcGlowWide: Paint
        lateinit var arcGlowTight: Paint
        lateinit var ceilingGlow: Paint
        lateinit var barSheen: Paint
        lateinit var barBottomFade: Paint
        lateinit var odoText: Paint
        lateinit var mediaBg: Paint
        lateinit var mediaArtA: Paint
        lateinit var mediaArtB: Paint
        lateinit var signFill: Paint
        lateinit var signRing: Paint
        lateinit var gaugeFillFuel: Paint
        lateinit var gaugeFillCoolant: Paint
        lateinit var gaugeFillAmber: Paint
        lateinit var gaugeTrack: Paint
        lateinit var mediaCircle: Paint
        lateinit var zeroCore: Paint
        lateinit var zeroHalo: Paint
        lateinit var gearDigitTint: Paint

        val filterWhite: ColorFilter = android.graphics.PorterDuffColorFilter(TEXT, android.graphics.PorterDuff.Mode.SRC_ATOP)
        val filterGreen: ColorFilter = android.graphics.PorterDuffColorFilter(ICON_GREEN, android.graphics.PorterDuff.Mode.SRC_ATOP)
        val filterRed: ColorFilter = android.graphics.PorterDuffColorFilter(RED, android.graphics.PorterDuff.Mode.SRC_ATOP)
        val filterAmber: ColorFilter = android.graphics.PorterDuffColorFilter(AMBER, android.graphics.PorterDuff.Mode.SRC_ATOP)
        val filterDark: ColorFilter = android.graphics.PorterDuffColorFilter(NAVY_MID, android.graphics.PorterDuff.Mode.SRC_ATOP)

        /** Sağ blok dar etiket ölçekleri. */
        const val SQUEEZE = 0.86f

        fun ensure(context: Context) {
            if (ready) return
            ready = true
            val medium = ResourcesCompat.getFont(context, com.mapcontrol.R.font.manrope_medium)!!
            val regular = ResourcesCompat.getFont(context, com.mapcontrol.R.font.manrope_regular)!!
            val semibold = ResourcesCompat.getFont(context, com.mapcontrol.R.font.manrope_semibold)!!
            val bold = ResourcesCompat.getFont(context, com.mapcontrol.R.font.manrope_bold)!!

            fun text(size: Float, font: android.graphics.Typeface, squeeze: Boolean = false, tint: Int = TEXT): Paint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = font; textSize = size; color = tint
                    if (squeeze) textScaleX = SQUEEZE
                }

            clock = text(CLOCK_SIZE, semibold).apply { textScaleX = 0.74f }
            gear = text(GEAR_SIZE, medium).apply { textAlign = Paint.Align.CENTER }
            temp = text(TEMP_SIZE, semibold).apply { textScaleX = 0.80f }
            unit = text(UNIT_SIZE, medium, squeeze = true).apply { textAlign = Paint.Align.CENTER }
            rpm = text(RPM_SIZE, medium).apply { textAlign = Paint.Align.RIGHT }
            rpmUnit = text(RPM_UNIT_SIZE, regular)
            mode = text(MODE_SIZE, bold).apply { textAlign = Paint.Align.CENTER }
            greenDigit = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ICON_GREEN }
            greenUnit = text(15f, semibold, tint = ICON_GREEN)
            title = text(TITLE_SIZE, bold, squeeze = true)
            rowLabel = text(ROW_SIZE_LBL, semibold)
            rowValue = text(ROW_SIZE_VAL, regular)
            rowValueLeft = rowValue
            rowUnit = text(ROW_SIZE_UNIT, semibold)
            mediaText = text(MTXT_SIZE, bold)
            bottomBar = text(RANGE_SIZE, bold, squeeze = true)
            odoText = text(ODO_SIZE, bold, squeeze = true)
            efPaint = text(EF_SIZE, bold, squeeze = true)
            signText = text(SIGN_TXT, bold, tint = 0xFF111111.toInt()).apply { textAlign = Paint.Align.CENTER }

            // Hız rakamları: vuruş yüksekliği 114 px olacak şekilde ölçekle (referans bbox 236,248 110×114).
            speedDigits = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = medium; textSize = 100f; color = TEXT
            }
            val probe = android.graphics.Rect()
            speedDigits.getTextBounds("8", 0, 1, probe)
            speedDigits.textSize = 100f * SPEED_DIGIT_H / probe.height().toFloat()

            whiteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT }
            glowFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF.toInt() }
            iconPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            placeholder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 2f; color = 0x8CFFFFFF.toInt()
            }
            signFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT }
            signRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = SIGN_RING; color = SIGN_RED
            }
            gaugeFillFuel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(FUEL_G_X, 0f, FUEL_G_X + FUEL_G_W, 0f, FUEL_FILL_A, FUEL_FILL_B, Shader.TileMode.CLAMP)
            }
            gaugeFillCoolant = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(TEMP_G_X, 0f, TEMP_G_X + TEMP_G_W, 0f, COOLANT_FILL, FUEL_FILL_B, Shader.TileMode.CLAMP)
            }
            gaugeFillAmber = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AMBER }
            gaugeTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(FUEL_G_X, 0f, FUEL_G_X + FUEL_G_W, 0f, FUEL_TRACK_A, FUEL_TRACK_B, Shader.TileMode.CLAMP)
                alpha = 115
            }
            mediaCircle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT }
            zeroCore = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT }
            // "0" için yumuşak beyaz hale: radyal gradyan (çizimde merkeze taşınır).
            zeroHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(0f, 0f, 128f,
                    intArrayOf(0x5CFFFFFF, 0x28FFFFFF, 0x00FFFFFF),
                    floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
            }
            gearDigitTint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ICON_GREEN }

            // Yay altı parlama: (960,336) merkezli elips #2B5A9B → #0F315B; çizgiye sarılır (çizimde merkeze taşınır).
            underArcGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(0f, 0f, 480f,
                    intArrayOf(GLOW_UNDER, GLOW_UNDER_EDGE, GLOW_UNDER_EDGE and 0x00FFFFFF),
                    floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            }

            // Tavan parlaması: vites yuvasının arkasında yumuşak tavan ışıması (referans y0-60 ölçümü).
            ceilingGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(0f, 0f, 460f,
                    intArrayOf(0x4A9FB4D6.toInt(), 0x207E9CC8.toInt(), 0x007E9CC8.toInt()),
                    floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            }

            // Ufuk yayı: çekirdek + parlamalar; uçlarda (640–760 / 1230–1330) alfa sıfıra iner (§4 arc).
            val arcShader = LinearGradient(ARC_X0, 0f, ARC_X2, 0f,
                intArrayOf(0x001F4175, HORIZON_FADE, HORIZON_HI, HORIZON_HI, HORIZON_FADE, 0x001F4175),
                floatArrayOf(0f, (760f - ARC_X0) / (ARC_X2 - ARC_X0), 0.24f, 0.66f,
                    (1230f - ARC_X0) / (ARC_X2 - ARC_X0), 1f), Shader.TileMode.CLAMP)
            arcCore = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f; shader = arcShader }
            arcGlowTight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 12f; shader = arcShader; alpha = 200
            }
            arcGlowWide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 40f; shader = arcShader; alpha = 96
            }

            // Alt bar sim/kapak parlaması: solda güçlü beyaz süpürme, sağ uçta koyulaşma (referans ölçümleri).
            barSheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, ClusterSimArt.W, 0f,
                    intArrayOf(0x00000000, 0x55DDE8FA.toInt(), 0x8CDDE8FA.toInt(), 0x26DDE8FA.toInt(),
                        0x00000000, 0x0EDDE8FA.toInt(), 0x550A1730.toInt()),
                    floatArrayOf(0.03f, 0.11f, 0.17f, 0.27f, 0.40f, 0.78f, 0.97f), Shader.TileMode.CLAMP)
            }
            // Alt barın en alt şeridi: referansta koyu çerçeve gibi söner.
            barBottomFade = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 698f, 0f, 720f,
                    intArrayOf(0x000A1730, 0x8C0A1730.toInt()), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            }

            // Medya kutusu: üstten alta gradyan + sol tarafta mor/mavi sanat parıltısı (§4 media).
            mediaBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, MEDIA_Y, 0f, MEDIA_Y + MEDIA_H, MEDIA_TOP, MEDIA_BOTTOM, Shader.TileMode.CLAMP)
            }
            mediaArtA = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(1478f, 500f, 95f, MEDIA_ART_TOP, MEDIA_ART_TOP and 0x00FFFFFF, Shader.TileMode.CLAMP)
            }
            mediaArtB = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(1468f, 596f, 85f, MEDIA_ART_BLUE, MEDIA_ART_BLUE and 0x00FFFFFF, Shader.TileMode.CLAMP)
            }
        }
    }
}
