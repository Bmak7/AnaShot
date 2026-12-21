"""Compile and verify the release variant using disposable keys. Never publish this build."""
import base64
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
TOOLS = Path(os.environ["ANDROID_HOME"]) / "build-tools/35.0.0"
CATALOG = b"https://github.com/Bmak7/AnaShot-Providers/releases/latest/download/providers.json"


def run(*args, **kwargs):
    return subprocess.run(args, check=True, cwd=ROOT, **kwargs)


def exercise(folder):
    key = folder / "catalog.pem"
    run("openssl", "genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:3072",
        "-out", key, stderr=subprocess.DEVNULL)
    der = run("openssl", "pkey", "-in", key, "-pubout", "-outform", "DER", capture_output=True).stdout
    public = base64.b64encode(der)
    run("./gradlew", ":app:assembleRelease", "-PcatalogPublicKey=" + public.decode())
    env = dict(os.environ, REHEARSAL_PASSWORD=secrets.token_hex(24))
    store = folder / "rehearsal.p12"
    run("keytool", "-genkeypair", "-alias", "rehearsal", "-dname", "CN=AnaShot Temporary Build Test",
        "-storepass:env", "REHEARSAL_PASSWORD", "-keystore", store, "-keyalg", "RSA", "-keysize", "3072",
        "-validity", "2", env=env)
    aligned = folder / "aligned.apk"
    apk = folder / "probe.apk"
    run(TOOLS / "zipalign", "-p", "4", "app/build/outputs/apk/release/app-release-unsigned.apk", aligned)
    run(TOOLS / "apksigner", "sign", "--ks", store, "--ks-key-alias", "rehearsal", "--ks-pass",
        "env:REHEARSAL_PASSWORD", "--out", apk, aligned, env=env)
    run(TOOLS / "apksigner", "verify", "--verbose", apk)
    info = run(TOOLS / "aapt", "dump", "badging", apk, capture_output=True).stdout
    if b"package: name='app.anashot'" not in info or b"application-debuggable" in info:
        raise ValueError("Unexpected package metadata")
    with zipfile.ZipFile(apk) as archive:
        if any(i.startswith("assets/match/") or "pilot_network" in i for i in archive.namelist()):
            raise ValueError("Unexpected pilot resources")
        dex = b"".join(archive.read(i) for i in archive.namelist() if i.endswith(".dex"))
        if public not in dex or CATALOG not in dex:
            raise ValueError("Missing catalog URL or verification key")
    print("PASS release build and test signing. No pilot footage or pilot network configuration.")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as path:
        exercise(Path(path))
