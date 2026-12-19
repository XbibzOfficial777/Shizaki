# Liquid Glass for Shizaki — design & performance guide

Research date: 2026-12-19. Scope: design research only; no code or dependency
change is implied by this document. Verify library versions and APIs again
before pinning anything — this ecosystem is moving fast.

## TL;DR / recommendation

1. **Glass is a navigation/control layer, not a theme for content.** In
   Shizaki that means: the floating bottom-nav bubble, maybe a floating
   top bar / FAB / transient sheet or dialog chrome. It does **not** mean
   glass cards, glass list rows, glass settings, or glass log/output panels.
2. **Default to the "regular" recipe**: light backdrop blur + luminosity /
   tint adjustment + vibrancy + edge lensing (refraction) + a restrained
   specular rim + soft shadow. Reserve "clear" (highly translucent) glass
   for surfaces over photos/video, with a dimming layer when the backdrop
   is bright.
3. **One live backdrop surface per screen, small area, cheap blur.** The
   expensive part is recording/sampling the backdrop every frame, not the
   tint or the rim stroke. Never put a realtime backdrop on scrolling-list
   items; if the floating nav over a scrolling list misses frames, degrade
   it to a static tint during scroll/fling and restore glass when idle.
4. **Tier by API level, because Shizaki's `minSdk` is 24** (compile/target
   SDK 36, Compose BOM 2026.05.00, Material 3 — see root and `manager/`
   `build.gradle`):
   - API 33+: full effect — `RenderEffect` blur + AGSL `RuntimeShader` lens.
   - API 31–32: `RenderEffect` blur + tint + specular rim, no lens shader.
   - API 24–30: no realtime backdrop — translucent/opaque surface + rim +
     shadow that merely *looks* like the same component.
   Every tier must keep identical layout, touch targets, and legibility;
   only the optics degrade.
5. **Library choice:** Kyant0's Backdrop (`io.github.kyant0:backdrop`,
   the AndroidLiquidGlass project) is the closest match to true Liquid
   Glass optics (vibrancy → blur → lens chain) but ships primitives, not
   components. Chris Banes' Haze is the more mature backdrop-blur
   infrastructure and now has an experimental Glass effect. skydoves'
   Cloudy is a third option with a CPU/scrim fallback story. Whichever is
   chosen, hide it behind Shizaki's own `LiquidGlassSurface`-style wrapper
   and design tokens so the library can be swapped without touching
   screens. A hand-rolled `RenderEffect` + AGSL implementation is viable
   but is a shader-maintenance commitment, not a shortcut.

## 1. Design principles (Apple HIG, translated to Android)

Apple's Human Interface Guidelines ("Materials") define Liquid Glass as a
distinct functional layer for controls and navigation that floats above
the content layer, letting content scroll and peek through underneath
while keeping controls legible. The rules that transfer directly:

- **Don't use Liquid Glass in the content layer.** Content (lists, cards,
  backgrounds) uses standard/solid materials. The named exception is
  transient: sliders and toggles take on a glass appearance *while being
  dragged/activated*, then return to normal. Don't imitate that with
  permanent glass on content controls.
- **Use it sparingly.** Limit custom glass to the most important
  functional elements. Overuse distracts from content and, on Android,
  multiplies backdrop-recording cost.
- **Never glass on glass.** Elements sitting on a glass surface use plain
  fills, transparency, and vibrant label colors — not a second glass
  layer. (On Android this is also a hard performance rule: nested
  backdrops re-record the same pixels.)
- **Regular by default; clear only over rich media.** Regular blurs and
  adjusts the luminosity of what's behind it, so text stays legible over
  anything. Clear is highly translucent, has no adaptive legibility, and
  needs help: over bright content Apple recommends a dark dimming layer
  of about 35% opacity. Shizaki is a utility app with text-dense screens,
  so regular is the default everywhere; clear has almost no use here.
- **Tint is emphasis, not decoration.** At most one tinted primary action
  per control group; brand color belongs mainly in the content layer.
  Tint the glass, keep the symbol/label vibrant and high-contrast.
- **Hierarchy, harmony, consistency.** Controls float (inset from screen
  edges, capsule shapes), shrink/simplify on scroll to yield to content,
  and use **concentric corner radii**: a child's radius = parent's radius
  − inset, so nested shapes share a center and echo the device's rounded
  corners.
- **Adaptivity.** Small glass elements flip light/dark with the backdrop;
  large ones (sheets, sidebars) get more opaque instead of flipping.
  Don't hard-code a light-only or dark-only glass for small chrome —
  derive tint/label color from theme + backdrop luminance, or keep the
  tint strong enough that one label color always passes contrast.
- **Respect user settings.** Apple varies the material with Reduce
  Transparency / Increase Contrast and the user's chosen look. Android
  equivalent: honor a Shizaki "reduce transparency / glass effects off"
  setting, animator-duration-off (reduce motion), and battery saver by
  falling back to the opaque tier. Never place critical text on
  unmodified glass.

### What makes it "liquid" rather than frosted glass

Frosted glass = blur + translucent fill. Liquid Glass adds optics and
physics on top:

| Property | Behaviour | Android implication |
| --- | --- | --- |
| Lensing / refraction | Light bends and concentrates at the edges; the centre stays nearly undistorted | SDF-based AGSL shader displacing the sampled backdrop near the rim (API 33+) |
| Light blur | Regular variant lightly blurs + adjusts luminosity | Small blur radius; heavy blur is the old material |
| Vibrancy | Backdrop colors get more saturated through the glass | Saturation boost (Kyant's `vibrancy()` = saturation ×1.5) |
| Specular highlights | Rim light travels with geometry/touch/device motion | Angle-faded rim gradient/stroke; brighten on press/drag |
| Shadow | Opacity rises over text/busy content, falls over plain light backgrounds | Shadow as a legibility tool, tuned per theme, not fixed decoration |
| Fluid motion | Materializes by modulating lensing (not just fading); controls morph/merge; flexes and glows under touch | Animate refraction strength + scale with springs; don't only cross-fade alpha |
| Shape | Capsules and concentric corners | Capsule nav bubble; radius tokens with concentric nesting |

## 2. Where glass belongs in Shizaki

Good candidates (floating control layer, small area):

- **Bottom navigation as a draggable bubble/capsule** — the flagship use
  case; see §6.
- A floating action button or a small floating toolbar/action cluster.
- Transient chrome: bottom-sheet or dialog surface, a snackbar/toast
  capsule, a slider/toggle thumb *while dragging*.
- Possibly a collapsing top app bar treatment — but only if it stays one
  small surface and passes the scroll performance test in §5; a solid
  Material 3 bar is a perfectly good default.

Not glass, ever:

- List rows, module/app cards, settings rows, log/console output, code or
  terminal surfaces, form fields, full-screen backgrounds.
- Anything repeated per-item in a `LazyColumn`/`LazyRow`.
- Stacked surfaces (glass sheet containing glass buttons containing glass
  chips). Inside glass: solid/vibrant fills only.

## 3. How it is actually rendered on Android

Android has no system Liquid Glass material. Compose has no built-in
backdrop blur either: `Modifier.blur()` / `BlurEffect` blur a composable's
**own** content, not what's behind it. Every implementation therefore
does the same three steps:

1. **Record** the content behind the glass into an offscreen
   `GraphicsLayer` (the "backdrop" / "source").
2. **Sample** that layer inside the glass shape, aligned by screen
   coordinates.
3. **Warp** the sample per-pixel: color controls/vibrancy → blur → lens
   refraction (this chain order is what Kyant0's library and its
   derivatives use), then composite tint, specular rim, and shadow, and
   draw the sharp foreground (icons/labels) on top, unblurred.

Platform primitives and their gates:

- `android.graphics.RenderEffect.createBlurEffect(...)` — GPU Gaussian
  blur attached to a render node; **API 31+**. In Compose:
  `Modifier.blur(...)` or `graphicsLayer { renderEffect = BlurEffect(...) }`
  (own-content blur only).
- `android.graphics.RuntimeShader` (AGSL) — programmable fragment shader
  for the lens/refraction, chromatic dispersion, and rim lighting;
  **API 33+**. Typically chained after the blur via
  `RenderEffect.createChainEffect(...)`.
- Below API 31 there is no GPU backdrop path; CPU capture/blur
  (RenderScript-era or native) is laggy, frame-behind, and not worth it
  for a utility app — use the static fallback tier instead.

### Library options (as of research date; re-verify before adopting)

| Option | What it gives | Notes |
| --- | --- | --- |
| **Kyant0/AndroidLiquidGlass** ("Backdrop", `io.github.kyant0:backdrop`, Apache-2.0) | Backdrop recording + `vibrancy()`, `blur()`, `lens()` effect chain; example LiquidButton/Toggle/Slider/BottomTabs in the catalog to copy from | Closest to Apple optics, incl. SDF refraction. **No high-level components** — Shizaki builds its own. Effects need API 31+, lens needs API 33+ (RuntimeShader). Lens requires a corner-based shape. Young, fast-moving project; pin a version and test on real devices (third-party write-ups mention RenderThread crashes in some versions — treat as a reason to device-test, not a verdict). |
| **chrisbanes/haze** (Apache-2.0) | Mature backdrop-blur infrastructure (`hazeSource` → `hazeBlur`), material presets, progressive blur, performance modes; Haze 2 adds an experimental refraction Glass effect (`haze-glass`, regular/clear styles) | Best-engineered capture/invalidation/perf story; Glass is newer/experimental. Start from `HazePerformanceMode.Default` (Balanced) and measure before tuning. Older-Android blur is opt-in with real trade-offs; default is a translucent overlay. |
| **skydoves/Cloudy** (Apache-2.0) | Self blur, backdrop blur, `Modifier.liquidGlass()` lens with dispersion; GPU on API 33+, tint+edge fallback below; CPU/scrim fallback for old devices | Convenient single-modifier API; check release maturity (1.0 line was alpha in sources) before depending on it. |
| **DIY** (`GraphicsLayer` + `RenderEffect` + AGSL) | Full control, no dependency | You own the SDF shader, invalidation, coordinate alignment, and every device quirk. Only if the wrapper API is kept tiny (one nav bubble) and someone wants to maintain shaders. |

Decision guidance: prototype the nav bubble with Kyant0 Backdrop for
optics; if capture/invalidation or stability disappoints on Shizaki's
screens, Haze's Glass/Blur is the fallback candidate. Either way, screens
depend only on Shizaki tokens/wrapper, never on library modifiers
directly.

## 4. Fallback tiers (non-negotiable with minSdk 24)

| Tier | Condition | Rendering |
| --- | --- | --- |
| Full | API 33+, effects enabled | Backdrop + vibrancy + light blur + lens refraction + specular rim + shadow |
| Blur | API 31–32 | Backdrop + vibrancy/tint + `RenderEffect` blur + specular rim + shadow (no lens) |
| Static | API 24–30, **or** reduce-transparency setting, **or** battery saver / low-end device class, **or** user disables glass | Translucent-to-opaque themed surface (e.g. Material 3 `surfaceContainer` at high alpha) + 1dp rim stroke + shadow; same shape/size/labels |
| Scroll-degraded | Any tier, while a list under the glass is scrolling/flinging fast and frames are missed | Temporarily swap live backdrop for the static tint (keep rim/shadow), restore glass on scroll idle with a short spring/fade of refraction strength |

Rules: layout, hit areas, selected state, and text contrast must be
identical across tiers; the fallback is a designed surface, not a broken
effect. Test every screen in the static tier — that is what older devices
and accessibility settings will actually see.

## 5. Performance rules

Backdrop glass costs: one offscreen recording of the source, plus a
per-frame sample/blur/shader pass over the glass area, every frame the
backdrop or the glass moves. GPU blur is cheap, not free. Rules:

1. **Small area only.** Cost scales with glass area and blur radius.
   A bottom-nav capsule is cheap; a full-screen glass sheet over a
   scrolling list is the expensive case. Budget: ideally **one** live
   backdrop surface per screen; two small ones only with measurements.
2. **Cheap blur.** Use the smallest radius that reads as glass. Liquid
   Glass is a *light* blur — start around **4–10dp** for the nav bubble
   (Kyant examples use ~4–8dp) rather than frosted-glass 20–40dp radii.
   Radius increases sample cost; don't jump to large radii to fix a
   legibility problem — fix it with tint/luminosity instead.
3. **No realtime backdrop on scrolling lists.** Never attach a backdrop
   effect to list items, sticky headers per section, or repeated cards.
   The one allowed pattern is a single floating control *above* the list.
   Even then: record only what's needed, and if frame times miss budget
   during scroll/fling, apply the scroll-degraded tier (§4) — freeze to
   static tint while scrolling, restore on idle. Don't re-record the
   whole list because a 64dp capsule moved.
4. **Downsample when the library allows it.** Blurring at reduced
   resolution and scaling back up is visually near-identical for light
   blur and cuts pixel work substantially (Haze exposes this via its
   performance modes/sampling policy; prefer its Balanced default first,
   then measure Quality/Performance/Fixed on a release-like build).
5. **Don't animate the blur radius every frame** unless the surface is
   tiny. Animate refraction strength, scale, translation, and rim
   intensity instead — uniform updates are far cheaper than re-blurring.
   Likewise, read animated values in the draw/effects phase, not in
   composition, so animation doesn't recompose the screen.
6. **Compile shaders once, reuse layers.** Create `RuntimeShader` /
   `RenderEffect` instances once (`remember`), update only uniforms.
   Avoid allocating new graphics layers per frame or per item.
7. **Chromatic aberration/dispersion is optional garnish.** Multi-tap
   dispersion in the lens shader multiplies texture samples. Default it
   off or very subtle on the nav; enable only where it survives the
   frame-time test on a mid-range device.
8. **Pause when invisible.** No backdrop work for off-screen, covered, or
   backgrounded surfaces; cancel recording when a sheet/dialog closes.
   A glass surface over a *static* backdrop should not redraw at 120Hz.
9. **Measure on representative hardware, release-like build.** Flagship
   results don't count. Check: scroll frame times (p50/p95/p99) with and
   without glass, GPU overdraw, offscreen-layer memory, and thermal
   behaviour during a 30s scroll/drag loop. Haze's own benchmarks are a
   reminder that backdrop blur adds measurable frame time even when well
   optimized — Shizaki must measure its own screens.
10. **Keep the static tier fast and pretty.** If glass can't hold frame
    budget on a device class, that class gets the static tier by default
    rather than janky glass.

## 6. Specular highlights & surface recipe

Layer order for one glass surface (back to front):

1. Soft shadow (grounds the capsule; stronger over busy/text backdrops,
   weaker over plain light ones; in dark theme rely more on rim than
   shadow).
2. Sampled backdrop: vibrancy (saturation ~×1.2–1.5, tune; ×1.5 is
   Kyant's `vibrancy()` default) → light blur (4–10dp starting point) →
   lens refraction concentrated at the rim (centre ~undistorted).
3. Tint / luminosity adjustment: themed surface color at moderate alpha
   (starting point ~0.35–0.55 for regular over text-dense content;
   lower over media). This is the legibility layer — tune against the
   busiest real Shizaki screen, light and dark.
4. **Specular rim:** a ~1dp edge highlight, brightest at the top edge,
   fading around the sides (angle-faded, as if lit from above), plus a
   fainter inner bottom reflection. Implement as a gradient stroke
   (white at ~0.35–0.6 alpha at top → ~0.05 at bottom in light theme;
   subtler in dark) or in the AGSL shader keyed to the SDF normal.
   On press/drag, brighten and slightly widen the rim ("energizes with
   light") via the same spring that scales the surface.
5. Foreground content: vibrant, high-contrast icons/labels, drawn sharp.
   Selected state must not rely on the glass alone — use fill pill,
   icon weight/color, and label.

Avoid: uniform white borders (reads as a sticker outline), heavy noise/
grain (that's frosted glass), rainbow dispersion fringes, and drop
shadows so strong the capsule looks pasted on.

Suggested starting tokens (tune on device; these are starting points,
not Apple specs): nav capsule height ~64dp, inset ~16–21dp from screen
edges, corner radius = height/2 (capsule), inner selected-pill radius =
capsule radius − pill inset (concentric), blur 6dp, lens refraction
height ~12–16dp / amount ~24–32dp equivalents in Kyant terms, rim 1dp,
touch targets ≥48dp per destination.

## 7. Spring physics & the draggable bubble nav

Liquid Glass controls flex, morph, and settle with physics, not linear
tweens. For Shizaki's bottom nav, the target interaction is a capsule
whose selected "bubble"/pill can be dragged between destinations and
springs into place — while remaining fully usable by simple taps.

Mechanics:

- **One `Animatable` (or anchored-draggable state) owns the bubble
  position.** Touch down: `stop()` any running settle. Drag: `snapTo()`
  the finger position (1:1 tracking, clamped to the track with slight
  rubber-band overshoot at the ends). Release: read velocity
  (`VelocityTracker`), predict the landing destination, then
  `animateTo()` it with a spring so momentum carries through — or
  `animateDecay()` for free coasting where that makes sense. Calling
  `animateTo` mid-flight retargets from current value+velocity; use that
  for interruptions instead of restarting from zero.
- **Springs, not durations.** Starting points: settle spring
  `spring(dampingRatio ≈ 0.75–0.85, stiffness ≈ Spring.StiffnessMediumLow–Medium)`
  — a hint of overshoot, no wobble; press/flex spring stiffer and
  critically damped-ish (`dampingRatio ≈ 0.85–1.0`). Bouncier
  (`DampingRatioMediumBouncy` 0.5) is for reveals, not navigation.
- **Morph while moving.** Stretch the bubble slightly along the drag
  direction proportional to velocity (clamped, e.g. scaleX 1.0–1.15),
  squash on landing, and raise rim brightness + refraction strength
  while dragging, relaxing on settle. Icons/labels inside stay
  undistorted — only the glass bubble deforms.
- **Selection commits on settle (or on crossing a destination with
  haptic tick), never mid-drag flicker.** Tapping a destination animates
  the bubble there with the same spring; drag is an enhancement, not a
  requirement. Keep ≥48dp targets, content descriptions, and selected
  semantics for TalkBack; dragging must not be the only way to navigate.
- **Scroll behaviour:** optionally shrink/minimize the capsule while the
  user scrolls down content and restore on scroll up/idle (Apple's tab
  bar pattern) — only if it doesn't fight the scroll-degraded tier or
  cause layout jumps; content padding must account for the capsule so
  nothing is permanently hidden under it.
- **Reduce motion:** if animator duration scale is 0 / reduce-motion is
  on, jump or cross-fade instead of springing, and disable stretch.
- Apply the same physics language to toggles/sliders (glass thumb while
  dragging, spring settle) and sheet/dialog entry (refraction + scale
  spring in, not just alpha fade), so the whole control layer feels like
  one material.

## 8. Accessibility & legibility checklist

- Text/icon contrast on glass passes WCAG AA over the busiest backdrop
  in both themes — verify with screenshots over real Shizaki screens
  (lists, logs, images), not over a plain wallpaper.
- Regular variant for anything with text; clear only over media, with
  ~35% dark dimming over bright media.
- Reduce-transparency / glass-off setting → static tier, same layout.
- Selected/focused/disabled states distinguishable without relying on
  translucency or color alone.
- Draggable bubble fully operable by tap and by accessibility services.

## 9. Implementation & QA checklist (for whoever builds it)

- [ ] Wrapper composable + tokens own all glass parameters; screens
      never call library modifiers directly.
- [ ] Exactly one backdrop source registration per screen; no nested
      glass; no per-item backdrop in lazy lists.
- [ ] Tier selection (full / blur / static / scroll-degraded) in one
      place, driven by API level + settings + device class.
- [ ] Frame-time comparison glass on/off on a mid-range device,
      release-like build: nav over scrolling list, sheet open/close,
      bubble drag loop. Ship only if p95 stays in budget; else static
      tier for that surface/device class.
- [ ] Device matrix: API 24–30 (static), 31–32 (blur), 33+ (full);
      light/dark; large font; reduce transparency/motion; battery saver.
- [ ] Screenshot tests of glass over busy content for legibility
      regressions.
- [ ] Library version pinned; license (Apache-2.0 for the options above)
      recorded; upgrade path re-tested before bumping.

## Sources

Primary:

- Apple HIG — Materials (Liquid Glass rules, regular vs clear, 35%
  dimming, sparing use): https://developer.apple.com/design/human-interface-guidelines/materials
- Apple WWDC25 — Meet Liquid Glass (lensing, highlights, adaptivity,
  fluid motion): https://developer.apple.com/videos/play/wwdc2025/219
- Kyant0/AndroidLiquidGlass (Backdrop library; primitives, example
  LiquidButton/Toggle/Slider/BottomTabs; Apache-2.0):
  https://github.com/Kyant0/AndroidLiquidGlass
- Kyant Backdrop docs — effects API:
  https://kyant.gitbook.io/backdrop/api/backdrop-effects
- chrisbanes/haze (backdrop blur, Haze 2 Glass, performance modes):
  https://github.com/chrisbanes/haze
- Chris Banes — Compose progressive blur vs Haze (own-content vs
  backdrop blur distinction): https://chrisbanes.me/posts/compose-progressive-blur/
- Chris Banes — Haze 1.0 (GraphicsLayer pipeline, benchmark approach):
  https://chrisbanes.me/posts/haze-1.0/
- Android Developers — Compose `BlurEffect` API reference (API 31 gate):
  https://developer.android.com/reference/kotlin/androidx/compose/ui/graphics/BlurEffect?auto_signin=false

Secondary / implementation write-ups:

- Liquid Glass in Flutter & Jetpack Compose (Backdrop usage, Modifier.blur
  misconception): https://uiglass.com/liquid-glass-flutter-android/
- Liquid Glass, Running on Compose Desktop (Kyant internals, effect
  chain, API gates): https://hitrevor.com/en/posts/liquid-glass/
- How Liquid Glass Is Actually Implemented (recorder/sampler/warper,
  AGSL SDF refraction): https://sitong-zhang.github.io/apple-liquid-glass-guide/docs/09-How-Liquid-Glass-Is-Implemented.html
- Real-Time Blur on Android with RenderEffect (cheap-not-free, radius and
  area cost, fallback planning): https://blog.michaelsam94.com/android-render-effect-blur/
- AGSL Shaders in Jetpack Compose — Liquid Glass (RuntimeShader API 33+):
  https://composeinternals.com/agsl-shaders-jetpack-compose-liquid-glass
- skydoves/Cloudy overview (blur + liquidGlass, fallback tiers):
  https://klibs.io/project/skydoves/Cloudy
- Liquid Glass on GitHub: open-source projects compared (Kyant vs Cloudy
  vs others): https://liquidglassdesign.com/blog/liquid-glass-github
- Animatable and Gesture-Driven Animations in Jetpack Compose (stop /
  snapTo / animateTo / animateDecay handoff):
  https://brahimoubbad.com/posts/animatable-gesture-driven-animations-compose/

## Shizaki design decisions (applied)

Skills applied: ui-ux-pro-max quick-reference (accessibility, touch, performance, animation),
no_ai_slop (copy stays concrete, no generic hype), production delivery principles (verify
mobile/desktop-equivalent layouts, honest QA states).

- Hierarchy: glass is reserved for the floating control layer (bottom navigation bubble).
  Content cards use only a cheap translucent tint + specular rim (no backdrop sampling in
  scrolling lists), so text contrast stays >= 4.5:1 and scroll cost does not grow.
- Touch: nav targets stay 48dp, drag bubble has tap alternative on every tab (WCAG dragging
  alternative), semantics labels unchanged for TalkBack.
- Motion: spring settle (low-bouncy), bubble scales 1.12x while dragging, no infinite
  animations, blur radius never animated.
- Brand: crimson #D81F3E seed from the Shizaki icon; dynamic color still respected when the
  user enables system color.
- Performance: pager beyondViewportPageCount reduced 5 -> 1, backdrop blur radius 8dp -> 6dp
  and sample margin 16dp -> 12dp, brushes remembered, sheen drawn in drawWithCache.
