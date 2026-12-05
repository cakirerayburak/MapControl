package com.mapcontrol.sim

import android.app.ActivityOptions
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.mapcontrol.util.SimMode

/**
 * Simülatörde gösterge etkinliğinin ayakta kalması (yalnız debug).
 *
 * Uygulama yeniden kurulunca ya da süreci kapanınca `ClusterSimActivity` sistem tarafından kaldırılır ("app died").
 * Launcher HOME olduğu için kendi geri gelir; gösterge ekranı ise boş kalıyordu ve komutlar "etkinlik kapalı"
 * diye kayboluyordu. [SimProcessHook] süreç her kalkışta (sim açık ve gösterge ekranı belirtilmişse) etkinliği o
 * ekranda geri başlatır; [SimControlReceiver] etkinlik yokken gelen komutlarda aynı yolu kullanır.
 * Ekran kimliği hiçbir zaman sabit değildir: [SimMode.clusterDisplayId] (boşsa hiçbir ekrana yönlendirme yapılmaz).
 */
internal object SimRestore {
    private const val TAG = "SimRestore"
    private val main = Handler(Looper.getMainLooper())

    /** Süreç başlangıcı: etkinlik kendini kaydetmediyse birkaç kez dener (arka plandan başlatma ilk denemede reddedilebilir). */
    fun onProcessStart(context: Context) {
        val id = SimMode.clusterDisplayId()
        if (id == SimMode.NO_DISPLAY) return
        val app = context.applicationContext
        for (delay in longArrayOf(600, 2_000, 5_000)) {
            main.postDelayed({ if (!SimControlReceiver.isActivityRunning()) start(app, id) }, delay)
        }
    }

    /** Gösterge etkinliğini [displayId] ekranında başlatır (zaten çalışıyorsa öne getirir). */
    fun start(context: Context, displayId: Int = SimMode.clusterDisplayId()): Boolean {
        if (displayId == SimMode.NO_DISPLAY) {
            Log.w(TAG, "Gösterge ekranı ayarlanmamış (debug.mapcontrol.cluster_display); etkinlik başlatılmadı")
            return false
        }
        return try {
            val intent = Intent(context, ClusterSimActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
            context.startActivity(intent, options.toBundle())
            Log.i(TAG, "Gösterge etkinliği başlatıldı (displayId=$displayId)")
            true
        } catch (e: Exception) {
            Log.w(TAG, "Gösterge etkinliği başlatılamadı: ${e.message}")
            false
        }
    }
}

/**
 * Süreç başlangıcı kancası: ContentProvider'lar `Application.onCreate`'ten önce oluşturulur. Veri taşımaz;
 * sim kapalıysa (araçta release derlemesi) hiçbir şey yapmaz.
 */
class SimProcessHook : ContentProvider() {
    override fun onCreate(): Boolean {
        if (SimMode.ENABLED) SimRestore.onProcessStart(requireContext())
        return false
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
