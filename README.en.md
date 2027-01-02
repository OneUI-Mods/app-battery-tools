# App Battery Tools

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/app-battery-tools?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/app-battery-tools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/app-battery-tools/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/app-battery-tools/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/app-battery-tools?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/app-battery-tools/releases/latest)
![Android 15+](https://img.shields.io/badge/Android-15%2B-168454?style=flat-square&logo=android&logoColor=white)

[日本語](README.md) | **English** | [한국어](docs/README.ko.md) | [简体中文](docs/README.zh-CN.md) | [繁體中文](docs/README.zh-TW.md) | [Русский](docs/README.ru.md) | [Português (BR)](docs/README.pt-BR.md) | [Bahasa Indonesia](docs/README.id.md) | [Türkçe](docs/README.tr.md) | [Español](docs/README.es.md)

Installation requires an `arm64-v8a` device running Android 15 (API 35) or later.

A Vector / Xposed module that reduces unnecessary battery and memory use in selected apps. App Battery Tools `v0.9.28` supports Android 15 through 17 (targetSdk 37), libxposed API 102, and full 10-language localization.

You can install or update the stable release through [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) or [GitHub Releases](https://github.com/OneUI-Mods/app-battery-tools/releases/latest).

## Automatic startup after boot

Automatic startup after device boot can be switched on or off in settings. The default is on when no choice has been saved; an existing off choice is preserved. Startup only restores configured behavior and does not override feature switches, permissions, or lock-state restrictions. The switch is in the About tab. Turning it off keeps on-demand setup available when a supported app opens. Settings preparation waits for the first unlock and adds no resident service or polling.

## First unlock after boot

Hook initialization that needs settings or cached discovery results waits for the first user unlock after boot. A later ordinary screen lock does not repeat initialization. Existing screen-off power-saving and security behavior is preserved. Unlock delivery is event-driven, with no polling or new resident service.

## Supported features (43 apps and components)

| App or component | Independently switchable behavior |
| --- | --- |
| Samsung display adjustment | Let a dedicated waiting thread become idle after camera use, without relying on garbage collection |
| Link to Windows | Share the beacon database, release late clients after failed handoffs, free Nano threads and UDP sockets left open after disconnect, clean up unused candidates, block diagnostic jobs, cache Two Phone mode status and Samsung MDX feature checks, and limit full storage scans |
| Keikyu App | Stop the two marketing SDK alarms that check permission changes and reschedule alarms |
| Home Assistant | Request background updates every 5 minutes, at least 1 minute and 50 m apart. Batching may delay updates by up to 15 minutes. Zone events, high accuracy mode and one-time requests keep their settings. |
| Govee Home | Stop BLE discovery while disconnected from Wi-Fi and resume it on reconnection |
| Sesame | Pause BLE scans when hidden or the screen is off, and separately when off Wi-Fi. Optionally block scans even when visible (off by default). Clear GPU and glyph caches 1.5 seconds after all windows are hidden. Reduce 500 px and 400 px gaps on web-based device settings screens to 16 px (on by default) |
| Earpiece EQ | Reuse calculations for identical output-device IDs and validation regular expressions |
| ECOVACS HOME | Release a dedicated multicast lock after its Matter controller stops, and reacquire it when reused |
| Weathernews | Stop obsolete periodic timers when WxBeacon2 is disabled or its interval changes |
| SmartThings | Return a dedicated lock when mDNS discovery startup is interrupted before cleanup takes ownership |
| Tapo | Return the lock reference acquired by a Matter discovery call when startup fails synchronously |
| Simeji | Disable the diagnostic SDK's 500 ms ANR monitor registration, and release GPU, glyph, offscreen buffer, unused image caches, and free native heap after hiding the keyboard (including Insets-based IME transitions) |
| Multiple Picture Wallpaper | Release GPU caches and free native heap after all engines stay hidden for 4 seconds, and trim purgeable GPU scratch and free native heap after 5 idle seconds while visible without disturbing active wallpaper textures |
| Dynamic Island (mtisland) | Load app icons only when drawn, cap the image memory cache to 16 MB, and release idle GPU scratch buffers |
| Galaxy Store | Stop home banner video and release its decoders when the store is hidden. Resume through the store's normal playback path |
| LANDrop | Release its discovery lock after confirming that the owning Flutter engine has stopped |
| Continuity Service | Continue the remaining BLE stop requests even if some stop requests throw exceptions |
| Digi Police | Suppress unnecessary positioning-service starts while area notifications are off, and release the service's receivers on shutdown |
| LINE | Block log uploads, usage reports and periodic updates for free trials and suggestions. Call and message alarms, chat backups, search indexing and encryption key checks are unaffected |
| Otora Monitor | Reuse the media session list for up to 60 seconds with the screen off, 15 seconds when idle or 2 seconds during playback. Session changes invalidate the cache immediately |
| MicroG (Morphe) | With the screen on, schedule heartbeats at least 15 minutes ahead and retries at least 5 minutes ahead. With the screen off, increase those minimums to 30 and 15 minutes respectively and suppress wakeups. Reconnection and notifications may be delayed |
| Secure Folder (MicroG) / SystemUI | Force-stop only MicroG (Morphe) in Secure Folder 4 seconds after all its windows are hidden or 2.5 seconds after the screen turns off. Visible split-screen and pop-up windows keep the folder active. MicroG in the main profile (user 0) is unaffected. Notifications may pause until a compatible app starts again. |
| DevCheck / SystemUI | When DevCheck for user 0 is hidden and cached, SystemUI force-stops it after 15 seconds with the screen on or 3 seconds with it off. This also closes its Shizuku helper. DevCheck keeps running while its floating monitor or a service is active. |
| Threads and Instagram | Delay diagnostic uploads by at least 6 hours and block reporting jobs. On Instagram, also block Reels prefetching and selected periodic push checks, and limit rescheduling of the same background fetch to once every 2 hours |
| Samsung Health | Prevent selected report and sync alarms from waking the device and defer them for at least 4 hours with the screen off. Block log processing, hydration suggestions, home reports and food and water badge updates. Step counting and health data sync jobs remain enabled |
| ChatGPT | Suppress new location requests with all activities stopped and limit reporting. Remote session services stay running |
| Speedtest | Cancel scheduled background reports and analytics jobs, prevent new reservations, and delay related alarms by at least 6 hours |
| Reddit | Reduce background alarm wakeups and block analytics, experiment sync and selected recommendation updates |
| X (Twitter) | Reduce background wakeups and block usage reports, installed app checks and analytics cleanup. Limit rescheduling of the same job to once every 30 minutes when hidden or with the screen off |
| YouTube and YouTube (Morphe) | Block diagnostic uploads, background scans for playback devices and search suggestion downloads. Notification registration, offline videos and settings sync are unaffected |
| Background GPU & native heap trim (Sesame, LINE, Threads, Instagram, Samsung Health, ChatGPT, Speedtest, Reddit, X (Twitter), YouTube, YouTube (Morphe), Google, Samsung Capture, Settings, MacroDroid, Samsung Email, ECOVACS HOME, SmartThings, Tapo, Home Assistant, Govee Home, Weathernews, Keikyu App) | Free unreleased GPU textures, glyph caches, hidden rendering contexts, and free Scudo native heap 1.5 seconds after all windows leave the screen (Google also handles hidden overlay windows) |
| OneDrive, UgreenConnect, Telegram, Nature Remo, GitHub, Google Photos, Muse | All seven use Android framework APIs to clear GPU and glyph caches 1.5 seconds after all windows are hidden. Muse (`com.facebook.aura`) keeps receiving FCM notifications. |

DevCheck uses Pairip. In Vector, enable `com.android.systemui` and leave `flar2.devcheck` out of scope. This option is on by default and responds to UID importance and screen changes. SystemUI rechecks the setting, UID, importance and visible tasks before stopping DevCheck. Shizuku or Sui then closes the helper process `flar2.devcheck:shzk`.

To avoid conflicting with Govee's startup protection, preparation begins only after the app finishes startup. Discovery already started before that point is affected from its next registration.

Enabling the Wi-Fi restriction for Govee or Sesame may prevent BLE device discovery, automatic unlocking, and similar functions while using mobile data alone. Existing Bluetooth connections are not disconnected. Discovery canceled by the app is not restarted when Wi-Fi returns.

On supported Samsung devices, Link to Windows reuses each Samsung MDX feature check for up to 10 minutes per process. This option is on by default and reduces repeated requests during startup and refresh. Changes to feature availability may take up to 10 minutes to appear. Requests with extra parameters and commands that open the update screen always run as usual.

Link to Windows can also reuse the Two Phone mode status for 60 seconds and limit full external storage scans to once every 30 minutes per process. Scans of individual files, subfolders or multiple paths always run as usual. Active connections, notification sync and file-transfer intervals are unchanged.

EQ audio processing and liveness-check intervals are unchanged. An ECOVACS lock is released only after its controller is confirmed to have stopped. Closing a screen does not unconditionally terminate Matter connections.

The Weathernews correction takes effect on sensor-setting changes after hooks load. It does not recover timers whose references have already been lost. Simeji's affected diagnostic SDK can no longer create new ANR reports; typing, conversion, themes, and Android's own crash handling are unchanged.

Background GPU and native heap trimming runs only when all windows of the target app are hidden. Background audio, Picture-in-Picture, notifications, and app state remain untouched. The 1.5-second delay allows cleanup to complete before Samsung's background freezer suspends the process.

The 13 apps from LINE through YouTube (Morphe) use Android framework APIs and skip app code analysis. Where available, GPU trimming has a separate switch.

When job blocking is enabled, the module also cancels matching pending jobs, including WorkManager jobs, when the app starts. Turning the switch off cannot restore canceled jobs. If updates or sync are delayed, disable the affected option and restart the app.

**Upgrading from v0.9.18 or earlier** — We removed KWGT and Raincord to prevent startup crashes caused by Pairip / LSPatch. If either app is still selected in Vector, uncheck it in the App Battery Tools scope.

LANDrop releases resources only after confirming shutdown of the engine owned by that screen, never during background transfer or discovery. The Continuity Service correction lets the original stop request run to completion.

There is no guaranteed battery or memory reduction percentage. See the [0.5.0 implementation and validation record (Japanese)](docs/testing-0.5.0.md) for historical testing notes.

## Zombie process detector and task killer

The **Zombies** tab scans on demand for duplicate stale Shizuku/root helper services, orphaned helper services whose parent app has exited, and OS defunct (zombie) processes, and lets you stop them individually or all at once.

- Runs only when you open or refresh the tab, with no background polling.
- Core system daemons such as `system_server`, Shizuku, Sui, and Vector are always protected against accidental termination.
- Requires root (`su`) access granted via KernelSU or a compatible root manager.

## Digi Police settings

The module prevents its positioning service from running when **Receive area notifications** is off. When the area-notification service ends, the location receivers registered by that service are also released. With the setting on, request intervals, accuracy, maps, and call blocking retain their original behavior.

## Setup

1. Install the stable release. Enable the module in Vector and enable the scopes of the apps you want to use it with.
2. Open **Status** in App Battery Tools and confirm that discovery has completed.
3. Restart the target apps. An OS restart is not required.

The **Apps** tab contains a master switch and app-specific switches. You can toggle each of the seven Link to Windows options independently, as well as Simeji ANR polling and memory trim and the Dynamic Island options. Restart the affected app to apply changes. The Secure Folder MicroG and DevCheck settings take effect immediately once the module is loaded in SystemUI.

### Crash protection (CrashGuard)

If a target app repeatedly crashes shortly after launch, CrashGuard (`AppCrashGuard`) automatically blocks hook registration in the affected process. The **Status** tab lists the apps whose hooks are blocked.

Once you have resolved the cause, tap **Reset CrashGuard & analysis cache** in **Status** to clear the protection state and the module's hook discovery cache for all target apps and start discovery again. Each target app keeps its own caller cache. Wait for analysis to finish, then restart the previously blocked apps.

When the module version, target app version, or OS build changes, CrashGuard automatically resets the affected protection state on the next launch.

### Appearance, languages, and licenses

The settings screen uses Material 3. On supported devices, turn **Material You** on in **About** to match your wallpaper with Dynamic Color, or turn it off to use the default blue theme. Changes take effect immediately. Other devices use the default blue theme.

The app UI supports **10 languages** — English, Japanese, Korean, Simplified Chinese, Traditional Chinese, Russian, Portuguese (Brazil), Indonesian, Turkish, and Spanish — and supports Android 13+ per-app language settings (`locales_config.xml`).

Open **Open-source licenses** in **About** to see the app itself and its open-source libraries in a single full-screen list. You can search by name, license, ID, or version and open any entry to copy the license text.

## Background operation

The module app has no resident service, periodic timer, alarm, or scheduled job. Hooks run inside the target apps. Initial discovery and Binder-metadata workers shut down their threads one second after becoming idle, and zombie process scans run only on demand. Android may retain the process in its cache, but it performs no periodic monitoring.

DexKit hook discovery results for each target app, including results with no matches, are stored only in the module's private data. Discovery runs on first use and repeats after a module, target app, or OS update, a discovery rule change, or a manual reset. If discovery is interrupted, the module makes up to three attempts in total.

For apps that need caller analysis, the module checks which methods call the hooked methods so that compiler optimizations do not bypass the hooks. It stores the results in the target app's code cache and runs a scan on a separate thread only when it cannot reuse those results. Normal hook callbacks never scan DEX files.

## Compatibility and limitations

To reduce APK size, the release build uses R8 code shrinking and resource shrinking, supports only the `arm64-v8a` ABI, and packages only the 10 supported language locales (`en`, `ja`, `ko`, `zh-CN`, `zh-TW`, `ru`, `pt-BR`, `id`, `tr`, `es`).

The Digi Police paths were checked against version 3.7.0. DexKit validates the types, meaning, and uniqueness of Java service and location registration/cleanup matches. The settings are implemented in Dart, so the off-state check is enabled only for verified AOT versions. If the settings model changes, start suppression is skipped and the status screen explains this. Stale settings are not used to suppress required notifications.

The benefit depends on how long unnecessary positioning would otherwise have run. A uniform reduction percentage is not guaranteed.

The source code is available at [OneUI-Mods/app-battery-tools](https://github.com/OneUI-Mods/app-battery-tools).

Developer information: [Development (Japanese)](docs/development.md), [Releasing (Japanese)](docs/releasing.md), and the [investigation index](docs/investigation/README.en.md).

[Build environment / ビルド環境](docs/build-environment.md)

## Support development

If this project helps you, consider supporting my work on [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Support development](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
