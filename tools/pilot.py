"""Generate signed localhost releases for the AnaShot pilot. Uses a private, ignored development key."""
from sign_catalog import b64, sign
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
LOCAL = ROOT / ".local"
KEY = LOCAL / "pilot.pem"
FEED = LOCAL / "feed"
URL = "http://127.0.0.1:18731"
SAMPLES = {"AlphaOne": ("alpha", 1), "AlphaTwo": ("alpha", 2),
           "Bravo": ("bravo", 1), "Broken": ("alpha", 3)}


PLAYBACK = {"ArenaOne": ("arena", 1), "ArenaTwo": ("arena", 2), "Reserve": ("reserve", 1)}
ADAPTERS = {"Oscar": ("oscar", "OS TV"), "Yacine": ("yacine", "YacineTV")}


def key():
    LOCAL.mkdir(exist_ok=True)
    if not KEY.exists():
        subprocess.run(["openssl", "genpkey", "-algorithm", "RSA", "-pkeyopt",
                        "rsa_keygen_bits:3072", "-out", KEY], check=True, stderr=subprocess.DEVNULL)
    pub = subprocess.check_output(["openssl", "pkey", "-in", KEY, "-pubout", "-outform", "DER"])
    (LOCAL / "pilot.pub").write_text(b64(pub))


def package(adapters=False):
    sdk = Path(os.environ["ANDROID_HOME"])
    d8 = sdk / "build-tools/35.0.0/d8"
    classes = ROOT / "fixtures/build/classes/kotlin/main/fixtures"
    FEED.mkdir(parents=True, exist_ok=True)
    if adapters:
        repo = Path(os.environ.get("ANASHOT_EXTENSIONS", ROOT.parent / "AnaShot-Providers")).resolve()
        subprocess.run([repo / "gradlew", ":providers:test", "-PyacineBase=" + URL + "/yacine",
                        "-PoscarBase=" + URL + "/oscar"], cwd=repo, check=True)
        classes = repo / "providers/build/classes/kotlin/main/adapters"
        manifest = json.loads((repo / "extensions.json").read_text())
        for item in manifest:
            parts = {item["entry"], *item["shared"]}
            files = [file for file in classes.glob("*.class") if file.stem.split("$")[0] in parts]
            out_name = item["entry"] + ".jar"
            subprocess.run([d8, "--release", "--min-api", "24",
                            "--lib", sdk / "platforms/android-35/android.jar",
                            "--classpath", ROOT / "provider-api/build/libs/provider-api.jar",
                            "--output", FEED / out_name,
                            *sorted(files)], check=True)
        return
    for sample in SAMPLES | PLAYBACK:
        parts = ["Stadium" if sample in PLAYBACK else "Sample", sample]
        files = [file for file in classes.glob("*.class") if file.stem.split("$")[0] in parts]
        subprocess.run([d8, "--release", "--min-api", "24",
                        "--lib", sdk / "platforms/android-35/android.jar",
                        "--classpath", ROOT / "provider-api/build/libs/provider-api.jar",
                        "--output", FEED / (sample + ".jar"),
                        *sorted(files)], check=True)


def publish(revision, names, fault=None):
    entries = []
    for name in names:
        if name in ADAPTERS:
            ident, title = ADAPTERS[name]
            version, package_name = 2, "adapters."
        else:
            ident, version = (SAMPLES | PLAYBACK)[name]
            title, package_name = ident.title(), "fixtures."
        data = (FEED / (name + ".jar")).read_bytes()
        entries.append(dict(id=ident, name=title, version=version, api=2, minSdk=24,
                            className=package_name + name, url=f"{URL}/{name}.jar",
                            sha256=hashlib.sha256(data).hexdigest(), revoked=False))
    if fault == "corrupt":
        entries[0]["sha256"] = "0" * 64
    if fault == "incompatible":
        entries[0]["api"] = 3
    if fault == "revoke":
        entries[0]["revoked"] = True
    # The guest clock can lag the host during emulator startup.
    expires = 1 if fault == "expired" else int(time.time() * 1000) + 86400000
    payload = json.dumps(dict(schema=1, revision=revision, expiresUtc=expires,
                              providers=entries), separators=(",", ":")).encode()
    envelope = sign(payload, KEY)
    if fault == "signature":
        envelope["payload"] = b64(payload + b" ")
    temp = FEED / "new.tmp"
    temp.write_text(json.dumps(envelope))
    temp.replace(FEED / "providers.json")


if __name__ == "__main__":
    command = sys.argv[1]
    if command == "key":
        key()
    elif command == "package":
        package()
    elif command == "adapters":
        package(adapters=True)
    elif command == "publish":
        publish(int(sys.argv[2]), sys.argv[3:])
    else:
        raise SystemExit("Expected key, package, adapters or publish REVISION [Sample ...]")
