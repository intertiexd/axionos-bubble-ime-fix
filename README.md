# AxionOS Bubble IME Fix

An **LSPosed (Xposed)** module for **AxionOS** that fixes the **Gboard floating keyboard** spawning **behind** Android Chat Bubbles.

**Tested on:** AxionOS 2.9 (Android 16 / `lineage-23.2`) · OnePlus Ace 6T (`PLR110`) · Vector `v2.2` / ReZygisk `v1.0.0`

> **Compatibility:** Tested on **AxionOS 2.9 (Android 16)** with Gboard; other IMEs or Android versions are **untested** (the module checks class/method signatures and `void` return types at boot and disables itself safely on mismatch).

---

## Root Cause

AxionOS `frameworks/base` commit `98bdd5ea` (`[axion_freeform] adding system_server integration`) adds `Session#bringToFront(IWindow)` and `Session#bringToBack(IWindow, IWindow)` calling `positionChildAt(..., true /* includingParents */)`.

Propagating `includingParents = true` past the `DisplayArea` boundary hoists `Leaf:3:12` (`TYPE_APPLICATION_OVERLAY`, which holds `Bubbles!`) above `ImePlaceholder:13:14` (`ImeContainer` → `InputMethod`) inside `AppZoomOut:2:14`. Once inverted, `SurfaceFlinger` composites the keyboard behind chat bubbles **until reboot** — reopening Gboard or refocusing the bubble cannot recover it.

### Before vs. After

```text
Before (inverted until reboot)               After (with this module)
AppZoomOut:2:14                              AppZoomOut:2:14
  Leaf:3:12            <- Bubbles!             ImePlaceholder:13:14  <- InputMethod (on top)
  ImePlaceholder:13:14 <- InputMethod          Leaf:3:12             <- Bubbles!
  Wallpaper:1:12                               Wallpaper:1:12
```

---

## How It Works (`v1.1.0`)

Instead of replacing AxionOS's methods, `v1.1.0` uses a surgical, non-invasive `XC_MethodHook` design:

* **Observes `Session#bringToFront` & `Session#bringToBack`** with a re-entrant `ThreadLocal<Integer>` depth counter (auto-removed at `0` so pooled Binder threads never leak state). All original AxionOS logic — locking, `assignWindowLayers(true)`, `scheduleAnimation()`, and any future upstream additions — runs untouched.
* **Intercepts `DisplayArea#positionChildAt` & `WindowContainer#positionChildAt`** only while that thread-local counter is active:
  * Cancels any attempt to reposition a `DisplayArea` itself (`Leaf:3:12` can never climb above `ImePlaceholder:13:14`).
  * Forces `includingParents = false` at the `DisplayArea` boundary so recursion stops there.
  * Layer-clamps `WindowToken` top/bottom moves inside `Leaf:3:12` (using `WindowToken#getWindowLayerFromType()`), preserving multi-freeform window stacking while preventing lower-layer tokens from jumping over higher-layer siblings. If layer lookup fails, the move is cancelled safely instead of falling back to `MAX_VALUE` / `MIN_VALUE`.
* **Fails closed:** Verifies `void` return types before hooking, skips activation if any required signature differs, and rate-limits runtime error logs.

---

## Requirements

* Rooted **AxionOS 2.9** (Android 16) device *(other IMEs or Android versions untested)*.
* **LSPosed** or equivalent installed.

---

## Installation

1. Download **`AxionOS-Bubble-IME-Fix-v1.1.0.apk`** from **[Releases](https://github.com/intertiexd/axionos-bubble-ime-fix/releases/latest)**.
2. Install the APK on your device.
3. Enable **AxionOS Bubble IME Fix** in **LSPosed** (or equivalent) and keep its scope set to **System Framework (`android`)**.
4. Soft-reboot or reboot so `system_server` loads the hook.

### Verify the Hook Is Active

Open **LSPosed / Vector Manager → Logs** (or via root shell):

```sh
adb shell su -c 'grep AxionBubbleImeFix /data/adb/lspd/log/modules_*.log | tail -n 5'
# [AxionBubbleImeFix] v1.1.0 hooked Session.bringToFront/bringToBack + DisplayArea/WindowContainer.positionChildAt
```

### Release Signing Certificate

Official release APKs are signed with:

```text
Owner:  CN=intertiexd, OU=AxionOS, O=intertiexd, C=US
SHA256: D6:23:5B:DA:C9:F3:25:16:CC:A0:ED:DF:A7:9A:6E:36:F4:FF:11:71:F1:2B:31:B8:A7:6E:3A:4B:03:E9:99:95
```

---

## Building from Source

Zero-Gradle build (`javac` + `d8` + `aapt2` + `zipalign` + `apksigner`):

```sh
KS_PASS="your-keystore-password" ./build.sh
```

Requirements:
* **JDK 17** (`javac`, `keytool`; auto-detected on macOS or set `JAVA_HOME`)
* **Android SDK** with `build-tools` and `platforms/android-34+` (`ANDROID_SDK`)

The version is single-sourced from `AndroidManifest.xml`, and the signed APK is written to `dist/AxionOS-Bubble-IME-Fix-v<version>.apk`.

---

## Companion Modules

* **[Ace 6T Full Camera Fix](https://github.com/intertiexd/ace6t-axionos-camera-fix)** — Fixes 0.6x, 1x, 2x, and 16MP front camera on OnePlus Ace 6T (`PLR110`) running AxionOS (`macan`).
* **[Ace 6T Auto-Brightness & Flicker Fix](https://github.com/intertiexd/ace6t-axionos-brightness-fix)** — Fixes auto-brightness hunting and low-brightness OLED refresh-rate flicker on OnePlus Ace 6T (`PLR110`) / 15R (`CPH2767`).

---

## Credits

* **intertiexd** — module author, device testing, and release engineering.
* **Antigravity (Gemini)** — live `WindowManager` / `SurfaceFlinger` root-cause analysis, `frameworks/base` audit (`98bdd5ea`), and `v1.0.0` / `v1.1.0` hook engineering.
* **Claude (Opus)** — code & architecture review that drove the `v1.1.0` non-invasive `XC_MethodHook` redesign, return-type checks, and build/keystore hardening.

---

## License

MIT — see [`LICENSE`](LICENSE).
