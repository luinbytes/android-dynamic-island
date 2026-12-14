# Development handoff

Updated 2026-12-14. This is an agent working note; recheck Git, PR, device and clock state before relying on it.

- Work is on `erm/peaceful-lamport-wa3ffq`, targeting `spec/ios27-android17-pixel`. Do not merge or release without explicit authority.
- The app was rebuilt on this branch. Only timer storage and alarm scheduling (`AppTimerRepository`, `TimerAlarmScheduler`, the two timer receivers) and the media session watcher survive from the earlier prototype. Start with [product decisions](../docs/product/01-product-decisions.md) and the README for the architecture.
- Data flow: `sources/*` adapters report facts to `core/IslandStateEngine`, which publishes an `IslandSnapshot`; `geometry/IslandGeometry` turns that plus a `DisplaySpec` into an `IslandLayout`; `ui/scene/IslandScene` draws it; `overlay/IslandOverlay` hosts it. `IslandRuntime` in `IslandApplication.kt` wires these together.
- Build with JDK 17: `./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. Render every sample state on every device preset with `./gradlew :app:testDebugUnitTest -Pisland.gallery` and look in `app/build/island-gallery`.
- Verified so far: unit tests, lint, and rendered gallery images for all cutout presets. The app installs and launches on an API 34 emulator without crashing, but that emulator ran without hardware acceleration and was too slow to exercise the overlay, gestures, permissions flow or services. Nothing has been checked on a physical phone since the rebuild.
- Still to check on real hardware: both drawing layers, touch pass through around the Island, the lock screen, rotation, fullscreen hiding, media controls, call actions, timer alarms after reboot, and at least one phone of each cutout kind.
- Known platform limits: with the standard overlay layer the status bar draws above the Island and takes touches in its strip, and nothing shows on the lock screen; the accessibility layer is the fix and the setup screen says so. Call button roles are guessed from English action labels when the notification does not use `CallStyle`.
- Earlier Samsung evidence in `docs/verification` describes the previous prototype, not this build.
