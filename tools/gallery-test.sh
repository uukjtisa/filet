#!/usr/bin/env bash
# The test subject for Send to native index and Hide from / Show in gallery apps.
#
# Puts a folder in Download with three pictures and prints what the phone's media index holds
# for each, which is what every gallery app reads:
#
#   known.png        scanned, so it is in the index: Send to native index should NOT be offered
#   missing.png      pushed and never scanned, so the index has no row or a stale one (0 bytes,
#                    no type): Send to native index SHOULD be offered, and pressing it puts it in
#   hide-me/pic.png  in the gallery, in a folder of its own to hide and show again
#
#   ./tools/gallery-test.sh stage   [serial]   make the folder (and start again from scratch)
#   ./tools/gallery-test.sh look    [serial]   print the index rows again: run it after each press
#   ./tools/gallery-test.sh clean   [serial]   take the folder away
#
# Touches nothing outside Download/filet-gallery-test, installs nothing, uninstalls nothing.
set -uo pipefail

ADB="${ADB:-D:/Android-SDK/platform-tools/adb.exe}"
WHAT="${1:-look}"
SERIAL="${2:-${ANDROID_SERIAL:-9PE0222816001902}}"
DIR=/storage/emulated/0/Download/filet-gallery-test

dev() { MSYS_NO_PATHCONV=1 "$ADB" -s "$SERIAL" shell "$@" | tr -d '\r'; }

# A 1x1 picture. Small, but a real PNG, which is all the scanner needs to call it an image.
PNG='iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=='

# The media provider's package: the mainline module where there is one.
provider() {
    local p
    p="$(dev "pm list packages" | sed -n 's/^package://p' | grep -E 'providers\.media(\.module)?$' | sort | tail -1)"
    echo "${p:-com.android.providers.media}"
}

# Ask the media provider to scan one path, the way an app's MediaScannerConnection does.
scan() {
    dev "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -p $(provider) -d file://$1" >/dev/null
}

# One line per file: path, size and type as the index has them, and what that means.
look() {
    if [ -z "$(dev "ls -d $DIR 2>/dev/null")" ]; then
        echo "No $DIR yet. Run: ./tools/gallery-test.sh stage"
        return 1
    fi
    local rows
    rows="$(dev "content query --uri content://media/external/file --projection _data:_size:media_type --where \"_data LIKE '$DIR/%'\"")"
    printf '%-22s %-7s %-6s %s\n' "file" "bytes" "type" "what galleries make of it"
    for f in known.png missing.png hide-me/pic.png; do
        local line size type disk what
        line="$(printf '%s\n' "$rows" | grep -F "_data=$DIR/$f," | head -1)"
        size="$(printf '%s' "$line" | sed -n 's/.*_size=\([^,]*\).*/\1/p')"
        type="$(printf '%s' "$line" | sed -n 's/.*media_type=\([^,]*\).*/\1/p')"
        disk="$(dev "stat -c %s $DIR/$f 2>/dev/null")"
        if [ -z "$disk" ]; then what="not on the phone"
        elif [ -z "$line" ]; then what="NOT in the index: Send to native index should be offered"
        elif [ "$f" = hide-me/pic.png ] && [ -n "$(dev "ls $DIR/hide-me/.nomedia 2>/dev/null")" ]; then
            what="hidden (hide-me has a .nomedia)"; [ "$type" != 0 ] && what="$what, index not caught up yet"
        elif [ "$size" = 0 ] || [ "$size" = NULL ] || [ "$type" = 0 ] || [ "$type" = NULL ]; then
            what="stale row: Send to native index should be offered"
        else what="in the gallery"
        fi
        printf '%-22s %-7s %-6s %s\n' "$f" "${size:--}" "${type:--}" "$what"
    done
    echo "(type 1 = picture, 0 = not media; bytes as the index has them)"
}

case "$WHAT" in
stage)
    tmp="$(mktemp -d)"
    printf '%s' "$PNG" | base64 -d > "$tmp/p.png"
    dev "rm -rf $DIR && mkdir -p $DIR/hide-me"
    for f in known.png missing.png hide-me/pic.png; do
        MSYS_NO_PATHCONV=1 "$ADB" -s "$SERIAL" push "$tmp/p.png" "$DIR/$f" >/dev/null || { echo "push failed: $f"; exit 1; }
    done
    rm -rf "$tmp"
    scan "$DIR/known.png"
    scan "$DIR/hide-me/pic.png"
    sleep 3
    look
    echo
    if dev "content query --uri content://media/external/file --projection media_type:_size --where \"_data='$DIR/missing.png'\"" | grep -q "media_type=[1-9].*_size=[1-9]\|_size=[1-9].*media_type=[1-9]"; then
        echo "This phone indexed missing.png on its own, so the Send to native index half can't be set up here."
        echo "Hide and Show still can."
    fi
    cat <<EOF
Now in Filet, Download/filet-gallery-test:
 1. Hold known.png. Look for: no Send to native index.
 2. Hold missing.png > Send to native index. Look for: "Sent to the native index. Your apps can see it in a few seconds."
 3. Hold the hide-me folder > Hide from gallery apps. Then hold pic.png inside it.
    Look for: a dim "Hidden from gallery by this folder" naming hide-me, and no Send to native index.
 4. Run: ./tools/gallery-test.sh look
    Look for: missing.png "in the gallery", pic.png "hidden".
 5. Hold hide-me > Show in gallery apps, then run look again. Look for: pic.png "in the gallery".
EOF
    ;;
look) look ;;
clean)
    dev "rm -rf $DIR"
    # Scanning a path that is gone is how its rows leave the index.
    scan "$DIR/known.png"; scan "$DIR/missing.png"; scan "$DIR/hide-me/pic.png"
    echo "Took away $DIR."
    ;;
*) echo "usage: gallery-test.sh stage|look|clean [serial]"; exit 2 ;;
esac
