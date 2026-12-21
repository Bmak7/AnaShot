"""Exercise the AnaShot pilot on an English-language phone or TV emulator."""
from pathlib import Path
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

serial = sys.argv[1]
if not serial.startswith("emulator-"):
    raise SystemExit("This test resets pilot data. Use a dedicated emulator.")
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


def phone():
    inspect("Watch live")
    capture("phone")
    tap("Live now")
    inspect("Also live")
    tap("Upcoming")
    tap("Union City")
    inspect("Upcoming match")
    key("BACK")
    tap("All matches")
    tap("Settings")
    tap("العربية")
    key("BACK")
    inspect("شاهد الآن")
    capture("arabic")
    tap("الإعدادات")
    tap("English")
    tap("Empty schedule")
    tap("Retry")
    tap("Settings")
    tap("Offline")
    inspect("You're offline")
    tap("Retry")
    tap("2 sources")
    capture("sources")
    tap("Follow the ball")
    time.sleep(2)
    assert "PlayerActivity" in shell("dumpsys", "activity", "top")
    capture("player")
    key("BACK")
    inspect("Watch live")


def tv():
    inspect("Watch live")
    capture("tv")
    key("DPAD_RIGHT")
    key("DPAD_CENTER")
    inspect("Choose source")
    capture("tv-sources")
    key("DPAD_DOWN")
    key("DPAD_CENTER")
    time.sleep(2)
    assert "PlayerActivity" in shell("dumpsys", "activity", "top")
    capture("tv-player")
    key("BACK")
    inspect("Watch live")
    key("DPAD_UP")
    key("DPAD_RIGHT")


if __name__ == "__main__":
    package = "app.anashot.pilot"
    shell("am", "force-stop", package)
    shell("pm", "clear", package)
    shell("am", "start", "-W", "-n", package + "/app.anashot.MainActivity")
    time.sleep(1.5)
    if "android.hardware.type.television" in shell("pm", "list", "features"):
        tv()
    else:
        phone()
