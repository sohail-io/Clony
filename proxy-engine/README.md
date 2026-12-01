# NekoBox proxy engine

This Android library embeds the reusable Go `libcore` from NekoBox and uses its
sing-box engine for each Clony virtual app process. Clony keeps its per-copy
proxy settings. The engine exposes a local SOCKS5 inbound to Clony's socket
hook and sends those connections through the configured SOCKS5 or HTTP outbound.

Clony packages the Java bindings and native engine from
`libs/nekobox-1.4.2-country-overlay.aar`. The archive comes from the build of
`NekoBox-1.4.2-country-overlay-universal.apk`; its ARM32 and ARM64 `libgojni.so`
files are rebuilt from `native/libcore` with 16 KB ELF and RELRO alignment.
Clony packages those ARM libraries, which are supported by its clone runtime.
The pinned archive SHA-256 is
`13e27c756a05d66777e2d35d3decafd0948b566be215ebded2c3b36a3189eb79`.

The corresponding Go sources are in `native/libcore/`. Developers can build a
local ARM archive with `:proxy-engine:buildEmbeddedCore` using the Android
SDK/NDK, Git, Go and the MatsuriDayo gomobile fork. Normal Android Studio
builds use the pinned project-local archive.

Source revisions: [NekoBox](https://github.com/MatsuriDayo/NekoBoxForAndroid),
[sing-box](https://github.com/MatsuriDayo/sing-box) at
`aed32ee3066cdbc7d471e3e0415c5134088962df`, and
[libneko](https://github.com/MatsuriDayo/libneko) at
`1c47a3af71990a7b2192e03292b4d246c308ef0b`. NekoBox's upstream build uses the
`master2` branch of [gomobile](https://github.com/MatsuriDayo/gomobile).

DNS follows NekoBox's default shape: clone DNS requests use HTTPS DNS through
the proxy, with a direct HTTPS resolver reserved for bootstrapping the remote
resolver address.

NekoBox's core can accept UDP locally, but an upstream SOCKS5 server must still
support UDP ASSOCIATE to carry UDP through that outbound. When it does not,
sing-box reports the UDP flow failure; clone traffic does not fall back
directly. TCP continues through the configured proxy.

NekoBox and its `libcore` are GPL-3.0-or-later. Revision pins and the upstream
license are retained here and in `../THIRD_PARTY_NOTICES.md`.
