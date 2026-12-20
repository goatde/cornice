# Changelog

What changed in each published version. Versions follow [Semantic Versioning](https://semver.org).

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
