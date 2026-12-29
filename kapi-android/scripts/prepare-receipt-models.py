#!/usr/bin/env python3
"""Prepare pinned PP-OCRv6 assets from ModelScope or an existing release APK."""
import argparse
import hashlib
import os
from pathlib import Path
import tempfile
import urllib.request
import zipfile


ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"
BASE = "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/onnx/PP-OCRv6/rec/"
# Sizes bound each streamed download, including decompression from a local APK.
MODELS = {
    "tiny": (4489813, "e16e242de5937ad92609223f19bc2aff3727ee40b095f996907c24749bad251b"),
    "small": (21234383, "6f327246b50388f3c176ae304bd95767ea6dc0c9ae92153ef8cbe210b3c14884"),
    "medium": (76629984, "eef444829dbbe18d7fea59a3f6eb75647518d2b3a9568d27c92e42940204894b"),
}


class HttpsRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if not newurl.lower().startswith("https://"):
            raise ValueError("Model redirects must use HTTPS")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def verify(source, size, digest, output=None):
    sha = hashlib.sha256()
    remaining = size
    while True:
        chunk = source.read(min(remaining + 1, 1024 * 1024))
        if not chunk:
            break
        remaining -= len(chunk)
        if remaining < 0:
            raise ValueError("Model exceeds expected size")
        sha.update(chunk)
        if output is not None:
            output.write(chunk)
    if remaining or sha.hexdigest() != digest:
        raise ValueError("Model length or SHA-256 mismatch")


def prepare(target, size, digest, archive, check):
    if check:
        with (archive.open("assets/" + target.name) if archive else target.open("rb")) as source:
            verify(source, size, digest)
        return
    if target.is_file():
        try:
            with target.open("rb") as source:
                verify(source, size, digest)
            return
        except ValueError:
            pass  # Keep the old file until the replacement has been verified.
    with (archive.open("assets/" + target.name) if archive else
          urllib.request.build_opener(HttpsRedirect).open(BASE + target.name, timeout=90)) as source:
        out = tempfile.NamedTemporaryFile(dir=target.parent, prefix=".receipt-", suffix=".part", delete=False)
        try:
            with out:
                verify(source, size, digest, out)
            os.replace(out.name, target)
        finally:
            Path(out.name).unlink(missing_ok=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, help="Read the three models from this APK offline")
    parser.add_argument("--check", action="store_true", help="Verify APK or installed assets without writing or downloading")
    args = parser.parse_args()
    try:
        archive = zipfile.ZipFile(args.apk) if args.apk else None
        try:
            for name, (size, digest) in MODELS.items():
                target = ASSETS / ("PP-OCRv6_rec_" + name + ".onnx")
                print("Checking", target.name, flush=True)
                prepare(target, size, digest, archive, args.check)
        finally:
            if archive:
                archive.close()
    except (OSError, KeyError, ValueError, zipfile.BadZipFile) as error:
        parser.exit(1, "OCR model preparation failed: %s\n" % error)
    print("All three model hashes verified.")


if __name__ == "__main__":
    main()
