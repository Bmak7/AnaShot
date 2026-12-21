"""Upgrade 0.4 to 0.5 on an empty, disposable English emulator. Do not remove user installs."""
from pathlib import Path
import hashlib
import re
import time
import test_ui as ui

ROOT = Path(__file__).resolve().parents[1]
APP = "app.anashot.pilot"
current = ROOT / "app/build/outputs/apk/pilot/app-pilot.apk"
previous = ROOT / "build/AnaShot-0.4.0-pilot.apk"
assert ui.serial.startswith("emulator-")
assert hashlib.sha256(previous.read_bytes()).hexdigest() == "df7fa9ac0a585a1ea2962df26e2d3e489c20c3905fbe7a0ee718e4be54547a1b"
assert "package:" + APP not in ui.shell("pm", "list", "packages", APP).splitlines(), "Use a fresh disposable emulator"
for apk in [previous, current]:
    assert b"Success" in ui.adb("install", "-r", str(apk))
    path = ui.shell("pm", "path", APP).strip().removeprefix("package:")
    assert ui.shell("sha256sum", path).split()[0] == hashlib.sha256(apk.read_bytes()).hexdigest()
    print("PASS", apk.name, flush=True)
ui.shell("am", "start", "-W", "-n", APP + "/app.anashot.MainActivity")
time.sleep(4)
ui.inspect("Channels")
ui.shell("uiautomator", "dump", "/sdcard/anashot-tree.xml")
assert not re.search("DEMO|Northbridge|Eastport", ui.shell("cat", "/sdcard/anashot-tree.xml"))
print("PASS upgraded without demo fixtures", hashlib.sha256(current.read_bytes()).hexdigest())
