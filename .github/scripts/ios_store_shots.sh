#!/usr/bin/env bash
# Снимки экранов iPhone и iPad для App Store: ru/en, несколько разделов приложения.
# Запускается из workflows после сборки DateBook.app для симулятора.
set -euo pipefail

APP=$(find iosApp/build -name "DateBook.app" -type d | head -1)
[ -n "$APP" ] || { echo "DateBook.app not found"; exit 1; }
OUT=${1:-store_raw}
mkdir -p "$OUT"

RUNTIME=$(python3 - <<'PY'
import json, subprocess
d = json.loads(subprocess.check_output(["xcrun", "simctl", "list", "-j", "runtimes"]))
xs = [r for r in d["runtimes"] if r.get("isAvailable") and "iOS" in r.get("name", "")]
xs.sort(key=lambda r: r["name"])
print(xs[-1]["identifier"])
PY
)

pick_type() {
  python3 - "$@" <<'PY'
import json, subprocess, sys
d = json.loads(subprocess.check_output(["xcrun", "simctl", "list", "-j", "devicetypes"]))
names = [(t["name"], t["identifier"]) for t in d["devicetypes"]]
for want in sys.argv[1:]:
    hit = [i for n, i in names if want in n]
    if hit:
        print(hit[0])
        break
PY
}

IPHONE_TYPE=$(pick_type "iPhone 16 Pro" "iPhone 17 Pro" "iPhone 15 Pro")
IPAD_TYPE=$(pick_type "iPad Pro 13-inch" "iPad Air 13-inch")
echo "runtime=$RUNTIME iphone=$IPHONE_TYPE ipad=$IPAD_TYPE"

capture_device() {
  local label="$1" lang="$2" dtype="$3"
  local udid
  udid=$(xcrun simctl create "DateBook-$label-$lang" "$dtype" "$RUNTIME")
  echo "device $label $lang: $udid"
  xcrun simctl boot "$udid" || true
  xcrun simctl bootstatus "$udid" -b
  xcrun simctl status_bar "$udid" override --time "9:41" --dataNetwork wifi \
    --wifiMode active --wifiBars 3 --cellularMode active --cellularBars 4 \
    --batteryState charged --batteryLevel 100 >/dev/null 2>&1 || true
  xcrun simctl install "$udid" "$APP"
  xcrun simctl privacy "$udid" grant calendar ru.palmdate.app || true
  xcrun simctl privacy "$udid" grant contacts ru.palmdate.app || true
  xcrun simctl ui "$udid" appearance light || true
  mkdir -p "$OUT/$lang/$label"

  run_app() {
    local seed="$1" wait="$2"; shift 2
    xcrun simctl terminate "$udid" ru.palmdate.app >/dev/null 2>&1 || true
    sleep 1
    env SIMCTL_CHILD_DATEBOOK_LANG="$lang" SIMCTL_CHILD_DATEBOOK_SEED="$seed" "$@" \
      xcrun simctl launch "$udid" ru.palmdate.app >/dev/null
    sleep "$wait"
  }
  shot() {
    local name="$1" seed="$2" wait="$3"; shift 3
    run_app "$seed" "$wait" "$@"
    xcrun simctl io "$udid" screenshot "$OUT/$lang/$label/$name.png"
  }

  # Первый запуск: заполняет календарь примерами; ждём, пока приложение их прочитает
  shot 01_day 1 13
  shot 02_list 0 6 SIMCTL_CHILD_DATEBOOK_VIEW=AGENDA
  shot 03_week 0 6 SIMCTL_CHILD_DATEBOOK_VIEW=WEEK
  shot 04_month 0 6 SIMCTL_CHILD_DATEBOOK_VIEW=MONTH
  shot 05_details 0 6 SIMCTL_CHILD_DATEBOOK_DETAILS=MEETING
  shot 06_new 0 6 SIMCTL_CHILD_DATEBOOK_OPEN_NEW=1
  shot 07_stats 0 6 SIMCTL_CHILD_DATEBOOK_SHOW=stats
  local search_word="Сергей"
  [ "$lang" = "en" ] && search_word="Sergey"
  shot 08_search 0 6 SIMCTL_CHILD_DATEBOOK_SHOW=search SIMCTL_CHILD_DATEBOOK_SEARCH="$search_word"
  xcrun simctl ui "$udid" appearance dark || true
  shot 09_day_dark 0 6
  xcrun simctl ui "$udid" appearance light || true
  # Кадры для коллажа «Темы оформления» (10-й скриншот)
  shot theme_green 0 5 SIMCTL_CHILD_DATEBOOK_VIEW=DAY SIMCTL_CHILD_DATEBOOK_THEME=GREEN SIMCTL_CHILD_DATEBOOK_MODE=LIGHT
  shot theme_pink 0 5 SIMCTL_CHILD_DATEBOOK_VIEW=DAY SIMCTL_CHILD_DATEBOOK_THEME=PINK SIMCTL_CHILD_DATEBOOK_MODE=LIGHT
  shot theme_burgundy 0 5 SIMCTL_CHILD_DATEBOOK_VIEW=DAY SIMCTL_CHILD_DATEBOOK_THEME=BURGUNDY SIMCTL_CHILD_DATEBOOK_MODE=LIGHT

  xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true
  xcrun simctl delete "$udid" >/dev/null 2>&1 || true
}

for lang in ru en; do
  capture_device iphone "$lang" "$IPHONE_TYPE"
  capture_device ipad "$lang" "$IPAD_TYPE"
done
