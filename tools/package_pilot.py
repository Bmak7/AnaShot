"""Assemble a local, verified Android pilot distribution without publishing it."""
import argparse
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
VERSION_CODE = 23
VERSION_NAME = "0.8.0"
TAG = f"{VERSION_NAME}-pilot"
RELEASE_TAG = f"v{TAG}"
NAME = "AnaShot-" + TAG
APK = BUILD / (NAME + ".apk")
OUT = BUILD / "releases" / TAG
CERT = "e049f05a3e8edb0769fa4b4ff4043b0b64197dd850f75d9e81259cbad3fcbbba"
NOTES_EN = (
    "Redesigned UI across Phone, Tablet & Android TV with Yesterday/Today/Tomorrow schedules and finished scores; "
    "adds Sofascore Explore hub (bilingual search & full profiles for Clubs, Players with 6-axis attribute radar & career stats, "
    "and Championships with standings, top players & historical champions); and eliminates Drama Live & search lag."
)
NOTES_AR = (
    "تصميم جديد متكامل للهاتف والأجهزة اللوحية وAndroid TV مع تصفح مباريات أمس واليوم وغداً والنتائج النهائية، "
    "وإضافة قسم استكشف عبر Sofascore (بحث شامل وملفات الأندية واللاعبين مع رادار القدرات وإحصائيات المسيرة والانتقالات، "
    "والبطولات والترتيب والهدافين وسجل الأبطال)، وتسريع كامل لقنوات Drama Live والبحث بدون أي تهنيج."
)


def tool_path(name: str) -> Path:
    if os.name == "nt":
        for ext in (".exe", ".bat", ".cmd"):
            candidate = TOOLS / (name + ext)
            if candidate.exists():
                return candidate
    return TOOLS / name


def run(*args):
    return subprocess.check_output([str(a) for a in args], text=True, cwd=ROOT)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(file):
    return hashlib.sha256(file.read_bytes()).hexdigest()


def verify():
    info = run(tool_path("aapt"), "dump", "badging", APK)
    for needle in (f"name='app.anashot.pilot' versionCode='{VERSION_CODE}' versionName='{VERSION_NAME}'",
                   "sdkVersion:'24'", "\nlaunchable-activity:", "\nleanback-launchable-activity:"):
        require(needle in info, f"Missing expected package metadata {needle}")
    require("application-debuggable" not in info, "Pilot must be non-debuggable")
    signature = run(tool_path("apksigner"), "verify", "--print-certs", "--verbose", APK)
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
        subprocess.run(["openssl", "dgst", "-sha256", "-verify", str(key), "-keyform", "DER",
                        "-signature", str(sig)], input=payload, check=True)
        dex = b"".join(archive.read(n) for n in archive.namelist() if n.endswith(".dex"))
        require(b"https://github.com/Bmak7/AnaShot-Releases/releases/latest/download/app-update.json" in dex
                and b"https://raw.githubusercontent.com/Bmak7/AnaShot-Releases/main/app-update.json" in dex,
                "Not a production pilot update channel")
        for item in json.loads(payload)["providers"]:
            jar = archive.read(f"assets/catalog/{item['id']}.jar")
            require(hashlib.sha256(jar).hexdigest() == item["sha256"], "Wrong bundled provider")
    if os.name != "nt" and shutil.which("bash"):
        run("bash", "tools/check_api.sh")
    require(CERT in (ROOT / "release/NOTES.md").read_text(), "Incorrect signing identity in release notes")


def sign_update_manifest(sign_key: Path, apk_file: Path, notes_en: str, notes_ar: str, *, legacy: bool = False) -> str:
    payload_obj = {
        "schema": 1,
        "channel": "pilot",
        "versionCode": VERSION_CODE,
        "versionName": VERSION_NAME,
        "tag": RELEASE_TAG,
        "minSdk": 24,
        "apkUrl": (
            f"https://github.com/Bmak7/AnaShot/releases/download/pilot-channel/{apk_file.name}"
            if legacy else
            f"https://github.com/Bmak7/AnaShot-Releases/releases/download/{RELEASE_TAG}/{apk_file.name}"
        ),
        "sha256": digest(apk_file),
        "sizeBytes": apk_file.stat().st_size,
        "notesEn": notes_en,
        "notesAr": notes_ar,
    }
    payload_bytes = json.dumps(payload_obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    with tempfile.TemporaryDirectory() as tmp:
        sig_path = Path(tmp) / "update.sig"
        key_der = Path(tmp) / "catalog.der"
        subprocess.run(
            ["openssl", "dgst", "-sha256", "-sign", str(sign_key), "-out", str(sig_path)],
            input=payload_bytes,
            check=True,
        )
        key_der.write_bytes(base64.b64decode((ROOT / "app/catalog.pub").read_text()))
        subprocess.run(
            ["openssl", "dgst", "-sha256", "-verify", str(key_der), "-keyform", "DER",
             "-signature", str(sig_path)],
            input=payload_bytes,
            check=True,
        )
        envelope = {
            "payload": base64.b64encode(payload_bytes).decode("ascii"),
            "signature": base64.b64encode(sig_path.read_bytes()).decode("ascii"),
        }
        return json.dumps(envelope, indent=2) + "\n"


def sources(target):
    roots = {".gitignore", "DESIGN.png", "PLAN.md", "README.md", "build.gradle.kts",
             "settings.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat"}
    modules = {"app", "core", "desktop", "provider-api", "fixtures"}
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
        keep |= component == "release" and (rel.suffix in {".md", ".txt", ".json"} or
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


def package(sign_key: Path | None = None):
    BUILD.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(ROOT / "app/build/outputs/apk/pilot/app-pilot.apk", APK)
    verify()
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=OUT.parent) as tmp:
        stage = Path(tmp)
        shutil.copyfile(APK, stage / APK.name)
        # Downloader codes point at releases/latest/download/AnaShot.apk across versions.
        shutil.copyfile(APK, stage / "AnaShot.apk")
        shutil.copyfile(ROOT / "provider-api/build/libs/provider-api.jar", stage / "AnaShot-provider-api-v2.jar")
        shutil.copyfile(ROOT / "release/NOTES.md", stage / "NOTES.md")
        if sign_key is not None:
            manifest_text = sign_update_manifest(sign_key, APK, NOTES_EN, NOTES_AR)
            (stage / "app-update.json").write_text(manifest_text, encoding="utf-8")
            # Pre-0.7 clients only allow APK URLs in the original repository.
            legacy = sign_update_manifest(sign_key, APK, NOTES_EN, NOTES_AR, legacy=True)
            (ROOT / "release/pilot-update.json").write_text(legacy, encoding="utf-8")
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
    parser = argparse.ArgumentParser()
    parser.add_argument("--sign-key", type=Path, default=None, help="RSA private key PEM to sign app-update.json")
    args = parser.parse_args()
    package(args.sign_key)
