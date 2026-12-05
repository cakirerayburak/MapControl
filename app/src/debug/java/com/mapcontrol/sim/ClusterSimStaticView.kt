package com.mapcontrol.sim

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/**
 * Gösterge arka planı (DESIGN.md §2-§4): ilk çizimde bir kez [Picture] içine kaydedilir, sonrasında
 * asla invalidate edilmez. Taban lacivert gradyanları, gökyüzü kubbesi, vites yuvası dili, alt bar
 * gövdesi + orta raf ve araç-altı sahne parlaması. Ufuk yayı + parlamaları (yalnız ASSIST) ve medya
 * kutusu (medya varsa) duruma bağlı olduğu için dinamik katmanda ([ClusterSimView]) çizilir.
 */
class ClusterSimStaticView(context: Context) : View(context) {

    private var picture: Picture? = null

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = android.graphics.Path()
    private val edgePath = android.graphics.Path()

    override fun onDraw(canvas: Canvas) {
        val pic = picture ?: buildPicture(width, height).also { picture = it }
        canvas.drawColor(ClusterSimArt.NAVY_TOP)
        canvas.drawPicture(pic)
    }

    private fun buildPicture(w: Int, h: Int): Picture {
        val pic = Picture()
        val c = pic.beginRecording(w, h)
        val s = minOf(w / ClusterSimArt.W, h / ClusterSimArt.H)
        c.translate((w - ClusterSimArt.W * s) / 2f, (h - ClusterSimArt.H * s) / 2f)
        c.scale(s, s)
        drawBase(c)
        drawDome(c)
        drawCeilingGlow(c)
        drawShelfGlow(c)
        drawRecess(c)
        drawBottomBar(c)
        pic.endRecording()
        return pic
    }

    /** Taban lacivert dikey gradyan; sağda koyu, köşelerde daha koyu leke. */
    private fun drawBase(c: Canvas) {
        p.shader = LinearGradient(0f, 0f, 0f, ClusterSimArt.H,
            intArrayOf(ClusterSimArt.NAVY_TOP, ClusterSimArt.NAVY_MID, ClusterSimArt.NAVY_LOW),
            floatArrayOf(0f, 200f / 720f, 600f / 720f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, ClusterSimArt.W, ClusterSimArt.H, p)

        // Sağ kenar koyulaşması (#091B38) — referansta 1050'den itibaren söner, 1500'de %35, uçta tam.
        p.shader = LinearGradient(1050f, 0f, ClusterSimArt.W, 0f,
            intArrayOf(ClusterSimArt.NAVY_RIGHT and 0x00FFFFFF, 0x551E3452.toInt(), ClusterSimArt.NAVY_RIGHT),
            floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(1050f, 0f, ClusterSimArt.W, ClusterSimArt.H, p)

        // Köşe vinyetleri (#0B1424): yalnız köşelere yakın, küçük yarıçap.
        cornerVignette(c, 0f, 0f)
        cornerVignette(c, ClusterSimArt.W, 0f)
        cornerVignette(c, 0f, ClusterSimArt.H)
        cornerVignette(c, ClusterSimArt.W, ClusterSimArt.H)
        p.shader = null
    }

    private fun cornerVignette(c: Canvas, cx: Float, cy: Float) {
        val tint = ClusterSimArt.NAVY_CORNER and 0x00FFFFFF
        p.shader = RadialGradient(cx, cy, 380f, tint or 0x55000000, tint, Shader.TileMode.CLAMP)
        if (cx == 0f && cy == 0f) c.drawRect(0f, 0f, 380f, 380f, p)
        else if (cx > 0f && cy == 0f) c.drawRect(cx - 380f, 0f, cx, 380f, p)
        else if (cx == 0f) c.drawRect(0f, cy - 380f, 380f, cy, p)
        else c.drawRect(cx - 380f, cy - 380f, cx, cy, p)
    }

    /** Gökyüzü kubbesi: merkezde (960) en açık #314B77, kenara #233E6A sönümlü elips. */
    private fun drawDome(c: Canvas) {
        c.save()
        c.translate(960f, 235f)
        c.scale(1f, 0.30f)
        p.shader = RadialGradient(0f, 0f, 820f,
            intArrayOf(ClusterSimArt.DOME_HI, ClusterSimArt.DOME_LO, ClusterSimArt.DOME_LO and 0x00FFFFFF),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(0f, 0f, 820f, p)
        c.restore()
        p.shader = null
    }

    /** Tavan ışıması: vites yuvası arkasında geniş yumuşak parlama (referans y=0-60 ölçümünden). */
    private fun drawCeilingGlow(c: Canvas) {
        c.save()
        c.translate(860f, -60f)
        c.scale(1f, 0.45f)
        c.drawCircle(0f, 0f, 460f, ClusterSimArt.Paints.ceilingGlow)
        c.restore()
    }

    /** Orta rafın üstündeki araç-altı sahne parlaması: aracın altında eliptik parlak alan (#28497C). */
    private fun drawShelfGlow(c: Canvas) {
        c.save()
        c.translate(960f, 700f)
        c.scale(1f, 0.30f)
        val tint = ClusterSimArt.SHELF_GLOW and 0x00FFFFFF
        p.shader = RadialGradient(0f, 0f, 430f,
            intArrayOf(tint or 0xB8000000.toInt(), tint or 0x8C000000.toInt(), tint),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(0f, 0f, 430f, p)
        c.restore()
        p.shader = null
    }

    /** Vites yuvası dili: dikey gradyan, sağ üçte bir iç gölge, sol kenar ve alt kenar parlak çizgi, alt gölge. */
    private fun drawRecess(c: Canvas) {
        ClusterSimArt.recessPath(path)
        p.style = Paint.Style.FILL
        p.alpha = 255
        p.shader = LinearGradient(0f, 0f, 0f, ClusterSimArt.RECESS_BOT_Y,
            ClusterSimArt.RECESS_TOP, ClusterSimArt.RECESS_BOTTOM, Shader.TileMode.CLAMP)
        c.drawPath(path, p)

        // Sağ üçte bir iç gölge (#526A90 → #3A4C6A).
        val save = c.save()
        c.clipPath(path)
        p.shader = LinearGradient(980f, 0f, 1104f, 0f,
            ClusterSimArt.RECESS_SHADOW_A and 0x00FFFFFF, ClusterSimArt.RECESS_SHADOW_B, Shader.TileMode.CLAMP)
        c.drawRect(980f, 0f, 1104f, ClusterSimArt.RECESS_BOT_Y, p)
        c.restoreToCount(save)

        // Alt kenarın altına düşen gölge (#2D4265).
        rect.set(852f, ClusterSimArt.RECESS_BOT_Y, 1068f, ClusterSimArt.RECESS_BOT_Y + 16f)
        p.shader = LinearGradient(0f, ClusterSimArt.RECESS_BOT_Y, 0f, ClusterSimArt.RECESS_BOT_Y + 16f,
            ClusterSimArt.RECESS_UNDER, ClusterSimArt.RECESS_UNDER and 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawRect(rect, p)

        // Sol kenar parlak çizgi (referansta yumuşak: hafif alfa).
        ClusterSimArt.recessLeftEdge(edgePath)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2f
        p.color = ClusterSimArt.RECESS_EDGE
        p.alpha = 110
        c.drawPath(edgePath, p)

        // Alt kenar parlak çizgi.
        c.drawLine(ClusterSimArt.RECESS_BOT_L, ClusterSimArt.RECESS_BOT_Y, ClusterSimArt.RECESS_BOT_R, ClusterSimArt.RECESS_BOT_Y, p)
        p.style = Paint.Style.FILL
        p.alpha = 255
    }

    /** Alt bar: tek parça gövde + üst kenarda gölge/parlak çizgi + orta raf dudağı. */
    private fun drawBottomBar(c: Canvas) {
        // Üst kenarın üstüne düşen koyu gölge (%45).
        ClusterSimArt.barTopEdge(edgePath)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 7f
        p.color = ClusterSimArt.BAR_EDGE_SHADOW
        p.alpha = 115
        c.save()
        c.translate(0f, -2f)
        c.drawPath(edgePath, p)
        c.restore()

        // Gövde: üst #7E99C4 → %60 #6F88BC → alt #4F6CA4 + soldan sağa sim parlaması.
        ClusterSimArt.bottomBarPath(path)
        p.style = Paint.Style.FILL
        p.alpha = 255
        p.shader = LinearGradient(0f, 659f, 0f, 720f,
            intArrayOf(ClusterSimArt.BAR_TOP, ClusterSimArt.BAR_MID, ClusterSimArt.BAR_BOTTOM),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(path, p)
        c.drawPath(path, ClusterSimArt.Paints.barSheen)
        c.drawPath(path, ClusterSimArt.Paints.barBottomFade)
        p.shader = null

        // Üst kenar parlak çizgi: sol segment parlak (#DCE8FA @%59), sağ segment sönük (@%35).
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2.5f
        p.color = ClusterSimArt.BAR_EDGE_BRIGHT
        p.alpha = 90
        c.drawPath(edgePath, p)
        ClusterSimArt.barTopEdgeLeft(edgePath)
        p.alpha = 150
        c.drawPath(edgePath, p)
        p.style = Paint.Style.FILL
        p.alpha = 255

        // Orta raf: parlak dudak (#7A9FDA) y≈689-699, altı mostly koyu, sağ uçta açılan gradyan (referans ölçümü).
        p.color = ClusterSimArt.SHELF_LIP
        c.drawRect(704f, 689f, 1237f, 699f, p)
        p.shader = LinearGradient(704f, 0f, 1237f, 0f,
            intArrayOf(0xFF101A2B.toInt(), 0xFF101A2B.toInt(), 0xFF2E3E60.toInt()),
            floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(704f, 699f, 1237f, 720f, p)
        p.shader = null
    }
}
