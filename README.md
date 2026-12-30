# AxionOS Bubble IME Fix

An **Xposed module** for **AxionOS** that fixes the **Gboard floating keyboard** spawning behind Android Chat Bubbles without breaking freeform stacking.

**Compatibility:** Tested on **AxionOS 2.9 (Android 16)** with Gboard; other IMEs or Android versions are untested (checks method signatures at boot and disables itself safely on mismatch).

## Why This Happens

AxionOS's freeform window reordering propagates past the overlay layer boundary, hoisting Chat Bubbles above the keyboard until reboot. This module hooks window reordering non-invasively to keep the keyboard on top while preserving normal freeform window stacking.

## Requirements

* Rooted **AxionOS 2.9** (Android 16)
* **LSPosed** or equivalent installed

## Installation

1. Download **`AxionOS-Bubble-IME-Fix-v1.1.1.apk`** from **[Releases](https://github.com/intertiexd/axionos-bubble-ime-fix/releases/latest)** and install it.
2. Enable **AxionOS Bubble IME Fix** in **LSPosed** (or equivalent) for **System Framework (`android`)**.
3. Reboot (or soft-reboot).

*(Verify in **LSPosed / Vector Manager → Logs**: `[AxionBubbleImeFix] v1.1.1 hooked ...`.)*

## Companion Modules

* **[Ace 6T Camera Fix](https://github.com/intertiexd/ace6t-axionos-camera-fix)** — Fixes 0.6x, 1x, 2x, and 16MP front camera on Ace 6T (`PLR110`).
* **[Ace 6T Auto-Brightness Fix](https://github.com/intertiexd/ace6t-axionos-brightness-fix)** — ColorOS brightness curve, 1,772-nit HBM, rear ALS fusion, and low-brightness flicker fix.

## Credits & License

* **intertiexd** — author, device testing, and releases.
* **Gemini Neon** — root-cause analysis and hook engineering.
* **Claude Opus and ChatGPT Astra** — code reviews and hardening (`v1.1.0` / `v1.1.1`).

MIT — see [`LICENSE`](LICENSE).
