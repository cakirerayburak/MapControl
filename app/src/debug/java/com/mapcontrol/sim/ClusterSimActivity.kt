package com.mapcontrol.sim

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.mapcontrol.launcher.LauncherDemo
import com.mapcontrol.util.SimMode
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Simülatörde gösterge (cluster) ekranının içeriği. Yalnız debug derlemesinde var (app/src/debug); release APK'da yok.
 * start-simulator.sh bu etkinliği scrcpy'nin oluşturduğu sanal gösterge ekranında başlatır (am start --display <id>).
 *
 * Mimari (DESIGN.md §8): içerik = [ClusterSimStaticView] (bir kez çizilen arka plan) + [ClusterSimView] (dinamik katman,
 * yalnız durum değişince invalidate). 1 Hz tik yalnız görünürken çalışır (onStop'ta kaldırılır); durum
 * [ClusterSimEngine] ile örneklenir. Hız, mod, kapı/bagaj, far ve medya launcher'ın demo kaynağı [LauncherDemo]'dan
 * gelir; yakıt, menzil, odometre, vites, devir, hararet, sıcaklık, yol bilgisayarı, el freni, Auto Hold, ADAS, hız sınırı
 * motordan (ClusterSimEngine) gelir ve simSource üzerinden launcher'a yansır. Araç hiçbir yere veri göndermez.
 *
 * Kontrol: SimControlReceiver yayınları (SCENARIO/STATE/CAPTURE) ve SimCaptureProvider (PNG okuma).
 */
class ClusterSimActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var simView: ClusterSimView
    private lateinit var carView: ClusterSimCarView
    private val snapshot = ClusterSimSnapshot()
    private val inputs = ClusterSimInputs()

    /** Varsayılan senaryo ASSIST (ölçü kaynağı foto 1); SCENARIO yayınıyla değişir. */
    var scenario: SimScenario = SimScenario.ASSIST
        private set

    /** Yakalama yeniden deneme sayacı (görünüm henüz ölçülmemişse). */
    private var captureRetries = 0

    /** onCreate kurulumu tamamlandı mı: sim kapalıysa etkinlik erken kapatılır, yaşam döngüsü adımları (tik, alıcı) atlanır. */
    private var attached = false

    /** Etkinlik çalışırken -a biçimindeki kontrol yayınları için dinamik kayıt (aynı durumsuz alıcı). */
    private val controlReceiver = SimControlReceiver()

    private val tick = object : Runnable {
        override fun run() {
            sampleAndRender()
            main.postDelayed(this, TICK_MS)
        }
    }

    /** Launcher'ın demo kaynağından göstergeye akan veriler (yalnız demo açıkken).
     *  Yakıt/menzil/odometre buradan OKUNMAZ: onları motor hesaplar ve simSource ile launcher'a yansıtır. */
    private val launcherSource = object : LauncherSource {
        private val demo get() = LauncherDemo.enabled
        override val speedKmh: Int? get() = if (demo) LauncherDemo.trip().speedKmh else null
        override val driveMode: Int get() = if (demo) LauncherDemo.driveMode else 1
        override val driverDoorOpen: Boolean get() = demo && "lf" in LauncherDemo.openParts
        override val trunkOpen: Boolean get() = demo && "trunk" in LauncherDemo.openParts
        override val headLampsOn: Boolean get() = demo && LauncherDemo.lights.head
        override val mediaTitle: String? get() = if (demo) LauncherDemo.media().title else null
    }

    /** Göstergeden launcher'a ters yön (yalnız demo + sim): senaryo değerleri launcher arayüzünü de çizer.
     *  Yakıt/menzil/odometre ve yol bilgisayarı/sıcaklık motorun değeri — HER senaryoda akar (DRIVE'da yolculuk
     *  gösterge motorunda birikir; launcher'a yansıması döngü yaratmaz: hız launcher'dan okunur, trip/sıcaklık ona bağlı değil).
     *  Kapı/duran/mod yalnız PARKED/ASSIST/DOOR_OPEN'da (DRIVE/LOW_FUEL'de onlar launcher'ındır). */
    private val launcherSimSource = object : LauncherDemo.SimSource {
        private val reverse get() = scenario != SimScenario.DRIVE && scenario != SimScenario.LOW_FUEL
        override val scenarioName: String get() = scenario.name.lowercase(Locale.US)
        override val fuelTenths: Int get() = snapshot.fuelPercent * 10
        override val rangeTenths: Int get() = snapshot.rangeKm * 10
        override val odometerKm: Int get() = snapshot.odometerKm
        override val tripKmTenths: Int get() = Math.round(snapshot.tripKm * 10f)
        override val tripMinutes: Int get() = snapshot.tripH * 60 + snapshot.tripMin
        override val avgSpeedKmh: Int get() = snapshot.avgSpeedKmh
        override val avgL100Tenths: Int get() = Math.round(snapshot.avgL100 * 10f)
        override val outsideCTenths: Int get() = Math.round(snapshot.outsideTempC * 10f)
        override val openParts: Set<String>? get() = when {
            !reverse -> null
            snapshot.doorLf || snapshot.doorRf || snapshot.doorLr || snapshot.doorRr || snapshot.trunkOpen ->
                buildSet {
                    if (snapshot.doorLf) add("lf"); if (snapshot.doorRf) add("rf")
                    if (snapshot.doorLr) add("lr"); if (snapshot.doorRr) add("rr")
                    if (snapshot.trunkOpen) add("trunk")
                }
            else -> emptySet()
        }
        override val still: Boolean? get() = if (reverse) snapshot.speedKmh == 0 else null
        override val driveMode: Int? get() = if (reverse) snapshot.driveMode else null
    }

    /** Gösterge OEM aracı Türkçe; sim her yerelde Türkçe çizilir (referans fotoğraflarla karşılaştırma için). */
    override fun attachBaseContext(newBase: Context) {
        val cfg = Configuration(newBase.resources.configuration)
        cfg.setLocale(Locale("tr"))
        super.attachBaseContext(newBase.createConfigurationContext(cfg))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Sim kapalıysa (araçta debug derleme: debug.mapcontrol.sim ayarlı değil) bu ekran hiç açılmaz: sahte gösterge
        // birincil (multimedya) ekrana düşmez, hiçbir durum değişmez. Yaşam döngüsü adımları [attached] ile atlanır.
        if (!SimMode.ENABLED) {
            Log.w(TAG, "Sim modu kapalı: gösterge simülasyonu açılmadı (debug.mapcontrol.sim=1 gerekir)")
            finish()
            return
        }
        SimControlReceiver.registerActivity(this)
        SimControlReceiver.consumePendingScenario()?.let { scenario = it }
        // Ters yön köprüsü: senaryo değerleri launcher arayüzüne akar. Launcher'dan bağımsız atanır: süreç yeniden
        // kalkınca gösterge, launcher'dan önce oluşturulabiliyor; demo kapalıyken launcher bu kaynağı zaten okumaz.
        LauncherDemo.simSource = launcherSimSource
        LauncherDemo.onSimStateChanged()
        // API 26+ implicit yayın kısıtı manifest alıcısını atlar; etkinlik çalışırken -a biçimindeki
        // komutlar da ulaşsın diye aynı alıcıyı dinamik olarak da kaydediyoruz.
        registerReceiver(controlReceiver, android.content.IntentFilter().apply {
            addAction(ClusterSimControl.ACTION_SCENARIO)
            addAction(ClusterSimControl.ACTION_STATE)
            addAction(ClusterSimControl.ACTION_CAPTURE)
            addAction(ClusterSimControl.ACTION_NAV)
        })

        val actual = windowManager.defaultDisplay.displayId
        val configured = SimMode.clusterDisplayId()
        Log.i(TAG, "displayId=$actual (ayarlanan gösterge ekranı=$configured)")
        if (SimMode.ENABLED && configured != SimMode.NO_DISPLAY && configured != actual) {
            Log.w(TAG, "Bu etkinlik $actual numaralı ekranda; gösterge ekranı olarak $configured ayarlanmış")
        }

        // Sistem çubuğu yok: sürüklemeli geçici gösterim.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        simView = ClusterSimView(this)
        carView = ClusterSimCarView(this)
        val content = FrameLayout(this)
        content.addView(ClusterSimStaticView(this), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        content.addView(simView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Araç bitmap'i + geçiş animasyonu en üstteki ayrı küçük katmanda (§4b): geçiş yalnız bu
        // görünümü yeniden çizer, dinamik/statik katmanlar etkilenmez.
        content.addView(carView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(content)
        attached = true
        sampleAndRender()
    }

    // Tik ve geçiş animasyonu görünürlüğe (start/stop) bağlı: odağın launcher'a ya da başka bir ekrana geçmesi bu
    // ekranı durdurmaz; gösterge ekrandan kalkınca (yansıtma üstüne geldi, başka etkinlik kapattı) durur.
    // Sim kapalı erken kapatmada (attached=false) hiçbir adım atılmaz: görünüm ve alıcı oluşturulmamıştır.
    override fun onStart() {
        super.onStart()
        if (!attached) return
        main.removeCallbacks(tick)
        main.post(tick)
    }

    override fun onStop() {
        main.removeCallbacks(tick)
        if (attached) carView.cancelAnimation()
        super.onStop()
    }

    override fun onDestroy() {
        if (attached) {
            unregisterReceiver(controlReceiver)
            SimControlReceiver.registerActivity(null)
            LauncherDemo.simSource = null
        }
        super.onDestroy()
    }

    /** Motoru örnekler ve dinamik katmana verir (tik ve kontrol yayınları buradan geçer). */
    private fun sampleAndRender() {
        ClusterSimEngine.sample(scenario, System.currentTimeMillis(), launcherSource, inputs, snapshot)
        simView.render(snapshot)
        carView.setMode(snapshot.centre) // görünüm değişimi geçiş animasyonunu tetikler (§4b)
    }

    /** SCENARIO yayını: senaryoyu değiştirir ve hemen çizer; launcher hero kartı + kutucukları da yeniler. */
    fun applyScenario(next: SimScenario) {
        scenario = next
        sampleAndRender()
        LauncherDemo.onSimStateChanged()
    }

    /** STATE yayını: geçersiz kılmaları uygular ve hemen çizer. */
    fun applyInputs(next: ClusterSimInputs) {
        inputs.mergeFrom(next)
        sampleAndRender()
    }

    /**
     * CAPTURE: pencere boyutunda bitmap içine dekor görünümünü çizer ve PNG olarak
     * filesDir/cluster-sim/cluster.png'a yazar (SimCaptureProvider content:// ile servis eder).
     * Yakalama render döngüsünün parçası değildir; tahsis burada serbesttir.
     */
    fun capture() {
        main.post { captureNow() }
    }

    private fun captureNow() {
        if (isFinishing || isDestroyed) return
        val decor = window.decorView
        if (decor.width <= 0 || decor.height <= 0) {
            if (captureRetries++ < 25) main.postDelayed({ captureNow() }, 200)
            else Log.w(TAG, "Yakalama başarısız: pencere henüz ölçülmedi")
            return
        }
        captureRetries = 0
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        decor.draw(Canvas(bitmap))
        try {
            val dir = File(filesDir, "cluster-sim")
            dir.mkdirs()
            val file = File(dir, "cluster.png")
            // Önce geçici dosyaya, sonra adla değiştirme: okuyucu yarım yazılmış PNG almaz.
            val tmp = File(dir, "cluster.tmp")
            FileOutputStream(tmp).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
            Log.i(TAG, "Yakalama yazıldı: ${file.absolutePath} (${decor.width}x${decor.height})")
        } catch (e: Exception) {
            Log.w(TAG, "Yakalama yazılamadı", e)
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val TAG = "ClusterSimActivity"
        const val TICK_MS = 1_000L
    }
}
