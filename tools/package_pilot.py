"""Assemble a local, verified 0.6.2 pilot distribution without publishing it."""
import base64
import json
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "build"
TOOLS = Path(os.environ["ANDROID_HOME"]) / "build-tools/35.0.0"
TAG = "0.6.2-pilot"
NAME = "AnaShot-" + TAG
APK = BUILD / (NAME + ".apk")
OUT = BUILD / "releases" / TAG
CERT = "e049f05a3e8edb0769fa4b4ff4043b0b64197dd850f75d9e81259cbad3fcbbba"


def run(*args):
    return subprocess.check_output(args, text=True, cwd=ROOT)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(file):
    return hashlib.sha256(file.read_bytes()).hexdigest()


def verify():
    info = run(TOOLS / "aapt", "dump", "badging", APK)
    for needle in ("name='app.anashot.pilot' versionCode='8' versionName='0.6.2'",
                   "sdkVersion:'24'", "\nlaunchable-activity:", "\nleanback-launchable-activity:"):
        require(needle in info, f"Missing expected package metadata {needle}")
    require("application-debuggable" not in info, "Pilot must be non-debuggable")
    signature = run(TOOLS / "apksigner", "verify", "--print-certs", "--verbose", APK)
    require("Signer #1 certificate SHA-256 digest: " + CERT in signature and
            "Number of signers: 1" in signature, "Unexpected APK signing identity")
    built = ROOT / "app/build/outputs/apk/pilot/app-pilot.apk"
    require(digest(APK) == digest(built), "Unexpected APK digest")
    with zipfile.ZipFile(APK) as archive, tempfile.TemporaryDirectory() as tmp:
        require(not any(n.startswith("assets/match/") or "pilot_network" in n for n in archive.namelist()),
                "Unexpected local test materials in the viewer")
        signed = json.loads(archive.read("assets/catalog/providers.json"))
        payload = base64.b64decode(signed["payload"])
        key = Path(tmp) / "catalog.der"
        sig = Path(tmp) / "catalog.sig"
        key.write_bytes(base64.b64decode((ROOT / "app/catalog.pub").read_text()))
        sig.write_bytes(base64.b64decode(signed["signature"]))
        subprocess.run(["openssl", "dgst", "-sha256", "-verify", key, "-keyform", "DER",
                        "-signature", sig], input=payload, check=True)
        for item in json.loads(payload)["providers"]:
            jar = archive.read(f"assets/catalog/{item['id']}.jar")
            require(hashlib.sha256(jar).hexdigest() == item["sha256"], "Wrong bundled provider")
    run("bash", "tools/check_api.sh")
    require(CERT in (ROOT / "release/NOTES.md").read_text(), "Incorrect signing identity in release notes")


def sources(target):
    roots = {".gitignore", "DESIGN.png", "PLAN.md", "README.md", "build.gradle.kts",
             "settings.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat"}
    modules = {"app", "provider-api", "fixtures"}
    included = []
    for entry in run("git", "ls-files", "-co", "--exclude-standard", "-z").split("\0"):
        if not entry:
            continue
        rel = Path(entry)
        component = rel.parts[0]
        keep = entry in roots or entry == "app/catalog.pub" or entry.startswith("app/src/main/assets/catalog/") or entry in ("gradle/wrapper/gradle-wrapper.jar",
            "gradle/wrapper/gradle-wrapper.properties", "provider-api/v2.api")
        keep |= component in modules and (entry == component + "/build.gradle.kts" or (
            entry.startswith(component + "/src/") and rel.suffix in {".kt", ".xml", ".ts"}))
        keep |= component == "tools" and rel.suffix in {".py", ".sh", ".gradle"}
        keep |= component == "release" and (rel.suffix in {".md", ".txt"} or
            rel.name in {"Apache-2.0", "MPL-2.0"})
        keep |= entry in {"release/previews/" + file for file in
                          ("phone.png", "tv.png", "channels.png", "extensions.png")}
        if not keep:
            continue
        path = ROOT / entry
        if not path.exists():
            continue
        require(path.resolve() == path and path.is_file(), f"Unexpected source path {entry}")
        included.append(entry)
    require(roots.issubset(included) and "app/src/main/AndroidManifest.xml" in included, "Incomplete source tree")
    with zipfile.ZipFile(target, "w") as archive:
        for entry in sorted(included):
            data = (ROOT / entry).read_bytes()
            for label in ("PRIVATE KEY", "RSA PRIVATE KEY", "EC PRIVATE KEY", "OPENSSH PRIVATE KEY"):
                require(f"-----BEGIN {label}-----".encode() not in data, f"Private material in {entry}")
            item = zipfile.ZipInfo(NAME + "/" + entry)
            item.external_attr = (0o100755 if entry == "gradlew" or entry.endswith(".sh") else 0o100644) << 16
            archive.writestr(item, data, compress_type=zipfile.ZIP_DEFLATED)


def package():
    shutil.copyfile(ROOT / "app/build/outputs/apk/pilot/app-pilot.apk", APK)
    verify()
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=OUT.parent) as tmp:
        stage = Path(tmp)
        shutil.copyfile(APK, stage / APK.name)
        shutil.copyfile(ROOT / "provider-api/build/libs/provider-api.jar", stage / "AnaShot-provider-api-v2.jar")
        shutil.copyfile(ROOT / "release/NOTES.md", stage / "NOTES.md")
        sources(stage / (NAME + "-source.zip"))
        with zipfile.ZipFile(stage / "AnaShot-notices.zip", "w") as archive:
            for file in sorted((ROOT / "release").rglob("*")):
                if file.is_file() and file.name in ("Apache-2.0", "MPL-2.0",
                        "THIRD_PARTY_NOTICES.md", "pilot-dependencies.txt"):
                    archive.writestr(zipfile.ZipInfo(file.relative_to(ROOT / "release").as_posix()),
                                     file.read_bytes(), compress_type=zipfile.ZIP_DEFLATED)
        checks = "".join(f"{digest(file)}  {file.name}\n" for file in sorted(stage.iterdir()))
        (stage / "SHA256SUMS").write_text(checks)
        OUT.mkdir(exist_ok=True)
        for file in stage.iterdir():
            file.replace(OUT / file.name)
        print(OUT)
        print(checks)


if __name__ == "__main__":
    package()
