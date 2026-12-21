"""Exercise the installed pilot APK on a dedicated emulator via a loopback-only HTTP feed."""
from functools import partial
import hashlib
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import subprocess
import sys
import threading
import time

from pilot import ROOT, FEED, publish

SERIAL = sys.argv[1]
if not SERIAL.startswith("emulator-"):
    raise SystemExit("Use a dedicated emulator. This test resets only app.anashot.pilot.")
APP = "app.anashot.pilot"
APK = ROOT / "app/build/outputs/apk/pilot/app-pilot.apk"
PORT = "tcp:18731"


def adb(*args):
    return subprocess.check_output(["adb", "-s", SERIAL, *args], text=True, timeout=90).strip()


def logs():
    return adb("logcat", "-d", "-v", "raw", "AnaShotPilot:I", "*:S").splitlines()


def expect(message, providers, restart=False):
    before = logs()
    if restart:
        adb("shell", "am", "force-stop", APP)
        adb("shell", "am", "start", "-W", "-n", APP + "/app.anashot.MainActivity", "--ez", "diagnostics", "true")
    else:
        adb("shell", "input", "keyevent", "KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_CENTER")
    target = f"{message} | [{providers}]"
    for _ in range(80):
        current = logs()
        if current and current != before:
            if current[-1] != target:
                raise AssertionError(f"Expected {target}, got {current[-1]}")
            print("PASS", target, flush=True)
            return
        time.sleep(.35)
    raise AssertionError(f"No result for {target}. Check emulator focus and logcat.")


def installed_hash():
    path = adb("shell", "pm", "path", APP).removeprefix("package:")
    return adb("shell", "sha256sum", path).split()[0]


def exercise():
    print(SERIAL, "API", adb("shell", "getprop", "ro.build.version.sdk"),
          adb("shell", "getprop", "ro.build.characteristics"), flush=True)
    adb("install", "-r", str(APK))
    adb("shell", "pm", "clear", APP)
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    if int(adb("shell", "getprop", "ro.build.version.sdk")) >= 27:
        adb("shell", "wm", "dismiss-keyguard")
    digest = installed_hash()
    assert digest == hashlib.sha256(APK.read_bytes()).hexdigest()
    publish(1, ["AlphaOne"])
    expect("Catalog 1 ready", "alpha@1", restart=True)
    publish(2, ["AlphaTwo", "Bravo"])
    both = "alpha@2,bravo@1"
    expect("Catalog 2 ready", both)
    expect("Up to date", both, restart=True)
    for fault in ["signature", "expired"]:
        publish(3, ["Broken"], fault)
        expect("Catalog rejected", both)
    publish(1, ["AlphaOne"])
    expect("Catalog rejected", both)
    publish(3, ["Broken", "Bravo"], "corrupt")
    expect("alpha update failed", both)
    publish(4, ["Broken", "Bravo"], "incompatible")
    expect("alpha incompatible", both)
    publish(5, ["Broken", "Bravo"])
    expect("alpha update failed", both)
    expect("alpha quarantined", both)
    publish(6, ["AlphaOne", "Bravo"])
    expect("alpha downgrade blocked", both)
    (FEED / "providers.json").unlink()
    expect("Catalog unavailable", both)
    publish(7, ["AlphaTwo", "Bravo"], "revoke")
    expect("Catalog 7 ready", "bravo@1")
    expect("Up to date", "bravo@1", restart=True)
    assert digest == installed_hash()
    print("PASS unchanged APK", digest)


if __name__ == "__main__":
    handler = partial(SimpleHTTPRequestHandler, directory=str(FEED))
    with ThreadingHTTPServer(("127.0.0.1", 18731), handler) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        adb("reverse", PORT, PORT)
        try:
            exercise()
        finally:
            adb("reverse", "--remove", PORT)
            server.shutdown()
