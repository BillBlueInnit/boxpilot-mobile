"""Writes shared/licenses/licenses.json, the list behind "Open-source licenses".

    python scripts/gen-licenses.py

Everything is read from what the app is built from: the Rust dependency graph,
the module list inside libbox.aar and Gradle's runtime classpath. Run it after a
dependency changed. It needs cargo, go, the built libbox.aar and a Gradle cache
that has built the app.
"""

import json
import os
import re
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "shared/licenses/licenses.json"
APACHE = "Apache-2.0"
LICENSE_FILE = re.compile(r"^(licen[cs]e|copying|copyright|unlicense)", re.I)


def run(*command, cwd=ROOT):
    return subprocess.run(command, cwd=cwd, check=True, capture_output=True, encoding="utf8").stdout


def texts_in(folder):
    """The licence files of a package, as one text."""
    if not folder.is_dir():
        return ""
    files = sorted(p for p in folder.iterdir() if p.is_file() and LICENSE_FILE.match(p.name))
    # Under "MIT OR Apache-2.0" the shorter MIT text is the one used.
    mit = [p for p in files if "mit" in p.name.lower()]
    return "\n\n".join(p.read_text("utf8", errors="replace").strip() for p in (mit or files)[:3])


def identify(text):
    words = " ".join(text.split())
    for name, mark in (
        (APACHE, "Apache License"),
        ("MPL-2.0", "Mozilla Public License"),
        ("GPL-3.0-or-later", "GNU General Public License"),
        ("GPL-3.0-or-later", "GNU GENERAL PUBLIC LICENSE"),
        ("BSD-3-Clause", "Neither the name"),
        ("BSD-3-Clause", "names of its contributors"),
        ("BSD-2-Clause", "Redistribution and use in source and binary forms"),
        ("ISC", "Permission to use, copy, modify, and/or distribute"),
        ("ISC", "Permission to use, copy, modify, and distribute"),
        ("MIT", "Permission is hereby granted, free of charge"),
        ("CC0-1.0", "CC0 1.0 Universal"),
        ("Unlicense", "This is free and unencumbered software"),
    ):
        if mark in words:
            return name
    return ""


def rust():
    meta = json.loads(run("cargo", "metadata", "--format-version", "1", "--filter-platform", "aarch64-linux-android", cwd=ROOT / "rust"))
    packages = {p["id"]: p for p in meta["packages"]}
    nodes = {n["id"]: n for n in meta["resolve"]["nodes"]}
    seen, queue = set(), [meta["resolve"]["root"]]
    while queue:
        node = queue.pop()
        if node in seen:
            continue
        seen.add(node)
        # Only what ends up in the library: no build scripts, no tests.
        queue += [d["pkg"] for d in nodes[node]["deps"] if any(k["kind"] is None for k in d["dep_kinds"])]
    for key in seen - {meta["resolve"]["root"]}:
        package = packages[key]
        folder = Path(package["manifest_path"]).parent
        text = texts_in(folder)
        if not text and package["name"] == "boxpilot-core":
            text = texts_in(folder.parent.parent)
        yield {
            "name": package["name"],
            "version": package["version"],
            "license": package["license"] or identify(text),
            "url": package["repository"] or f"https://crates.io/crates/{package['name']}",
            "text": text,
        }


def go():
    with zipfile.ZipFile(ROOT / "android/core/libbox/libbox.aar") as aar:
        library = aar.read("jni/arm64-v8a/libbox.so")
    modules = re.findall(rb"\ndep\t([^\t\n]+)\t([^\t\n]+)[^\n]*(?:\n=>\t([^\t\n]+)\t([^\t\n]+))?", library)
    assert modules, "libbox carries no module list"
    version = re.search(r'SING_BOX_VERSION:-([^}]+)', (ROOT / "scripts/build-libbox.sh").read_text("utf8")).group(1)
    wanted = {("github.com/sagernet/sing-box", version)}
    for path, number, new_path, new_number in modules:
        wanted.add(((new_path or path).decode(), (new_number or number).decode()))
    # Built from a checkout, so listed without a version.
    wanted = {(p, v) for p, v in wanted if v != "(devel)"}
    with tempfile.TemporaryDirectory() as scratch:
        Path(scratch, "go.mod").write_text("module licenses\n", "utf8")
        found = run("go", "mod", "download", "-json", *(f"{p}@{v}" for p, v in sorted(wanted)), cwd=scratch)
    decoder, position = json.JSONDecoder(), 0
    while position < len(found.rstrip()):
        module, position = decoder.raw_decode(found, position)
        position += len(found[position:]) - len(found[position:].lstrip())
        text = texts_in(Path(module["Dir"]))
        yield {
            "name": module["Path"],
            "version": module["Version"],
            "license": "GPL-3.0-or-later" if module["Path"].endswith("/sing-box") else identify(text),
            "url": f"https://pkg.go.dev/{module['Path']}@{module['Version']}",
            "text": text,
        }


def pom(cache, group, name, version):
    """The project description: from Gradle's cache, else from the repositories."""
    if file := next((cache / group / name / version).glob("*/*.pom"), None):
        return ET.parse(file).getroot()
    path = f"{group.replace('.', '/')}/{name}/{version}/{name}-{version}.pom"
    for repository in ("https://dl.google.com/dl/android/maven2", "https://repo1.maven.org/maven2"):
        for attempt in range(4):
            try:
                with urllib.request.urlopen(f"{repository}/{path}", timeout=30) as answer:
                    return ET.fromstring(answer.read())
            except urllib.error.HTTPError:
                break
            except OSError:
                if attempt == 3:
                    raise
    return None


def android():
    gradle = ROOT / "android" / ("gradlew.bat" if os.name == "nt" else "gradlew")
    tree = run(str(gradle), "-q", ":app:dependencies", "--configuration", "releaseRuntimeClasspath", cwd=ROOT / "android")
    found = set()
    for group, name, version in re.findall(r"--- ([\w.\-]+):([\w.\-]+)[: ](?:.*-> )?(?:\{strictly )?([\w.\-]+)", tree):
        found.add((group, name, version))
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1"
    names = {(group, name) for group, name, _ in found}
    for group, name, version in found:
        # Version lists, and the platform halves of a library already listed.
        if name.endswith("-bom") or (group, re.sub("-(android|jvm)$", "", name)) in names - {(group, name)}:
            continue
        project, license_name, url = pom(cache, group, name, version), "", ""
        while project is not None and not license_name:
            offered = [n.text or "" for n in project.findall("{*}licenses/{*}license/{*}name")]
            # Several licences are a choice, as with JNA.
            license_name = next((n for n in offered if "apache" in n.lower()), offered[0] if offered else "")
            url = url or project.findtext("{*}url", "")
            parent = project.find("{*}parent")
            project = None if parent is None else pom(cache, *(parent.findtext("{*}" + k, "") for k in ("groupId", "artifactId", "version")))
        if "apache" in license_name.lower():
            license_name = APACHE
        yield {"name": f"{group}:{name}", "version": version, "license": license_name, "url": url, "only": "android", "text": ""}


ICONS = [
    {"name": "Material Symbols", "version": "", "license": APACHE, "url": "https://github.com/google/material-design-icons", "only": "android", "text": ""},
    {"name": "Lucide", "version": "", "license": "ISC", "url": "https://lucide.dev/license", "text": """ISC License

Copyright (c) for portions of Lucide are held by Cole Bemis 2013-2026 as part of Feather (MIT). All other copyright (c) for Lucide are held by Lucide Contributors 2026.

Permission to use, copy, modify, and/or distribute this software for any purpose with or without fee is hereby granted, provided that the above copyright notice and this permission notice appear in all copies.

THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE."""},
]


def main():
    items = [*rust(), *go(), *android(), *ICONS]
    # These two name no author, so packages that leave them out share one copy.
    common = {
        name: next(i["text"] for i in items if identify(i["text"]) == name and len(i["text"]) > 9000)
        for name in (APACHE, "MPL-2.0")
    }
    # Some packages only point to the GPL; it has to come along in full.
    gpl = (ROOT / "LICENSES/GPL-3.0.txt").read_text("utf8").strip()
    texts, index, components, unknown = [], {}, [], []
    # libbox decides the terms of the binaries, so it comes first.
    for item in sorted(items, key=lambda i: (not i["name"].endswith("/sing-box"), i["name"].lower())):
        text = item.pop("text") or next((t for name, t in common.items() if name in item["license"]), "")
        if item["license"].startswith("GPL-3") and len(text) < 30_000:
            text += "\n\n" + gpl
        if not item["license"]:
            unknown.append(item["name"])
        if text:
            if text not in index:
                index[text] = len(texts)
                texts.append(text)
            item["text"] = index[text]
        components.append({k: v for k, v in item.items() if v != ""})
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps({"components": components, "texts": texts}, ensure_ascii=False, indent=1) + "\n", "utf8", newline="\n")
    print(f"{len(components)} components, {len(texts)} texts, {OUT.stat().st_size // 1024} KB")
    if unknown:
        sys.exit("no licence found for: " + ", ".join(unknown))


if __name__ == "__main__":
    main()
