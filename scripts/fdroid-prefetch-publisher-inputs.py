"""Seed the normal Guard build with publisher files verified against its source pins."""

import hashlib
import json
from pathlib import Path
import runpy
import subprocess
import tempfile


INPUTS = {
    "graphics": {
        "sourceArchive": "graphics-path-1.0.1-native.tar",
        "originalAar": "graphics-path-1.0.1.aar",
        "originalSourceJar": "graphics-path-1.0.1-sources.jar",
        "sourceLicense": "graphics-source-LICENSE.base64",
    },
    "sodium": {
        "sourceArchive": "libsodium-1.0.20.tar.gz",
        "originalAar": "lazysodium-android-5.2.0.aar",
    },
}
MAX_BYTES = 16 * 1024 * 1024


def main():
    pins = json.loads(Path("config/native/page-aligned-native.json").read_text())
    canonicalize = runpy.run_path(
        "scripts/prepare-page-aligned-native-inputs.py"
    )["canonical_graphics_source"]
    cache = Path("../foxhole-native-deps/page-publisher-cache")
    cache.mkdir(parents=True, exist_ok=True)

    for component, files in INPUTS.items():
        for key, name in files.items():
            item = pins[component][key]
            with tempfile.TemporaryDirectory(dir=cache) as directory:
                download = Path(directory) / "source"
                subprocess.run(
                    ["curl", "--fail", "--silent", "--show-error", "--proto", "=https",
                     "--retry", "3", "--retry-all-errors", "--retry-max-time", "150",
                     "--connect-timeout", "15", "--max-time", "90",
                     "--max-filesize", str(MAX_BYTES), "--output", download, "--", item["url"]],
                    check=True, timeout=240,
                )
                if not 0 < download.stat().st_size <= MAX_BYTES:
                    raise ValueError(f"Publisher input size differs: {name}")
                data = download.read_bytes()
                if component == "graphics" and key == "sourceArchive":
                    data = canonicalize(data, pins[component]["sourceFiles"])
                if hashlib.sha256(data).hexdigest() != item["sha256"]:
                    raise ValueError(f"Publisher input checksum differs: {name}")
                download.write_bytes(data)
                download.replace(cache / name)
            print(f"Verified publisher input: {name}", flush=True)


if __name__ == "__main__":
    main()
