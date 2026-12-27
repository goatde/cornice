# Setting up Cornice

From the download to your first apps side by side. The pictures come from Android 17: on your tablet
the names and the look of the menus may be a little different.

- [Install it](#install-it)
- [Make it your home screen](#make-it-your-home-screen)
- [Open apps side by side](#open-apps-side-by-side)
- [Android says "App was denied access"](#android-says-app-was-denied-access)
- [Shizuku, if you want more](#shizuku-if-you-want-more)
- [Tablets](#tablets)

## Install it

1. On the tablet, open the [Releases](../../../releases) page and download the APK.
2. Open the file. The first time, Android asks you to let your browser install apps.

Cornice needs Android 14 or later.

## Make it your home screen

Open Cornice and tap "Use Cornice as home screen", then choose Cornice. Keep your previous launcher
installed. To go back to it: Settings > Apps > Default apps > Home app.

To open Cornice's settings, swipe down on an empty part of the home screen.

## Open apps side by side

This part is experimental and off by default. It needs a tablet with freeform windows: without them the
"Experimental" section does not show up.

1. In Cornice's settings, under "Experimental", turn on **Side-by-side apps**.
2. Tap **Allow**, choose Cornice in the list and turn on "Allow display over other apps". You can skip it, but then the home screen
   may cover your windows when you open the app list.
3. Open the app list with the button at the top left and choose an app. Then open it again and choose
   the second one.

![The Experimental section in Cornice's settings](setup/experimental.jpg)

If you hid the side bar, tap the small handle on the left edge to bring it back over your windows.

The dot under the button stands for your open apps: tap it to remove one. With Shizuku or "Separate
workspaces" there are three dots, one per workspace. Tap one to switch to it, touch and hold it to remove an
app.

## Android says "App was denied access"

Android does this to apps installed from a file rather than from a store. It can happen with "Allow
display over other apps" and with Accessibility. You unlock both at once, and only one time.

![Android's message: App was denied access](setup/denied.jpg)

1. Close the message.
2. In Cornice's settings tap **Open app info**, or go to Settings > Apps > Cornice.
3. Tap the three dots at the top right, then **Allow restricted settings**.
4. Go back and turn the permission on again.

![The three dots in the app info page, with Allow restricted settings](setup/allow-restricted.jpg)

The three dots are there only after Android has shown the message. If you do not see them, tap the switch
of the permission first, even if it looks disabled.

Allow this only for apps you trust. What Cornice does with each permission:

- **Display over other apps**: shows the app list over your windows.
- **Accessibility** (only for "Separate workspaces", without Shizuku): presses the Home button when you
  switch workspace. It does not read the screen.

If the message mentions Advanced Protection, Android will not let you unlock Accessibility while that
mode is on. Cornice works without it, or you can use Shizuku.

## Shizuku, if you want more

[Shizuku](https://github.com/RikkaApps/Shizuku) is a separate app that lets Cornice resize windows that
are already open. With it, tiles follow the number of apps, up to four, and Accessibility is not needed.

1. Install Shizuku and start it, following the steps in its app. You do this again after every restart.
2. In Cornice's settings turn on **Windows with Shizuku** and give it permission.

## Tablets

| Tablet | System | Home screen | Side-by-side apps |
| --- | --- | --- | --- |
| Galaxy Tab A8 | Android 14, One UI 6.1 | Works | Works, with and without Shizuku |
| Lenovo Legion Tab Gen 5 | Android 17 | Works, reported by a user | Not confirmed yet |

Is yours missing? [Tell us how it went](../../../issues/new/choose).
