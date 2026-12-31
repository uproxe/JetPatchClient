#!/bin/sh
# Сборка установщика JetPatch.
#
# Нужно: JDK 11+, python3, apktool 2.10.0 и jadx 1.5.1 (из него берутся d8 и apksig).
# Входные файлы (в репозиторий не кладутся), по умолчанию в папке inputs/:
#   apktool.jar, jadx-1.5.1-all.jar
#   jetpatch.p12  — ключ подписи JetPatch: установщик и полная программа подписаны одним ключом, иначе полная
#                   сборка не встанет поверх установщика
# JP_PASS — пароль ключа, JP_ALIAS — alias (по умолчанию первый в файле ключа).
# JPS_URL и JPS_PIN — адрес сервера обновлений (https://адрес:порт) и пин его сертификата
# (команда `jetpatchserv pin` на сервере).
# Результат: out/jetpatchclient-<версия>.apk
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
IN=${IN:-$ROOT/inputs}
OUT=${OUT:-$ROOT/out}
APKTOOL=${APKTOOL:-$IN/apktool.jar}
JADX_JAR=${JADX_JAR:-$IN/jadx-1.5.1-all.jar}
JP_KEY=${JP_KEY:-$IN/jetpatch.p12}
: "${JP_PASS:?укажите пароль ключа JetPatch в JP_PASS}"
export JP_PASS
JP_ALIAS=${JP_ALIAS:-$(LC_ALL=C keytool -list -keystore "$JP_KEY" -storepass:env JP_PASS 2>/dev/null | sed -n 's/^\([^,]*\),.*PrivateKeyEntry.*/\1/p' | head -n 1)}
: "${JP_ALIAS:?не найден ключ в $JP_KEY}"
: "${JPS_URL:?укажите адрес сервера в JPS_URL}"
: "${JPS_PIN:?укажите пин сертификата сервера в JPS_PIN}"
CP="$APKTOOL:$JADX_JAR"
JDK=${JDK:-$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")}
FW="$ROOT/app/src/vad/dashing/winpatch/OnlineFw.java"
VERSION=$(sed -n 's/.*String VERSION = "\(.*\)";.*/\1/p' "$FW")
CODE=$(sed -n 's/.*int CODE = \([0-9]*\);.*/\1/p' "$FW")
W="$OUT/work"
rm -rf "$W"
mkdir -p "$W/tools" "$W/src" "$W/stubs" "$W/cls" "$W/stubcls" "$W/dex" "$W/apk/res" "$OUT"
javac -nowarn -cp "$CP" -d "$W/tools" "$ROOT"/tools/*.java

# исходники; адрес сервера и пин вписываются в копию OnlineConfig в замаскированном виде
P=vad/dashing/winpatch
cp -r "$ROOT/app/src/." "$W/src/"
python3 "$ROOT/tools/online_cfg.py" "$W/src/$P/OnlineConfig.java" "$JPS_URL" "$JPS_PIN"
# заглушки Android — только чтобы скомпилировать
cp -r "$ROOT/app/stubs/." "$W/stubs/"
javac --release 8 -nowarn -d "$W/stubcls" $(find "$W/stubs" -name '*.java')
javac --release 8 -nowarn -Xlint:none -cp "$W/stubcls" -d "$W/cls" $(find "$W/src" -name '*.java')
java -cp "$JADX_JAR" com.android.tools.r8.D8 --min-api 28 --release --lib "$JDK" --output "$W/dex" $(find "$W/cls" -name '*.class')

# APK: манифест, значок, название, код
cp "$ROOT/app/AndroidManifest.xml" "$W/apk/"
cp -r "$ROOT/app/res/." "$W/apk/res/"
python3 "$ROOT/tools/seed.py" "${JP_APK:-$IN/JetPatch-2.4.3-V00.05.09.apk}" "$W/apk/assets/jetpatch.base"
cat > "$W/apk/apktool.yml" <<YML
version: 2.10.0
apkFileName: jetpatchclient-$VERSION.apk
isFrameworkApk: false
usesFramework:
  ids:
  - 1
  tag: null
sdkInfo:
  minSdkVersion: 28
  targetSdkVersion: 28
packageInfo:
  forcedPackageId: 127
  renameManifestPackage: null
versionInfo:
  versionCode: $CODE
  versionName: $VERSION
resourcesAreCompressed: false
sharedLibrary: false
sparseResources: false
doNotCompress:
- classes.dex
- base
- resources.arsc
- png
YML
java -cp "$CP:$W/tools" Bak "$W/dex/classes.dex" "$W/apk/smali" >/dev/null
java -jar "$APKTOOL" b "$W/apk" -o "$W/unsigned.apk" >/dev/null
java -cp "$CP:$W/tools" Sign "$W/unsigned.apk" "$OUT/jetpatchclient-$VERSION.apk" "$JP_KEY" "$JP_ALIAS" 28
java -cp "$CP:$W/tools" Verify "$OUT/jetpatchclient-$VERSION.apk" 28 | head -1
ls -l "$OUT/jetpatchclient-$VERSION.apk"
