#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ACE_SDK:-$HOME/tvbuild-tools/ace35}
bt=$sdk/android-15
r8=${R8_JAR:-$HOME/tvbuild-tools/r8.jar}
key=$sdk/ace5-tile.jks
if [[ ! -e "$key" ]]; then
  (umask 077; keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias ace5 -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Ace5 local tile")
fi
rm -rf build
mkdir -p build/{gen,classes,dex}
"$bt/aapt2" compile --dir res -o build/res.zip
"$bt/aapt2" link -I "$sdk/android.jar" --manifest AndroidManifest.xml --java build/gen --min-sdk-version 33 --target-sdk-version 35 -o build/base.apk build/res.zip
javac -encoding UTF-8 --release 8 -classpath "$sdk/android.jar" -d build/classes src/*.java build/gen/home/ace/blewake/*.java
jar cf build/classes.jar -C build/classes .
java -cp "$r8" com.android.tools.r8.D8 --min-api 33 --lib "$sdk/android.jar" --output build/dex build/classes.jar
(cd build/dex && zip -q -X ../base.apk classes.dex)
"$bt/zipalign" -f 4 build/base.apk build/aligned.apk
"$bt/apksigner" sign --ks "$key" --ks-pass pass:android --out build/BleWake.apk build/aligned.apk
"$bt/apksigner" verify build/BleWake.apk
