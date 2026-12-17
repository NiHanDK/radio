#!/bin/bash
# Ubuntu: apt install aapt apksigner zipalign dalvik-exchange libandroid-23-java openjdk-21-jdk-headless
set -e
cd "$(dirname "$0")"
J=/usr/lib/android-sdk/platforms/android-23/android.jar
rm -rf out && mkdir -p out/gen out/cls
aapt package -f -m -J out/gen -M AndroidManifest.xml -S res -I $J -F out/a.apk
javac -encoding UTF-8 -nowarn -source 8 -target 8 -bootclasspath $J -d out/cls $(find src out/gen -name '*.java')
dalvik-exchange --dex --min-sdk-version=23 --output=out/classes.dex out/cls
(cd out && zip -q a.apk classes.dex && zipalign -f 4 a.apk b.apk)
[ -f sign.jks ] || keytool -genkeypair -keystore sign.jks -storepass tworadio -alias k -keyalg RSA -keysize 2048 -validity 10000 -dname CN=TwoRadio
apksigner sign --ks sign.jks --ks-pass pass:tworadio --min-sdk-version 23 --out Radio.apk out/b.apk
apksigner verify -v --min-sdk-version 23 Radio.apk
