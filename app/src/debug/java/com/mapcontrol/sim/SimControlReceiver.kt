package com.mapcontrol.sim

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.mapcontrol.BuildConfig
import com.mapcontrol.service.MapControlService
import com.mapcontrol.util.SimMode
import java.lang.ref.WeakReference

/**
 * Sim kontrol yayın alıcısı (yalnız debug, manifestte kayıtlı):
 * ```
 * am broadcast -a com.mapcontrol.sim.SCENARIO --es name parked|assist|drive|door|lowfuel
 * am broadcast -a com.mapcontrol.sim.STATE [--es gear D] [--ei speed_limit 50 | --es speed_limit none]
 *     [--ez parking_brake true|false] [--ez auto_hold ...] [--es headlamps off|low|low_auto]
 *     [--es clock HH:mm|live] [--es media "<başlık>"] [--es doors lf,rf,lr,rr,trunk|none] [--ez reset true]
 * am broadcast -a com.mapcontrol.sim.CAPTURE
 * ```
 * Etkinlik çalışıyorsa değişiklikler ana iş parçacığında uygulanır; çalışmıyorsa senaryo saklanır ve
 * bir sonraki açılışta kullanılır (intent ekstra adları saf ayrıştırıcı [ClusterSimControl]'de).
 */
class SimControlReceiver : BroadcastReceiver() {

    private object Bus {
        val main = Handler(Looper.getMainLooper())
        @Volatile var activity: WeakReference<ClusterSimActivity>? = null
        @Volatile var pendingScenario: SimScenario? = null
    }

    override fun onReceive(context: Context, intent: Intent) {
        // Yalnız sim açıkken tepki verir: alıcı dışarıdan çağrılabilir (exported). Araçta debug derlemede
        // (özellik ayarlanmamış) hiçbir yayın — NAV dahil, yansıtmayı değiştiren üretim düğmesi — hiçbir şey yapmaz.
        if (!(BuildConfig.DEBUG && SimMode.ENABLED)) {
            Log.w(TAG, "${intent.action} yoksayıldı: sim modu kapalı")
            return
        }
        when (intent.action) {
            ClusterSimControl.ACTION_SCENARIO -> {
                val scenario = ClusterSimControl.scenarioFrom(intent.getStringExtra(ClusterSimControl.EXTRA_NAME))
                if (scenario == null) {
                    Log.w(TAG, "SCENARIO: bilinmeyen ad: ${intent.getStringExtra(ClusterSimControl.EXTRA_NAME)}")
                    return
                }
                val activity = Bus.activity?.get()
                if (activity != null && !activity.isFinishing) {
                    Bus.main.post { activity.applyScenario(scenario) }
                    Log.i(TAG, "SCENARIO -> $scenario")
                } else {
                    // Süreç kapanmıştır (yeniden kurulum): etkinliği geri başlat, senaryo açılışta tüketilir.
                    SimRestore.start(context)
                    Bus.pendingScenario = scenario
                    Log.i(TAG, "SCENARIO saklandı, etkinlik yeniden başlatılıyor: $scenario")
                }
            }
            ClusterSimControl.ACTION_STATE -> {
                val inputs = ClusterSimControl.stateFrom(flatten(intent.extras))
                val activity = Bus.activity?.get()
                if (activity != null && !activity.isFinishing) {
                    Bus.main.post { activity.applyInputs(inputs) }
                    Log.i(TAG, "STATE uygulandı")
                } else {
                    Log.w(TAG, "STATE: etkinlik çalışmıyor; önce ClusterSimActivity'yi başlatın")
                }
            }
            ClusterSimControl.ACTION_CAPTURE -> {
                val activity = Bus.activity?.get()
                if (activity != null && !activity.isFinishing) {
                    Bus.main.post { activity.capture() }
                } else {
                    SimRestore.start(context)
                    Log.w(TAG, "CAPTURE: etkinlik çalışmıyordu, yeniden başlatıldı; yakalamayı bir kez daha isteyin")
                }
            }
            ClusterSimControl.ACTION_NAV -> {
                // Yansıtma on/off: üretim yolunun AYNI düğmesi (MapControlService BENCH eylemi →
                // ClusterDisplayManager). Kendi servisimiz olduğu için başlatma aynı kullanıcıda kalır;
                // shell'in run-as yolu (kullanıcı 0 kimliği) kullanıcı 10'daki süreçte
                // INTERACT_ACROSS_USERS_FULL ile engellenir.
                val on = ClusterSimControl.navFrom(intent.getStringExtra(ClusterSimControl.EXTRA_NAV))
                if (on == null) {
                    Log.w(TAG, "NAV: bilinmeyen değer: ${intent.getStringExtra(ClusterSimControl.EXTRA_NAV)}")
                    return
                }
                val action = if (on) BENCH_OPEN_CLUSTER else BENCH_CLOSE_CLUSTER
                context.startForegroundService(Intent(context, MapControlService::class.java).setAction(action))
                Log.i(TAG, "NAV -> $action")
                if (!on) {
                    // Kapatma dizisi (splash gizleme ~1 sn) bitince göstergeyi kendi ekranında öne al:
                    // yansıtma açıkken ClusterSimActivity yer tutucunun altında kaldı. Tek instance
                    // (singleTask) olduğundan başlatma mevcut örneği o ekranda öne getirir.
                    val app = context.applicationContext
                    Bus.main.postDelayed({
                        SimRestore.start(app)
                    }, REFRONT_AFTER_CLOSE_MS)
                }
            }
        }
    }

    /** Intent ekstralarını saf ayrıştırıcının beklediği Map<String,String?> biçimine düzleştirir. */
    private fun flatten(extras: Bundle?): Map<String, String?> {
        val map = HashMap<String, String?>(16)
        if (extras == null) return map
        for (key in KEYS) {
            if (!extras.containsKey(key)) continue
            map[key] = when (val v = extras.get(key)) {
                is Boolean -> v.toString()
                is Int -> if (v < 0) "none" else v.toString()
                is String -> v
                else -> null
            }
        }
        return map
    }

    companion object {
        private const val TAG = "SimControlReceiver"
        private const val BENCH_OPEN_CLUSTER = MapControlService.ACTION_BENCH_OPEN_CLUSTER
        private const val BENCH_CLOSE_CLUSTER = MapControlService.ACTION_BENCH_CLOSE_CLUSTER

        /** NAV kapatma dizisinin (splash gizleme + gecikmeli adımlar) bitmesi için bekleme. */
        private const val REFRONT_AFTER_CLOSE_MS = 2_500L

        private val KEYS = arrayOf(
            ClusterSimControl.EXTRA_GEAR, ClusterSimControl.EXTRA_SPEED_LIMIT,
            ClusterSimControl.EXTRA_PARKING_BRAKE, ClusterSimControl.EXTRA_AUTO_HOLD,
            ClusterSimControl.EXTRA_HEADLAMPS, ClusterSimControl.EXTRA_CLOCK,
            ClusterSimControl.EXTRA_MEDIA, ClusterSimControl.EXTRA_DOORS, ClusterSimControl.EXTRA_RESET)

        /** Etkinlik kendini onCreate'te kaydeder, onDestroy'da kaldırır. */
        fun registerActivity(activity: ClusterSimActivity?) {
            Bus.activity = activity?.let { WeakReference(it) }
        }

        /** Etkinlik kayıtlı ve bitmemiş mi ([registerActivity]). */
        fun isActivityRunning(): Boolean =
            Bus.activity?.get()?.let { !it.isFinishing && !it.isDestroyed } == true

        /** Etkinlik kapalıyken gelen senaryo; onCreate'te tüketilir. */
        fun consumePendingScenario(): SimScenario? = Bus.pendingScenario.also { Bus.pendingScenario = null }
    }
}
