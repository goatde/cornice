# Questions and answers

## Going home shows the recent apps screen for a moment

Check that "Don't keep activities" is off in Settings > Developer options. With gesture navigation and
a launcher other than its own, One UI runs the home gesture through its recent apps screen. With that
option on, Android destroys the screen every time and has to build it again, so it stays in view for
about half a second. With the option off the flash went away on a Galaxy Tab A8 with One UI 6.1.

## Does "Don't keep activities" stop apps in the background?

No. It only throws away their screens, and they take longer to come back. To limit background work use
Settings > Battery > Background usage limits. Apps in deep sleep run only while you use them, so they
send no notifications. Keep Cornice and your music app out of those lists.

## How do I go back to an older build?

Android refuses to install a lower `versionCode` over a higher one, and uninstalling deletes Cornice's
data. Build the older code with a higher `versionCode` and the same signing key, then install it with
`adb install -r`: widgets, settings and study minutes stay.

## Why does now playing ask for notification access?

Android shows what other apps play only to apps with that access. Cornice turns off every notification
category in its manifest, so it receives none.

## The panel does not turn the screen back on when I return

Check these in order:

- The tablet is charging. On battery the sensor stops after a while, 30 minutes unless you changed it.
- Cornice is the default home app.
- Android's screen saver is off. While charging it starts instead of turning the screen off, and it
  stops the sensor.
- There is enough light: in the dark the camera cannot see anyone.

If it still stays off, allow it by hand from a computer:
`adb shell appops set dev.cornice.launcher TURN_SCREEN_ON allow`.

## Android says "App was denied access"

It does this to apps installed from a file. Open the app info of Cornice, tap the three dots at the top
right and choose "Allow restricted settings". The dots appear only after that message. The
[setup guide](SETUP.md#android-says-app-was-denied-access) has the steps with pictures.

## I cannot find the side-by-side apps

They are in Cornice's settings, under "Experimental". That section shows up only if Android says the tablet
has freeform windows. Some tablets can turn them on in Settings > Developer options > "Enable freeform
windows", then a restart.
