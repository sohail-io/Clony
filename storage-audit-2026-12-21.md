# Storage audit — 2026-12-21

## Current disk state

At the initial audit, the data volume reported **460 GiB total, 440 GiB used, and 243 MiB available** (100% capacity), and the Pixel 8 Pro Android emulator refused to start. After clearing Xcode's regenerable caches, it reports **460 GiB total, 391 GiB used, and 49 GiB available** (89% capacity).

## Largest measured locations

| Location | Size | Largest contents observed |
| --- | ---: | --- |
| `~/Library/Developer` | 79 GiB before cleanup; about 57 GiB estimated now | Xcode about 36 GiB after cleanup (DerivedData and DocumentationCache removed); CoreSimulator 21 GiB |
| `~/Library/Android/sdk` | 28 GiB | Android system images 19 GiB; NDK 5.9 GiB |
| `~/.android/avd` | 42 GiB | Pixel 8 Pro 24 GiB; Pixel 9a 19 GiB |
| `~/Downloads` | 29 GiB | Tailo-main 9.1 GiB; GymDesk 3.6 GiB; ClonyCode 3.5 GiB; FlutterStarterPack 2.9 GiB |
| `~/Library/Caches` | at least 29 GiB | Google 11 GiB; SwiftPM 5.9 GiB; Codex 3.1 GiB; JetBrains 2.2 GiB |
| `~/.gradle` | 18 GiB | Gradle caches 12 GiB; `.tmp` 2.5 GiB; JDKs 1.9 GiB |
| `~/Documents` | 2.1 GiB | — |
| `~/Movies` | 977 MiB | — |
| `~/Desktop` | 447 MiB | — |

### Xcode detail

- iOS DeviceSupport: 28 GiB
- DerivedData: 20 GiB before cleanup; removed
- DocumentationCache: 1.0 GiB before cleanup; removed
- `~/Library/Caches/com.apple.dt.Xcode`: 6.2 MiB before cleanup; removed
- Archives: 6.8 GiB
- CoreSimulator device data: 21 GiB
- `CoreSimulator/Caches`: 0 B; no space to reclaim there

### Android Studio cache detail

The 11 GiB under `~/Library/Caches/Google` is mainly Android Studio cache data: 4.3 GiB for version 2025.1.2, 2.8 GiB for 2026.1.4, and 2.4 GiB for 2026.1.1. Chrome cache data accounts for another 1.6 GiB there.

## Review candidates

The biggest remaining places to review are old Xcode device support and archives, unused CoreSimulator devices, unused Android virtual devices, old Android Studio caches, and large folders in Downloads. Removing or clearing these can delete local simulator state or trigger rebuilds, re-indexing, or downloads, so confirm each target is still needed before cleanup.

## Scope and method

Sizes were measured with `df` and `du` against accessible folders. macOS denied access to some protected Apple folders during the whole-home scan, so this is a measured inventory of the largest accessible locations, not a complete accounting of the space in use. Cache totals are lower bounds where the command reported inaccessible entries. Xcode's DerivedData, DocumentationCache, and `com.apple.dt.Xcode` cache were removed after the initial audit; simulator device data was left intact.
