"""Fetches the Material Symbols (Rounded, 24 dp) the Android app uses.

    python scripts/fetch-icons.py

Source: https://github.com/google/material-design-icons, Apache License 2.0.
`ic_earth` and `ic_route` come from Lucide, like the desktop app's, and are kept by
hand. A trailing `*` also fetches the filled form, used for selected states.
"""

import concurrent.futures
import pathlib
import re
import sys
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "android/core/designsystem/src/main/res/drawable"
BASE = "https://raw.githubusercontent.com/google/material-design-icons/master/symbols/android"

ICONS = """
home* settings* star*
add apps arrow_back arrow_downward arrow_right_alt arrow_upward article autorenew block bolt cable
category check check_circle chevron_right close cloud_download content_copy content_paste
data_usage delete devices dns download drag_handle edit error expand_more
filter_list flag folder_open info label lan language license link lock
more_vert numbers open_in_new palette qr_code_2 qr_code_scanner
refresh regular_expression rule schedule search select_all
settings_backup_restore share shield sort speed stacks stop swap_vert system_update text_fields touch_app
troubleshoot tune upload visibility_off vpn_key
""".split()


def fetch(job):
    name, filled = job
    source = f"{name}_fill1_24px.xml" if filled else f"{name}_24px.xml"
    url = f"{BASE}/{name}/materialsymbolsrounded/{source}"
    text = urllib.request.urlopen(url, timeout=30).read().decode()
    # Compose tints icons itself; a theme attribute would need AppCompat.
    text = re.sub(r'\s*android:tint="[^"]*"', "", text)
    text = re.sub(r'android:fillColor="[^"]*"', 'android:fillColor="#FF000000"', text)
    if name in ("arrow_back", "arrow_right_alt", "article", "chevron_right", "open_in_new", "sort"):
        if "autoMirrored" not in text:
            text = text.replace("<vector ", '<vector android:autoMirrored="true" ', 1)
    target = OUT / f"ic_{name}{'_filled' if filled else ''}.xml"
    target.write_text(text.strip() + "\n", encoding="utf-8", newline="\n")
    return target.name


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    jobs = []
    for icon in ICONS:
        name = icon.rstrip("*")
        jobs.append((name, False))
        if icon.endswith("*"):
            jobs.append((name, True))
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        results = {pool.submit(fetch, job): job for job in jobs}
        failed = [f"{results[f]}: {f.exception()}" for f in results if f.exception()]
    print(f"{len(jobs) - len(failed)} icons -> {OUT.relative_to(ROOT)}")
    if failed:
        sys.exit("\n".join(failed))


if __name__ == "__main__":
    main()
