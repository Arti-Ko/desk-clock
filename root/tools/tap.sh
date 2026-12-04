#!/usr/bin/env bash
# tap.sh "текст" — находит на экране телефона элемент с таким текстом (или подписью) и нажимает его.
# tap.sh --list — печатает все тексты на экране.
set -euo pipefail
XML="${TMPDIR:-/tmp}/deskclock-ui.xml"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb pull /sdcard/ui.xml "$XML" >/dev/null 2>&1
/usr/bin/python3 -I - "$XML" "${1:-}" <<'PY'
import re, subprocess, sys
import xml.etree.ElementTree as ET
path, wanted = sys.argv[1], sys.argv[2]
nodes = ET.parse(path).getroot().iter("node")
if wanted == "--list":
    for n in nodes:
        label = n.get("text") or n.get("content-desc")
        if label:
            print(label, n.get("bounds"))
    sys.exit(0)
for n in nodes:
    label = (n.get("text") or n.get("content-desc") or "").strip()
    if label.lower() == wanted.lower():
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
        subprocess.run(["adb", "shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2)], check=True)
        print("нажал:", label)
        sys.exit(0)
print("не нашёл:", wanted)
sys.exit(1)
PY
