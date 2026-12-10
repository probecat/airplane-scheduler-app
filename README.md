[![Build][build-image]][build-url] [![Version][version-image]][release-url] [![F-Droid][fdroid-image]][fdroid-url]

# Airplane Scheduler

<img src=".github/assets/icon-rounded.svg" alt="" align="left" width="135">

Automatically switch airplane mode on a schedule.

Save battery overnight, reduce cell phone tracking, or unplug for sleep and focus without toggling airplane mode by hand.

<!-- Badge sourced from https://f-droid.org/badge/get-it-on.png -->
<!-- Badge sourced from https://github.com/Kunzisoft/Github-badge -->
<a href="https://f-droid.org/packages/io.github.probecat.airplanescheduler/"><img src=".github/assets/get-it-on-fdroid.png" alt="Get it on F-Droid" height="80"></a>&nbsp;&nbsp;<a href="https://github.com/probecat/airplane-scheduler-app/releases/latest"><img src=".github/assets/get-it-on-github.png" alt="Get it on GitHub" height="80"></a>

F-Droid may lag behind new releases. See [Releases][release-url] for the latest build. Both use the same signing key, so you can switch between them without reinstalling.

## Features

- **Flexible schedules.** Run once, repeat on chosen days, or span overnight.
- **Quick controls.** Skip, postpone, pause, or end a schedule early at any time.
- **Wi-Fi options.** Optionally turn Wi-Fi off at start and back on at end.
- **Safe by default.** Only reverts changes the app made.
- **Quiet notifications.** Subtle status notices that don't distract.
- **Private and offline.** No internet access, no ads, and no tracking. Ever.

## Screenshots

<div align="center">

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" alt="Schedules" width="30%">&nbsp;<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" alt="Editing a schedule" width="30%">&nbsp;<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" alt="Choosing Shizuku or root as access provider" width="30%">

</div>

## Requirements

- Android 9 or later.
- **Non-root:** [Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next) (recommended) or [Shizuku](https://github.com/RikkaApps/Shizuku).
- **Root:** [Magisk](https://github.com/topjohnwu/Magisk) or another root manager, [Sui](https://github.com/RikkaApps/Sui), or Shizuku/Shizuku-Next as root.

## Building

The toolchain is managed with [mise](https://mise.jdx.dev/). Check [mise.toml](mise.toml) for setup and build commands.

## Credits

The app UI is directly inspired by the design of Google's Clock app.

## License

[GPL-3.0-or-later](LICENSE).

[build-url]: https://github.com/probecat/airplane-scheduler-app/actions/workflows/ci.yml
[build-image]: https://img.shields.io/github/actions/workflow/status/probecat/airplane-scheduler-app/ci.yml?branch=main
[release-url]: https://github.com/probecat/airplane-scheduler-app/releases/latest
[version-image]: https://img.shields.io/github/v/release/probecat/airplane-scheduler-app?label=version
[fdroid-url]: https://f-droid.org/packages/io.github.probecat.airplanescheduler/
[fdroid-image]: https://img.shields.io/f-droid/v/io.github.probecat.airplanescheduler
