"""Playback controls on a dedicated English-language lab emulator."""
import re
import time
import test_ui as ui
from pilot import ROOT
from test_updates import APP, PORT, adb
from pilot import publish
from sample_feed import server
import atexit
import threading

publish(1, ["Oscar", "Yacine"])
local = server()
threading.Thread(target=local.serve_forever, daemon=True).start()
adb("reverse", PORT, PORT)
atexit.register(adb, "reverse", "--remove", PORT)
atexit.register(local.shutdown)

tv = "android.hardware.type.television" in ui.shell("pm", "list", "features")
device = "tv" if tv else "phone"
ui.output = ROOT / "build/reports/phase4"
ui.output.mkdir(parents=True, exist_ok=True)
width, height = sorted(map(int, re.findall(r"(\d+)x(\d+)", ui.shell("wm", "size"))[-1]), reverse=True)


def tap(x, y):
    ui.shell("input", "tap", str(round(width*x)), str(round(height*y)))
    time.sleep(.6)


adb("shell", "pm", "clear", APP)
adb("shell", "am", "start", "-W", "-n", APP + "/app.anashot.MainActivity")
time.sleep(2)
if tv:
    ui.inspect("Watch live")
    ui.key("DPAD_CENTER")
else:
    ui.tap("Watch live")
time.sleep(2.2)
if tv:
    ui.key("DPAD_CENTER")
else:
    tap(.5, .5)
ui.inspect("Play")
ui.capture(device + "-controls")
if tv:
    ui.key("DPAD_RIGHT")
    ui.key("DPAD_CENTER")
    ui.key("DPAD_DOWN")
    ui.key("DPAD_RIGHT")
    ui.key("DPAD_CENTER")
else:
    ui.tap("Rewind 10 seconds")
    ui.tap("Lock controls")
    ui.tap("Unlock")
    ui.tap("720p")
    ui.inspect("Playback")
    ui.capture("phone-settings")
    ui.tap("Screen  ·  Fit")
    ui.inspect("Screen  ·  Zoom")
    ui.key("BACK")
    ui.tap("Sources")
ui.inspect("Choose source")
if tv:
    ui.key("DPAD_DOWN")
    ui.key("DPAD_CENTER")
else:
    ui.tap("YacineTV")
time.sleep(2)
ui.capture(device + "-switched")
ui.key("BACK")
ui.inspect("Watch live")
