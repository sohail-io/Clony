# Third-party notices

## BlackBox Reborn

Clony vendors the `Bcore`, `black-reflection`, and `compiler` modules from
[fdavids77/BlackBoxReborn](https://github.com/fdavids77/BlackBoxReborn) in
`third_party/BlackBoxReborn/`. The included upstream README describes the
project as GPL-3.0, while the included upstream `LICENSE` file contains the
Apache License 2.0 text. Both original files are retained. At the user's
direction, Clony distributes the combined project under GPL-3.0 and preserves
the upstream notices and Apache terms for the vendored source.

Clony modifications are documented in
[`third_party/BlackBoxReborn/CLONY_MODIFICATIONS.md`](third_party/BlackBoxReborn/CLONY_MODIFICATIONS.md).
The vendored Android manifest was narrowed to runtime networking and service
permissions, and internal proxy components were made non-exported where the
system does not need to bind them. Play Integrity interception was removed.

## NekoBox / sing-box proxy core

Clony includes NekoBox's GPL-3.0-or-later `libcore` source in
`proxy-engine/native/libcore/`, together with its upstream license. Clony packages the companion core AAR from the NekoBox 1.4.2
country-overlay build. Its archive digest, source revisions and source build
instructions are in [`proxy-engine/README.md`](proxy-engine/README.md).

## NekoBox Android interface

The NekoBox for Android 1.4.2 source is vendored in
[`third_party/NekoBoxForAndroid/`](third_party/NekoBoxForAndroid/) and built as
the `:nekobox` Android library module. Clony opens its native profile manager
from the NekoBox tab. The module compiles against the same core AAR packaged by Clony;
its Android app entry point was removed from the merged manifest, and resource
names that overlap Clony's app resources were prefixed. The upstream GPL-3.0
license and source notices are retained with the module.

## Other dependencies

The vendored annotation processor uses AutoService and JavaPoet. Their
respective artifacts carry their own license and notice terms; consult the
resolved dependency metadata before redistributing a release build.

Installable APK cloning uses [ARSCLib](https://github.com/REAndroid/ARSCLib),
licensed under Apache-2.0, to edit binary Android manifests, and Android's
`apksig` library, licensed under Apache-2.0, to sign rebuilt APKs. Their
upstream license texts are available in their source repositories.

## Mock GPS city coordinates

Clony bundles a selection of city names and coordinates from the
[GeoNames gazetteer](https://www.geonames.org/), licensed under
[Creative Commons Attribution 4.0](https://creativecommons.org/licenses/by/4.0/).
The SIM region presets use one populated place per region from the cities15000
extract and the Tokelau country extract. Capital records are preferred where available.
