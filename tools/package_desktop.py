"""Sign and package AnaShot Desktop Windows EXE + <1 MB delta patch ZIP (desktop-update.json)."""
import argparse
import base64
import hashlib
import json
from pathlib import Path
import subprocess
import time
import zipfile

VERSION_NAME = "0.7.0"
VERSION_CODE = 21
RUNTIME_VERSION = 1
TAG = f"v{VERSION_NAME}-desktop"
NOTES_EN = (
    "Redesigned Stadium Broadcast UI with Yesterday/Today/Tomorrow match windows, Sofascore Explore hub "
    "(search & inspect Clubs, Players with 6-axis attribute radar & career stats, and Championships with standings & past champions), "
    "and zero-lag Drama Live multi-category channel browsing."
)
NOTES_AR = (
    "تصميم جديد مع تصفح مباريات أمس واليوم وغداً، وإضافة قسم استكشف عبر Sofascore "
    "(البحث عن الأندية واللاعبين مع رادار القدرات وإحصائيات المسيرة، والبطولات والترتيب وسجل الأبطال)، "
    "وتصفح جميع فئات قنوات Drama Live والبحث بسرعة فائقة بدون تهنيج."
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
    parser.add_argument("--reuse-base-exe", action="store_true",
                        help="Reuse the verified base runtime EXE metadata from release/desktop-update.json for delta patch releases")
    args = parser.parse_args()

    root = Path(__file__).resolve().parents[1]
    exe = root / f"desktop/build/compose/binaries/main/exe/AnaShot-{VERSION_NAME}.exe"

    out_dir = root / "build" / "releases" / TAG
    out_dir.mkdir(parents=True, exist_ok=True)

    patch_name = f"AnaShot-{VERSION_NAME}-patch.zip"
    patch_zip = out_dir / patch_name
    patch_sha, patch_size = build_patch_zip(root, patch_zip)

    if exe.is_file():
        data = exe.read_bytes()
        sha = hashlib.sha256(data).hexdigest()
        exe_size = len(data)
        exe_url = f"https://github.com/Bmak7/AnaShot/releases/download/{TAG}/{exe.name}"
        sums_text = f"{sha}  {exe.name}\n{patch_sha}  {patch_name}\n"
    elif args.reuse_base_exe:
        prev_env = json.loads((root / "release" / "desktop-update.json").read_text(encoding="utf-8"))
        prev_payload = json.loads(base64.b64decode(prev_env["payload"]).decode("utf-8"))
        if prev_payload.get("runtimeVersion", 1) != RUNTIME_VERSION:
            raise SystemExit("Cannot reuse base EXE across different runtimeVersion!")
        exe_url = prev_payload["exeUrl"]
        sha = prev_payload["sha256"]
        exe_size = int(prev_payload["sizeBytes"])
        sums_text = f"{patch_sha}  {patch_name}\n"
    else:
        raise SystemExit(f"Missing installer: {exe}")

    payload_obj = {
        "schema": 1,
        "versionCode": VERSION_CODE,
        "versionName": VERSION_NAME,
        "runtimeVersion": RUNTIME_VERSION,
        "exeUrl": exe_url,
        "sha256": sha,
        "sizeBytes": exe_size,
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
    (out_dir / "SHA256SUMS").write_text(sums_text, encoding="utf-8")
    (root / "release" / "desktop-update.json").write_bytes(envelope)

    print(f"Base EXE: {exe_url} ({exe_size/1048576:.1f} MB) sha256={sha}")
    print(f"Patch  {TAG}: {patch_name} ({patch_size/1024:.1f} KB) sha256={patch_sha}")
    print(f"Wrote {out_dir / 'desktop-update.json'} and release/desktop-update.json")


if __name__ == "__main__":
    main()
