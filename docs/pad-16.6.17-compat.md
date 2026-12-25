# OnePlus Pad 4, OxygenOS 16 (System Launcher 16.6.17)

Adaptation notes for the tablet System Launcher: what was audited, what changed
in the module, and how the launcher-side trace is read.

## Audit

| APK | Package | Version | minSdk / targetSdk | Signing certificate (SHA-256) |
|---|---|---|---|---|
| `OplusPadLauncher.apk` (tablet) | `com.android.launcher` | 16.6.17 (160060017) | 33 / 36 | `fc98dae6…a904386` |
| `OplusLauncher.apk` (phone) | `com.android.launcher` | 17.3.12 (170030012) | 35 / 37 | `e4980240…f100bf9e` |

- All 22 DEX contract families from `tools/verify_launcher_contracts.py` pass on
  the tablet APK: `desktop_api = 16 named`, `surface = legacy`,
  `custom_animation_runners = false`. The classes and fields the module uses are
  present in 16.6.17.
- The icon drawable set matches the phone: `FastBitmapDrawable`,
  `OplusFastBitmapDrawable`, `ThemedIconDrawable`, `OplusThemedIconDrawable`,
  `PlaceHolderIconDrawable`, `PreloadIconDrawable`, `ClockIconDrawable`.
  `mSubLayerBitmap` is declared but no OEM code assigns it in 16.6.17 or in
  17.3.12, so the "split Flux" branch never activates on either build.
- Tablet-specific code: taskbar (`OplusTaskbarView`, `OplusTaskbarManager`),
  two-panel workspace (`TwoPanelCellLayoutBgRender`), and the
  `FeatureOption.isOS16NewTablet*` / `AppFeatureUtils.isTablet*` flags.
- Missing on the tablet, already covered by module fallbacks:
  `IconSurfaceRenderer` (the legacy `IconSurfaceRecord` path is used),
  `IconDrawableLoader`, `ClockWallpaperObserver`, `RtLauncherOverScroller`,
  `ToggleToolbarSecondaryContainer`.

## Symptom and conclusion

Folders, the dock and widgets get glass, desktop icons do not. Module
initialisation inside the launcher process therefore succeeds, but the icon
material chain (`BubbleTextView.draw` → `FastBitmapDrawable.drawInternal` →
`IconGlassHook.drawMaterial` → plate extraction) never reaches the draw step.

Three causes produce exactly this behaviour; all are now either fixed or
recorded by the trace:

1. The icon hooks were installed at the very end of `IconGlassHook.init`. Any
   exception in the optional preview or drag-preview adapters aborted `init`
   after folders and the dock were already installed, leaving icons native.
   Icon host and icon drawable hooks now install first, each in its own `try`.
2. An unknown icon drawable class. If a build draws workspace icons with its own
   `Drawable` subclass, none of the four known hooks fires. The module now
   attaches once to that class's `draw(Canvas)` on the workspace and uses the
   common extractor, falling back to the native icon when extraction fails.
3. The plate cannot be extracted. Every rejection now lands in a bounded trace.

## Compatibility trace

The lines are written to logcat unconditionally, without enabling module
logging, under the tag `CherryPickCompat`. They are also sent to the module
settings and appear in the diagnostics ZIP as "Launcher icon path trace".

Line reference:

- `Launcher 16.6.17 API=36 … IconSurfaceRenderer=no …` — which launcher branch
  was selected and which classes were resolved.
- `Icon host BubbleTextView -> com.oplus.icons.OplusFastBitmapDrawable bitmap=…`
  — the class that actually draws desktop icons.
- `Icon drawable … drawInternal=1`, `Icon draw hook installed on …` — hooks are
  in place.
- `No icon layers: …` — the chain reached extraction and produced no layers; the
  line carries flags, sizes, wallpaper state and the deferred-preparation mark.
- `Plate split …` / `Fallback layers …` — the plate was split or a fallback path
  was used.
- `First desktop icon material: …` — icon material was drawn.
- `Icon path totals after N draws: icon-draw=…, icon-material=…` — summary every
  240 draws.

## Report from the tablet

A diagnostics report from `OPD2514` (OnePlus Pad 4, Android 16, launcher
16.6.17) resolved the open question. The launcher branch, the hosts and every
icon hook were correct:

```
Launcher null API=36 … IconSurfaceRenderer=no, IconSurfaceRecord=yes …
Icon host OplusBubbleTextView -> com.oplus.icons.OplusFastBitmapDrawable bitmap=157x157/HARDWARE
Icon draw hook installed on com.oplus.icons.OplusFastBitmapDrawable
No icon layers: … OplusFastBitmapDrawable … deferred=true
Icon path totals after 480 draws: icon-draw=480, icon-material=146
```

Desktop icons reached `IconGlassHook.drawMaterial`, then stopped at
`WorkspaceIconWarmup.deferColdIcon`: the icon bitmap was handed to the
background preparation queue, `layers()` returned `null`, and the native icon
drew. Only drawables that skip that queue (folder previews and the native
`IconFancyDrawable` used for stretched 1x2 icons) reached the material. The
1x2 effect seen on the tablet came from the new unknown-drawable discovery,
which styled a class that has its own native controller.

## Fix in 0.3.13

- Background preparation can delay an icon but no longer own it: after two
  draws without a prepared bitmap, the plate is extracted on the draw thread.
  This covers both a stalled worker and a build that hands out a fresh bitmap
  per draw, where a bitmap-keyed queue can never converge.
- The queue has a 3 s watchdog for a stuck job or capture, plus a 2.5 s
  timeout for an unfinished off-thread icon capture.
- Native-rendered `IconFancyDrawable`/`fancyicon` drawables are excluded from
  the unknown-drawable discovery, so stretched icons keep their OEM morph
  controller instead of receiving a second material.
- New trace lines: `defer-budget`, `warmup-stall:prepare`,
  `warmup-stall:capture`, `prepare-failed`, `prepare-miss`, `capture-timeout`,
  `discover-native`.

## Fix in 0.3.14

The second report was still produced by 0.3.12, so the first fix was not
exercised on the tablet. In the meantime the budget was made independent of
bitmap identity:

- The per-drawable budget is keyed by the drawable only, never by the bitmap
  generation, so a build that hands out a new bitmap per draw cannot reset it.
- A process-wide cap of 400 deferrals stops the queue from owning icons even
  when the drawable itself is recreated on every draw.
- The summary line now reports `icon-drawables` (distinct drawables) and
  `deferrals`, which distinguishes "one drawable drawn many times" from "a new
  drawable per draw".

## Module updates and the launcher process (0.3.15)

LSPosed binds module code when the launcher process starts. Updating the module
APK does not reach a launcher that is already running, and the tablet reports
kept showing the old code: the third report was taken from the same launcher
PID as the second one and contained none of the new trace markers.

From 0.3.15 the startup trace records the module build and the launcher PID, so
this is visible immediately:

```
Launcher 16.6.17 module=0.3.15(613) pid=21929 API=36 …
```

After installing an updated APK, restart the launcher (CherryPick has a
"Restart launcher" action that uses root) or reboot the device, and check that
the report shows the new module build.

## Isolated icon stand (nothing installed on the phone)

`tools/device-tests/PadIconStand.java` reproduces the module's material path with
the PAD launcher's own classes on the phone. `tools/device-tests/run_pad_icon_stand.py`
builds it, pushes three files to `/data/local/tmp` (the stand dex, the module APK
and `OplusPadLauncher.apk`), runs `app_process` as the regular `shell` user and
pulls 300x300 PNGs. No APK is installed, no root is needed, no launcher is
touched. The pad launcher is never registered or started as an app.

The stand loads both APKs with the system class loader, constructs a pad
`com.oplus.icons.OplusFastBitmapDrawable` from a 157x157 icon bitmap, prepares
`PrefsHelper`/`WallpaperHelper` by reflection (Kyant style, Tinted palette,
35% opacity, 25 px radius, 849x600 wallpaper) and calls the module's real
`IconGlassHook.drawMaterial()`. Five PNGs are produced: native software,
material software, native hardware, material hardware without an owner view,
material hardware with an owner view (the sampler binding path).

Observed on CPH2691 (Android 17, module 0.3.17, pad APK 16.6.17):

| output | mean RGB inside the icon | centre pixel |
|---|---|---|
| native, software | 113, 105, 111 | 255, 255, 255 |
| material, software | 79, 154, 144 | 78, 224, 177 |
| native, hardware | 113, 105, 111 | 255, 255, 255 |
| material, hardware, no owner | 79, 154, 144 | 78, 224, 177 |
| material, hardware, owner (binding) | 122, 125, 109 | 78, 224, 177 |

Mean absolute difference to the native icon is 61/255 (software and hardware,
no owner) and 52/255 (binding path). The material pipeline itself produces
clearly different pixels with the pad's icon class, so the renderer and the
plate extraction are not the cause. The remaining difference is in the live
launcher draw: the pad's 16.6.17 `BubbleTextView` has a per-icon RenderNode
(`mIconRenderNode`, `DRAW_ICON_NODE`) that the 17.3.12 phone launcher does not
have, and a recorded display list can keep the native icon if it is not
recorded again after the material becomes available.

## Fix in 0.3.17

- A view whose display list was recorded while the icon was deferred is now
  invalidated (`postInvalidateOnAnimation`, once per drawable) when the
  draw-thread extraction succeeds. Before, only the asynchronous worker's
  completion repainted the view; the synchronous fallback never did.
- The totals line now breaks down draws, materials and quick-rejected draws per
  drawable class: `icon-draw=…, icon-material=…, OplusFastBitmapDrawable=…,
  material:OplusFastBitmapDrawable=…, rejected:…`.
- `warmup:blocked` records why the background preparation queue was waiting
  (pointers, scrolling, app launch, queue sizes).

## Resolution: hooks on `drawInternal` never run on 16.6.17 (0.3.27)

Direct diagnostics on the tablet (rooted, logcat counters) showed:

- `OplusFastBitmapDrawable.draw(Canvas)` is called for the 157x157 workspace
  icons (4196 times in one session) and `onDraw(283x283)` of the host views runs
  normally;
- a hook with a counter on `drawInternal(Canvas, Rect)` (registered for all four
  drawable classes) is **never entered** — zero calls, even via the explicit
  callback object, not only via the shared `hook {}` helper;
- `drawMaterial` is only called through `SpecialIconSupport`'s `draw(Canvas)`
  hooks: clock/calendar icons, 1x2 shortcut containers and folder previews —
  exactly the icons the owner saw changing.

So on this build ART never reaches the hooked entry point for `drawInternal`
(consistent with the override being inlined into `draw` during OAT/JIT
compilation). The material pipeline itself is fine (see the stand above).

Fallback in `IconGlassHook.installIconDrawHooks`: the `draw(Canvas)` hook counts
calls. When 30 `draw(Canvas)` calls have happened with no `drawInternal` call,
the module switches to rendering the material at the `draw(Canvas)` entry,
mirroring the stock transforms (`mTransX/mTransY`, `mScale` around the bounds
centre), drawing the badge and sub-layer afterwards, and skipping the original
draw. `invalidateActiveIcons()` forces one redraw so the already recorded
display lists pick up the material. Builds where the `drawInternal` hook works
(phone 17.3.12) see a non-zero count and never enable the fallback.

Verified on the tablet after installing 0.3.27: the fallback line was logged
("drawInternal hook was not entered for 30 draw(Canvas) calls"), and the count
of pixels matching the native Flux plate colour (72,57,64) in a screenshot fell
from ~254 650 to ~1 950; the workspace icons now render the glass material.
