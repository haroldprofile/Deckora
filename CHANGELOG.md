# Changelog — Deckora UI Redesign (`ui-redesign`)

## Summary
- **Global Light & Dark Mode**: Added full WCAG AA-verified Material 3 Light and Dark color schemes derived from the Deckora logo, DayNight launch window themes (zero startup flicker), and System / Light / Dark selection persisted in `SharedPreferences` via both the Settings **Appearance** section and a quick top-bar theme-cycle icon.
- **Top Navigation Restructure**: Promoted **Remote** and **Tools** to the first, most prominent primary entries in the top navigation strip (`Remote`, `Tools`, `Touchpad`, `Apps`) with edge-to-edge insets, adaptive tablet/landscape layout, and `>= 48dp` touch targets.
- **Glassmorphism Removed**: Removed radial ambient glow backdrops, neon D-pad halos, frosted vertical/radial gradients, and colored glow shadows from the Remote screen and shared components, replacing them with solid themed Material 3 surfaces.

## Changed Files
- `app/src/main/java/com/harold/tvremote/Theme.kt` — Added `DeckoraDarkColorScheme`, `DeckoraLightColorScheme`, `DarkTvPalette`, `LightTvPalette`, `DeckoraTypography`, `DeckoraShapes`, `resolveDarkTheme`, `nextThemeMode`, and solid surface/border tokens.
- `app/src/main/res/values/themes.xml` — Added Light launch theme (`Theme.Deckora`).
- `app/src/main/res/values-night/themes.xml` — Added Dark launch theme (`Theme.Deckora`).
- `app/src/main/AndroidManifest.xml` — Pointed application theme to `@style/Theme.Deckora`.
- `app/src/main/java/com/harold/tvremote/MainActivity.kt` — Wired dynamic Light/Dark theming and system bar icon contrast; moved navigation to top app bar + `DeckoraTopTabStrip` with `Remote` and `Tools` first; added quick theme-cycle button and adaptive max-width container.
- `app/src/main/java/com/harold/tvremote/GlassComponents.kt` — Removed glassmorphism glow/gradients from `GlassScaffoldBackground`, `GlassCircleButton`, `GlassPillSelector`, `GlowingCircularDPad`, `GlassVerticalRocker`, and `GlassSettingsRow`; added `DeckoraTopTabStrip` and `ThemeModeIcon`.
- `app/src/main/java/com/harold/tvremote/Key3D.kt` — Updated `Key3D`, `Card3D`, and `Badge3D` to use solid Light/Dark-safe surfaces, pressed/disabled states, and WCAG AA label contrast.
- `app/src/main/java/com/harold/tvremote/RemoteTab.kt` — Removed duplicate top bar and glassmorphism styling; enforced `>= 48dp` touch targets and adaptive portrait/landscape layout while preserving all remote controls.
- `app/src/main/java/com/harold/tvremote/SettingsTab.kt` — Added top **APPEARANCE** section with 3-way `System / Light / Dark` theme switcher.
- `app/src/main/java/com/harold/tvremote/KeyboardTab.kt` — Replaced hardcoded `Color.White`/`Color.Black` and frosted gradients with solid theme tokens.
- `app/src/main/java/com/harold/tvremote/KeyboardTabFullScreen.kt` — Replaced frosted trackpad gradient with solid Material 3 surface.
- `app/src/main/java/com/harold/tvremote/TouchpadTab.kt` — Replaced frosted trackpad gradient with solid Material 3 surface.
- `app/src/main/java/com/harold/tvremote/TouchpadTabFullScreen.kt` — Replaced frosted trackpad gradient with solid Material 3 surface.
- `app/src/main/java/com/harold/tvremote/IrSetupScreen.kt` — Replaced hardcoded `Color.White`/`Color.Black` and gradients with solid themed surfaces.
- `app/src/main/java/com/harold/tvremote/QrScannerOverlay.kt` — Replaced gradient backdrop with solid `BgTop`.
- `app/src/main/java/com/harold/tvremote/WidgetConfigureActivity.kt` — Updated to solid theme tokens and `>= 48dp` button heights.
- `app/src/test/java/com/harold/tvremote/GlassThemeContrastTest.kt` — Expanded WCAG AA contrast tests to cover both Dark and Light Material 3 schemes, `Key3D`, `Badge3D`, `resolveDarkTheme`, and `nextThemeMode`.
- `app/src/test/java/com/harold/tvremote/UiRoutingAndStateTest.kt` — Updated tab-order and top-bar assertions for `Remote`, `Tools`, `Touchpad`, `Apps`.
