#!/usr/bin/env bash
# start-simulator.sh — MapControl simülatörünü tek komutla hazırlar.
#   ./start-simulator.sh [--no-build] : emülatör (gerekirse başlat) + debug APK kurulumu
#                                       + "Chery Multimedia" ve "Chery Cluster" pencereleri + uygulama iki ekranda
#   ./start-simulator.sh stop         : bu emülatöre ait pencereleri ve emülatörü kapatır
# Çalışan simülatörü derlemeden kontrol eden komutlar:
#   ./start-simulator.sh scenario parked|assist|drive|door|lowfuel   : gösterge senaryosu
#   ./start-simulator.sh capture dosya.png                           : gösterge ekranını PNG olarak yakala
#   ./start-simulator.sh nav on|off                                  : yansıtmayı aç/kapat (MapControlService bench yolu)
#   ./start-simulator.sh status                                      : sim property + gösterge ekranı özeti
# Yalnızca "-s emulator-$PORT" ile çalışır (fiziksel cihaza dokunmaz); sim modu: debug.mapcontrol.sim=1.
# Ortam değişkenleri: ANDROID_HOME, EMULATOR_BIN, SCRCPY_BIN, ADB_BIN, AVD_NAME, PORT, EMU_ARGS
set -euo pipefail
die() { echo "HATA: $*" >&2; exit 1; }

# --- 1) Argüman ayrıştırma ---
BUILD=1 MODE=run CTRL= CARG=
case "${1:-}" in
  "") ;;
  --no-build) BUILD=0 ;;
  stop) MODE=stop ;;
  scenario) MODE=control; CTRL=scenario; CARG="${2:-}"; (( $# <= 2 )) || die "Bilinmeyen seçenek: $3 — scenario tek değer alır" ;;
  capture)  MODE=control; CTRL=capture;  CARG="${2:-}"; (( $# <= 2 )) || die "Bilinmeyen seçenek: $3 — capture tek değer alır" ;;
  nav)      MODE=control; CTRL=nav;      CARG="${2:-}"; (( $# <= 2 )) || die "Bilinmeyen seçenek: $3 — nav tek değer alır (on|off)" ;;
  status)   MODE=control; CTRL=status;   (( $# <= 1 )) || die "Bilinmeyen seçenek: $2 — status değer almaz" ;;
  *) die "Bilinmeyen seçenek: $1 — kullanım: ./start-simulator.sh [--no-build|stop|scenario <ad>|capture <dosya>|nav on|off|status]" ;;
esac

# --- 2) Ortam / yardımcılar ---
SDK="${ANDROID_HOME:-/home/burak/Android/Sdk}"
AVD="${AVD_NAME:-MapControl_AAOS34}"
PORT="${PORT:-5556}"
SERIAL="emulator-$PORT"
SCRCPY="${SCRCPY_BIN:-/home/burak/tools/scrcpy/scrcpy-linux-x86_64-v5.0.1/scrcpy}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
PKG="com.mapcontrol"
LAUNCHER="com.mapcontrol/com.mapcontrol.launcher.HomeLauncherActivity"
CLUSTER_ACT="com.mapcontrol/com.mapcontrol.sim.ClusterSimActivity"
EMU_LOG="${TMPDIR:-/tmp}/mapcontrol-simulator-emulator.log"
MM_LOG="/tmp/mapcontrol-simulator-scrcpy-multimedia.log"
CL_LOG="/tmp/mapcontrol-simulator-scrcpy-cluster.log"

ADB="${ADB_BIN:-$SDK/platform-tools/adb}"
[[ -x "$ADB" ]] || die "adb bulunamadı: $ADB — ANDROID_HOME veya ADB_BIN ayarlayın"
A() { "$ADB" -s "$SERIAL" "$@"; }   # daima -s: yalnızca bu emülatör
display_ids() {
  A shell dumpsys display 2>/dev/null \
    | grep -oE 'mBaseDisplayInfo=DisplayInfo\{[^,]*, displayId [0-9]+' \
    | grep -oE '[0-9]+$' | sort -u || true
}
prop() { A shell getprop "$1" 2>/dev/null | tr -d '\r' || true; }

# --- 2b) Kontrol komutları: çalışan simülatöre dokunur, derlemez/kurmaz/başlatmaz ---
if [[ "$MODE" == "control" ]]; then
  A get-state >/dev/null 2>&1 || die "$SERIAL bağlı değil — önce ./start-simulator.sh ile simülatörü hazırlayın"
  [[ "$(prop ro.kernel.qemu)" == "1" ]] || die "$SERIAL bir emülatör değil — dokunulmadı"
  case "$CTRL" in
    scenario)
      case "$CARG" in
        parked|assist|drive|door|lowfuel) ;;
        *) die "scenario: parked|assist|drive|door|lowfuel bekleniyor (gelen: '$CARG')" ;;
      esac
      A shell am broadcast --user current -a com.mapcontrol.sim.SCENARIO --es name "$CARG" >/dev/null \
        || die "SCENARIO yayını gönderilemedi"
      echo "✓ Senaryo gönderildi: $CARG (ClusterSimActivity uygular; launcher aynı durumdan çizer)"
      ;;
    capture)
      [[ -n "$CARG" ]] || die "capture: çıktı dosyası bekleniyor — ör: ./start-simulator.sh capture cluster.png"
      # `content` komutu --user current kabul etmez (yalnız sayısal kullanıcı kimliği); etkin kullanıcı bu imajda 10.
      USER_ID="$(A shell am get-current-user 2>/dev/null | tr -d '\r')"
      [[ "$USER_ID" =~ ^[0-9]+$ ]] || die "etkin kullanıcı okunamadı (am get-current-user)"
      # Eski kareyi yenisiyle karıştırmamak için son yakalamanın zaman damgası izlenir (provider: content call --method stat).
      cap_mtime() {
        A shell content call --user "$USER_ID" --uri content://com.mapcontrol.sim.capture --method stat 2>/dev/null \
          | tr -d '\r' | grep -oE 'mtime=-?[0-9]+' | cut -d= -f2 || true
      }
      echo "Yakalama tetikleniyor..."
      before="$(cap_mtime)"
      A shell am broadcast --user "$USER_ID" -a com.mapcontrol.sim.CAPTURE >/dev/null 2>&1 || \
        echo "  (uyarı: CAPTURE yayını gönderilemedi — ClusterSimActivity kapalı olabilir, eski yakalama servis edilir)"
      for _ in $(seq 1 16); do          # PNG sıkıştırması emülatörde 1-2 sn sürebilir
        sleep 0.5
        now="$(cap_mtime)"
        [[ -n "$now" && "$now" != "-1" && "$now" != "$before" ]] && break
      done
      rm -f "$CARG"
      A shell content read --user "$USER_ID" --uri content://com.mapcontrol.sim.capture/cluster.png >"$CARG" 2>/dev/null \
        || die "content read başarısız — SimCaptureProvider (com.mapcontrol.sim.capture) erişilemedi"
      if [[ -s "$CARG" ]] && [[ "$(head -c 8 -- "$CARG" | od -An -tx1 | tr -d ' \n')" == "89504e470d0a1a0a" ]]; then
        echo "✓ PNG yazıldı: $CARG ($(wc -c <"$CARG") bayt)"
      else
        rm -f "$CARG"
        die "'$CARG' geçerli bir PNG değil — ClusterSimActivity çalışıyor mu? (logcat: $ADB -s $SERIAL logcat -d | grep -i ClusterSim)"
      fi
      ;;
    nav)
      case "$CARG" in
        on)  ACTION="com.mapcontrol.action.BENCH_OPEN_CLUSTER";  ETIKET="açılıyor" ;;
        off) ACTION="com.mapcontrol.action.BENCH_CLOSE_CLUSTER"; ETIKET="kapatılıyor" ;;
        *) die "nav: on|off bekleniyor (gelen: '$CARG')" ;;
      esac
      # NAV yayını → SimControlReceiver (yalnız debug, exported): uygulama KENDİ MapControlService'ini
      # (exported=false) kendi kullanıcısında başlatır — üretim BENCH yolunun aynı düğmesi. Eski run-as yolu
      # çalışmaz: run-as kullanıcı 0 kimliği verir, uygulama kullanıcı 10'da olduğu için am --user 10
      # INTERACT_ACROSS_USERS_FULL ile engellenir. Sim'de seçilen harita yoksa ClusterDisplayManager
      # yer tutucu haritaya (com.android.car.mapsplaceholder) düşer (sim-gated).
      echo "Navigasyon paneli $ETIKET (com.mapcontrol.sim.NAV → MapControlService BENCH)..."
      A shell am broadcast --user current -a com.mapcontrol.sim.NAV --es nav "$CARG" >/dev/null \
        || die "NAV yayını gönderilemedi"
      sleep 1
      echo "✓ nav $CARG (ClusterDisplayManager uygular; sonuç: dumpsys activity activities ile display üstündeki hedef uygulamaya bakın)"
      ;;
    status)
      echo "sim property        : $(prop debug.mapcontrol.sim)"
      cid="$(prop debug.mapcontrol.cluster_display)"
      echo "cluster display id  : ${cid:-(tanımsız)}"
      if [[ -n "$cid" ]]; then
        satir="$(A shell dumpsys display 2>/dev/null | grep -m1 "displayId ${cid}," | tr -d '\r' || true)"
        if [[ -n "$satir" ]]; then
          echo "display $cid satırı : $satir"
        else
          echo "display $cid satırı : (dumpsys display'de bulunamadı — ekran kapanmış olabilir)"
        fi
      fi
      ;;
  esac
  exit 0
fi

# --- 3) stop ---
if [[ "$MODE" == "stop" ]]; then
  pkill -f "scrcpy.*-s $SERIAL" 2>/dev/null || true
  if A get-state >/dev/null 2>&1; then
    A emu kill >/dev/null 2>&1 || true
    echo "Emülatör kapatıldı: $SERIAL"
  else
    echo "Emülatör zaten kapalı: $SERIAL"
  fi
  exit 0
fi

# --- 4) Araçlar: emülatör + scrcpy (≥ 3; --new-display için) ---
EMULATOR="${EMULATOR_BIN:-}"
if [[ -z "$EMULATOR" ]]; then
  for cand in "$SDK/emulator-2" "$SDK/emulator"; do   # çalışan kurulum (emulator-2) önce
    [[ -x "$cand/emulator" && -d "$cand/qemu" ]] && { EMULATOR="$cand/emulator"; break; }
  done
fi
[[ -x "$EMULATOR" ]] || die "emülatör bulunamadı ($SDK/emulator-2, $SDK/emulator bakıldı) — EMULATOR_BIN ile yolu verin"
[[ -x "$SCRCPY" ]] || die "scrcpy bulunamadı: $SCRCPY — SCRCPY_BIN ile yolu verin"
scrcpy_ver="$("$SCRCPY" --version 2>/dev/null | head -n1)" || die "scrcpy --version çalıştırılamadı"
scrcpy_major="$(printf '%s\n' "$scrcpy_ver" | sed -nE 's/^scrcpy v?([0-9]+).*/\1/p')"
(( ${scrcpy_major:-0} >= 3 )) || die "sistemdeki scrcpy eski ($scrcpy_ver) — '--new-display' için ≥ 3 gerekli; SCRCPY_BIN ile 5.x yolunu verin"
EMU_EXTRA=()
[[ -z "${EMU_ARGS:-}" ]] || read -r -a EMU_EXTRA <<< "$EMU_ARGS"

# --- 5) Emülatör: çalışıyorsa (aynı AVD) yeniden kullan, değilse başlat ---
if A get-state >/dev/null 2>&1; then
  [[ "$(prop ro.kernel.qemu)" == "1" ]] || die "$SERIAL bir emülatör değil — dokunulmadı"
  [[ "$(A emu avd name 2>/dev/null | head -n1 | tr -d '\r')" == "$AVD" ]] || die "$SERIAL başka bir AVD çalıştırıyor — PORT veya AVD_NAME değiştirin"
  echo "Emülatör zaten çalışıyor: $SERIAL ($AVD)"
elif pgrep -f -- "-avd $AVD" >/dev/null 2>&1; then
  die "$AVD başka bir portta çalışıyor gibi görünüyor — PORT'u ona göre ayarlayın"
else
  echo "Emülatör başlatılıyor: $AVD (port $PORT) — günlük: $EMU_LOG"
  setsid -f nohup env -u LD_LIBRARY_PATH "$EMULATOR" -avd "$AVD" -port "$PORT" \
    -no-snapshot -gpu host -feature -Vulkan \
    ${EMU_EXTRA[@]+"${EMU_EXTRA[@]}"} </dev/null >"$EMU_LOG" 2>&1
fi

# --- 6) Boot beklemesi + sim property (süreç başında okunur; uygulamadan ÖNCE yazılmalı) ---
echo "Cihaz bekleniyor: $SERIAL"
A wait-for-device
for i in $(seq 1 150); do
  [[ "$(prop sys.boot_completed)" == "1" ]] && break
  (( i == 150 )) && die "Emülatör 5 dk içinde boot olmadı — günlük: $EMU_LOG"
  sleep 2
done
for i in $(seq 1 30); do
  A shell setprop debug.mapcontrol.sim 1 >/dev/null 2>&1 || true
  [[ "$(prop debug.mapcontrol.sim)" == "1" ]] && break
  (( i == 30 )) && die "debug.mapcontrol.sim=1 yazılamadı"
  sleep 1
done
echo "Sim modu etkin: debug.mapcontrol.sim=1"

# --- 7) Derleme + kurulum ---
if (( BUILD )); then
  echo "Derleniyor: :app:assembleDebug"
  (cd "$ROOT" && ANDROID_HOME="$SDK" bash ./gradlew :app:assembleDebug -q) || die "Gradle derlemesi başarısız"
fi
[[ -f "$APK" ]] || die "APK bulunamadı: $APK"
echo "APK kuruluyor: $APK"
A install -r "$APK" >/dev/null || die "APK kurulumu başarısız"

# --- 8) Pencereler: eskileri kapat, iki scrcpy başlat, YENİ cluster ekranının kimliğini bul ---
pkill -f "scrcpy.*-s $SERIAL" 2>/dev/null || true
sleep 1
setsid -f nohup env -u LD_LIBRARY_PATH "$SCRCPY" -s "$SERIAL" --display-id=0 \
  --window-title="Chery Multimedia" --window-width=960 --window-height=360 --no-audio \
  </dev/null >"$MM_LOG" 2>&1
setsid -f nohup env -u LD_LIBRARY_PATH "$SCRCPY" -s "$SERIAL" --new-display=1920x720/160 \
  --window-title="Chery Cluster" --window-width=960 --window-height=360 --no-vd-system-decorations --no-audio \
  </dev/null >"$CL_LOG" 2>&1
# Cluster ekranının kimliği scrcpy'nin kendi günlüğünden okunur: "New display: 1920x720/160 (id=N)".
# Not: --display-id=0 penceresi de arada bir "gölge" sanal ekran oluşturabildiğinden
# önce/sonra ekran listesi karşılaştırması yanıltıcıdır; günlükteki kesin id kullanılır.
cluster_id=""
for i in $(seq 1 20); do
  cluster_id="$(sed -nE 's/.*New display: [^ ]+ \(id=([0-9]+)\).*/\1/p' "$CL_LOG" | head -n1)"
  [[ -n "$cluster_id" ]] && break
  sleep 1
done
[[ -n "$cluster_id" ]] || die "cluster ekranı kimliği günlükten okunamadı — günlük: $CL_LOG"
display_ids | grep -qx "$cluster_id" || die "display $cluster_id dumpsys'de görünmüyor"
echo "Gösterge ekranı hazır: displayId=$cluster_id"
A shell setprop debug.mapcontrol.cluster_display "$cluster_id" >/dev/null
[[ "$(prop debug.mapcontrol.cluster_display)" == "$cluster_id" ]] || die "cluster_display property doğrulanamadı"

# --- 9) Uygulamayı iki ekranda başlat ---
A shell am force-stop "$PKG" >/dev/null 2>&1 || true
A shell am start --display 0 -n "$LAUNCHER" --ez launcher_demo true >/dev/null
A shell am start --display "$cluster_id" -n "$CLUSTER_ACT" >/dev/null

# --- 10) Doğrulama ve özet ---
sleep 5
acts="$(A shell dumpsys activity activities 2>/dev/null | tr -d '\r' || true)"
on_display() { awk -v d="$1" -v act="$2" '/^Display #/{cur=$2} cur==d && index($0,act){f=1} END{print f?"ok":"YOK"}'; }
mm="$(printf '%s\n' "$acts" | on_display '#0' HomeLauncherActivity)"
cl="$(printf '%s\n' "$acts" | on_display "#$cluster_id" ClusterSimActivity)"
if [[ "$mm" == ok && "$cl" == ok ]]; then
  echo "✓ Simülatör hazır — $SERIAL ($AVD)"; rc=0
else
  echo "! Simülatör kısmen hazır — $SERIAL ($AVD)"; rc=1
fi
echo "  multimedya : ekran 0 → \"Chery Multimedia\"   (HomeLauncherActivity: $mm)"
echo "  gösterge   : ekran $cluster_id → \"Chery Cluster\"   (ClusterSimActivity: $cl)"
[[ "$cl" == ok ]] || echo "  UYARI: ClusterSimActivity yok — kayıt: $ADB -s $SERIAL logcat -d | grep -iE 'mapcontrol|ClusterSim'" >&2
echo "  kapatmak için: ./start-simulator.sh stop"
exit "$rc"
