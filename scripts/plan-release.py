"""Plan an immutable beta release from Gradle's declared version; never overwrite an existing release."""
import json
import os
import re
import sys
from pathlib import Path

gradle = Path("app/build.gradle.kts").read_text()
version = re.search(r'^\s*versionName\s*=\s*"([0-9]+\.[0-9]+\.[0-9]+)"\s*$', gradle, re.M)
code = re.search(r'^\s*versionCode\s*=\s*([0-9]+)\s*$', gradle, re.M)
if not version or not code:
    raise SystemExit("Missing numeric versionName or versionCode")
version = version.group(1)
code = int(code.group(1))
if code < 1:
    raise SystemExit("Invalid versionCode")
tag = f"v{version}-beta"
current = tuple(map(int, version.split(".")))
releases = [r for page in json.loads(Path(sys.argv[1]).read_text()) for r in page]
publish = True
for release in releases:
    name = release.get("tag_name", "")
    match = re.fullmatch(r"v?(\d+)\.(\d+)\.(\d+)(?:-.*)?", name)
    if not match:
        continue
    previous = tuple(map(int, match.groups()))
    if previous >= current:
        publish = False
        print(f"Skipping: existing release {name} is the same version or newer.")
    marker = re.search(r"<!-- GCamLogger versionCode: (\d+) -->", release.get("body") or "")
    if previous < current and marker and code <= int(marker.group(1)):
        raise SystemExit("Increase versionCode before releasing a newer version")
with open(os.environ["GITHUB_OUTPUT"], "a") as out:
    print(f"publish={str(publish).lower()}\nversion={version}\ncode={code}\ntag={tag}", file=out)
print(f"Release plan: {tag}, versionCode={code}, publish={publish}")
