"""Lists icons and strings neither app uses, and fails if there are any."""

import csv
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
files = [
    f
    for pattern in ("*.kt", "*.xml")
    for f in (ROOT / "android").rglob(pattern)
    if "build" not in f.parts and "generated" not in f.parts
]
source = "\n".join(f.read_text(encoding="utf-8") for f in files)
used = set(re.findall(r"(?:R\.(?:drawable|string|plurals)\.|@(?:drawable|string)/)(\w+)", source))
swift = [f for f in (ROOT / "ios").rglob("*.swift") if "Generated" not in f.parts]
members = re.findall(r"\bL10n\.(\w+)", "\n".join(f.read_text(encoding="utf-8") for f in swift))
# L10n.navHome is the string nav_home.
used |= {re.sub(r"([A-Z])", lambda m: "_" + m[1].lower(), name) for name in members}

icons = {f.stem for f in (ROOT / "android/core/designsystem/src/main/res/drawable").glob("*.xml")}
with (ROOT / "shared/localization/strings.csv").open(encoding="utf-8", newline="") as table:
    strings = {row["key"] for row in csv.DictReader(table)}
unused = sorted((icons | strings) - used)
if unused:
    sys.exit("unused: " + ", ".join(unused))
print(f"{len(icons)} icons and {len(strings)} strings, all in use")
