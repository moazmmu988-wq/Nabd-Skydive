"""Tap the centre of the one view with this resource-id, on a disposable emulator.

    python3 .github/tap.py intro_skip

Reads a UI dump, finds the node whose resource-id ends with the argument, and taps it. Prints
where it tapped, or exits non-zero when the view is not on screen yet.
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

BOUNDS = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


def shell(*args, timeout=25):
    return subprocess.check_output(["adb", "-e", "shell", *args], timeout=timeout, text=True).strip()


def tree():
    for _ in range(12):
        try:
            xml = shell("uiautomator dump /sdcard/tap.xml >/dev/null 2>&1 && cat /sdcard/tap.xml")
            return ET.fromstring(xml)
        except (subprocess.SubprocessError, ET.ParseError):
            time.sleep(1)
    raise SystemExit("no UI dump")


def centre(root, name):
    for node in root.iter("node"):
        if node.get("resource-id", "").endswith("/" + name) or node.get("resource-id") == name:
            match = BOUNDS.fullmatch(node.get("bounds", ""))
            if not match:
                continue
            left, top, right, bottom = map(int, match.groups())
            if left < right and top < bottom:
                return (left + right) // 2, (top + bottom) // 2
    return None


def main():
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    name = sys.argv[1]
    point = None
    for _ in range(8):
        point = centre(tree(), name)
        if point:
            break
        time.sleep(1)
    if not point:
        raise SystemExit("not on screen: " + name)
    shell("input", "tap", str(point[0]), str(point[1]))
    print("tapped", name, "at", point[0], point[1])


if __name__ == "__main__":
    main()
