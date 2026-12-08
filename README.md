# Solarium Keyboard

An Android keyboard built with Kotlin, Jetpack Compose and the Material 3 Expressive components
(`androidx.compose.material3` 1.5): `MaterialExpressiveTheme` with the expressive motion scheme,
`MaterialShapes`, `LoadingIndicator`, wavy progress indicators and connected toggle button groups.
Highly customizable and extensible with plugins and JavaScript mods.

<!-- Add 2–3 screenshots here, for example:
<p>
  <img src="screenshots/keyboard.png" width="250">
  <img src="screenshots/settings.png" width="250">
</p>
-->

## Download

Get the latest APK from [Releases](https://github.com/kotlalipopus/Expressive-Keyboard/releases/latest).

Requires Android 8.0 or newer.

## Features

- 📦 **Recent Highlights**

**- Theming & Visual Polish:** Separate colour palettes for menus and the keyboard surface, a dedicated keyboard colour pick, manual number entry on sliders, rounded pill keys for Shift, Symbols, Delete, and Enter, bubbly pill styling for Microphone with matching colours, and a steady letters backdrop with lively motion when switching to symbols.
**- Layout & Geometry:** Pinned 1–0 number row across Letters, Symbols, and Symbols 2 with balanced special-character backfilling, plus locked height, row geometry, and alignment across page switches with zero stretching.
**- Typing & Cursor Control:** Omnidirectional free-roam cursor movement and two-way Shift + Spacebar text selection alongside Shift double-tap Caps Lock and new-sentence autocorrect.

📦 **Core Features Included**

**- Customisation & Mods:** Material You theming from your wallpaper or any colour you choose, custom button and emoji-tab icons, and JavaScript mods for custom panels, buttons, keys, events, and suggestions.
**- Languages & Emoji:** Multi-language typing with frequency dictionaries, Pinyin, Kana, Hangul, and Telex, plus full Unicode 16 emoji with search and built-in styles.
**- Gestures & Everyday Tools:** Spacebar swipe cursor control, Backspace swipe word deletion, one-handed mode, adaptive suggestions and auto-correction that learn your words, translator, GIFs, clipboard, and voice input.
**- AND MORE.** 

## Installation

1. Download and install the APK from [Releases](https://github.com/kotlalipopus/Expressive-Keyboard/releases/latest).
2. Open the app and enable the keyboard in system settings.
3. Select Expressive Keyboard as your input method.

## Permissions

| Permission | Why |
|---|---|
| Internet | GIFs (Giphy), translator, downloading suggestion dictionaries, mods with the `network` permission |
| Microphone | Voice input |
| Vibration | Haptic feedback on key press |
| Network state | Checking whether Wi-Fi or mobile data is available before network requests |
| Storage / media | Importing or exporting themes, custom layouts, or dictionary/backup files |
| Notifications | Optional status or update alerts when enabled |

Your typed text is not sent anywhere unless you use the translator yourself or install a mod
that has both network and text-reading permissions.

## Plugins and mods

Plugins are imported in **Settings → Plugins and mods**. The format and JavaScript API are described
in [PLUGINS.md](PLUGINS.md) (in mostly English); examples live in [`app/src/main/assets/plugins`](app/src/main/assets/plugins).

## Building from source

You need Android Studio (or JDK 17 and Android SDK 35). The Expressive APIs come from
`material3:1.5.0-alpha13`, the newest version that still builds with compileSdk 35 and AGP 8.7.

```bash
git clone https://github.com/planeteelevene/Solarium-Keyboard.git
cd Expressive-Keyboard
./gradlew assembleDebug
```

Install Android NDK (Side by side) version `28.2.13676358` from the Android Studio SDK Manager to build QuickJS.
The APK will be in `app/build/outputs/apk/debug/`.

To enable GIF search, put your own Giphy key into `GIPHY_API_KEY` in
`app/src/main/java/com/expressive/keyboard/Common.kt`. Without a key, a built-in GIF set is used.

## License

[MIT](LICENSE)
