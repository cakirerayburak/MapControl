package com.mapcontrol.sim

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.animation.PathInterpolator

/**
 * Araç görünümü katmanı (DESIGN.md §4 carRear/carFront34 + §4b): geçiş animasyonunu (üç çeyrek ⇄ arka,
 * ~450 ms tek seferlik: eski araç 1.0 → 0.86 ölçek + alfa 1 → 0, yeni araç 0.86 → 1.0, FastOutSlowIn)
 * yönetir; çizimi [CarArt] arayüzüne devreder. Yalnız geçiş sırasında [postInvalidateOnAnimation]
 * çalışır; bitince ve [cancelAnimation] ile durur — bu görünüm dışındaki katmanlar geçişten hiç etkilenmez.
 *
 * Araç modelini değiştirmek için TEK NOKTA aşağıdaki `carArt` val'idir: ya drawable-nodpi altındaki
 * `cluster_sim_car_parked.webp` (964×506) / `cluster_sim_car_driving.webp` (960×797) dosyalarını değiştir
 * (varsayılan [WebPCarArt] bunları çizer; kullanıcının kendi paketi) ya da kendi [CarArt] uygulamanı
 * buraya bağla. Yerleşim sayıları [ClusterSimArt] içinde adlı sabittir. `onDraw` tahsis yapmaz.
 */
class ClusterSimCarView(context: Context) : View(context) {

    private val carArt: CarArt = WebPCarArt(context.resources)
    private val interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f) // FastOutSlowIn

    /** Tuval yerleşimleri: her iki görünüm merkez x=960'ta, alt kenar sabitte; en/boy fit draw'da korunur. */
    private val rearRect = RectF(
        960f - ClusterSimArt.CAR_DRIVING_W / 2f, ClusterSimArt.CAR_DRIVING_BOTTOM - ClusterSimArt.CAR_DRIVING_H,
        960f + ClusterSimArt.CAR_DRIVING_W / 2f, ClusterSimArt.CAR_DRIVING_BOTTOM)
    private val frontRect = RectF(
        960f - ClusterSimArt.CAR_PARKED_W / 2f, ClusterSimArt.CAR_PARKED_BOTTOM - ClusterSimArt.CAR_PARKED_H,
        960f + ClusterSimArt.CAR_PARKED_W / 2f, ClusterSimArt.CAR_PARKED_BOTTOM)

    // Park sahnesinin yumuşak ışık yıkaması (referans fotoğraf ölçümü): aracın solunda gri-mavi hâle
    // ve altında geniş parlak alan — araç bitmap'inin ARKASINDA, bu katmanda çizilir (tahsis yok).
    private val hazeLeft = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(740f, 400f, 440f,
            intArrayOf(0x6EA6B4CC.toInt(), 0x00A6B4CC.toInt()),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
    }
    private val hazeUnder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 430f,
            intArrayOf(0x5AB4C4DC.toInt(), 0x00B4C4DC.toInt()),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
    }

    private var mode = CentreView.ASSIST
    private var from = CentreView.ASSIST
    private var animStart = -1L

    /** Görünümü ayarlar; değişim varsa geçiş animasyonunu başlatır. */
    fun setMode(next: CentreView) {
        if (next == mode) return
        from = mode
        mode = next
        animStart = SystemClock.uptimeMillis()
        postInvalidateOnAnimation()
    }

    /** Geçişi iptal eder (onPause): son duruma atlar. */
    fun cancelAnimation() {
        if (animStart >= 0) {
            animStart = -1L
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width / ClusterSimArt.W, height / ClusterSimArt.H)
        if (s <= 0f) return
        canvas.save()
        canvas.translate((width - ClusterSimArt.W * s) / 2f, (height - ClusterSimArt.H * s) / 2f)
        canvas.scale(s, s)
        if (animStart >= 0L) {
            val t = ((SystemClock.uptimeMillis() - animStart) / DURATION_MS).coerceIn(0f, 1f)
            val f = interpolator.getInterpolation(t)
            drawCar(canvas, from, 1f - SHRINK * f, 1f - f)
            drawCar(canvas, mode, (1f - SHRINK) + SHRINK * f, f)
            if (t < 1f) postInvalidateOnAnimation() else animStart = -1L
        } else {
            drawCar(canvas, mode, 1f, 1f)
        }
        canvas.restore()
    }

    /** Tek araç görünümünü [CarArt] ile çizer (ölçek/alfa geçişte değişir). Parkta arka plan yıkaması önce. */
    private fun drawCar(c: Canvas, m: CentreView, scale: Float, alpha: Float) {
        val driving = m == CentreView.ASSIST
        val rect = if (driving) rearRect else frontRect
        if (!driving && alpha > 0f) {
            val a = (alpha * 255f).toInt().coerceIn(0, 255)
            hazeLeft.alpha = a
            hazeUnder.alpha = a
            c.save()
            c.translate(rect.centerX(), rect.centerY() + 160f)
            c.scale(1f, 0.35f)
            c.drawCircle(0f, 0f, 430f, hazeUnder)
            c.restore()
            c.drawCircle(740f, 400f, 400f, hazeLeft)
        }
        carArt.draw(c, if (driving) CarViewKind.DRIVING else CarViewKind.PARKED, rect, alpha, scale)
    }

    private companion object {
        const val DURATION_MS = 450f
        const val SHRINK = 0.14f
    }
}
