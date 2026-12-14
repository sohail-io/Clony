# Installed APK entries for virtual copies

Clony keeps the guest app inside its virtual runtime under the guest's original
package name and a virtual user ID. The clone package name shown in Clone
Settings (for example, `com.zhiliaoapp.musically.clone1`) is a persisted alias;
Android's package manager cannot see that private mapping on its own.

When a copy is created, TikViral builds and installs a per-copy launcher APK
under that saved alias. Android's app entry forwards to TikViral, which resolves
the alias to the guest package and virtual user. The guest remains inside
BlackBox and keeps its original package identity, so TikViral's copy overrides
continue to apply.

After Android confirms the install, the alias can be used with package-manager
tools. For example, if the saved aliases are `com.zhiliaoapp.musically.clone1`
and `com.zhiliaoapp.musically.clone2`:

```sh
adb shell pm path com.zhiliaoapp.musically.clone1
adb shell monkey -p com.zhiliaoapp.musically.clone1 1
adb shell pm path com.zhiliaoapp.musically.clone2
adb shell monkey -p com.zhiliaoapp.musically.clone2 1
```

The alias must exactly match the package name saved for that clone in TikViral.
Remove an obsolete installed alias with `adb uninstall <old-alias>`.

## GenFarm clone IDs

Automation can also launch Clony's exported bridge activity directly. Pass
`package_name` as the guest app's original package and `clone_user_id` as either
the legacy numeric virtual user ID or a readable copy label such as `TikTok 1`:

```sh
adb shell am start -n com.tikviral/com.clony.AutomationLaunchActivity \
  --es package_name com.zhiliaoapp.musically \
  --es clone_user_id "TikTok 1"
```

For compatibility, GenFarm configurations that still send an integer continue
to select that exact virtual user:

```sh
adb shell am start -n com.tikviral/com.clony.AutomationLaunchActivity \
  --es package_name com.zhiliaoapp.musically \
  --ei clone_user_id 1
```

The readable form must match the app's displayed label and copy number. Clony
resolves it to the saved per-app copy assignment, then passes the numeric ID to
BlackBox. GenFarm must send `clone_user_id` as a string extra for the readable
form; Clony does not parse the whole JSON document or use `host_package` and
`wait_seconds` itself.
