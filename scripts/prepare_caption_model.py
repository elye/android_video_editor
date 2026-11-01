"""Prepare pinned English speech assets at build time; the Android app never downloads a model."""
from pathlib import Path, PurePosixPath
import hashlib
import json
import shutil
import stat
import sys
import urllib.request
import zipfile

MODEL_ID = "vosk-model-small-en-us-0.15"
URL = f"https://alphacephei.com/vosk/models/{MODEL_ID}.zip"
SHA256 = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"
MAX_BYTES = 100_000_000
REQUIRED = {"am/final.mdl", "conf/model.conf", "conf/mfcc.conf", "graph/HCLr.fst", "graph/Gr.fst"}


def digest(path):
    h = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(256 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def extract(archive, destination):
    entries = []
    with zipfile.ZipFile(archive) as source:
        infos = source.infolist()
        if len(infos) > 200 or sum(i.file_size for i in infos) > MAX_BYTES:
            raise ValueError("Unexpected model archive size")
        seen = set()
        for info in infos:
            path = PurePosixPath(info.filename)
            if path.is_absolute() or ".." in path.parts or "\\" in info.filename or path.parts[0] != MODEL_ID:
                raise ValueError("Unsafe model archive path")
            if stat.S_ISLNK(info.external_attr >> 16):
                raise ValueError("Model archive must not contain symlinks")
            if info.is_dir():
                continue
            relative = PurePosixPath(*path.parts[1:]).as_posix()
            if relative in seen or relative in (".", "manifest.json"):
                raise ValueError("Duplicate or reserved model file")
            seen.add(relative)
            target = destination / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            with source.open(info) as src, target.open("wb") as dst:
                shutil.copyfileobj(src, dst)
            entries.append({"path": relative, "bytes": target.stat().st_size, "sha256": digest(target)})
    if not REQUIRED.issubset(seen):
        raise ValueError("Archive is missing speech weights or configuration")
    return entries


def main():
    root = Path(__file__).resolve().parents[1]
    cache = root / "app/build/caption-model-cache"
    output = root / "app/build/generated/captionAssets/caption-model"
    cache.mkdir(parents=True, exist_ok=True)
    archive = cache / f"{MODEL_ID}.zip"
    if not archive.exists():
        temporary = archive.with_suffix(".download")
        try:
            with urllib.request.urlopen(URL, timeout=90) as src, temporary.open("wb") as dst:
                count = 0
                while chunk := src.read(256 * 1024):
                    count += len(chunk)
                    if count > MAX_BYTES:
                        raise ValueError("Model download exceeds the size limit")
                    dst.write(chunk)
            if digest(temporary) != SHA256:
                raise ValueError("Model checksum mismatch; refusing to package it")
            temporary.replace(archive)
        finally:
            temporary.unlink(missing_ok=True)
    if digest(archive) != SHA256:
        raise ValueError(f"Invalid cached model archive: {archive}. Remove this cache file and rebuild.")
    staging = output.with_name("caption-model.staging")
    # These are generated directories owned solely by this build task.
    if staging.exists():
        shutil.rmtree(staging)
    staging.mkdir(parents=True)
    try:
        entries = extract(archive, staging)
        (staging / "manifest.json").write_text(json.dumps({
            "id": MODEL_ID, "archiveSha256": SHA256, "language": "en-US", "license": "Apache-2.0", "files": entries,
        }, indent=2))
        if output.exists():
            shutil.rmtree(output)
        staging.replace(output)
    finally:
        if staging.exists():
            shutil.rmtree(staging)
    print(f"Prepared offline English model: {len(entries)} files, {sum(e['bytes'] for e in entries):,} bytes")


if __name__ == "__main__":
    main()
