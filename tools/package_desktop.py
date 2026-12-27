"""Sign and package AnaShot Desktop Windows EXE update metadata (desktop-update.json)."""
import argparse
import base64
import hashlib
import json
from pathlib import Path
import subprocess
import time

VERSION_NAME = "0.6.14"
VERSION_CODE = 18
TAG = f"v{VERSION_NAME}-desktop"
NOTES_EN = (
    "In-app installer upgrades now remember your custom install drive/folder (INSTALLDIR) instead of resetting to C:\\Program Files\\AnaShot."
)
NOTES_AR = (
    "تحديث التطبيق يحفظ الآن مجلد وقرص التثبيت المخصص تلقائياً بدلاً من إعادته إلى C:\\Program Files\\AnaShot."
)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sign-key", type=Path, required=True)
    args = parser.parse_args()

    root = Path(__file__).resolve().parents[1]
    exe = root / f"desktop/build/compose/binaries/main/exe/AnaShot-{VERSION_NAME}.exe"
    if not exe.is_file():
        raise SystemExit(f"Missing installer: {exe}")

    data = exe.read_bytes()
    sha = hashlib.sha256(data).hexdigest()
    payload_obj = {
        "schema": 1,
        "versionCode": VERSION_CODE,
        "versionName": VERSION_NAME,
        "exeUrl": f"https://github.com/Bmak7/AnaShot/releases/download/{TAG}/{exe.name}",
        "sha256": sha,
        "sizeBytes": len(data),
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

    out_dir = root / "build" / "releases" / TAG
    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / "desktop-update.json").write_bytes(envelope)
    (out_dir / "SHA256SUMS").write_text(f"{sha}  {exe.name}\n", encoding="utf-8")
    (root / "release" / "desktop-update.json").write_bytes(envelope)

    print(f"Signed {TAG}: {exe.name} ({len(data)/1048576:.1f} MB) sha256={sha}")
    print(f"Wrote {out_dir / 'desktop-update.json'} and release/desktop-update.json")


if __name__ == "__main__":
    main()
