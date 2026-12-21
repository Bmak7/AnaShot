"""Exercise the AnaShot pilot on an English-language phone or TV emulator."""
from pathlib import Path
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

serial = sys.argv[1]
if not serial.startswith("emulator-"):
    raise SystemExit("Use a dedicated emulator.")
output = Path(__file__).resolve().parents[1] / "build/reports/phase2"
output.mkdir(parents=True, exist_ok=True)


def adb(*args):
    return subprocess.check_output(["adb", "-s", serial, *args], timeout=70)


def shell(*args):
    return adb("shell", *args).decode()


def capture(name):
    time.sleep(.6)
    (output / (name + ".png")).write_bytes(adb("exec-out", "screencap", "-p"))


def inspect(expected):
    for _ in range(3):
        shell("uiautomator", "dump", "/sdcard/anashot-tree.xml")
        nodes = ET.fromstring(adb("exec-out", "cat", "/sdcard/anashot-tree.xml"))
        for node in nodes.iter("node"):
            if expected in (node.get("text"), node.get("content-desc")):
                print("PASS", expected, flush=True)
                return [int(item) for item in re.findall(r"\d+", node.get("bounds"))]
    raise AssertionError((expected, [n.get("text") for n in nodes.iter("node") if n.get("text")]))


def tap(label):
    x1, y1, x2, y2 = inspect(label)
    shell("input", "tap", str((x1+x2)//2), str((y1+y2)//2))
    time.sleep(.65)


def key(code):
    shell("input", "keyevent", "KEYCODE_" + code)
    time.sleep(.65)


def viewer():
    package = "app.anashot.pilot"
    shell("am", "force-stop", package)
    shell("am", "start", "-W", "-n", package + "/app.anashot.MainActivity")
    time.sleep(3)
    inspect("Channels")
    if "android.hardware.type.television" in shell("pm", "list", "features"):
        capture("tv")
    else:
        capture("phone")
        tap("Channels")
        inspect("Oman Sports TV")
        inspect("Bahrain Sports 2")
        capture("phone-channels")
        tap("Providers")
        inspect("OS TV")
        inspect("YacineTV")
        inspect("Feed URL required")
        key("BACK")
        key("BACK")
        inspect("Matches")


if __name__ == "__main__":
    viewer()
