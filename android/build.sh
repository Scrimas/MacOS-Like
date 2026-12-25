#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds the MacOS-Like app (app/), which draws an icon pack of the phone's apps,
# installs it and adds new apps to it.
#
#   ./build.sh             the app to share: its pack is empty
#   ./build.sh icons.txt   with these icons in it: it names every app of the list,
#                          and holds their logos, so keep it to yourself
#
# Each line of the list is "package/activity [icon-name]", the activity as `adb
# shell cmd package query-activities --brief` prints it. With an icon name the
# app gets that icon of the installed MacOS-Like-Dark theme; without one, its own
# artwork (originals/, from pull-icons.sh) on a MacOS-Like tile. "@holes" as the
# name lets the tile show through its enclosed white areas too; "@page" turns
# artwork dark that is a white page (Sudoku).
set -euo pipefail
cd "$(dirname "$0")"

ICONS="${XDG_DATA_HOME:-$HOME/.local/share}/icons/MacOS-Like-Dark/apps/scalable"
PLATFORM="${ANDROID_HOME:?set it to the Android SDK}/platforms/android-36/android.jar"
LIST=${1:-/dev/null}
APK=macos-like${1:+-private}.apk

rm -rf build
mkdir -p build/res/{drawable-nodpi,values} build/assets build/app/{assets/theme,python}

WORK=() NAMES=
{
    echo '<resources>'
    while read -r component icon; do
        package=${component%%/*} activity=${component#*/}
        # Theme Park compares full class names, adb shortens them to ".Main"
        [[ $activity == .* ]] && activity=$package$activity
        src=originals/$package mode=
        if [[ $icon == @* ]]; then
            mode=${icon#@} icon=
        elif [ -n "$icon" ]; then
            src=$ICONS/$icon.svg
        fi
        # the home screen of OnePlus, OPPO and realme looks for this name
        drawable=${package//./_}
        drawable=${drawable,,}
        NAMES+="<item>$drawable</item>"
        WORK+=("$drawable"$'\t'"$src"$'\t'"$mode")
        echo "  <item component=\"ComponentInfo{$package/$activity}\" drawable=\"$drawable\"/>"
    done < "$LIST"
    echo '</resources>'
} > build/assets/appfilter.xml
# those phones only draw what this lists
echo "<resources><string-array name=\"icon_pack\">$NAMES</string-array></resources>" > build/res/values/icon_pack.xml

# These get the theme's icon, by package: which activity starts Telegram is up to its user
for app in org.telegram.messenger=telegram com.discord=discord md.obsidian=obsidian; do
    WORK+=("${app%=*}"$'\t'"../prebuilt/Dark/apps/scalable/${app#*=}.svg"$'\t')
done

# The tiles are drawn by setup.sh's own code: step_5 with tiles.py in place of
# its main part, which starts at make().
eval "$(sed -n '/^# >>> look$/,/^# <<< look$/p; /^# >>> tiles$/,/^# <<< tiles$/p' ../setup.sh)"
grep -q '^def make(line):$' ../setup.sh || { echo "setup.sh's step_5 has no make() any more" >&2; exit 1; }
python3() {
    { sed '/^def make(line):$/,$d'; cat tiles.py; } > build/tiles.py
    command python3 build/tiles.py "${@:2}"
    # the app runs the same code: the same arguments, but no icons to make yet
    { command python3 -c 'import sys; print("import sys; sys.argv =", sys.argv)' "${@:2:2}" /dev/null "${@:5}"
      cat build/tiles.py; } > build/app/python/tiles.py
}
# shellcheck disable=SC2034  # step_5 reads them
OUT_LIGHT='' OUT_DARK='' KEEP_DARK_FILE=/dev/null FORCE_GLYPH_FILE=/dev/null
step_5
mv build/res/drawable-nodpi/*.*.png build/app/assets/theme/   # named after a package, not a drawable

cp app/src/main/res/drawable-nodpi/icon.png build/res/drawable-nodpi/
aapt2 compile --dir build/res -o build/res.zip
aapt2 link -I "$PLATFORM" --manifest AndroidManifest.xml -A build/assets -o build/app/assets/pack.apk build/res.zip
app/gradlew --project-dir app --quiet assembleRelease
cp app/build/outputs/apk/release/macos-like-release.apk "$APK"
echo "built $PWD/$APK"
