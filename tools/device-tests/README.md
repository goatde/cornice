# Device tests

A script that uses Cornice on a real tablet the way a person does: it taps, swipes, opens apps, and checks
what is in front. It replaces trying every combination of settings by hand.

> **Written by Claude, for One UI 6.1.** Claude Code wrote these tests to catch the mistakes I cannot run into
> by hand in a short time. I use them on a Galaxy Tab A8 and on an emulator. They do not guarantee that
> everything works.

## Run them

1. Make Cornice the home screen and allow it to display over other apps.
2. Connect the tablet with USB debugging on, unlock it and leave the screen on.
3. Find its serial with `adb devices`, then run this from the main folder of the project:

```sh
python3 tools/device-tests/run.py --serial SERIAL
```

It takes about 45 minutes on a Galaxy Tab A8. Do not use the tablet meanwhile. Your settings come back at the
end; if you stop the run, the next one restores them.

For a shorter run, choose the scenarios and the frame:

```sh
python3 tools/device-tests/run.py --serial SERIAL --only plain,no-tiling --frames Full
```

## Read the result

Each check prints `ok`, `FAIL` or `skip`, and the last line has the totals. A check is skipped when the device
cannot do it. Pictures of the failures are in `build/device-tests`: they show your home screen, so look at
them before sharing.

## Scenarios

| Scenario | What it tries |
| --- | --- |
| `shizuku` | Side-by-side apps with Shizuku, which must be running |
| `shizuku-workspaces` | The same, with "Separate workspaces" on |
| `plain` | Side-by-side apps without Shizuku |
| `no-window-flags` | The same, with the window options in Android's developer settings off |
| `no-tiling` | No side-by-side apps |
| `accessibility` | "Separate workspaces" without Shizuku. Emulator only |
| `widgets` | Adds and removes a widget, without moving yours |
| `sensor` | The camera opens in the panel and closes when you leave it |
| `lock` | The lock screen shows nothing of your apps. Emulator only, because it sets a PIN and removes it |

The first five run with the side bar visible (`Full`), hidden (`NoRail`), and with the frame hidden too
(`None`).

Recognizing a real face is not covered. The rules behind it are in `PresenceTest`.

## Use them on another tablet

Expect to adapt them to your brand and Android version:

- the test apps are found by their English names, in `APPS` at the top of `run.py`;
- the waits are tuned for a Galaxy Tab A8;
- every maker handles windows in its own way.

On an emulator, run `adb shell settings put global enable_freeform_support 1` and restart it. Without this it
has no free-form windows, and those checks are skipped.
