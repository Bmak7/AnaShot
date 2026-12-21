"""Clean install and in-place upgrade. Removes only AnaShot Pilot on a dedicated emulator."""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import hashlib
import sys
import threading
import time

from pilot import FEED, ROOT, publish
from test_updates import APP, PORT, adb, expect, installed_hash
import test_ui as ui


def install(apk, replace=False):
    result = adb("install", *(["-r"] if replace else []), str(apk))
    assert "Success" in result, result
    assert installed_hash() == hashlib.sha256(apk.read_bytes()).hexdigest()
    print("PASS", "upgrade" if replace else "clean install", apk.name, flush=True)


def exercise():
    previous = ROOT / "build/AnaShot-0.3.0-pilot.apk"
    current = ROOT / "build/AnaShot-0.4.0-pilot.apk"
    assert previous.is_file() and current.is_file()
    assert sys.argv[1].startswith("emulator-")
    print(sys.argv[1], "API", adb("shell", "getprop", "ro.build.version.sdk"),
          adb("shell", "getprop", "ro.build.characteristics"), flush=True)
    if adb("shell", "pm", "list", "packages", APP).splitlines().count("package:" + APP):
        adb("uninstall", APP)
    install(current)
    adb("shell", "am", "start", "-W", "-n", APP + "/app.anashot.MainActivity")
    time.sleep(2)
    ui.inspect("DEMO")
    ui.inspect("Watch live")
    adb("uninstall", APP)
    install(previous)
    publish(11, ["AlphaOne"])
    with ThreadingHTTPServer(("127.0.0.1", 18731), partial(SimpleHTTPRequestHandler, directory=str(FEED))) as local:
        threading.Thread(target=local.serve_forever, daemon=True).start()
        adb("reverse", PORT, PORT)
        try:
            expect("Catalog 11 ready", "alpha@1", restart=True)
            publish(12, ["AlphaTwo", "Bravo"])
            both = "alpha@2,bravo@1"
            expect("Catalog 12 ready", both)
            (FEED / "providers.json").unlink()
            install(current, replace=True)
            expect("Up to date", both, restart=True)
            expect("Catalog unavailable", both)
            publish(11, ["AlphaOne"])
            expect("Catalog rejected", both)
            publish(13, ["AlphaOne", "Bravo"])
            expect("alpha downgrade blocked", both)
            publish(14, ["Broken", "Bravo"])
            expect("alpha update failed", both)
            expect("Up to date", both, restart=True)
            assert installed_hash() == hashlib.sha256(current.read_bytes()).hexdigest()
            print("PASS retained providers, rejected replay and downgrade, survived broken update", flush=True)
        finally:
            local.shutdown()
            adb("reverse", "--remove", PORT)


if __name__ == "__main__":
    exercise()
