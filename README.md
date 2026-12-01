# TikViral

TikViral creates local app copies using an embedded Android virtualization
runtime. By default, each copy is installed into its own virtual container.
You can also add another installed app to an existing container. Apps in the
same container share its virtual account services, while each package keeps
separate app data. Cloning does not copy the original app's private data, and
happens on the device without a cloning backend.

Each copy has an installable per-copy APK with the source app's icon and a
numbered name such as **TikTok 1**. Android installs that APK as the copy's app
entry. It opens the assigned guest inside TikViral's BlackBox runtime, where the
copy's build-property, device, network, proxy, and location overrides are
applied. The guest app does not run as a standalone repackaged TikTok APK.

The same shared clone and override path supports both TikTok package IDs:
`com.ss.android.ugc.trill` and `com.zhiliaoapp.musically`. The installed copy
APK uses TikViral's signer and a distinct package alias to launch the selected
virtual user. Android may still restrict app behavior that depends on the
publisher's signature, Play Integrity, the original package identity, or
server-side checks.

NekoBox for Android is integrated as the third tab. It opens NekoBox's native
profile manager and proxy controls inside the Clony app.

## Current limits

- TikViral supports up to 10 copies per source app. Each installed copy APK is
  separately managed by Android and can be removed from Android's app settings.
  It launches the virtual copy, so the app's override settings remain in effect.
- Copies created by older versions can still have a legacy home-screen shortcut
  or generic launcher. New copies install per-copy APK entries and do not create
  Android pinned shortcuts.
- The runtime imports the installed base APK and split APKs. App compatibility
  still depends on the package format and the runtime's Android API support.
- App compatibility depends on the runtime's Android API and app-specific
  requirements. A clone may need a fresh sign-in, and some permissions or system
  integrations are not forwarded yet.
- When Google Play Services is installed on the device, Clony installs the real
  Play Services and Google Services Framework packages into each virtual user
  for sign-in compatibility. If that setup is unavailable, Clony reports it
  after clone creation; apps that require those services may not work.
- Clony does not solve or suppress reCAPTCHA challenges, or rewrite Play
  Integrity results. Complete CAPTCHA challenges normally when they are shown.
  Apps may still reject a clone when their checks require the original package
  or signing certificate.
- An earlier on-device investigation on a Pixel 8a running Android 16 / API 36
  found clone-creation failures related to hidden activity and package-signing
  fields used by the virtual runtime. The installer now imports split APKs too,
  but API 36 runtime compatibility still needs on-device verification. The
  readiness badge can say "ready" even though clone hooks are unavailable. See the
  [on-device investigation](reverse-engineering/clone-app/README.md#clony-on-device-runtime-test).
- The host target SDK is 28 to support this runtime's hidden-API reflection.
  The build is intended for local research and sideloading, not Play publishing.

## Build

Build the debug APK with `./gradlew :app:assembleDebug`. The build packages a
launcher APK template used to generate a uniquely named app APK for each copy.
It also keeps legacy launcher templates for copies created with older Clony
versions. The vendored runtime uses Android NDK `28.2.13676358`; Gradle resolves
its Android and annotation processor dependencies through Google Maven and
Maven Central.

See [third-party notices](THIRD_PARTY_NOTICES.md) for licensing and runtime
modifications.
