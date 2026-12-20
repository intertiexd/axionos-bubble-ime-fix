# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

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

[1.0.0]: https://github.com/intertiexd/axionos-bubble-ime-fix/releases/tag/v1.0.0
