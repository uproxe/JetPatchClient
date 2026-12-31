#!/bin/sh
# Local TLS integration test against JetPatchServer with simulated Android services.
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
if [ -z "${JPS_BIN:-}" ] || [ -z "${JP_APK:-}" ]; then
    echo "нужны JPS_BIN и JP_APK" >&2
    exit 2
fi
W=$(mktemp -d)
PORT=$((20000 + $$ % 20000))
APORT=$((PORT + 1))
PASS=check-pass-1234
"$JPS_BIN" init -config "$W/s.json" -host 127.0.0.1 -listen "127.0.0.1:$PORT" -data "$W/sd" >/dev/null
printf '%s\n' "$PASS" | "$JPS_BIN" passwd -config "$W/s.json" >/dev/null 2>&1
PIN=$("$JPS_BIN" pin -config "$W/s.json")
"$JPS_BIN" run -config "$W/s.json" > "$W/server.log" 2>&1 &
SPID=$!
mkdir -p "$W/adb/wp" "$W/adb/bin"
cat > "$W/adb/bin/pm" <<PM
#!/bin/sh
for a in "\$@"; do f="\$a"; done
echo "\$1" >> "$W/adb/pm.log"
case "\$1" in
    install-create) [ -f "$W/adb/no-sessions" ] && { echo "Error: java.lang.SecurityException"; exit 1; }
        echo "Success: created install session [77]" ;;
    install-write) [ "\$4" = 77 ] && [ "\$(wc -c < "\$f")" = "\$3" ] && cp "\$f" "$W/adb/staged.apk" && echo "Success: streamed \$3 bytes" ;;
    install-commit) [ "\$2" = 77 ] && mv "$W/adb/staged.apk" "$W/adb/wp/installed.apk" && echo Success ;;
    install-abandon) echo Success ;;
    install) cp "\$f" "$W/adb/wp/installed.apk" && echo Success ;;
esac
PM
cat > "$W/adb/bin/getprop" <<GP
#!/bin/sh
printf '%s\n' "[persist.adayo.vinConfig]: [LVVDB21B0RD077777]" "[ro.build.version.incremental]: [1742980640]"
GP
chmod +x "$W/adb/bin/pm" "$W/adb/bin/getprop"
python3 "$ROOT/tests/fake_adbd.py" "$APORT" "$W/adb" LVVDB21B0RD077777 "$W/adb.log" &
APID=$!
trap 'kill $SPID $APID 2>/dev/null; rm -rf "$W"' EXIT
sleep 1
P=vad/dashing/winpatch
mkdir -p "$W/src/$P" "$W/stubs" "$W/stubcls" "$W/cls" "$W/run"
cp -r "$ROOT/app/src/." "$W/src/"
python3 "$ROOT/tools/online_cfg.py" "$W/src/$P/OnlineConfig.java" "https://127.0.0.1:$PORT" "$PIN"
cp -r "$ROOT/app/stubs/." "$W/stubs/"
cp -r "$ROOT/tests/fk/android/." "$W/stubs/android/"
python3 "$ROOT/tools/seed.py" "$JP_APK" "$W/run/jetpatch.base"
sed -i 's/INCREMENTAL = s()/INCREMENTAL = "1742980640"/' "$W/stubs/android/os/Build.java"
sed -i 's/return null;/return "312000000000001a";/' "$W/stubs/android/provider/Settings.java"
sed -i 's/throws java.io.IOException { return null;/throws java.io.IOException { return new java.io.FileInputStream(name);/' "$W/stubs/android/content/res/AssetManager.java"
java -m jdk.compiler/com.sun.tools.javac.Main -source 8 -target 8 -nowarn -Xlint:none -d "$W/cls" $(find "$W/stubs" "$W/src" -name '*.java') "$ROOT/tests/ST.java"
(cd "$W/run" && java -Xmx1g -Djps.url="https://127.0.0.1:$PORT" -Djps.pass="$PASS" -Djp.apk="$JP_APK" -Djps.version="$("$JPS_BIN" version)" -Dadb.port="$APORT" \
    -Dadb.work="$W/adb" -Dadb.log="$W/adb.log" -cp "$W/cls" vad.dashing.winpatch.ST) > "$W/out.txt" 2>&1 || true
[ -n "${JP_VERBOSE:-}" ] && grep '^ok \|^FAIL' "$W/out.txt"
if grep -q '^ALL OK' "$W/out.txt"; then
    echo "$(grep '^ALL OK' "$W/out.txt")"
else
    echo "ОШИБКА"
    grep -v '^ok \|^Picked up' "$W/out.txt" | head -40
    tail -12 "$W/server.log"
    tail -15 "$W/adb.log"
    exit 1
fi
