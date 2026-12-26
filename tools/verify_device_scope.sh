#!/system/bin/sh
# 端末ごとに一度だけ呼び出し、APK の目録を端末内で絞り込む。
export LC_ALL=C TZ=UTC0
set -f
busybox=/data/adb/ksu/bin/busybox
if [ -x "$busybox" ]; then
    list_apk() { "$busybox" unzip -l "$1"; }
else
    list_apk() { unzip -l "$1"; }
fi

# 未導入とパス取得失敗を区別し、分割 APK もパッケージマネージャーから取得する。
installed=$(cmd package list packages --user current) || exit 1
[ -n "$installed" ] || exit 1
newline='
'
scan() {
    for package in "$@"; do
        case "$newline$installed$newline" in
            *"${newline}package:$package$newline"*) ;;
            *) continue ;;
        esac
        if ! paths=$(cmd package path --user current "$package") || [ -z "$paths" ]; then
            echo "@error $package"
            continue
        fi
        echo "@package $package" || return
        IFS=$newline
        for line in $paths; do
            path=${line#package:}
            echo "@apk $path" || return
            list_apk "$path" || echo "@error $package $path"
        done
    done
    echo "@done"
}

# 一覧のサイズ・日付・時刻を取り除き、ファイル名の境界を厳密に比較する。
check_group() {
    scan "$@" | grep -iF -e '@' -e 'libpairipcore.so' -e 'assets/lspatch/' | awk '
    /^@package / { package = $2; packages++; next }
    /^@apk / { path = substr($0, 6); files++; next }
    /^@error / { print; errors++; next }
    /^@done$/ { done = 1; next }
    /^[[:space:]]*[0-9]+[[:space:]]/ {
        name = tolower($0)
        sub(/^[[:space:]]*[0-9]+[[:space:]]+[-0-9]+[[:space:]]+[0-9:]+[[:space:]]+/, "", name)
        if (name ~ /(^|\/)libpairipcore\.so$/) kind = "PAIRIP"
        else if (name ~ /^assets\/lspatch\//) kind = "LSPATCH"
        if (kind) {
            print "BLOCK", package, path, kind
            exit 42
        }
    }
    END {
        if (!kind && done && !errors) print "OK", packages+0, files+0
        else if (!kind) exit 1
    }
'
}

# 大きい APK の目録を並行して読めるよう、対象を交互に二組へ分ける。
first=""
second=""
for package in "$@"; do
    next="$first $package"
    first=$second
    second=$next
done
check_group $first &
child=$!
check_group $second
result=$?
wait "$child" || exit 1
exit "$result"
