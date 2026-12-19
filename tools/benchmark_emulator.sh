#!/usr/bin/env bash
# C12 emulator benchmarks, run inside reactivecircus/android-emulator-runner.
# Expects benchmark-apks/{app,test,dex-off,dex-on}.apk and benchmark-data/speech-eval/.
# Writes benchmark-out/{speech-benchmark-results.json,dex-results.json,...}.
set -euo pipefail

mkdir -p benchmark-out
APP_PACKAGE="com.dustan.dustora"
TEST_PACKAGE="com.dustan.dustora.test"
RUNNER="androidx.test.runner.AndroidJUnitRunner"
EXTERNAL="/sdcard/Android/data/${APP_PACKAGE}/files"

run_instrument() {
  local class_name="$1"
  local log_file="$2"
  adb shell am instrument -w -e class "$class_name" "${TEST_PACKAGE}/${RUNNER}" | tee "$log_file"
  grep -q "OK (1 test)" "$log_file"
}

# ---- Speech path A/B ----
adb install -r benchmark-apks/app.apk
adb install -r benchmark-apks/test.apk
adb shell mkdir -p "${EXTERNAL}/speech-eval"
adb push benchmark-data/speech-eval/. "${EXTERNAL}/speech-eval/"
run_instrument "com.kingzcheung.xime.speech.SpeechPathBenchmarkTest" benchmark-out/speech-instrument.txt
adb pull "${EXTERNAL}/speech-eval/benchmark-results.json" benchmark-out/speech-benchmark-results.json
cat benchmark-out/speech-benchmark-results.json

# ---- Dex packaging A/B: same code, only packaging.dex.useLegacyPackaging differs ----
: > benchmark-out/dex-runs.tsv
round=0
for variant in off on on off off on; do
  round=$((round + 1))
  apk="benchmark-apks/dex-${variant}.apk"
  adb uninstall "$APP_PACKAGE" >/dev/null 2>&1 || true
  start_ms=$(date +%s%3N)
  adb install "$apk" > "benchmark-out/install-${variant}-${round}.txt"
  end_ms=$(date +%s%3N)
  install_ms=$((end_ms - start_ms))
  adb install -r benchmark-apks/test.apk >/dev/null

  cold_times=""
  for i in 1 2 3 4 5; do
    adb shell am force-stop "$APP_PACKAGE"
    sleep 2
    start_output=$(adb shell am start -W -n "${APP_PACKAGE}/com.kingzcheung.xime.MainActivity")
    echo "$start_output" > "benchmark-out/cold-${variant}-${round}-${i}.txt"
    total=$(echo "$start_output" | sed -n 's/.*TotalTime: \([0-9][0-9]*\).*/\1/p' | tail -1)
    if [ -z "$total" ]; then
      echo "cold start TotalTime missing for ${variant} round ${round} run ${i}" >&2
      echo "$start_output" >&2
      exit 1
    fi
    cold_times="${cold_times}${total},"
    sleep 2
  done

  run_instrument "com.kingzcheung.xime.InstalledSizeBenchmarkTest" "benchmark-out/size-instrument-${variant}-${round}.txt"
  adb pull "${EXTERNAL}/installed-size.json" "benchmark-out/installed-size-${variant}-${round}.json"
  apk_bytes=$(stat -c%s "$apk")
  printf "%s\t%s\t%s\t%s\t%s\n" "$variant" "$round" "$install_ms" "$apk_bytes" "$cold_times" >> benchmark-out/dex-runs.tsv
done

python3 - <<'PY'
import json
import pathlib
import statistics

out = pathlib.Path("benchmark-out")
runs = []
for line in (out / "dex-runs.tsv").read_text().splitlines():
    variant, round_no, install_ms, apk_bytes, cold = line.split("\t")
    cold_times = [int(x) for x in cold.split(",") if x]
    size = json.loads((out / f"installed-size-{variant}-{round_no}.json").read_text())
    runs.append({
        "variant": variant,
        "round": int(round_no),
        "install_ms": int(install_ms),
        "apk_bytes": int(apk_bytes),
        "cold_start_ms": cold_times,
        "cold_start_median_ms": statistics.median(cold_times),
        "installed": size,
    })

summary = {}
for variant in ("off", "on"):
    group = [r for r in runs if r["variant"] == variant]
    summary[variant] = {
        "apk_bytes": group[0]["apk_bytes"],
        "install_ms_median": statistics.median(r["install_ms"] for r in group),
        "cold_start_ms_median": statistics.median(
            t for r in group for t in r["cold_start_ms"]
        ),
        "app_bytes_median": statistics.median(r["installed"]["app_bytes"] for r in group),
        "total_bytes_median": statistics.median(r["installed"]["total_bytes"] for r in group),
    }

result = {"runs": runs, "summary": summary}
(out / "dex-results.json").write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
print(json.dumps(result, ensure_ascii=False, indent=2))
PY
