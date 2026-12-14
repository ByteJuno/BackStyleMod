# BackStyleMod (Fork)

[简体中文](README.md) | **English**

An LSPosed module for ColorOS / OPPO / OnePlus that replaces the side-swipe back arrow's "droplet" with a customizable **vertical pill** (size, opacity, and Gaussian blur) and supports **long-swiping to open Smart Sidebar**.

This fork adds **home-screen edge gesture support**, **hiding the Smart Sidebar floating handle**, and a **tablet build** — letting you hide the stock sidebar handle while still opening Smart Sidebar via a long edge swipe anywhere, including on the home screen.

> **This is a fork, not the original project.** Original author: **[sakurakingfifth-debug](https://github.com/sakurakingfifth-debug)**,
> upstream repository: [sakurakingfifth-debug/BackStyleMod](https://github.com/sakurakingfifth-debug/BackStyleMod) (MIT License).
>
> Maintained by [ByteJuno](https://github.com/ByteJuno). Starting with v7.1, fork patches are integrated directly on top of the upstream source under [`app/`](app/), and the legacy `smali-patch/` directory is kept as an archive.
> See [NOTICE.md](NOTICE.md) for full attribution details.

**Downloads**: <https://github.com/ByteJuno/BackStyleMod/releases> — use `-phone` for phones and `-tablet` for tablets.

Both packages share the same signing key (`CN=BackStyleMod`), which differs from the upstream official signature (`CN=panl`), so you cannot install one over the other without uninstalling first.

---

## Changes in This Fork

| Feature | Setting (`Settings.Global`) | Default | Details |
|---|---|---|---|
| **Back gesture on the Home screen** | `backstyle_desk_back` | On | When ColorOS Launcher has focus, SystemUI registers a near-fullscreen gesture exclusion region (observed as `SkRegion((0,141,1272,2772))`) that swallows edge gestures. This fork clears it along with bit 0 of `LayoutParams.backGestureRestriction`. |
| **Hide Smart Sidebar floating bar** | `backstyle_floatbar_hide` | On | By default, the floating handle stays visible for 3 seconds after collapsing (hardcoded `3000` in `FloatBarMainView.scheduleAutoHideDelay()`). Patched to never show. |
| Tablet adaptation | — | — | Native back gesture / long-swipe sidebar bridge |
| 0 ms minimum long-swipe delay | `backstyle_pill_sidebar_ms` | — | **Now implemented upstream since v6.2/6.3** (0–15000 ms + custom input); retained here only from earlier patch work |

To disable an individual feature:

```bash
adb shell settings put global backstyle_desk_back 0
adb shell settings put global backstyle_floatbar_hide 0
```

## ⚠️ Select All Three Scopes in LSPosed

This fork hooks three separate processes. **All three must be enabled** — missing scopes fail silently without raising an error:

| Process | Package name | Role |
|---|---|---|
| System UI | `com.android.systemui` | Pill rendering and long-swipe sidebar trigger |
| Launcher | `com.android.launcher` | Home-screen back gesture |
| Smart Sidebar | `com.coloros.smartsidebar` | Hide floating bar |

## Installation

1. Install the APK, enable the module in LSPosed, and select all three packages listed above.
2. Run `killall com.android.systemui`, **then reboot your device** (after reinstalling a module, the launcher often stops being injected until a reboot).
3. Open the app to configure parameters.

> Quick workaround for the floating bar without hooking Smart Sidebar: `adb shell settings put secure edge_panel_os_float_bar_alpha 0`
> (valid range `0`–`80`, default `40`). This only makes the handle transparent while keeping its touch target active. Restore by setting it back to `40`.

## Switching Back to Upstream

```bash
adb uninstall com.panl.hook.backstyle      # Required due to different signing keys
# Then install the official release: https://github.com/sakurakingfifth-debug/BackStyleMod/releases
```

## Implementation

Starting with v7.1, all fork patches ([`DeskBackHooks`](app/src/main/java/com/panl/hook/backstyle/DeskBackHooks.java), [`FloatBarHooks`](app/src/main/java/com/panl/hook/backstyle/FloatBarHooks.java), settings toggles, and [`NativeBackHooks`](app/src/main/java/com/panl/hook/backstyle/NativeBackHooks.java) on `tablet`) live in the upstream 6.5 Java/Kotlin codebase under [`app/`](app/). The earlier `apktool` disassembly project based on v5.6 remains under [`smali-patch/`](smali-patch/) as a historical archive.
See [`smali-patch/README.md`](smali-patch/README.md) and [`smali-patch/docs/FINDINGS.md`](smali-patch/docs/FINDINGS.md) (in Chinese) for reverse-engineering notes, pitfalls, and build commands.

Two branches build two APKs:

| Branch | Release asset | Description |
|---|---|---|
| `main` | `backstyle-7.1-phone.apk` | Phone build (`versionCode` 72) |
| [`tablet`](../../tree/tablet) | `backstyle-7.1-tablet.apk` | Tablet build (`versionCode` 73) — adds `NativeBackHooks` native back / sidebar bridge and GestureUI thread gating |

## Fork Changelog

### 7.1
- Migrated all fork patches from the legacy v5.6 `smali-patch/` project to the upstream v6.5 Java/Kotlin source under `app/`, inheriting the `suppressBlob()` reflection fix for ART-inlined `BaseBezierCalculator.getPath()` on ColorOS 17 / Android 17
- Fixed Smart Sidebar handle hiding on R8-obfuscated `SmartSideBar 17.13.0` (`FloatBarMainView.R(IZZZ)V`) via method-signature matching (`(int, boolean, boolean, boolean)` / `(boolean, boolean, boolean, int)`)
- Added settings UI toggles for home-screen back gesture and Smart Sidebar floating bar hiding across all 5 locales, and fixed Launcher / SystemUI package scoping
- Ported `NativeBackHooks` (`BackPanel` / `BackPanelController` + `NativeSidebarBridge`) and GestureUI thread gating to `app/` on the `tablet` branch
- Bumped version to `7.1` (`versionCode` 72 for phone, 73 for tablet)

### 7.0
- Added **Back gesture on the Home screen** (`backstyle_desk_back`)
- Added **Hide Smart Sidebar floating bar** (`backstyle_floatbar_hide`)
- Merged `tablet-adaptation` GestureUI thread fixes and native sidebar bridge into the tablet build
- Unified phone and tablet versioning (`versionCode` 70 / 71)

---

## Upstream Feature Overview

> Excerpted from the upstream README (build details, internals, and older changelogs omitted). **See the full original document in the [upstream README](https://github.com/sakurakingfifth-debug/BackStyleMod#readme).**

An LSPosed module that replaces the side-swipe back arrow's "droplet" background with a **vertical pill**, with adjustable dimensions, opacity, background blur, and long-swipe Smart Sidebar activation.

- **Pill dimensions** — Vertical height 150%–700%, horizontal width 30%–120%, live-updated.
- **Opacity** — 0%–100%.
- **Background blur** — 30–80 px real Gaussian blur via system screenshot + separable box convolution; automatically adds a 2 dp stroke in dark mode.
- **Long-swipe Smart Sidebar** — Hold the edge swipe past the configured duration (0–15000 ms slider, or manual input up to 3,600,000 ms) to open ColorOS Smart Sidebar, following left/right edge automatically.
- **Light / Dark adaptive** — Automatically inverts icon color based on background luminance.
- **PUI-style settings UI** in Simplified Chinese, Traditional Chinese, English, Japanese, and Korean.

### Upstream Compatibility

| Item | Requirement |
|---|---|
| OS | ColorOS / OPPO / OnePlus (`SideGestureNavView` in `com.oplus.systemui`), Android 14+ |
| AOSP devices | Fallback path for `com.android.systemui.navigationbar.gestural.BackPanel` (adjusts ellipse size only) |
| Framework | LSPosed, with System UI (`com.android.systemui`) selected in scope |
| Privileges | Root (settings are written via `su -c settings put global`) |

### Upstream Settings Keys (`Settings.Global`)

| Key | Meaning | Default |
|---|---|---|
| `backstyle_pill_height` | Pill height multiplier (× arrow side length) | `3.6` |
| `backstyle_pill_width` | Pill width-to-height ratio | `0.68` |
| `backstyle_pill_alpha` | Opacity percentage | `100` |
| `backstyle_pill_blur_on` | Background blur toggle | `1` |
| `backstyle_pill_blur` | Blur radius in px (30–80) | `30` |
| `backstyle_pill_sidebar` | Long-swipe Smart Sidebar toggle | `1` |
| `backstyle_pill_sidebar_ms` | Long-swipe hold duration in ms (`0` = disabled) | `5000` |
| `backstyle_pill_sidebar_custom` | Use manual duration input (disables slider) | `0` |

Changes apply without rebooting; the hook polls settings once per second.

## License

MIT — see [LICENSE](LICENSE) (copyright `sakurakingfifth-debug`; unmodified by this fork).
