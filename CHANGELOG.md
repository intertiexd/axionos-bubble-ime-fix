# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.1.1] - 2026-12-25

### Fixed

- **All-or-nothing hook activation:** Resolves all four `void` signatures up front, keeps callbacks gated behind `volatile boolean ready` until all four hooks succeed, and calls `unhook()` in reverse order on any partial registration failure (updated compile-only `XC_MethodHook.Unhook` stub accordingly).
- Documented the verified AxionOS 2.9 `WindowContainer#positionChildAt` non-propagation invariant for concrete interior indices.

### Build

- Added `release.properties` and `verify-apk.sh` pinning the release signing certificate SHA-256, package/version metadata, and DEX stub exclusion; disabled silent keystore auto-generation and switched `apksigner` to `env:` password passing.
- Hardening & release verification by **ChatGPT Astra**, live verification by **Gemini Neon** (building on **Claude Opus**'s `v1.1.0` review).

## [1.1.0] - 2026-12-22

### Changed

- **Architectural redesign: `XC_MethodReplacement` -> non-invasive `XC_MethodHook`.**
  `Session#bringToFront(IWindow)` and `Session#bringToBack(IWindow, IWindow)` are no longer
  replaced. They are only observed with an `XC_MethodHook` that maintains a re-entrant
  `ThreadLocal<Integer>` depth counter (`SESSION_REORDER_DEPTH`, incremented in
  `beforeHookedMethod`, unwound and removed in `afterHookedMethod` so pooled Binder threads
  never retain state). Interception happens in `DisplayArea#positionChildAt(int,
  WindowContainer, boolean)` and `WindowContainer#positionChildAt(int, WindowContainer,
  boolean)`, which are strict no-ops unless that depth counter is non-zero on the current
  thread.
- All original AxionOS `Session` logic now runs untouched: global lock handling, Binder
  identity clearing, `windowForClient`, layer assignment (`assignWindowLayers`), animation
  scheduling (`scheduleAnimation`) and any future upstream focus / input / transition code.
- Multi-freeform window stacking inside `Leaf:3:12` is fully preserved, while `DisplayArea`
  hoisting (bubble token above `ImePlaceholder:13:14`) stays strictly blocked and
  `WindowToken` moves are clamped to the highest / lowest index their own window layer allows.
  `includingParents` is forced to `false` so reordering never propagates past the
  `DisplayArea` boundary.

### Fixed

- **Safe no-op fallback on layer-lookup failure.** When a token's layer cannot be determined
  (for example a non-`WindowToken` child, a missing `getWindowLayerFromType`, or a `null`
  `mChildren` list), the move is now cancelled with `param.setResult(null)` instead of
  jumping to `Integer.MAX_VALUE` / `Integer.MIN_VALUE`.
- **Return-type verification before hooking.** Every target method is resolved with
  `XposedHelpers.findMethodExact` and only hooked when `method.getReturnType() == void.class`;
  non-`void` methods are skipped with a tagged warning. `Session` hooks are only armed when
  both `positionChildAt` hooks were installed successfully.
- **Rate-limited runtime error logging.** Runtime errors go through an `AtomicInteger`
  (`ERROR_LOG_COUNT`) with a `MAX_ERROR_LOGS = 5` cap: up to five errors are logged, the sixth
  emits a single suppression notice, and everything after that is silent. Initialisation logs
  are never suppressed.

### Build

- Build hardening: the APK version is single-sourced from `android:versionName` in
  `AndroidManifest.xml` (no more hardcoded `VERSION`), `KS_PASS` is now required via the
  environment with no default, JDK 17 is auto-detected (`/usr/libexec/java_home -v 17`,
  `$HOME/Library/Android/jdk17/*/Contents/Home`, `/opt/homebrew/opt/openjdk@17`) when
  `JAVA_HOME` is unset, and `apksigner` runs with `--v4-signing-enabled false` plus cleanup so
  no `.apk.idsig` file is left in `dist/`.
- `xposeddescription` shortened to
  "Fixes floating Gboard spawning behind Android Chat Bubbles on AxionOS without breaking
  freeform stacking."

## [1.0.0] - 2026-12-20

### Added

- Initial public release of **AxionOS Bubble IME Fix**, a Vector / LSPosed module for AxionOS.
- Hooks `com.android.server.wm.Session#bringToFront(IWindow)` and
  `com.android.server.wm.Session#bringToBack(IWindow, IWindow)` in the `android`
  (`system_server`) process.
- Replaces both methods with implementations that only ever reorder window tokens using
  `positionChildAt(..., includingParents = false)`, so no token parent chain is ever hoisted
  along with the caller.
- Adds layer-safe token reordering: the target token is clamped inside
  `tokenParent#mChildren` to the highest / lowest index that keeps it within its own window
  layer (`WindowToken#getWindowLayerFromType`), so `Leaf:3:12` (`TYPE_APPLICATION_OVERLAY`,
  including `Bubbles!`) can never climb above `ImePlaceholder:13:14`
  (`ImeContainer` -> `InputMethod`) inside `AppZoomOut:2:14`.
- Mirrors `Session#bringToBack`'s sibling placement (`positionBelow`) while keeping
  `includingParents = false`, and calls `DisplayContent#assignWindowLayers(true)` /
  `scheduleAnimation()` so layers are recomputed immediately after the reorder.
- Fixes Gboard / IME windows spawning behind Android Chat Bubbles after using AxionOS
  Freeform / Edge Sidebar pop-up windows, which previously persisted until reboot.

### Notes

- Module scope: `System Framework` (`android`).
- Requires a rooted AxionOS 2.x device (Android 14–16) with Vector or LSPosed installed.

[1.1.1]: https://github.com/intertiexd/axionos-bubble-ime-fix/compare/v1.1.0...v1.1.1
[1.1.0]: https://github.com/intertiexd/axionos-bubble-ime-fix/compare/v1.0.0...v1.1.0
[1.0.0]: https://github.com/intertiexd/axionos-bubble-ime-fix/releases/tag/v1.0.0
