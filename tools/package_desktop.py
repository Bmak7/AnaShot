"""Sign and package AnaShot Desktop Windows EXE + <1 MB delta patch ZIP (desktop-update.json)."""
import argparse
import base64
import hashlib
import json
from pathlib import Path
import subprocess
import time
import zipfile

VERSION_NAME = "0.6.15"
VERSION_CODE = 19
RUNTIME_VERSION = 1
TAG = f"v{VERSION_NAME}-desktop"
NOTES_EN = (
    "Adds <1 MB delta patching (PatchBootstrap): future app updates download only ~935 KB "
    "instead of the 105 MB installer, with zero UAC prompt and instant restart while staying in your install folder."
)
NOTES_AR = (
    "إضافة التحديث السريع بأقل من 1 ميجابايت: التحديثات القادمة ستحمّل ~935 كيلوبايت فقط "
    "بدلاً من 105 ميجابايت مع إعادة تشغيل فورية وبدون نافذة التثبيت."
)


def build_patch_zip(root: Path, out_zip: Path) -> tuple[str, int]:
    jars = {
        "desktop.jar": root / "desktop/build/libs/desktop.jar",
        "core.jar": root / "core/build/libs/core.jar",
        "provider-api.jar": root / "provider-api/build/libs/provider-api.jar",
    }
    for name, path in jars.items():
        if not path.is_file():
            raise SystemExit(f"Missing JAR for patch archive: {path}")

    out_zip.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out_zip, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for name, path in jars.items():
            info = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.create_system = 3
            zf.writestr(info, path.read_bytes())

    patch_bytes = out_zip.read_bytes()
    return hashlib.sha256(patch_bytes).hexdigest(), len(patch_bytes)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sign-key", type=Path, required=True)
    args = parser.parse_args()

    root = Path(__file__).resolve().parents[1]
    exe = root / f"desktop/build/compose/binaries/main/exe/AnaShot-{VERSION_NAME}.exe"
    if not exe.is_file():
        raise SystemExit(f"Missing installer: {exe}")

    out_dir = root / "build" / "releases" / TAG
    out_dir.mkdir(parents=True, exist_ok=True)

    patch_name = f"AnaShot-{VERSION_NAME}-patch.zip"
    patch_zip = out_dir / patch_name
    patch_sha, patch_size = build_patch_zip(root, patch_zip)

    data = exe.read_bytes()
    sha = hashlib.sha256(data).hexdigest()
    payload_obj = {
        "schema": 1,
        "versionCode": VERSION_CODE,
        "versionName": VERSION_NAME,
        "runtimeVersion": RUNTIME_VERSION,
        "exeUrl": f"https://github.com/Bmak7/AnaShot/releases/download/{TAG}/{exe.name}",
        "sha256": sha,
        "sizeBytes": len(data),
        "patchUrl": f"https://github.com/Bmak7/AnaShot/releases/download/{TAG}/{patch_name}",
        "patchSha256": patch_sha,
        "patchSizeBytes": patch_size,
        "expiresUtc": int(time.time() * 1000) + 180 * 86400 * 1000,
        "notesEn": NOTES_EN,
        "notesAr": NOTES_AR,
    }
    payload_bytes = json.dumps(payload_obj, indent=2, ensure_ascii=False).encode("utf-8")

    # Verify signing key matches app/catalog.pub
    pub_der = subprocess.check_output(["openssl", "pkey", "-in", str(args.sign_key), "-pubout", "-outform", "DER"])
    expected_pub = base64.b64decode((root / "app/catalog.pub").read_text().strip())
    if pub_der != expected_pub:
        raise SystemExit("Signing key does not match app/catalog.pub!")

    sig = subprocess.check_output(["openssl", "dgst", "-sha256", "-sign", str(args.sign_key)], input=payload_bytes)
    envelope = json.dumps({
        "payload": base64.b64encode(payload_bytes).decode("ascii"),
        "signature": base64.b64encode(sig).decode("ascii"),
    }, indent=2).encode("utf-8")

    (out_dir / "desktop-update.json").write_bytes(envelope)
    (out_dir / "SHA256SUMS").write_text(
        f"{sha}  {exe.name}\n{patch_sha}  {patch_name}\n",
        encoding="utf-8",
    )
    (root / "release" / "desktop-update.json").write_bytes(envelope)

    print(f"Signed {TAG}: {exe.name} ({len(data)/1048576:.1f} MB) sha256={sha}")
    print(f"Patch  {TAG}: {patch_name} ({patch_size/1024:.1f} KB) sha256={patch_sha}")
    print(f"Wrote {out_dir / 'desktop-update.json'} and release/desktop-update.json")


if __name__ == "__main__":
    main()
