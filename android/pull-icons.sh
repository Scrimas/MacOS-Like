#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Fetches into originals/ the phone's own icon for every icons.txt line that
# names no theme icon. Needs the phone on adb (ANDROID_SERIAL picks one of
# several) and a JDK's javac (JAVAC=/path/to/javac when it isn't on PATH).
set -euo pipefail
cd "$(dirname "$0")"

PLATFORM="${ANDROID_HOME:?set it to the Android SDK}/platforms/android-36/android.jar"
CLASS=io/github/scrimas/macoslike/IconDump
TMP=$(mktemp -d)
phone=$(adb shell mktemp -d /data/local/tmp/macos-like.XXXXXX)
trap 'rm -rf "$TMP"; adb shell rm -r "$phone"' EXIT
mapfile -t apps < <(awk 'NF == 1 || $2 ~ /^@/ { print $1 }' icons.txt)

"${JAVAC:-javac}" -nowarn --release 8 -cp "$PLATFORM" -d "$TMP" "app/src/main/java/$CLASS.java"
d8 --min-api 26 --lib "$PLATFORM" --output "$TMP" "$TMP/$CLASS.class"

adb push "$TMP/classes.dex" "$phone/" > /dev/null
# quoted for the phone's shell: YouTube's activity is Shell$HomeActivity
adb shell "mkdir $phone/originals && CLASSPATH=$phone/classes.dex app_process / ${CLASS//\//.} $phone/originals $(printf "'%s' " "${apps[@]}")"
rm -rf originals
adb pull "$phone/originals" . > /dev/null
