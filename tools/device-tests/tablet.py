"""The device as the tests see it: screen, windows and Cornice settings, all through adb."""
import os
import re
import shutil
import subprocess
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path

PACKAGE = "dev.cornice.launcher"
ROOT = Path(__file__).resolve().parents[2]


def adb_path():
    found = shutil.which("adb")
    return found or str(Path(os.environ.get("ANDROID_HOME", Path.home() / "Library/Android/sdk")) / "platform-tools/adb")


def load_strings():
    """Every Cornice string in both languages, so the tests work whichever one is chosen."""
    out = {}
    for folder in ("values", "values-it"):
        for node in ET.parse(ROOT / f"app/src/main/res/{folder}/strings.xml").getroot().iter("string"):
            text = "".join(node.itertext()).replace("\\'", "'").replace('\\"', '"')
            out.setdefault(node.get("name"), set()).add(text)
    return out


@dataclass(frozen=True)
class Box:
    left: int
    top: int
    right: int
    bottom: int

    @staticmethod
    def parse(text):
        return Box(*map(int, re.findall(r"-?\d+", text)[:4]))

    @property
    def center(self):
        return (self.left + self.right) // 2, (self.top + self.bottom) // 2

    @property
    def area(self):
        return max(0, self.right - self.left) * max(0, self.bottom - self.top)

    def common(self, other):
        return Box(max(self.left, other.left), max(self.top, other.top), min(self.right, other.right), min(self.bottom, other.bottom)).area

    def near(self, other, by=4):
        return all(abs(a - b) <= by for a, b in zip((self.left, self.top, self.right, self.bottom), (other.left, other.top, other.right, other.bottom)))

    def __str__(self):
        return f"{self.left},{self.top}-{self.right},{self.bottom}"


@dataclass
class Node:
    text: str
    label: str
    kind: str
    box: Box
    checked: bool
    selected: bool
    scrollable: bool
    checkable: bool
    texts: list


@dataclass
class Window:
    title: str
    package: str
    layer: int
    box: Box
    nodes: list


@dataclass
class Task:
    id: int
    component: str
    box: Box
    visible: bool
    freeform: bool

    @property
    def package(self):
        return self.component.split("/")[0]


@dataclass
class Screen:
    """What is visible at one moment, from the topmost window to the lowest."""
    windows: list = field(default_factory=list)

    def cornice(self):
        return [w for w in self.windows if w.package == PACKAGE]

    def find(self, wanted, windows=None):
        """The window and node matching one of the given texts or descriptions."""
        for window in windows if windows is not None else self.cornice():
            for node in window.nodes:
                if node.text in wanted or node.label in wanted:
                    return window, node
        return None


class Tablet:
    def __init__(self, serial, log=print):
        self.adb = [adb_path(), "-s", serial]
        self.log = log
        self.strings = load_strings()

    # Commands

    def shell(self, command, timeout=40):
        return subprocess.run(self.adb + ["shell", command], capture_output=True, text=True, timeout=timeout).stdout.strip()

    def picture(self, path):
        with open(path, "wb") as out:
            subprocess.run(self.adb + ["exec-out", "screencap", "-p"], stdout=out, timeout=30)

    def tap(self, target):
        x, y = target.center if isinstance(target, Box) else target
        self.shell(f"input tap {x} {y}")

    def hold(self, target):
        x, y = target.center
        self.shell(f"input swipe {x} {y} {x} {y} 900")

    def swipe(self, start, end, ms=250):
        self.shell(f"input swipe {start[0]} {start[1]} {end[0]} {end[1]} {ms}")

    def key(self, name):
        self.shell(f"input keyevent {name}")

    # State

    def s(self, name):
        return self.strings[name]

    def size(self):
        """Width and height in the current rotation."""
        box = re.search(r"cur=(\d+)x(\d+)", self.shell("dumpsys window displays | grep -m1 cur="))
        return int(box[1]), int(box[2])

    def pid(self):
        return self.shell(f"pidof {PACKAGE}")

    def focus(self):
        return self.shell("dumpsys window | grep -m1 mCurrentFocus")

    def screen(self):
        file = "/data/local/tmp/cornice-screen.xml"
        for _ in range(4):
            text = self.shell(f"rm -f {file}; uiautomator dump --windows {file} >/dev/null 2>&1; cat {file}; rm -f {file}")
            try:
                root = ET.fromstring(text)
                break
            except ET.ParseError:
                time.sleep(0.5)
        else:
            raise RuntimeError("Cannot read the screen: uiautomator is not responding")
        windows = []
        for w in root.iter("window"):
            nodes = [
                Node(
                    n.get("text"), n.get("content-desc"), n.get("class").split(".")[-1], Box.parse(n.get("bounds")),
                    n.get("checked") == "true", n.get("selected") == "true", n.get("scrollable") == "true",
                    n.get("checkable") == "true",
                    [m.get("text") for m in n.iter("node") if m.get("text")],
                )
                for n in w.iter("node")
            ]
            package = next((n.get("package") for n in w.iter("node")), "")
            windows.append(Window(w.get("title"), package, int(w.get("layer")), Box.parse(w.get("bounds")), nodes))
        return Screen(sorted(windows, key=lambda w: -w.layer))

    def tasks(self):
        """The free-form windows, including hidden or minimized ones."""
        out, freeform = [], False
        for line in self.shell("am stack list").splitlines():
            if "mWindowingMode=" in line:
                freeform = "mWindowingMode=freeform" in line
            found = re.search(r"taskId=(\d+): (\S+) bounds=(\S+) .*visible=(\w+)", line)
            if found and "/" in found[2]:
                out.append(Task(int(found[1]), found[2], Box.parse(found[3]), found[4] == "true", freeform))
        return out

    def wait(self, check, seconds=6.0, every=0.25):
        """The first truthy value of check, or the last falsy one when time runs out."""
        end = time.monotonic() + seconds
        while True:
            value = check()
            if value or time.monotonic() > end:
                return value
            time.sleep(every)

    def see(self, name, seconds=6.0):
        """Waits for a Cornice text, by string name."""
        return self.wait(lambda: self.screen().find(self.s(name)), seconds)

    # Log

    def mark_log(self):
        self.since = self.now()

    def crashes(self):
        out = self.shell(f"logcat -d -b crash,system -T '{self.since}' | grep -E 'Process: {PACKAGE}|ANR in {PACKAGE}'")
        return [line for line in out.splitlines() if line]

    def launches(self, since):
        return self.shell(f"logcat -d -T '{since}' -s Shell | grep Avvio").splitlines()

    def now(self):
        # To the millisecond: a rounded time would also pick up what happened just before.
        return self.shell("date '+%m-%d %H:%M:%S.%N'")[:18]
