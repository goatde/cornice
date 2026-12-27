# Changelog

What changed in each published version. Versions follow [Semantic Versioning](https://semver.org).

## Unreleased

### Changed

- Switching workspace now needs Shizuku or "Separate workspaces". Without them the windows could not be put
  away, so there is one workspace and no dots in the side bar.
- On a new installation the study column is hidden. Turn it on in the settings, under Appearance. If you are
  updating, it stays as you had it.

### Fixed

- Screen readers now say the name of each widget in the widget list.
- With the side bar hidden and a keyboard connected, typing a space closed the app list instead of searching.
- Without Shizuku, after closing every window, the next app opened in a corner as if the others were still
  there. It now starts from the first place again.
- Without Shizuku, switching workspace opened its apps again, even the ones you had closed. With "Separate
  workspaces" it now only switches; tap the dot again to bring its apps back.
- With side-by-side apps on, but neither Shizuku nor "Separate workspaces", the settings, the wallpapers and
  the widget list opened behind the windows. They now open over them, if Cornice may display over other apps.
  The same goes for the always-on panel without Shizuku.

## 1.1.0

### Added

- The study timer is now an app of its own, installed together with Cornice, with its icon in the app list.
  Choose how long study, short breaks and long breaks last, and how many sessions come before the long break.
- Breaks and study sessions can start by themselves. After the long break the timer stops and waits for you.
- A break opens the panel full screen, in a bright color you can choose, even without the timer among its
  widgets. It goes away when you get back to studying. During a break you can add five minutes or skip it.
- A sound for the end of a session and one for the end of a break.
- The wallpaper, settings and panel buttons in the side bar can be hidden, one by one. Swiping down on an
  empty part of the home screen still opens the settings.
- The side bar can be hidden, leaving the frame. Swipe right on an empty part of the home screen to bring it
  back. Over tiled apps, tap or pull the handle on the left edge: this needs the permission to display over
  other apps.
- The whole frame can be hidden too. It slides back in with the side bar, the app list and the settings.
- The choices of the timer are saved in the configuration file with the rest.

### Changed

- The dock slides away under tiled apps. When no app is pinned it shows its hint for a moment, then leaves
  the wallpaper free; it comes back after you use the app list.
- The settings explain how to unlock the permissions Android denies to apps installed from a file. A new
  [setup guide](docs/SETUP.md) shows the steps with pictures.

### Fixed

- With side-by-side apps, scrolling up outside the app list no longer closes it.
- With side-by-side apps, the app list did not open while Android's Settings was in a window.
- Turning the tablet, or restoring the home screen on a tablet with a different screen, could leave widgets
  under the study column or on top of each other. They now move to the nearest free place, smaller if needed,
  and go back to their own when you turn the tablet back.
- Slow swipes on the home screen were ignored. Now the app list and the settings open at any speed.
- With side-by-side apps on, an app opened from a widget on the home screen filled the whole screen. It now
  opens in its tile, on the page you tapped.
- With a configuration file left by an earlier installation, Cornice made a new numbered copy at every change.
  It now keeps writing to the same one.

## 1.0.0

### Added

- Cornice speaks English by default, and Italian. Choose System, English or Italiano in the settings,
  under Appearance, or in Android's own language settings for the app. Dates, weekdays, app names and
  notifications follow the choice.

### Changed

- In the panel the camera is closed most of the time. After it sees a face, or you touch the screen, it opens
  again only for the last minute before the screen would turn off, and while the screen is off. It also
  runs at a lower frame rate.
- With Shizuku, switching workspace is instant: the apps of the others stay alive, hidden, instead of being
  closed and started again. The same goes for opening the settings or the panel. If Android needs the
  memory it can still close a hidden app, which starts again when you come back.
- With Shizuku a workspace holds four apps: the fourth goes below the first. Without it, still three.
- With Shizuku, the edges of the windows in a workspace no longer resize them, so pulling down the
  notifications does not shrink an app by mistake. A window you drag away goes back to its tile.
- The Shizuku switch is on only while Shizuku is running. After a restart of the tablet it shows as off,
  with a button to open Shizuku, and turns on by itself once Shizuku has started.
- The frame stays still when apps open side by side. Its top edge used to thicken around them. The
  windows now sit centred in it, with the same space on every side and between them.

### Fixed

- A short tap, or a swipe, on an empty part of a widget no longer opens its menu.
- The panel no longer stutters the first time you reach a page: its widgets load one at a time while it is
  still, stay ready while it is open, and the camera starts after them.
- With Shizuku, an app closed just before switching workspace no longer starts again when you come back.
- With Shizuku, Cornice finds its open windows again after Android restarts it. They used to be left on their own.
- With Shizuku, a new app could take the large left half after another one was closed. It now goes last.
- The list of widgets no longer stutters while it draws the previews.
- Opening two apps one right after the other could drop one of them from the workspace.
- Restoring the home screen on a tablet without some of the apps removed their widgets from the backup too.
- The now playing widget could show the cover of the previous track.
- After showing the window buttons in One UI and hiding them again, windows stayed lower than they should.
- Without Shizuku, closing the settings or the panel opened every app of the workspace again, even the
  ones you had closed. Their windows now stay minimised until you tap the workspace's dot. With Shizuku
  the apps come back as before, without the ones you closed.

## 0.6.0

### Added

- Up to four widgets on one page of the panel, sharing the space evenly, with swap, split and join.
- Now playing widget for the panel, on the lock screen too, and for the home screen. You can place
  it more than once. When the music app closes, the last track stays there, with a button to resume.
  It needs notification access, which Android requires to see what other apps play; Cornice receives
  no notifications.

- Experimental, off by default: apps open side by side inside the frame, up to three for each of the
  three workspaces, which you switch from the dots in the left rail. It needs a tablet with
  free-form windows. A second switch, "Workspace separati", minimises the windows of the workspace you
  leave. It uses an accessibility service that can only press Home: it cannot read the screen.
  A third switch, "Finestre con Shizuku", uses [Shizuku](https://github.com/RikkaApps/Shizuku) to give
  Cornice the powers of the adb shell: the tiles follow how many apps the workspace has (one fills the
  frame, two split it, three take a half and two quarters), open windows move when an app joins or
  leaves, and a window you close frees its place. Switching workspace closes the apps of the one you
  leave, without the accessibility service, and going back opens them again, each in its tile: only the
  current workspace has open windows, so the system limit of five pop-up windows is never reached. An app
  pushed out of a full workspace closes too. When Shizuku stops, for example after a restart, Cornice
  goes back to the fixed places until it runs again.
  The tiles stay below the status bar, where Android leaves windows alone, so windows that are moved
  line up with windows that are opened. If the system still shifts resized windows, Cornice measures
  the shift and corrects it.
  With apps side by side, the frame follows the windows: the same gap between the windows and the
  frame as between two windows, on every side. The panel, the settings and the wallpapers no longer
  open under the windows: Cornice puts the workspace away first (with Shizuku it closes its apps,
  with the accessibility service it minimises them) and brings it back when you return to the home
  screen. When the panel opens by itself, with the screen off or locked, the apps come back only once
  you are on the home screen again.

### Changed

- App widgets in the panel fill their whole space, without the empty border Android adds.
- The button that stops a study session belongs to the wavy ring: it stays still and is there on
  every page. The panel's first page has one too.
- The list of widgets closes with the back gesture, a button, or a tap outside.
- The wavy ring of the study timer and the wavy bar of now playing look the same but cost less to
  draw: the wave is drawn once and then only turned or slid, and the rest of the screen is not redrawn
  with it.

### Fixed

- The clock in the left rail is centred, whatever buttons are below it.
- Widgets on the home screen can sit in the right corners too, above and below the study column.
- One moving frame now and then, such as camera noise in a dark room, kept the screen on forever.
  The sensor now wants a face in two frames in a row or movement that lasts, and movement alone
  counts for ten minutes.
- A widget added next to another one ended up on the last page when Android closed the panel
  during its setup.
- The bottom edge of the frame was thicker than the others with gesture navigation.
- The keyboard, of Cornice or of another app, no longer squeezes the home screen: only the app list
  moves above it.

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
