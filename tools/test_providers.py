"""Signed, independent match providers over loopback. Resets only the lab on a test emulator."""
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import threading
import time

from pilot import ROOT, publish
from sample_feed import server as local_server, sessions, errors, ASSETS, dash
from test_updates import APP, PORT, adb, installed_hash
import test_ui as ui


def prepare_dash():
    # Short, static DASH smoke test using the same original demo footage.
    with tempfile.TemporaryDirectory() as folder:
        video = b"".join(file.read_bytes() for file in sorted(ASSETS.glob("close?.ts")))
        subprocess.run(["ffmpeg", "-loglevel", "error", "-f", "mpegts", "-i", "pipe:0",
                        "-map", "0:v", "-c:v", "copy", "-tag:v", "avc1", "-f", "dash",
                        "-seg_duration", "2", "test.mpd"], cwd=folder, input=video, check=True)
        dash.update({file.name: file.read_bytes() for file in Path(folder).iterdir()})


def check_video(source):
    for _ in range(40):
        if source in sessions:
            print("PASS", source, "segments delivered with source header", flush=True)
            time.sleep(1.5)
            return
        time.sleep(.3)
    raise AssertionError((source, errors))


def run():
    tv = "android.hardware.type.television" in ui.shell("pm", "list", "features")
    device = "tv" if tv else "phone"
    ui.output = ROOT / "build/reports/phase3"
    ui.output.mkdir(parents=True, exist_ok=True)
    initial = installed_hash()
    width, height = sorted(map(int, re.findall(r"(\d+)x(\d+)", ui.shell("wm", "size"))[-1]), reverse=True)
    for modules in (["Yacine"], ["Oscar"], ["Oscar", "Yacine"]):
        publish(1, modules)
        adb("shell", "pm", "clear", APP)
        adb("shell", "am", "start", "-W", "-n", APP + "/app.anashot.MainActivity")
        time.sleep(2)
        ui.inspect("Atlas FC")
        ui.inspect("1 source" if len(modules) == 1 else "2 sources")
        print("PASS", modules, flush=True)
    ui.capture(device + "-merged")
    if tv:
        ui.key("DPAD_RIGHT")
        ui.key("DPAD_CENTER")
    else:
        ui.tap("2 sources")
    ui.inspect("OS TV")
    ui.inspect("YacineTV")
    ui.capture(device + "-options")
    if tv:
        ui.key("DPAD_CENTER")
    else:
        ui.tap("OS TV")
    check_video("wide")
    ui.capture(device + "-oscar")
    if tv:
        for key in ["DPAD_RIGHT", "DPAD_DOWN", "DPAD_RIGHT", "DPAD_CENTER"]:
            ui.key(key)
        ui.inspect("Choose source")
        ui.key("DPAD_DOWN")
        ui.key("DPAD_CENTER")
    else:
        # The controls disappear after five seconds. A full UI hierarchy dump on
        # a cold emulator can take longer, so tap the visible bottom-right pill.
        ui.shell("input", "tap", str(round(width*.89)), str(round(height*.89)))
        ui.tap("YacineTV")
    check_video("close")
    ui.capture(device + "-yacine")
    ui.key("BACK")
    ui.inspect("2 sources")
    if not tv:
        ui.tap("Channels")
        ui.inspect("Test Sport")
        ui.inspect("ARENA")
        ui.key("BACK")
        ui.tap("Settings")
        ui.tap("On")
        ui.inspect("Off")
        ui.key("BACK")
        ui.inspect("1 source")
        adb("shell", "am", "force-stop", APP)
        adb("shell", "am", "start", "-W", "-n", APP + "/app.anashot.MainActivity")
        ui.inspect("1 source")
        ui.tap("Settings")
        ui.tap("Off")
        ui.key("BACK")
        ui.inspect("2 sources")
        if shutil.which("ffmpeg"):
            prepare_dash()
            ui.tap("Watch live")
            check_video("dash")
            ui.capture(device + "-dash")
            ui.key("BACK")
            ui.inspect("2 sources")
    assert not errors, errors
    assert installed_hash() == initial
    print("PASS provider install, merge, switching, Back and unchanged APK", initial)


if __name__ == "__main__":
    with local_server() as server:
        adb("reverse", PORT, PORT)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            run()
        finally:
            server.shutdown()
            adb("reverse", "--remove", PORT)
