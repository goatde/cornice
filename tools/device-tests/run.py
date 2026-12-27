#!/usr/bin/env python3
"""
Checks for Cornice on a real tablet or an emulator, to run before every build that gets published.

    python3 tools/device-tests/run.py --serial SERIAL [--only shizuku,plain] [--frames Full,NoRail,None]

Uses Cornice like a person: taps, swipes, opens apps and looks at what is in front. At the end it puts the options back.
Screenshots of failed checks stay in build/device-tests, on the computer.
"""
import argparse
import json
import signal
import sys
import time
from itertools import combinations

from tablet import PACKAGE, ROOT, Box, Tablet

OUT = ROOT / "build/device-tests"

# Cornice switches the checks touch: option name -> text in the settings.
SWITCHES = {
    "tiling": "tiling",
    "shizukuWindows": "shizuku_windows",
    "separateWorkspaces": "separate_workspaces",
    "showStudy": "show_study",
    "railWallpapers": "rail_wallpapers",
    "railSettings": "rail_settings",
    "railPanel": "rail_panel",
}
FRAMES = {"Full": "frame_full", "NoRail": "frame_no_rail", "None": "frame_none"}
# The developer options that affect windows.
WINDOW_FLAGS = ("enable_freeform_support", "force_resizable_activities", "enable_non_resizable_multi_window")

SCENARIOS = {
    "shizuku": dict(tiling=True, shizukuWindows=True, separateWorkspaces=False),
    "shizuku-workspaces": dict(tiling=True, shizukuWindows=True, separateWorkspaces=True),
    "plain": dict(tiling=True, shizukuWindows=False, separateWorkspaces=False),
    "no-window-flags": dict(tiling=True, shizukuWindows=False, separateWorkspaces=False),
    "no-tiling": dict(tiling=False),
    "accessibility": dict(tiling=True, shizukuWindows=False, separateWorkspaces=True),
    "widgets": dict(tiling=False),
    "sensor": dict(tiling=False),
    "lock": dict(tiling=True, shizukuWindows=False, separateWorkspaces=False),
}
# One run each: the frame makes no difference.
SINGLE = {"accessibility", "widgets", "sensor", "lock"}
# These change the screen lock or grant permissions that are up to the tablet's user: emulator only.
EMULATOR_ONLY = {"accessibility", "lock"}
HOME_KEY = f"{PACKAGE}/{PACKAGE}.tiling.HomeKeyService"
PIN = "1234"

# Apps without personal data. The ones the tablet's user already has open are left alone.
APPS = [
    ("Calculator", "com.sec.android.app.popupcalculator"),
    ("My Files", "com.sec.android.app.myfiles"),
    ("Voice Recorder", "com.sec.android.app.voicenote"),
    ("Study timer", PACKAGE),
    ("Clock", "com.google.android.deskclock"),
    ("Contacts", "com.google.android.contacts"),
    ("Phone", "com.google.android.dialer"),
]


class Suite:
    def __init__(self, tablet):
        self.t = tablet
        self.where = ""
        self.frame = "Full"
        self.pause = 0
        self.passed = 0
        self.failed = []
        self.skipped = []

    # Results

    def check(self, ok, what, detail=""):
        if ok:
            self.passed += 1
            print(f"  ok    {what}", flush=True)
            return True
        name = f"{len(self.failed) + 1:02d}-{self.where}".replace(" ", "-").replace("/", "-")
        self.t.picture(OUT / f"{name}.png")
        self.failed.append(f"{self.where}: {what} {detail}")
        print(f"  FAIL  {what} {detail} [{name}.png]", flush=True)
        return False

    def skip(self, what):
        self.skipped.append(f"{self.where}: {what}")
        print(f"  skip  {what}", flush=True)

    # Test windows

    def prepare_apps(self, left_open=()):
        """[left_open]: apps from an interrupted run, which still belong to the checks."""
        installed = self.t.shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER")
        # Since Android 16 the home app's own screens always open full screen: the timer is no use as a test app there.
        own = int(self.t.shell("getprop ro.build.version.sdk")) < 36
        busy = {task.package for task in self.t.tasks() if not task.component.startswith(PACKAGE)} - set(left_open)
        self.apps = [(l, p) for l, p in APPS if f"{p}/" in installed and p not in busy and (own or p != PACKAGE)]
        self.packages = {p for _, p in self.apps if p != PACKAGE}

    def mine(self, task):
        return task.package in self.packages or "FocusActivity" in task.component

    def windows(self):
        return [t for t in self.t.tasks() if self.mine(t) and t.visible]

    def slept(self, since):
        """The screen went off: someone closed the cover or pressed the button."""
        return "screen_toggled: 0" in self.t.shell(f"logcat -d -b events -T '{since}' | grep screen_toggled")

    def close(self, task):
        self.t.shell(f"am stack remove {task.id}")

    def close_all(self):
        for task in self.t.tasks():
            if self.mine(task):
                self.close(task)

    def reset(self):
        """The home screen in view, with no test windows or panels."""
        self.close_all()
        self.t.key("HOME")
        time.sleep(1.2)

    # Cornice

    def reveal(self):
        """Bring the side bar into view the way a person would. Returns the screen as read then, or None."""
        t = self.t
        screen = t.screen()
        if screen.find(t.s("all_apps")):
            if self.frame == "Full" or screen.find(t.s("frame_hint")):
                return screen
            # Called up earlier: it is about to hide and the tap would land too late. Wait, then call it up again.
            screen = t.wait(lambda: (lambda now: None if now.find(t.s("all_apps")) else now)(t.screen()), 9)
            if not screen:
                return t.screen()
        handle = screen.find(t.s("show_rail"))
        if handle:
            t.tap(handle[1].box)
        else:
            start = self.free_point(screen)
            if not start:
                return None
            t.swipe(start, (start[0] + 300, start[1]))
        time.sleep(0.5)
        screen = t.screen()
        return screen if screen.find(t.s("all_apps")) else None

    def rail(self, name):
        """Tap a side bar button. Reads the screen only once: when called up, the side bar hides after 5 seconds."""
        screen = self.reveal()
        found = screen and screen.find(self.t.s(name))
        if found:
            self.t.tap(found[1].box)
        return bool(found)

    def free_point(self, screen):
        """An empty spot on the home screen, with no widgets or buttons around it."""
        width, height = self.t.size()
        taken = [w.box for w in screen.windows if w.package != PACKAGE]
        for window in screen.cornice():
            taken += [n.box for n in window.nodes if n.kind == "AppWidgetHostView" or n.text or n.label or n.checkable]
        for y in (0.5, 0.4, 0.6, 0.3, 0.7):
            for x in (0.3, 0.4, 0.2, 0.5, 0.6, 0.7, 0.75, 0.8):
                px, py = int(width * x), int(height * y)
                around = Box(px - 30, py - 30, px + 30, py + 30)
                if not any(around.common(box) for box in taken):
                    return px, py
        return None

    def in_front(self, name, seconds=6.0):
        """True if the view with that text is visible and no app covers it."""
        t = self.t

        def look():
            screen = t.screen()
            found = screen.find(t.s(name))
            return found and not any(w.package in self.packages and w.layer > found[0].layer for w in screen.windows)

        return bool(t.wait(look, seconds))

    def gone(self, name):
        return self.t.wait(lambda: not self.t.screen().find(self.t.s(name)), 5)

    def open_app(self, label):
        """Open an app from the app list, searching by name. Returns its window, or None."""
        t = self.t
        before = {task.id for task in self.windows()}
        search = self.rail("all_apps") and t.see("search_apps")
        if not search:
            return None
        t.tap(search[1].box)
        time.sleep(0.6)
        t.shell(f"input text '{label.replace(' ', '%s')}'")
        time.sleep(0.5)
        entry = t.wait(lambda: next((n for w in t.screen().cornice() for n in w.nodes if n.text == label and n.kind == "TextView"), None), 5)
        if not entry:
            # First the keyboard, then the app list. The Home key would minimize the windows too.
            t.key("BACK")
            if t.screen().find(t.s("clear_search")):
                t.key("BACK")
            return None
        t.tap(entry.box)
        return t.wait(lambda: next((task for task in self.windows() if task.id not in before), None), 8)

    # Settings

    def open_settings(self):
        t = self.t
        if self.rail("cornice_settings"):
            return self.in_front("appearance") or self.in_front("experimental")
        start = self.free_point(t.screen())
        if start:
            t.swipe(start, (start[0], start[1] + 400))
        return self.in_front("appearance") or self.in_front("experimental")

    def controls(self):
        """The switches and choices in view, by option name."""
        out = {}
        area = None
        for window in self.t.screen().cornice():
            # Widgets scroll too: the settings are the only ScrollView with switches on it.
            area = area or next((n.box for n in window.nodes if n.scrollable and n.kind == "ScrollView"), None)
            for node in window.nodes:
                if not node.checkable or not node.texts:
                    continue
                for option, name in {**SWITCHES, **{f"frame:{k}": v for k, v in FRAMES.items()}}.items():
                    if node.texts[0] in self.t.s(name):
                        out[option] = node
        return area, out

    def sweep(self, visit):
        """Scroll through all the settings, top to bottom, and call visit for each part."""
        area = self.controls()[0]
        if not area:
            return
        x = area.center[0]
        top, bottom = area.top + 120, area.bottom - 120
        for _ in range(3):
            self.t.swipe((x, top), (x, bottom), 120)
        time.sleep(0.6)
        for _ in range(4):
            if visit(self.controls()[1]):
                return
            self.t.swipe((x, bottom), (x, top + 100), 500)
            time.sleep(0.6)

    def read_options(self):
        found = {}
        self.sweep(lambda seen: found.update({k: n.checked for k, n in seen.items()}))
        options = {k: v for k, v in found.items() if not k.startswith("frame:")}
        options["frame"] = next((k[6:] for k, v in found.items() if k.startswith("frame:") and v), "Full")
        return options

    def set_options(self, wanted):
        """Set the switches to the wanted values. Returns the ones that did not get there."""
        left = {(f"frame:{v}" if k == "frame" else k): (True if k == "frame" else v) for k, v in wanted.items()}

        def visit(seen):
            for _ in range(8):
                wrong = next((k for k in seen if k in left and seen[k].checked != left[k]), None)
                if not wrong:
                    break
                self.t.tap(seen[wrong].box)
                time.sleep(0.6)
                seen = self.controls()[1]
            for k in list(left):
                if k in seen and seen[k].checked == left[k]:
                    del left[k]
            return not left

        self.sweep(visit)
        return left

    def apply(self, wanted):
        self.reset()
        if not self.open_settings():
            return {"settings": "closed"}
        # Tiled apps first: the other two switches only appear after that.
        left = {}
        if "tiling" in wanted:
            left = self.set_options({"tiling": wanted["tiling"]})
        rest = {k: v for k, v in wanted.items() if k != "tiling"}
        if rest:
            left |= self.set_options(rest)
        self.t.key("BACK")
        time.sleep(1)
        return left

    # Checks

    def panels(self, apps_open):
        """Every view opens, stays in front of everything, closes and leaves the windows where they were."""
        t = self.t
        before = {task.id: task.box for task in self.windows()}
        over = "over open apps" if apps_open else "on an empty home screen"

        def back_as_before(what):
            t.key("BACK")
            if not before:
                return
            same = t.wait(lambda: {i: b for i, b in ((x.id, x.box) for x in self.windows())}, 1)
            end = time.monotonic() + 8
            while time.monotonic() < end and not self.same(before, same):
                time.sleep(0.4)
                same = {x.id: x.box for x in self.windows()}
            self.check(self.same(before, same), f"after {what} the apps are back in place", f"before {len(before)}, now {len(same)}")

        for button, marker, what in (
            ("all_apps", "search_apps", "app list"),
            ("cornice_settings", "appearance", "settings"),
            ("wallpapers_and_colors", "wallpapers", "wallpapers"),
            ("open_panel", "back_home", "panel"),
        ):
            if not self.check(self.rail(button), f"the {what} button can be reached {over}"):
                continue
            self.check(self.in_front(marker, 8), f"{what} in front {over}")
            back_as_before(what)
            if not apps_open and marker != "back_home":
                self.check(self.gone(marker), f"{what}: Back closes it")
            time.sleep(0.8)

    @staticmethod
    def same(a, b):
        return a.keys() == b.keys() and all(a[k].near(b[k], 16) for k in a)

    def gestures(self):
        t = self.t
        start = self.free_point(t.screen())
        if not start:
            return self.skip("gestures: no empty spot on the home screen")
        for dy, marker, what in ((-400, "search_apps", "swiping up opens the app list"), (400, "appearance", "swiping down opens the settings")):
            t.swipe(start, (start[0], start[1] + dy))
            self.check(self.in_front(marker), what)
            t.key("BACK")
            time.sleep(1)
        t.hold(Box(start[0], start[1], start[0], start[1]))
        self.check(self.in_front("widgets"), "a long press opens the widget list")
        t.key("BACK")
        self.check(self.gone("widgets"), "widget list: Back closes it")

    def bar(self, frame, dots):
        t = self.t
        if frame != "Full":
            self.check(t.wait(lambda: not t.screen().find(t.s("all_apps")), 9), "the side bar is hidden at rest")
        screen = self.reveal()
        if not self.check(screen, "the side bar is visible" if frame == "Full" else "the side bar comes back with the gesture"):
            return
        seen = sum(1 for i in (1, 2, 3) if screen.find({text % i if "%d" in text else text.replace("%1$d", str(i)) for text in t.s("workspace")}))
        self.check(seen == (3 if dots else 0), "three workspace dots" if dots else "no workspace dots", f"seen {seen}")

    def layout(self, count):
        """The windows fit on the screen, all in view and without overlapping."""
        width, height = self.t.size()
        full = Box(0, 0, width, height)

        def tidy():
            tasks = self.windows()
            boxes = [task.box for task in tasks]
            inside = all(b.common(full) == b.area for b in boxes)
            apart = all(a.common(b) < 0.02 * min(a.area, b.area) for a, b in combinations(boxes, 2))
            return len(boxes) == count and all(task.freeform for task in tasks) and inside and apart

        ok = self.t.wait(tidy, 9, 0.5)
        self.check(ok, f"{count} tiled apps without overlapping", " ".join(str(task.box) for task in self.windows()))

    def dot(self, index):
        names = {text.replace("%1$d", str(index)) for text in self.t.s("workspace")}
        screen = self.reveal()
        found = screen and screen.find(names)
        if found:
            # Reading the screen briefly stops the accessibility services.
            time.sleep(self.pause)
            self.t.tap(found[1].box)
        return bool(found)

    def workspaces(self):
        t = self.t
        here = {task.id: task.box for task in self.windows()}
        since = t.now()
        self.check(self.dot(2), "workspace dot 2 can be tapped")
        self.check(t.wait(lambda: not self.windows(), 5), "the apps of workspace 1 are not visible in workspace 2")
        self.dot(1)
        self.check(t.wait(lambda: self.same(here, {x.id: x.box for x in self.windows()}), 8), "after switching back the apps are back in place")
        self.check(not t.launches(since), "switching workspace starts no apps", str(t.launches(since)))
        if not self.windows():
            return self.skip("closed app: no open windows")
        gone = self.windows()[0]
        self.close(gone)
        time.sleep(2.5)
        self.dot(2)
        time.sleep(1)
        self.dot(1)
        time.sleep(4)
        self.check(gone.component not in {x.component for x in self.windows()}, "a closed app does not come back when switching workspace")
        for i in (2, 3, 1, 2, 1):
            found = t.screen().find({text.replace("%1$d", str(i)) for text in t.s("workspace")})
            if found:
                t.tap(found[1].box)
        self.check(t.wait(lambda: len(self.windows()) == len(here) - 1, 8), "after quick switches all the windows are there")

    def stress(self):
        """Taps faster than the animations: Cornice must stay alive and settle again."""
        t = self.t
        buttons = [f[1].box.center for f in (t.screen().find(t.s(n)) for n in ("all_apps", "cornice_settings", "open_panel")) if f]
        taps = "; ".join(f"input tap {x} {y}; sleep 0.2; input keyevent BACK" for x, y in buttons * 3)
        t.shell(taps, 60)
        time.sleep(1)
        t.key("HOME")
        t.key("HOME")
        time.sleep(3)
        self.check(self.reveal(), "the home screen responds after rapid taps")
        if self.switching:
            # A Back that lands early closes the app in front: what matters is that the others line up again.
            self.dot(1)
            time.sleep(2)
            self.layout(len(self.windows()))

    def rotation(self):
        t = self.t
        auto, turn = t.shell("settings get system accelerometer_rotation"), t.shell("settings get system user_rotation")
        try:
            t.shell("settings put system accelerometer_rotation 0; settings put system user_rotation 0")
            time.sleep(2.5)
            self.check(self.rail("all_apps") and self.in_front("search_apps"), "rotated: the app list opens")
            t.key("BACK")
            time.sleep(1)
        finally:
            t.shell(f"settings put system user_rotation {turn}; settings put system accelerometer_rotation {auto}")
            time.sleep(2.5)
        self.check(self.reveal(), "rotated back: the side bar is there")

    def emptied(self):
        """Without Shizuku: once all windows are closed, the next app starts from the first tile."""
        self.reset()
        first = self.open_app(self.apps[0][0])
        second = self.open_app(self.apps[1][0])
        if not self.check(first and second, "two apps open"):
            return
        self.close(first)
        time.sleep(1.5)
        self.close(second)
        time.sleep(3)
        again = self.open_app(self.apps[1][0])
        self.check(again and again.box.near(first.box, 20), "all closed, the next app starts from the first tile", f"{again and again.box}, expected {first.box}")

    def dragged(self):
        """With Shizuku: a window dragged by its handle goes back to its tile."""
        t = self.t
        before = {task.id: task.box for task in self.windows()}
        if not before:
            return self.skip("drag: no open window")
        box = next(iter(before.values()))
        # The handle straddles the top edge; how far it sticks out depends on the brand.
        for y in (box.top + 1, box.top + 13, box.top - 7):
            t.swipe((box.center[0], y), (box.center[0] + 160, y + 250), 900)
            moved = t.wait(lambda: not self.same(before, {x.id: x.box for x in self.windows()}), 1.5, 0.05)
            if moved:
                break
        if not moved:
            return self.skip("drag: the window did not move")
        self.check(t.wait(lambda: self.same(before, {x.id: x.box for x in self.windows()}), 8), "a dragged window goes back to its place")

    # Widgets

    def choice(self, *names):
        """A widget in the open widget list, found by its displayed name."""
        def look():
            for window in self.t.screen().cornice():
                for node in window.nodes:
                    if any(node.label.startswith(f"{name}, ") for name in names):
                        return node
            return None
        return self.t.wait(look, 12)

    def hosts(self):
        return [n.box for w in self.t.screen().cornice() for n in w.nodes if n.kind == "AppWidgetHostView"]

    def allow_widget(self):
        """Android's prompt the first time a widget is added."""
        t = self.t
        found = t.wait(lambda: t.screen().find({"Create", "Crea"}, t.screen().windows), 3)
        if found:
            t.tap(found[1].box)
            time.sleep(1.5)

    def remove_at(self, box):
        t = self.t
        t.hold(box)
        found = t.see("remove")
        if found:
            t.tap(found[1].box)
        return bool(found)

    def widgets(self):
        t = self.t

        def seen():
            return {(n.kind, str(n.box)) for w in t.screen().cornice() for n in w.nodes if n.box.left > 120}

        for names, what in ((sorted(t.s("now_playing")), "the music widget"), (["Chrome Dino"], "an app's widget")):
            before, hosts = seen(), self.hosts()
            start = self.free_point(t.screen())
            if not start:
                self.skip("widgets: no empty spot on the home screen")
                continue
            t.hold(Box(*start, *start))
            self.check(self.in_front("widgets"), "the widget list opens")
            node = self.choice(*names)
            if not node:
                self.skip(f"widgets: {what} is not in the list")
                t.key("BACK")
                time.sleep(1)
                continue
            t.tap(node.box)
            self.allow_widget()
            self.check(self.gone("widgets"), "the widget list closes once a widget is chosen")
            time.sleep(1)
            screen = t.screen()
            new = [n.box for w in screen.cornice() for n in w.nodes if n.box.left > 120 and (n.kind, str(n.box)) not in before]
            if not self.check(new, f"{what}: it appears on the home screen"):
                continue
            place = max(new, key=lambda box: box.area)
            self.check(all(box in self.hosts() for box in hosts), "the other widgets stay where they were")
            self.check(self.remove_at(Box(place.left + 30, place.top + 30, place.left + 40, place.top + 40)), f"{what}: touch and hold can remove it")
            self.check(t.wait(lambda: not (seen() - before), 5), f"{what}: once removed, the home screen is as before")

    # Sensor

    def camera_on(self):
        """The panel service is running and keeps the camera open."""
        clients = self.t.shell("dumpsys media.camera | sed -n '/Active Camera Clients/,/Allowed user/p'")
        return "Client" in clients.replace("Active Camera Clients", "")

    def watching(self):
        return PACKAGE in self.t.shell(f"dumpsys activity services {PACKAGE}/.panel.PresenceService | grep ServiceRecord")

    def sensor(self):
        t = self.t
        timeout = t.shell("settings get system screen_off_timeout")
        try:
            # With such a short screen timeout Cornice always watches, without pauses.
            t.shell("settings put system screen_off_timeout 30000")
            self.check(not self.camera_on(), "the camera is closed on the home screen")
            self.check(self.rail("open_panel") and self.in_front("back_home", 8), "the panel opens")
            if not self.check(t.wait(self.camera_on, 20), "the camera opens in the panel"):
                return
            t.key("BACK")
            self.check(t.wait(lambda: not self.watching() and not self.camera_on(), 12), "the camera closes when leaving the panel")
            self.rail("open_panel")
            t.wait(self.camera_on, 20)
            t.key("HOME")
            self.check(t.wait(lambda: not self.watching() and not self.camera_on(), 12), "the camera closes with the Home key")
            if not self.emulator:
                return self.skip("sensor with the screen off: turning it off would lock the tablet")
            self.rail("open_panel")
            t.wait(self.camera_on, 20)
            t.key("SLEEP")
            time.sleep(6)
            self.check(self.camera_on(), "while charging with the screen off, the camera keeps watching")
            t.key("WAKEUP")
            self.check(self.in_front("back_home", 8), "the panel is there when the screen turns back on")
            t.key("HOME")
            self.check(t.wait(lambda: not self.watching() and not self.camera_on(), 12), "the camera closes when leaving after wake-up")
        finally:
            t.shell(f"settings put system screen_off_timeout {timeout}")

    # Lock screen

    def locked(self):
        return "deviceLocked=1" in self.t.shell("dumpsys trust")

    def page_up(self):
        width, height = self.t.size()
        self.t.swipe((width // 2, int(height * 0.75)), (width // 2, int(height * 0.25)), 200)
        time.sleep(1.5)

    def lock(self):
        """Over the lock screen Cornice shows no apps or widgets. Uses a fake PIN, removed at the end."""
        t = self.t
        self.rail("open_panel")
        self.in_front("back_home", 8)
        self.page_up()
        add = t.see("add_widget")
        if not self.check(add, "the panel has a page for adding a widget"):
            return
        t.tap(add[1].box)
        node = self.choice("Chrome Dino")
        if not self.check(node, "the widget is in the panel's widget list"):
            return
        t.tap(node.box)
        self.allow_widget()
        time.sleep(2)
        try:
            if not self.check(t.wait(self.hosts, 6), "unlocked: the widget is visible in the panel"):
                return
            t.shell(f"locksettings set-pin {PIN}")
            t.key("SLEEP")
            time.sleep(2)
            t.key("WAKEUP")
            time.sleep(3)
            self.check(self.locked(), "the device is locked")
            self.check(t.see("back_home"), "locked: the panel stays visible")
            for _ in range(3):
                self.check(not self.hosts(), "locked: no app widgets in the panel")
                self.page_up()
            screen = t.screen()
            self.check(not any(screen.find(t.s(n)) for n in ("search_apps", "appearance", "all_apps")), "locked: no app list or settings")
            self.unlock()
            self.check(not self.locked(), "the PIN unlocks the device")
            # Lock with an app and the app list open: the window over the apps must not stay.
            t.key("HOME")
            time.sleep(1)
            self.open_app(self.apps[0][0])
            self.rail("all_apps")
            self.in_front("search_apps")
            t.key("SLEEP")
            time.sleep(2)
            t.key("WAKEUP")
            time.sleep(3)
            self.check(self.locked() and not t.screen().cornice(), "locked with the app list open: Cornice is not visible")
            self.unlock()
        finally:
            if self.locked():
                self.unlock()
            t.shell(f"locksettings clear --old {PIN}")
            self.reset()
            self.rail("open_panel")
            self.in_front("back_home", 8)
            self.page_up()
            boxes = t.wait(self.hosts, 6)
            self.check(boxes and self.remove_at(boxes[0]), "unlocked: the widget comes back and can be removed")
            t.key("HOME")
            time.sleep(1)

    def unlock(self):
        t = self.t
        t.key("WAKEUP")
        t.shell("wm dismiss-keyguard")
        time.sleep(2)
        t.shell(f"input text {PIN}")
        t.key("ENTER")
        t.wait(lambda: not self.locked(), 6)
        time.sleep(1.5)

    # Accessibility

    def minimised(self):
        """Without Shizuku, with accessibility: windows are minimized, and come back when the workspace dot is tapped again."""
        t = self.t
        for label, _ in self.apps[:2]:
            self.check(self.open_app(label), f"{label} opens")
        ids = {task.id for task in self.windows()}
        since = t.now()
        self.check(self.dot(2) and t.wait(lambda: not self.windows(), 6), "in workspace 2 the windows of the first one are minimized")
        self.dot(1)
        time.sleep(3)
        self.check(not t.launches(since), "switching workspace launches no apps", str(t.launches(since)))
        self.dot(1)
        self.check(t.wait(lambda: {x.id for x in self.windows()} == ids, 8), "tapping the workspace dot again brings the apps back")

    # Run

    def scenario(self, name, frames):
        t = self.t
        self.emulator = t.shell("getprop ro.kernel.qemu") == "1" or t.shell("getprop ro.boot.qemu") == "1"
        self.where = name
        wanted = SCENARIOS[name]
        if name in EMULATOR_ONLY and not self.emulator:
            return self.skip("emulator only")
        if "tiling" not in self.options:
            if wanted["tiling"]:
                return self.skip("this device has no freeform windows")
            wanted = {}
        if wanted.get("shizukuWindows") and not t.shell("pidof shizuku_server"):
            return self.skip("Shizuku is not running")
        if name == "no-window-flags" and "freeform_window_management" not in t.shell("pm list features"):
            return self.skip("freeform windows need those options here: turn them off, reboot and run plain")
        for frame in ["Full"] if name in SINGLE else frames:
            for attempt in (1, 2):
                since, done, failed = t.now(), self.passed, len(self.failed)
                self.round(name, wanted, frame)
                if name in ("sensor", "lock") or len(self.failed) == failed or not self.slept(since) or attempt == 2:
                    break
                print("  ----  the screen turned off during the check: running it again", flush=True)
                self.passed = done
                del self.failed[failed:]
                t.key("WAKEUP")
                if not t.wait(lambda: "deviceLocked=0" in t.shell("dumpsys trust"), 300, 5):
                    self.check(False, "the tablet stayed locked")
                    return
        self.where = name
        crashes = t.crashes()
        self.check(not crashes, "no crashes or ANRs", str(crashes))
        self.check(t.pid() == self.pid, "Cornice never restarted")

    def round(self, name, wanted, frame):
        """One scenario with one frame."""
        t = self.t
        shizuku = wanted.get("shizukuWindows", False)
        access = name == "accessibility"
        self.switching = shizuku
        self.where = f"{name}/{frame}"
        print(f"\n{self.where}", flush=True)
        left = self.apply({**wanted, "railWallpapers": True, "railSettings": True, "railPanel": True, "frame": frame})
        if not self.check(not left, "the settings can be changed", str(left)):
            return
        self.frame = frame
        if access:
            # Android ignores the request until it has noticed that Cornice turned the service on.
            for _ in range(5):
                t.shell("settings delete secure enabled_accessibility_services")
                t.shell(f"settings put secure enabled_accessibility_services {HOME_KEY}; settings put secure accessibility_enabled 1")
                if t.wait(lambda: "HomeKeyService" in t.shell(f"dumpsys activity services {HOME_KEY} | grep ServiceRecord"), 3):
                    break
            self.pause = 2.5
        try:
            time.sleep(3)
            self.bar(frame, dots=shizuku or access)
            if name in SINGLE:
                {"accessibility": self.minimised, "widgets": self.widgets, "sensor": self.sensor, "lock": self.lock}[name]()
                return self.reset()
            if frame == "Full":
                self.gestures()
            self.panels(apps_open=False)
            if not wanted.get("tiling"):
                task = self.open_app(self.apps[0][0])
                self.check(task and not task.freeform, "the app opens full screen")
                return self.reset()
            count = (4 if shizuku else 3) if frame == "Full" else 2
            for i, (label, _) in enumerate(self.apps[:count]):
                if not self.check(self.open_app(label), f"{label} opens"):
                    break
                self.layout(i + 1)
            self.panels(apps_open=True)
            if frame == "Full":
                if shizuku:
                    self.dragged()
                self.stress()
                if shizuku:
                    self.workspaces()
                else:
                    self.emptied()
                self.reset()
                self.rotation()
            self.reset()
        finally:
            self.pause = 0
            if access:
                t.shell("settings delete secure enabled_accessibility_services; settings put secure accessibility_enabled 0")


def main():
    parser = argparse.ArgumentParser(description="Device tests for Cornice")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--only", default=",".join(SCENARIOS))
    parser.add_argument("--frames", default=",".join(FRAMES))
    args = parser.parse_args()
    # Even when stopped halfway, the run puts the options back as before.
    signal.signal(signal.SIGTERM, lambda *_: sys.exit("Stopped"))
    OUT.mkdir(parents=True, exist_ok=True)
    t = Tablet(args.serial)
    if "deviceLocked=1" in t.shell("dumpsys trust"):
        sys.exit("The tablet is locked: unlock it and try again.")
    s = Suite(t)
    # The options before the run stay in a file until they are restored: an interrupted run does not lose them.
    saved = OUT / f"before-{args.serial}.json"
    s.prepare_apps(json.loads(saved.read_text()).get("apps", ()) if saved.exists() else ())
    if len(s.apps) < 2:
        sys.exit("At least two test apps that are not already open are needed: close " + ", ".join(label for label, _ in APPS))
    t.mark_log()
    started = time.monotonic()
    s.reset()
    if not saved.exists():
        if not s.open_settings():
            sys.exit("Cornice settings do not open: is it the home app?")
        flags = {f: t.shell(f"settings get global {f}") for f in WINDOW_FLAGS}
        saved.write_text(json.dumps({"apps": [p for _, p in s.apps], "options": s.read_options(), "flags": flags, "stayon": t.shell("settings get global stay_on_while_plugged_in")}))
        t.key("BACK")
    before = json.loads(saved.read_text())
    print("Options before:", before)
    t.shell("svc power stayon usb")
    s.pid = t.pid()
    s.options = before["options"]
    try:
        for name in args.only.split(","):
            if name == "no-window-flags":
                t.shell("; ".join(f"settings put global {f} 0" for f in WINDOW_FLAGS))
            try:
                s.scenario(name, args.frames.split(","))
            finally:
                if name == "no-window-flags":
                    restore_flags(t, before["flags"])
    finally:
        s.where = "restore"
        restore_flags(t, before["flags"])
        t.shell(f"settings put global stay_on_while_plugged_in {before['stayon']}")
        options = before["options"]
        left = s.apply(options)
        s.close_all()
        if s.check(not left, "the options are back as before", str(left)):
            saved.unlink()
    print(f"\n{s.passed} passed, {len(s.failed)} failed, {len(s.skipped)} skipped, {int(time.monotonic() - started)} s")
    for line in s.failed:
        print("  FAIL", line)
    sys.exit(bool(s.failed))


def restore_flags(t, flags):
    for flag, value in flags.items():
        t.shell(f"settings delete global {flag}" if value == "null" else f"settings put global {flag} {value}")


if __name__ == "__main__":
    main()
