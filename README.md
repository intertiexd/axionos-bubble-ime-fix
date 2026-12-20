# AxionOS Bubble IME Fix

A Vector / LSPosed module for AxionOS (Android 16 / `lineage-23.2`) that fixes Gboard / IME
windows spawning **behind** Android Chat Bubbles after using AxionOS Freeform / Edge Sidebar
pop-up windows.

Once the bug is triggered, the IME stays trapped behind the bubble until the device is
rebooted. This module hooks the offending `system_server` window-management paths and keeps
the window layer order intact, so the IME always comes back on top.

---

## Root cause

AxionOS `frameworks/base` commit `98bdd5ea` (`[axion_freeform] adding system_server
integration`) modifies `com.android.server.wm.Session` so that both

* `Session#bringToFront(IWindow)`
* `Session#bringToBack(IWindow, IWindow)`

call `WindowToken#positionChildAt(..., true /* includingParents */)`.

Passing `includingParents = true` hoists the freeform bubble token along with its parent
chain. In the AxionOS Freeform / Edge Sidebar pop-up case, `Leaf:3:12`
(`TYPE_APPLICATION_OVERLAY`, which includes `Bubbles!`) is permanently promoted above
`ImePlaceholder:13:14` (`ImeContainer` -> `InputMethod`) inside `AppZoomOut:2:14`, and
`SurfaceFlinger` keeps compositing in that order **until reboot** — no amount of
re-focusing, reopening the keyboard, or killing Gboard restores the IME, because the
`system_server` window hierarchy itself is now inverted.

### Before the fix

```text
AppZoomOut:2:14
  Leaf:3:12                  <- TYPE_APPLICATION_OVERLAY (Bubbles!)
  ImePlaceholder:13:14       <- ImeContainer -> InputMethod   (trapped underneath)
  Wallpaper:1:12

SurfaceFlinger (top -> bottom)
  Bubbles!                   # ...always above
  InputMethod
  Launcher
```

### After the fix

```text
AppZoomOut:2:14
  ImePlaceholder:13:14       <- ImeContainer -> InputMethod   (restored on top)
  Leaf:3:12                  <- TYPE_APPLICATION_OVERLAY (Bubbles!)
  Wallpaper:1:12

SurfaceFlinger (top -> bottom)
  InputMethod                # ...above
  Bubbles!
  Launcher
```

### What the module does

* Replaces `Session#bringToFront(IWindow)` and `Session#bringToBack(IWindow, IWindow)`.
* Only ever reorders with `includingParents = false`, so a token's parents are never hoisted.
* Clamps the target token inside `tokenParent#mChildren` to the highest / lowest index that
  still keeps it within its own window layer (`WindowToken#getWindowLayerFromType`),
  i.e. **layer-safe token reordering**.
* Calls `DisplayContent#assignWindowLayers(true)` and `scheduleAnimation()` so the new layer
  order is applied immediately.

---

## Requirements

* Rooted **AxionOS 2.x** device (Android 14–16; validated on Android 16 / `lineage-23.2`).
* **Vector** or **LSPosed** framework installed.

---

## Installation

1. Download
   [`AxionOS-Bubble-IME-Fix-v1.0.0.apk`](https://github.com/intertiexd/axionos-bubble-ime-fix/releases/latest)
   from the Releases page.
2. Install the APK on your device.
3. Enable **AxionOS Bubble IME Fix** in Vector / LSPosed and set its scope to
   **System Framework** (`android`).
4. Soft-reboot or reboot so the hook is loaded into `system_server`.

Verify the hook is active:

```sh
adb shell su -c 'logcat -d | grep AxionBubbleImeFix'
# [AxionBubbleImeFix] Hooked Session.bringToFront & bringToBack (includingParents=false)
```

---

## Building from source

The project uses a zero-Gradle build (plain `javac` + `d8` + `aapt2` + `zipalign` +
`apksigner`):

```sh
JAVA_HOME=/path/to/jdk17 ./build.sh
```

Requirements:

* **JDK 17** (`javac`, `keytool`)
* **Android SDK** with `build-tools` (`d8`, `aapt2`, `zipalign`, `apksigner`) and
  `platforms` (`android.jar`, API 34+)

The signed APK is written to `dist/AxionOS-Bubble-IME-Fix-v1.0.0.apk`.

---

## Companion Ace 6T / AxionOS fixes

* [`ace6t-axionos-camera-fix`](https://github.com/intertiexd/ace6t-axionos-camera-fix)
* [`ace6t-axionos-brightness-fix`](https://github.com/intertiexd/ace6t-axionos-brightness-fix)

---

## Credits

* **intertiexd** — module author, device testing and release engineering.
* **Antigravity (Gemini)** — live `WindowManager` / `SurfaceFlinger` root-cause analysis,
  `frameworks/base` audit (commit `98bdd5ea`), and hook implementation.

---

## License

[MIT](LICENSE) © 2026 intertiexd
