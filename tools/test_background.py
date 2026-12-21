"""Dedicated emulator only. Advance the guest clock for the periodic WorkManager job."""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import re
import threading
import time

from pilot import FEED, publish
from test_updates import APP, PORT, adb, expect, installed_hash


def background_test():
    original_auto = adb("shell", "settings", "get", "global", "auto_time")
    offset = int(adb("shell", "date", "+%s")) - int(time.time())
    digest = installed_hash()
    try:
        adb("shell", "settings", "put", "global", "auto_time", "0")
        adb("shell", "pm", "clear", APP)
        publish(1, ["AlphaOne"])
        expect("Catalog 1 ready", "alpha@1", restart=True)
        adb("shell", "input", "keyevent", "KEYCODE_HOME")
        publish(2, ["AlphaTwo", "Bravo"])
        job = re.search(r"JOB #\S+/(\d+): \S+ app\.anashot\.pilot/androidx\.work",
                        adb("shell", "dumpsys", "jobscheduler"))
        assert job, "No WorkManager job registered"
        # JobScheduler can trigger early, but WorkManager enforces the six-hour delay.
        adb("shell", "cmd", "alarm", "set-time", str(int(time.time() + 21900) * 1000))
        print(adb("shell", "cmd", "jobscheduler", "run", "-f", APP, job.group(1)))
        time.sleep(8)
        (FEED / "providers.json").unlink()
        expect("Up to date", "alpha@2,bravo@1", restart=True)
        assert digest == installed_hash()
        print("PASS background update and unchanged APK", digest)
    finally:
        adb("shell", "cmd", "alarm", "set-time", str((int(time.time()) + offset) * 1000))
        adb("shell", "settings", "put", "global", "auto_time", original_auto)


if __name__ == "__main__":
    handler = partial(SimpleHTTPRequestHandler, directory=str(FEED))
    with ThreadingHTTPServer(("127.0.0.1", 18731), handler) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        adb("reverse", PORT, PORT)
        try:
            background_test()
        finally:
            adb("reverse", "--remove", PORT)
            server.shutdown()
