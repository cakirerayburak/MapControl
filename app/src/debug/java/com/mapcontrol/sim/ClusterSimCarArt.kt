package com.mapcontrol.sim

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

/** Araç görünümü türü: park (üç çeyrek) / sürüş (arka). */
enum class CarViewKind { PARKED, DRIVING }

/**
 * Araç çiziminin tek değiştirme noktası (kullanıcı kararı #4): park/sürüş aracını verilen dikdörtgene,
 * ölçek ve opaklıkla çizer. Model: kullanıcının own paketinden iki şeffaf WebP —
 * `drawable-nodpi/cluster_sim_car_parked.webp` (964×506, üç çeyrek ön-sol) ve
 * `cluster_sim_car_driving.webp` (960×797, arkadan). Değiştirmek için dosyaları yenile ya da [CarArt] uygula.
 */
interface CarArt {
    fun draw(canvas: Canvas, view: CarViewKind, rect: RectF, alpha: Float, scale: Float)
}

/** Varsayılan uygulama: kullanıcının araç paketindeki iki WebP'i bir kez decode eder, sonra yalnız çizer. */
class WebPCarArt(resources: Resources) : CarArt {

    private val parked: Bitmap =
        BitmapFactory.decodeResource(resources, com.mapcontrol.R.drawable.cluster_sim_car_parked)
    private val driving: Bitmap =
        BitmapFactory.decodeResource(resources, com.mapcontrol.R.drawable.cluster_sim_car_driving)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /** Yeniden hesaplanan sığdırma dikdörtgeni (draw içinde tahsis yok; tek örnek alan yeniden kullanılır). */
    private val fit = RectF()

    override fun draw(canvas: Canvas, view: CarViewKind, rect: RectF, alpha: Float, scale: Float) {
        if (alpha <= 0f) return
        val bmp = if (view == CarViewKind.DRIVING) driving else parked
        canvas.save()
        canvas.translate(rect.centerX(), rect.centerY())
        canvas.scale(scale, scale)
        canvas.translate(-rect.centerX(), -rect.centerY())
        paint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        // En/boy oranını koru: bitmap'i yerleşim dikdörtgenine SIĞDIR (ortala), germe yok.
        // Bugünkü iki bitmap yerleşim dikdörtgeniyle aynı oranda olduğundan çıktı değişmez;
        // gelecekte farklı oranlı bir model görseli bozulmadan yerleşir.
        val s = minOf(rect.width() / bmp.width, rect.height() / bmp.height)
        val w = bmp.width * s
        val h = bmp.height * s
        val cx = rect.centerX()
        val cy = rect.centerY()
        fit.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        canvas.drawBitmap(bmp, null, fit, paint)
        paint.alpha = 255
        canvas.restore()
    }
}
