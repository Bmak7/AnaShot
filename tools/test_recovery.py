"""Fault injection on a dedicated emulator. Resets the pilot and temporarily advances guest time."""
from functools import partial
from http.server import ThreadingHTTPServer
import re
import threading
import time

from pilot import FEED, ROOT, publish
from sample_feed import LocalFeed, errors
from test_updates import APP, PORT, adb, installed_hash, logs
import test_ui as ui

requests = []
fault = 0
outage_start = None


class RecoveryFeed(LocalFeed):
    def do_GET(self):
        if self.path in ("/ArenaOne.jar", "/ArenaTwo.jar", "/Reserve.jar"):
            requests.append(self.path)
            return self.send((FEED / self.path[1:]).read_bytes(), "application/java-archive")
        if self.path.startswith(("/wide/", "/close/")):
            marker = self.headers.get("X-Test-Play")
            assert marker
            requests.append(marker)
            if marker == "arena-1-1":
                return self.send_error(410)
            if fault == 503 and self.path == "/wide/live.m3u8":
                # Serve a brief outage independent of how quickly a device can dump logs.
                global outage_start
                if outage_start is None:
                    outage_start = time.monotonic()
                if time.monotonic() - outage_start < .7:
                    return self.send_error(503)
            if fault == 404 and self.path.startswith("/wide/"):
                return self.send_error(404)
        return super().do_GET()


def wait_for(description, condition, seconds=30):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if condition():
            print("PASS", description, flush=True)
            return
        time.sleep(.4)
    raise AssertionError((description, events(), requests[-12:]))


def events():
    return adb("logcat", "-d", "-v", "raw", "AnaShotPlayer:I", "*:S").splitlines()[baseline:]


def update():
    original = adb("shell", "settings", "get", "global", "auto_time")
    offset = int(adb("shell", "date", "+%s")) - int(time.time())
    try:
        publish(2, ["ArenaTwo", "Reserve"])
        job = re.search(r"JOB #\S+/(\d+): \S+ app\.anashot\.pilot/androidx\.work",
                        adb("shell", "dumpsys", "jobscheduler"))
        assert job, "WorkManager job unavailable"
        adb("shell", "settings", "put", "global", "auto_time", "0")
        adb("shell", "cmd", "alarm", "set-time", str(int(time.time() + 21900)*1000))
        adb("shell", "cmd", "jobscheduler", "run", "-f", APP, job.group(1))
        wait_for("download updated provider while watching", lambda: "/ArenaTwo.jar" in requests)
        count = requests.count("arena-1-2")
        wait_for("original playback still fetching", lambda: requests.count("arena-1-2") > count + 2)
        assert "arena-2-1" not in requests
    finally:
        adb("shell", "cmd", "alarm", "set-time", str((int(time.time()) + offset)*1000))
        adb("shell", "settings", "put", "global", "auto_time", original)


def run():
    global baseline, fault
    tv = "android.hardware.type.television" in adb("shell", "pm", "list", "features")
    name = "tv" if tv else "phone"
    print(name, adb("shell", "getprop", "ro.build.version.sdk"),
          adb("shell", "cat", "/proc/meminfo").splitlines()[0], flush=True)
    digest = installed_hash()
    ui.output = ROOT / "build/reports/phase4"
    ui.output.mkdir(parents=True, exist_ok=True)
    publish(1, ["ArenaOne", "Reserve"])
    adb("shell", "pm", "clear", APP)
    baseline = 0
    baseline = len(events())
    adb("shell", "am", "start", "-W", "-n", APP + "/app.anashot.MainActivity")
    ui.inspect("2 sources")
    if tv:
        ui.key("DPAD_CENTER")
    else:
        ui.tap("Watch live")
    wait_for("expired link refreshed", lambda: "playing arena@1" in events())
    assert "recover EXPIRED" in events() and "arena-1-2" in requests
    ui.capture(name + "-player")
    fault = 503
    wait_for("connection interruption", lambda: "recover TEMPORARY" in events())
    fault = 0
    wait_for("reconnected", lambda: events()[-1] == "playing arena@1")
    before = len(events())
    RecoveryFeed.sequence_offset += 80
    wait_for("live window jumped", lambda: "recover BEHIND_LIVE" in events()[before:])
    wait_for("live edge restored", lambda: events()[-1] == "playing arena@1")
    update()
    fault = 404
    wait_for("switched to backup after permanent error", lambda: events()[-1] == "playing reserve@1")
    ui.capture(name + "-fallback")
    fault = 0
    ui.key("BACK")
    wait_for("new version active on return", lambda: "arena@2" in logs()[-1])
    if tv:
        ui.key("DPAD_CENTER")
    else:
        ui.tap("Watch live")
    wait_for("new version plays on next open", lambda: "playing arena@2" in events())
    assert not errors and installed_hash() == digest
    print("PASS unchanged APK", digest, flush=True)
    ui.key("BACK")


if __name__ == "__main__":
    with ThreadingHTTPServer(("127.0.0.1", 18731), partial(RecoveryFeed, directory=str(FEED))) as local:
        adb("reverse", PORT, PORT)
        threading.Thread(target=local.serve_forever, daemon=True).start()
        try:
            run()
        finally:
            local.shutdown()
            adb("reverse", "--remove", PORT)
