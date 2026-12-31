# One UI Home Tweaks

[日本語](README.md) · English · [한국어](docs/README.ko.md) · [简体中文](docs/README.zh-CN.md) · [繁體中文](docs/README.zh-TW.md) · [Русский](docs/README.ru.md) · [Português (Brasil)](docs/README.pt-BR.md) · [Bahasa Indonesia](docs/README.id.md) · [Türkçe](docs/README.tr.md) · [Español](docs/README.es.md)

One UI Home Tweaks is a Vector / LSPosed module for Samsung One UI Home. Customize Home and app drawer label colors, Recents, live wallpaper integration, volume panel colors, and Quick Panel dimensions.

Get the latest signed release APK from [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) or [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest).

Installation requires a Galaxy device with 64-bit `arm64-v8a` support running Android 15 (API 35) or later.

On compatible devices running Android 15 or 16, you can try the Home unlock animation, live wallpaper page updates, and the date to the left of the clock. Android 16 also supports the wallpaper animation at unlock. Other features require Android 17 or later.

For home-screen app names and the Finder area at the bottom, the module can inspect the background immediately around each label and choose readable black or white text. Different bright and dark areas on the same page can use different colors. It does not change status-bar colors.

**Development and device testing are ongoing.** You need root and a compatible environment such as Vector. Available features vary by device and One UI version. Open **Status** to check which changes are active.

Starting with 0.21.52, [Galaxy Glass Tools](https://github.com/OneUI-Mods/GalaxyGlassTools) manages the glass appearance and imports existing glass preferences once.

On Galaxy devices running Android 17 or later, **Prefer 120 Hz on touch** requests a higher refresh rate while you use Home or the notification panel and just after unlocking. Display settings, power-saving mode, and thermal limits still apply.

The module reduces animation overhead when opening and closing apps, returning Home with a gesture, and displaying live cards in Recents. It can also free cached data and memory while idle and keep Home and Recents in memory when available memory runs low. See the [0.21.235 release notes](docs/releases/0.21.235.md) for the initial improvements.

## Finding a setting

The redesigned Material 3 settings screen keeps all existing features and organizes them into four tabs with a consistent color scheme.

Use the switch at the top to pause all changes. Turn it back on to resume with your previous choices. If an option is dimmed, turn on the switch above it. A check mark means an option is on. You can select several options in the same group.

| Tab | What you can do |
| --- | --- |
| Home | Preview label colors in **Label colors and wallpaper**. Adjust folder return, blur on return to Home, and unlocking in **Animations and behavior**. Change live previews and focus notifications in **Recents**. Save or diagnose icon positions in **DIY Home**. Adjust screenshot limits in **Memory and cache**. |
| Appearance | Open **Quick Panel layout** or **Galaxy Glass Tools**. Under **System UI**, adjust the volume panel, date position, and refresh rate. Set live previews under **Wallpaper and style**. |
| Status | Check each target and root access. Tap a card to view available details. |
| Settings | Change the app theme or language and toggle **Material You**. Restart or update targets, reset crash protection, or open licenses and help. |

Tap **Home → Memory and cache** to adjust the drawing and thumbnail caches. On supported devices you can also keep Home or Recents in memory and choose how many recent screenshots to keep (2–20, default 5). The header shows the number of active cache options and, where available, the screenshot limit.

Under **Settings → App appearance**, choose **System**, **Light**, or **Dark** for the app theme. **Material You** is on by default on supported devices and uses dynamic colors that match your wallpaper. The app uses its standard blue theme when this option is off or unavailable.

## Supported languages

The app UI supports **10 locales**:

- English (`en`), 日本語 (`ja`), 한국어 (`ko`), 简体中文 (`zh-CN`), 繁體中文 (`zh-TW`), Русский (`ru`), Português (Brasil) (`pt-BR`), Bahasa Indonesia (`id`), Türkçe (`tr`), and Español (`es`).

By default, the app follows your device language. You can change the language for this app alone via the in-app **Settings → Language** picker or Android 13+ **Settings → Apps → One UI Home Tweaks → Language**.

## Features

| Feature | Settings and behavior |
| --- | --- |
| Home-screen app names and Finder | Automatic per-location analysis / automatic wallpaper-wide colors / black / white / One UI default |
| App-drawer names | Keep stock automatic colors, or force black or white |
| Keep nearby icons visible | Correct Home Up's return animation when it wrongly hides home icons placed apart from the destination. On by default. Overlapping icons keep their positions |
| Skip blur on return | Enable under **Home → Animations and behavior** to disable blur on icons and widgets while keeping the wallpaper blur. Applies the next time you close an app and return Home. Off by default |
| Keep the last app live in Recents | Experimental live display of only the last app in stock portrait/landscape Recents. Off by default. Supports Home Up Task Changer enabled or disabled |
| Focus loss in Recents | Experimental. With live display on, choose Default, Notify, or Suppress. Suppress requires focus retention in MultiStar. No per-game scopes are needed |
| Hide Circle to Search | Hide only its dedicated search task from Recents and preserve the ordinary Google app, Lens, and other apps. Defaults ON |
| Hide home bar | Hide the bar in Recents only with gesture navigation and respect three-button navigation and the OS always-hidden setting |
| DIY Home icon alignment | Keep DIY Home while aligning only apps and folders to the normal home grid. Editing also moves them by cells. Portrait only. Off by default |
| Return after launching from a folder | Choose whether an upward home gesture returns to the folder. Preserve the folder-closing animation even after a fast, high upward swipe following that return |
| Live-wallpaper page notifications | Notify the wallpaper of home-page position, including Home Up freestyle mode |
| Wallpaper and style preview | Show the live wallpaper currently drawn on the home screen |
| Portrait lock for MultiplePictureWallpaper | Keep the wallpaper in portrait while using landscape apps and returning Home. Reduce black frames and stretching during rotation or resizing. The lock does not apply to previews |
| Quick Panel | Android 16-style shared backgrounds. Separately adjust brightness/volume bar thickness and dark/light-mode and sound-mode button sizes. Range 25–200%. 100% is the selected design's default. Includes an old-design preset (110% bars, 105% buttons) and an embedded stock-component preview (normal design still under validation). Defaults OFF |
| Volume panel | Follow system / light / dark, including Sound Assistant's additional panel |
| Status-bar date | Move an already-visible date to the left of the clock. Visibility and format follow OS / QuickStar settings. Defaults OFF |

### DIY Home

Configure DIY Home alignment in **Home → DIY Home** with DIY Home enabled in Home Up. It uses the normal home-grid settings, while widgets and stickers retain free placement. Toggling alignment itself does not rewrite saved positions. **Save aligned layout** shows the affected item/page counts before confirmation. Saved positions remain even after disabling the module. Apps and folders moved while alignment is enabled are saved by the original editor, so disabling alignment does not undo those edits. Landscape and RTL layouts use stock free placement.

With **Avoid widget overlap** enabled, opening a portrait DIY page also checks existing placements. App icons overlapping widgets keep their size and move into open space on that page first, then into verified space on another page. One UI Home saves the new positions when there is room for every affected icon.

If alignment dimensions do not match the current home screen, icons and folders use their original saved positions to avoid overlap. Alignment stays on and resumes automatically when the dimensions match. Until then, you cannot save the aligned layout.

**Home → DIY Home → Layout protection and diagnostics** prevents DIY Home positions from being saved using temporary rotation dimensions. Stock layout correction proceeds only after the launcher returns to the foreground and dimensions stabilize. Widget sizes stay unchanged. This feature works on compatible devices running Android 17 / One UI 9 or later. Protection and logging have separate switches. Previously saved incorrect positions are not guessed or automatically restored.

Diagnostic logs save orientation, dimensions, before/after layout changes, home-operation types, and launched apps locally, up to approximately 4 MB. They contain no screenshots or typed text and are not automatically uploaded. After a problem, export them with **Share diagnostic log**. Reload only One UI Home after updating.

### Launching apps and switching to Recents

Transitions confined to a virtual display no longer interrupt app launch animations on the main display. Returning to an app from a live card is smoother, and blur stays consistent during transitions. If rapidly opening and closing Recents leaves it stuck mid-transition, the module restores its normal state the next time you open it.

Turn on **Home → Recents → Keep the last app live in Recents** to choose how the app is notified under **Focus loss in Recents**. It targets supported Android 17 gesture navigation in portrait and landscape, using One UI's stock orientations and transitions and displaying the last app live in the destination card. Cards undergoing perspective transforms temporarily use the stock snapshot, then return to live display. Protected screens and unsupported configurations retain stock behavior. App video-playback and audio policies are unchanged, so continued playback is not guaranteed for every video app.

### When changes take effect

Label colors and the app theme change immediately. Review the number of affected items before confirming **Save aligned layout**.

After a restart, unlock your device once to start using the features. Locking it again leaves your settings in place.

## Requirements

- A Samsung Galaxy device running Android 15 (`minSdk 35`) or later with support for `arm64-v8a`. The app targets Android 17 (`targetSdk 37`). The full feature set requires a compatible device running Android 17 / One UI 9 or later.
- An Xposed environment supporting modern libxposed API 102 (such as Vector). Legacy API 82 environments cannot load the module.
- Page notifications and previews require a live wallpaper. Recents features also work with static wallpaper.
- An existing root environment is required to reload target processes or reset startup protection.

The first time you open **Status**, the app requests root access. You can use settings without granting access. Restarting apps from within the module requires root. The app does not root your device or unlock its bootloader.

If you are upgrading from One UI Live Colors, migrate your settings before uninstalling the older app. Restart your device once after confirming the migration. See the [migration guide (Japanese)](docs/package-migration.md).

## Installation and setup

1. Install the signed release APK from [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) or [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest).
2. Enable One UI Home Tweaks in Vector and select only the targets needed for your chosen features from the table below.
3. Open the app and grant its request through your existing root manager if needed.
4. After installation or an APK update, open **Settings → Restart or update targets**. For a live update of System UI, choose **Reload other targets**.
5. Check target responses under **Status**, then choose label colors and display settings. Ordinary color/switch changes do not require reloads.

| Features | Vector scope |
| --- | --- |
| Unlock animation, Skip blur on return, 120 Hz preference on Home and after unlocking, Home/drawer colors, page notifications, DIY Home alignment, continuous Recents rendering, hidden Recents gesture bar | One UI Home (`com.sec.android.app.launcher`) |
| Quick Panel, volume panel, date to the left of the clock, 120 Hz preference for the notification panel and after unlocking | System UI (`com.android.systemui`) |
| Live-wallpaper preview | Wallpaper and style (`com.samsung.android.app.dressroom`) |
| Portrait lock and rotation fixes for MultiplePictureWallpaper (optional) | MultiplePictureWallpaper (`jp.kamesan.android.multiple_picture_wallpaper_2`) |
| Focus loss in Recents, keeping Home and Recents in memory, recent screenshot limit | Android System (`system`) in addition to One UI Home |

Page notifications and previews do not require adding the live wallpaper app to the scope. Add MultiplePictureWallpaper only for its dedicated fixes. Home, wallpaper, and panel features do not require Home Up itself or the Settings app in the scope. If Vector is not applied, the app reports **Not confirmed** and treats the hook as inactive.

You do not need to add individual games to adjust focus notifications in Recents. On first use or after a restart, tap **Enable for this system session** in **Home → Recents** when it appears. Whether a notified app stops audio depends on that app. See the [design, constraints, and validation (Japanese)](docs/recents-focus.md).

Distributed APKs are release builds signed with a dedicated key. Early debug builds have a different signature and must be uninstalled before installing a release build. Unsigned GitHub Actions artifacts cannot be installed directly.

### Release APK size

Release builds use the following optimizations to reduce APK size and DEX memory usage:

- Include native libraries only for 64-bit `arm64-v8a`
- Shrink code and resources with R8 (`isMinifyEnabled`, `isShrinkResources`) and split DexKit profiles by feature
- Limit language resources to the 10 supported locales with `localeFilters` and exclude unnecessary metadata

## Galaxy Settings Tools

[Galaxy Settings Tools](https://github.com/OneUI-Mods/GalaxySettingsTools) provides the developer animation-scale editor, per-app audio playback, and faster filtering in the stock Apps list.

## Before use

- **Automatic (behind each label)** examines the live wallpaper behind individual labels. It reevaluates when Home becomes visible, pages move, layouts change, or wallpaper-color notifications arrive. Wallpaper-wide color metadata is not required. If capture or coordinate mapping cannot be verified, stock colors are used. Background images are processed in memory, never saved or uploaded. New labels briefly fade in after background analysis. Failed analysis falls back to stock colors.
- If wallpaper changes without sending a notification, colors may not update until the next page movement or similar event. Per-frame video analysis and widget/folder-interior backgrounds are excluded. The older wallpaper-color automatic mode still requires wallpaper notifications and color metadata.
- Status-bar color overrides were removed. Use another module or One UI's own behavior.
- For wallpapers with one image per page, match the wallpaper's screen count to the actual home-page count. Four home pages with three wallpaper pages, for example, may show an intermediate image position.
- Preview backgrounds show the current home wallpaper, but overlaid icon positions follow Samsung's stock preview layout.
- Enable continuous Recents rendering and gesture-bar hiding separately in **Home → Recents**. Samsung's orientation and transition handling is preserved. Multi-window and external displays are excluded. Gesture-bar hiding applies only to gesture navigation. It never hides three-button controls or changes the OS always-hidden setting.
- Lock-screen label colors, wallpaper images, and system partitions are unchanged. Alignment is saved only after confirming **Save aligned layout**. Stock layout correction waits until screen dimensions stabilize.
- Features stop when compatibility cannot be confirmed after an app or OS update. Future-update compatibility is not guaranteed.

## Disabling and troubleshooting

First turn off the master switch or the switch for the affected app. To disable all changes, turn off the module in Vector and reload the targets.

If startup repeatedly fails, crash protection pauses changes for the affected target. `CrashGuard` protects target apps and `SystemServerCrashGuard` protects Android System. App freezes in the background (ANRs) do not count as startup crashes.

App protection resets automatically when the module or target app version changes. Android System protection resets when the module version or OS build changes.

After fixing the cause, you can also select **Settings → Crash protection → Reset crash protection**. This does not prevent all Vector failures or every boot loop.

Send suggestions and problems to [Issues](https://github.com/OneUI-Mods/OneUIHomeTweaks/issues), including device model, Android / One UI and target-app versions, and reproduction steps. Do not publicly upload unredacted private logs or wallpaper images.

## Quick Panel

Open **Appearance → Quick Panel layout** to preview and adjust four items. Turn on the master and System UI switches, then reopen the panel to apply your changes. Device brightness and volume stay the same. Turn the feature off or reset sizes to restore the original dimensions. Reload System UI after the initial update.

On Android 17, **Android 16 design** gives the bars and adjacent mode buttons a shared background. A size of 100% is the default for the selected design. Separated layouts, oversized combinations, and the editor keep their standard appearance.

## Compatibility after updates

After updating a target app, open One UI Home Tweaks once, then reopen the target. No other OneUI Mods app is required.

The module uses DexKit to identify classes and methods in the target app dynamically. If low memory or another issue interrupts analysis, the module retries a limited number of times. It skips features when compatibility is uncertain, including when multiple candidates match.

## License

The app's original code is licensed under the [MIT License](LICENSE). See the [third-party notices](THIRD_PARTY_NOTICES.md) for dependency licenses.

Open **Settings → Licenses** for a single full-screen view (`LicensesActivity`) of the app and library licenses. Search by name, license, or ID. Open an entry and select **License** or **Notices** (when available) to copy the displayed license text or attribution information.

## Support development

If this project helps you, consider supporting my work on [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Support development](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
