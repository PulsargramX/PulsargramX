#!/usr/bin/env bash
set -euo pipefail

case "${1:-}" in
  native)
    task=:app:externalNativeBuildLatestRelease
    heap=2g
    ;;
  apk)
    task=:app:assembleLatestRelease
    heap=4g
    ;;
  *)
    echo "Usage: $0 native|apk" >&2
    exit 64
    ;;
esac

export PATH="/usr/lib/ccache:$PATH"
CMAKE_C_COMPILER_LAUNCHER="$(command -v ccache)"
export CMAKE_C_COMPILER_LAUNCHER
export CMAKE_CXX_COMPILER_LAUNCHER="$CMAKE_C_COMPILER_LAUNCHER"
export CCACHE_MAXSIZE=512M

resource_snapshot() {
  # One line, so a long build stays readable and a stall still shows where it stopped.
  local avail swap disk stall load top progress
  avail=$(awk '/^MemAvailable/ {printf "%d", $2 / 1024}' /proc/meminfo)
  swap=$(awk '/^SwapTotal/ {t = $2} /^SwapFree/ {f = $2} END {printf "%d", (t - f) / 1024}' /proc/meminfo)
  disk=$(df -BG --output=avail . | tail -n 1 | tr -dc '0-9')
  stall=$(awk '/^some/ {sub("avg10=", "", $2); print $2}' /proc/pressure/memory 2>/dev/null || true)
  load=$(cut -d' ' -f1 /proc/loadavg)
  # Process names only: command lines can contain credentials.
  top=$(ps -eo rss,comm --sort=-rss | awk 'NR > 1 && NR <= 4 {printf "%s:%dMB ", $2, $1 / 1024}')
  # AGP buffers native build output; show its latest progress line.
  progress=
  if [ -d app/build/intermediates/cxx ]; then
    progress=$(find app/build/intermediates/cxx -name 'build_stdout*.txt' -type f \
      -exec tail -q -n 1 {} + 2>/dev/null | tail -n 1 | cut -c1-110)
  fi
  printf '%s avail=%sMB swap=%sMB disk=%sGB memstall=%s%% load=%s top: %s| %s\n' \
    "$(date -u '+%H:%M:%S')" "$avail" "$swap" "$disk" "${stall:-0}" "$load" "$top" "$progress"
}

monitor_resources() {
  sleep_pid=
  trap 'exit 0' TERM INT
  trap 'if [ -n "$sleep_pid" ]; then kill "$sleep_pid" 2>/dev/null || true; fi' EXIT
  while true; do
    resource_snapshot || true
    sleep 300 &
    sleep_pid=$!
    wait "$sleep_pid"
  done
}

monitor_resources &
monitor_pid=$!
finish() {
  result=$?
  trap - EXIT
  kill "$monitor_pid" 2>/dev/null || true
  wait "$monitor_pid" 2>/dev/null || true
  resource_snapshot || true
  if [ "$result" -ne 0 ]; then
    # These remain available if the build fails without killing the runner.
    sudo -n dmesg --ctime 2>/dev/null |
      grep -Ei 'out of memory|oom-kill|killed process' | tail -n 20 || true
    if [ -d app/build/intermediates/cxx ]; then
      find app/build/intermediates/cxx -name 'build_stderr*.txt' -type f \
        -exec tail -n 40 {} + || true
    fi
  fi
  ccache -s | sed -n '1,8p' || true
  exit "$result"
}
trap finish EXIT

# If the runner runs short of memory, let the kernel stop this build instead of the runner agent.
echo 500 > /proc/$$/oom_score_adj 2>/dev/null || true

echo "Building $task with a $heap heap and two native jobs"
# Keep Kotlin inside the bounded Gradle JVM. Separate invocations prevent the
# native linker from sharing memory with application compilation and R8.
nice -n 5 ./gradlew "$task" --no-daemon --no-parallel --max-workers=1 --console=plain --stacktrace \
  "-Dorg.gradle.jvmargs=-Xmx$heap -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8" \
  -Pkotlin.compiler.execution.strategy=in-process -Ptgx.nativeJobs=2 -Pabi=arm64
