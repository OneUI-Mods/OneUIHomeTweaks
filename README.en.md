# One UI Home Tweaks

Installation requires Android 15 (API 35) or later.

On compatible Galaxy devices running Android 15 or 16, you can try the Home unlock animation, live wallpaper page updates and the date to the left of the clock. Android 16 also supports the wallpaper animation at unlock. Other features require Android 17 or later.

[日本語](README.md) · English

An Android app for customizing Samsung One UI Home. Adjust home-screen and app-drawer label colors, recent apps, live-wallpaper integration, volume-panel colors, and Quick Panel dimensions. It runs as a Vector / LSPosed module.

For home-screen app names and the Finder area at the bottom, the module can inspect the background immediately around each label and choose readable black or white text. Different bright and dark areas on the same page can use different colors. It does not change status-bar colors.

**Development and device testing are ongoing.** You need root and a compatible environment such as Vector. Available features vary by device and One UI version. Open **Status** to check which changes are active.

Starting with 0.21.52, [Galaxy Glass Tools](https://github.com/OneUI-Mods/GalaxyGlassTools) manages the glass appearance and imports existing glass preferences once.

On Galaxy devices running Android 17 or later, the interaction refresh-rate option briefly requests 120 Hz during Home and notification-panel interactions and right after unlocking. Display settings, power-saving mode, and thermal limits still apply.

In addition to smoother app open/close, gesture-return, and live Recents transitions, the module includes idle cache/memory trimming and low-memory Home/Recents retention (see the [0.21.235 release notes](docs/releases/0.21.235.md) for the initial transition optimization details).

## Finding a setting

Use the switch at the top to pause all changes. Turn it back on to resume with your previous choices. If an option is dimmed, turn on the switch above it. A check mark means an option is on. You can select several options in the same group.

| Tab | What you can do |
| --- | --- |
| Home | Preview label colors in **Label colors and wallpaper**. Adjust folder return and unlocking in **Animations and behavior**. Change live previews and focus notifications in **Recents**. Save or diagnose icon positions in **DIY Home**. Adjust screenshot limits in **Memory and cache**. |
| Appearance | Open **Quick Panel layout** or **Galaxy Glass Tools**. Under **System UI**, adjust the volume panel, date position and refresh rate. Set live previews under **Wallpaper and style**. |
| Status | Check each target and root access. Tap a card to view available details. |
| Settings | Change the app theme, wallpaper colors or language. Restart or update targets, reset crash protection, or open licenses and help. |

Tap **Home → Memory and cache** to adjust the drawing and thumbnail caches. On supported devices you can also keep Home or Recents in memory and choose how many recent screenshots to keep (2–20). The header shows the number of active cache options and, where available, the screenshot limit.

## Features

| Feature | Settings and behavior |
| --- | --- |
| Home-screen app names and Finder | Automatic per-location analysis / automatic wallpaper-wide colors / black / white / One UI default |
| App-drawer names | Keep stock automatic colors, or force black or white |
| Keep neighboring icons visible when closing apps | Correct Home Up's return animation when it wrongly hides home icons placed apart from the destination. On by default. Overlapping icons keep their positions |
| Keep the last app live in Recents | Experimental live display of only the last app in stock portrait/landscape Recents. Off by default. Supports Home Up Task Changer enabled or disabled |
| Focus loss in Recents | With live display on, choose Default, Notify or Suppress. No per-game scopes are needed |
| Hide Circle to Search from Recents | Hide only its dedicated search task and preserve the ordinary Google app, Lens, and other apps. Defaults ON |
| Hide the gesture bar in Recents | Hide it only with gesture navigation and respect three-button navigation and the OS always-hidden setting |
| DIY Home icon alignment | Keep DIY Home while aligning only apps and folders to the normal home grid. Editing also moves them by cells. Portrait only. Off by default |
| Return after launching from a folder | Choose whether an upward home gesture returns to the folder. Preserve the folder-closing animation even after a fast, high upward swipe following that return |
| Live-wallpaper page notifications | Notify the wallpaper of home-page position, including Home Up freestyle mode |
| Wallpaper and style preview | Show the live wallpaper currently drawn on the home screen |
| Quick Panel | Android 16-style shared backgrounds. Separately adjust brightness/volume bar thickness and dark/light-mode and sound-mode button sizes. Range 25–200%. 100% is the selected design's default. Includes 110%/105% old-design presets and an embedded stock-component preview (normal design still under validation). Defaults OFF |
| Volume panel | Follow system / light / dark, including Sound Assistant's additional panel |
| Status-bar date | Move an already-visible date to the left of the clock. Visibility and format follow OS / QuickStar settings. Defaults OFF |

Configure DIY Home alignment in **Home → DIY Home** with DIY Home enabled in Home Up. It uses the normal home-grid settings, while widgets and stickers retain free placement. Toggling alignment itself does not rewrite saved positions. **Save aligned layout** shows the affected item/page counts before confirmation; saved positions then remain even after disabling the module. Apps and folders moved while alignment is enabled are saved by the original editor, so disabling alignment does not undo those edits. Landscape and RTL layouts use stock free placement.

With **Avoid widget overlap** enabled, opening a portrait DIY page also checks existing placements. App icons overlapping widgets keep their size and move into open space on that page first, then into verified space on another page. One UI Home saves the new positions when there is room for every affected icon.

If alignment dimensions do not match the current home screen, icons and folders use their original saved positions to avoid overlap. Alignment stays on and resumes automatically when the dimensions match. Until then, you cannot save the aligned layout.

**Home → DIY Home → Layout protection and diagnostics** prevents DIY Home positions from being saved using temporary rotation dimensions. Stock layout correction proceeds only after the launcher returns to the foreground and dimensions stabilize. Widget sizes stay unchanged. This feature works on compatible devices running Android 17 / One UI 9 or later. Protection and logging have separate switches. Previously saved incorrect positions are not guessed or automatically restored.

Diagnostic logs save orientation, dimensions, before/after layout changes, home-operation types, and launched apps locally, up to approximately 4 MB. They contain no screenshots or typed text and are not automatically uploaded. After a problem, export them with **Share diagnostic log**. Reload only One UI Home after updating.

Turn on **Home → Recents → Keep the last app live in Recents** to choose how the app is notified when it loses focus. It targets supported Android 17 gesture navigation in portrait and landscape, using One UI's stock orientations and transitions and displaying the last app live in the destination card. Cards undergoing perspective transforms temporarily use the stock snapshot, then return to live display. Protected screens and unsupported configurations retain stock behavior. App video-playback and audio policies are unchanged, so continued playback is not guaranteed for every video app.

Label colors and the app theme change immediately. Saving an aligned layout requires separate confirmation.

The UI supports Japanese, English, Simplified Chinese, Traditional Chinese, and Korean, initially following the device language. App-specific language selection, light/dark themes, and dynamic colors are supported.

After a restart, unlock your device once to start using the features. Locking it again leaves your settings in place.

## Requirements

- A Samsung Galaxy device running Android 15 (API 35) or later. The full feature set requires a compatible device running Android 17 / One UI 9 or later.
- An Xposed environment supporting modern libxposed API 102 (such as Vector). Legacy API 82 environments cannot load the module.
- Wallpaper features require a live wallpaper. Recents features also work with static wallpaper.
- An existing root environment is required to reload target processes or reset startup protection.

The first time you open **Status**, the app requests root access. You can use settings without granting access. Restarting apps from within the module requires root. The app does not root your device or unlock its bootloader.

If you are upgrading from One UI Live Colors, migrate your settings before uninstalling the older app. Restart your device once after confirming the migration. See the [migration guide (Japanese)](docs/package-migration.md).

## Installation and setup

1. Install the APK distributed in [Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases).
2. Enable One UI Home Tweaks in Vector and select only the targets needed for your chosen features from the table below.
3. Open the app and grant its request through your existing root manager if needed.
4. After installation or an APK update, open **Settings → Restart or update targets**. For a live update of System UI, choose **Reload other targets**.
5. Check target responses under **Status**, then choose label colors and display settings. Ordinary color/switch changes do not require reloads.

| Features | Vector scope |
| --- | --- |
| Unlock animation, Home/drawer colors, page notifications, DIY Home alignment, continuous Recents rendering, hidden Recents gesture bar | One UI Home (`com.sec.android.app.launcher`) |
| Quick Panel, volume panel, date to the left of the clock | System UI (`com.android.systemui`) |
| Live-wallpaper preview | Wallpaper and style (`com.samsung.android.app.dressroom`) |

Home, wallpaper, and panel features do not require adding the live-wallpaper app, Home Up itself, or Settings to the scope. If Vector is not applied, the app reports an unconfirmed state rather than claiming success.

Recents focus-notification adjustment additionally uses Android System (`system`), without per-game scopes. On first use or after a restart, tap **Enable for this system session** in **Home → Recents** when it appears. Whether a notified app stops audio depends on that app. See the [design, constraints, and validation (Japanese)](docs/recents-focus.md).

Distributed APKs are release builds signed with a dedicated key. Early debug builds have a different signature and must be uninstalled before installing a release build. Unsigned GitHub Actions artifacts cannot be installed directly.

## Galaxy Settings Tools

Galaxy Settings Tools provides the developer animation-scale editor, per-app audio playback, and faster filtering in the stock Apps list.

## Before use

- **Automatic per location** examines the live wallpaper behind individual labels. It reevaluates when Home becomes visible, pages move, layouts change, or wallpaper-color notifications arrive. Wallpaper-wide color metadata is not required. If capture or coordinate mapping cannot be verified, stock colors are used. Background images are processed in memory, never saved or uploaded. New labels briefly fade in after background analysis; failed analysis falls back to stock colors.
- If wallpaper changes without sending a notification, colors may not update until the next page movement or similar event. Per-frame video analysis and widget/folder-interior backgrounds are excluded. The older wallpaper-color automatic mode still requires wallpaper notifications and color metadata.
- Status-bar color overrides were removed. Use another module or One UI's own behavior.
- For wallpapers with one image per page, match the wallpaper's screen count to the actual home-page count. Four home pages with three wallpaper pages, for example, may show an intermediate image position.
- Preview backgrounds show the current home wallpaper, but overlaid icon positions follow Samsung's stock preview layout.
- Enable continuous Recents rendering and gesture-bar hiding separately in **Home → Recents**. Samsung's orientation and transition handling is preserved. Multi-window and external displays are excluded. Gesture-bar hiding never hides three-button controls or changes the OS always-hidden setting.
- Lock-screen label colors, wallpaper images, and system partitions are unchanged. Alignment is saved only after confirming **Save aligned layout**. Stock layout correction waits until screen dimensions stabilize.
- Features stop when compatibility cannot be confirmed after an app or OS update. Future-update compatibility is not guaranteed.

## Disabling and troubleshooting

First turn off the master or affected-target switch. To remove the module fully, disable it in Vector and reload the targets.

Crash protection pauses changes for an app that repeatedly crashes on startup. Updating the module resets protection. After fixing the cause, you can also select **Settings → Crash protection → Reset crash protection**. This does not prevent all Vector failures or every boot loop.

Send suggestions and problems to [Issues](https://github.com/OneUI-Mods/OneUIHomeTweaks/issues), including device model, Android / One UI and target-app versions, and reproduction steps. Do not publicly upload unredacted private logs or wallpaper images.

## Quick Panel

Open **Appearance → Quick Panel layout** to preview and adjust four items. Reopen the panel to apply your changes. Device brightness and volume stay the same. Turn the feature off or reset sizes to restore the original dimensions. Reload System UI after the initial update.

On Android 17, **Android 16 design** gives the bars and adjacent mode buttons a shared background. A size of 100% is the default for the selected design. Separated layouts, oversized combinations and the editor keep their standard appearance.

## Compatibility after updates

After updating a target app, open One UI Home Tweaks once, then reopen the target. No other OneUI Mods app is required. Features stop applying if the module cannot confirm compatibility.

## License

Original code uses the [MIT License](LICENSE). See [third-party notices](THIRD_PARTY_NOTICES.md) and **Licenses** in the app for dependencies.
