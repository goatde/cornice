# Cornice

A home screen for Android tablets that does three jobs: a launcher, a study desk, and a dashboard
for when you put the tablet down. It can also tile your apps side by side (experimental).

The look comes from [Caelestia shell](https://github.com/caelestia-dots/shell): a frame around your
wallpaper, panels that slide in from the edges, and colours taken from the image.

![Cornice's home screen, with colours taken from the wallpaper](docs/home.jpg)

Written in Kotlin with Jetpack Compose. Tested on a Galaxy Tab A8 with Android 14 (One UI 6.1) and
on the Android 16 and 17 emulators.

## What it does

### Home screen

- **Colours from the wallpaper**: pick an image and the frame, the panels and the app icons follow
  its palette.
- **Widgets**: any app's widgets, on a grid, with move and resize.
- **Your setup in a file**: dock, widgets, settings and study minutes are saved on the tablet, ready
  to restore after a reinstall.

### Study

- **Pomodoro-style timer**: an app of its own, installed with Cornice. You choose the durations, the
  sounds, and whether breaks and sessions start by themselves.
- **Breaks you notice**: the whole screen turns green, or the color you pick, until it is time to study.
- **Study graph**: a year of study at a glance, one square per day, like GitHub's contributions.

### Dashboard

- **Clock, widgets and music**: a full-screen panel you scroll like a feed, with up to four widgets
  per page. During a study session the clock becomes a ring that fills up.
- **Knows when you are there**: the front camera lets the screen turn off when nobody is around.
  While charging, it turns it back on when you return.

### Tiling (experimental)

![Three apps side by side inside the frame](docs/tiling.jpg)

- **Apps side by side**: up to three inside the frame.
- **Gaps**: the same space around the windows and between them, as in a tiling window manager.
- **Optional [Shizuku](https://github.com/RikkaApps/Shizuku) support**: up to four apps, three workspaces,
  and tiles that rearrange by themselves when one opens or closes.

![Opening three apps: the windows make room for each other](docs/tiling.gif)

Tiling is off by default and needs a tablet with free-form windows. It has been tried on a real tablet
only with One UI 6.1. Every brand handles windows in its own way, so on others the tiles may be out of
place or open full screen. If you try it, [say how it went](../../issues/new/choose).

## Roadmap

| Feature | Status |
|---|---|
| Physical keyboard support | Next version |
| Swap tiled windows by dragging them | Planned |
| Android 13 support | Under consideration |

Missing something? [Ask for it](../../issues/new/choose).

## Install

Requires Android 14 or later. Download the APK from [Releases](../../releases) and open it on the
tablet, or install it from a computer:

```
adb install Cornice-1.1.1.apk
```

Then press Home, choose Cornice and tap "Always". Keep your previous launcher installed: it usually
still handles the recent apps screen. To go back to it: Settings > Apps > Default apps > Home app.

New to it, or did Android say "App was denied access"? The [setup guide](docs/SETUP.md) goes step by step,
with pictures, up to your first apps side by side.

If something does not behave, look at the [questions and answers](docs/FAQ.md).

## Privacy

- The app has no internet permission.
- Only the dashboard uses the camera, and keeps it closed most of the time while the screen is on.
- Camera frames stay in memory only while they are analysed. They are never saved.
- Face detection uses Google's ML Kit, which runs on the device but is not open source.
- Cornice reads only the wallpaper folder you choose, not all your photos.
- Settings stay on the device: Android backup is turned off. The configuration file is written
  only to the tablet's Documents folder.

## AI disclosure

Cornice is built with strong assistance from AI. The code is written by
[Claude Code](https://claude.com/claude-code) running Claude Opus 5.5 and Opus 5.6; the ideas, the
design choices, the testing and the debugging are led by a human.

Each build is installed with `adb` on a real tablet running One UI 6.1 as the work goes on. While a
human tries it out, Claude monitors the system log, watching for crashes and collecting data from
those tests, and it runs [automated tests](tools/device-tests/README.md) of its own. Alongside the
tablet, Claude uses an emulator on the computer to cover stock Android.

If you are not happy with AI-written code, this project is not for you.

## License

Copyright (C) 2026 goatde. Cornice is free software under the [GNU General Public License v3.0](LICENSE)
or, at your option, any later version. You may use, modify and redistribute it, also for a fee, as long
as you pass on the source code under the same license. It comes with no warranty.

As an additional permission under section 7 of that license, you may combine Cornice with Google's
ML Kit and the Google libraries it needs, and distribute the result, even though they are not free
software.

The license does not cover the name Cornice and its icon: a modified version needs its own.
