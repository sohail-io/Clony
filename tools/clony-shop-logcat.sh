#!/system/bin/sh
# Run with adb shell sh /data/local/tmp/clony-shop-logcat.sh while the copy is open.
# With a phone-local start time as the only argument, print a snapshot and exit.
set -eu
host_uid=$(cmd package list packages --user "$(am get-current-user)" -U com.clony |
    awk '$1 == "package:com.clony" {sub(/^uid:/,"",$2); print $2}')
[ -n "$host_uid" ] || { echo 'Clony is unavailable for the current user.' >&2; exit 1; }
pids=$(ps -An -o UID,PID,NAME | awk -v uid="$host_uid" '$1 == uid && ($3 == "com.ss.android.ugc.trill" || $3 == "com.zhiliaoapp.musically") { print $2 }')
count=$(printf '%s\n' "$pids" | awk 'NF {n++} END {print n+0}')
[ "$count" = 1 ] || { echo 'Open one TikTok copy in Clony. Exactly one running copy is required.' >&2; exit 1; }
if [ "$#" = 0 ]; then
    set -- -T 1
elif [ "$#" = 1 ]; then
    set -- -d -T "$1"
else
    echo 'Usage: clony-shop-logcat.sh ["MM-DD HH:MM:SS.mmm"]' >&2; exit 1
fi
logcat --pid="$pids" -v threadtime "$@" Forest_null:V Forest_GeckoFetcher:V ClonyCloneProxy:I chromium:W AndroidRuntime:E '*:S' |
awk '
function emit(label) { print $1, $2, label; fflush() }
/Forest_null.*could not get any valid access key from remote settings/ { emit("Forest: could not get any valid access key from remote settings"); next }
/Forest_GeckoFetcher.*download failed.*channel = oec-captcha-ttweb,/ {
    asset = /index\.html/ ? "HTML" : (/\.js/ ? "JavaScript" : "resource")
    emit("Gecko: verification " asset " download failed"); next
}
/Forest_GeckoFetcher.*invalid channel/ { emit("Gecko: invalid channel"); next }
/ClonyCloneProxy.*event=tcp_route/ && /destination_port=443 / && /result=(tunneled|failed) / {
    emit(/result=tunneled / ? "Proxy: port 443 tunnel established" : "Proxy: port 443 tunnel failed"); next
}
match($0,/net::ERR_[A-Z_]+/) { emit("WebView: " substr($0,RSTART,RLENGTH)); next }
/SSLPeerUnverifiedException|SSLHandshakeException|CertPathValidatorException/ {
    match($0,/SSLPeerUnverifiedException|SSLHandshakeException|CertPathValidatorException/); emit(substr($0,RSTART,RLENGTH)); next
}'
