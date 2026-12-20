# Changelog

What changed in each published version. Versions follow [Semantic Versioning](https://semver.org).

## Unreleased

### Added

- Up to four widgets on one page of the panel, sharing the space evenly, with swap, split and join.
- Now playing widget for the panel, on the lock screen too, and for the home screen. You can place
  it more than once. When the music app closes, the last track stays there, with a button to resume.
  It needs notification access, which Android requires to see what other apps play; Cornice receives
  no notifications.

### Changed

- App widgets in the panel fill their whole space, without the empty border Android adds.
- The button that stops a study session belongs to the wavy ring: it stays still and is there on
  every page. The panel's first page has one too.
- The list of widgets closes with the back gesture, a button, or a tap outside.

### Fixed

- The clock in the left rail is centred, whatever buttons are below it.
- Widgets on the home screen can sit in the right corners too, above and below the study column.
- One moving frame now and then, such as camera noise in a dark room, kept the screen on forever.
  The sensor now wants a face in two frames in a row or movement that lasts, and movement alone
  counts for ten minutes.
- A widget added next to another one ended up on the last page when Android closed the panel
  during its setup.

## 0.5.0

### Added

- Widgets on the home screen, on a grid, with move and resize.
- Widgets in the presence panel, one per page, scrolled like a feed. App widgets stay hidden while
  the tablet is locked.
- Study timer in the panel: the clock moves to the middle and becomes a wavy ring that closes when
  time is up. It works on the lock screen too.
- Settings panel, opened by swiping down on the wallpaper: study graph, switches for the parts of
  Cornice, RAM, storage and battery.
- Study minutes are kept for every day, not only the last one.
- Configuration file in `Documents/Cornice`, to bring the home screen, the settings and the study
  minutes back after a reinstall.

### Changed

- On battery the presence sensor keeps watching for 30 minutes after the screen turns off, instead
  of stopping with it. The settings offer 2 hours, or off.
- "Icone a tema" moved from the wallpaper panel to the settings.

### Fixed

- Wallpapers picked in Cornice were set on the home screen only. They now go on the lock screen too,
  replacing the one you have there; you can turn this off in the settings.
- The presence sensor no longer stops for good when the screen turns on for a few seconds and off
  again.
- The camera is opened again if it stops sending frames.

## 0.4

- First version published on GitHub.
