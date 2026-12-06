"""Renders every card page in docs/brand to a WebP in docs/images.

Needs Chrome, Pillow and a RuneLite client jar in the Gradle cache (run any Gradle build once).
Usage: python docs/brand/render.py [page ...]   e.g. python docs/brand/render.py features
"""
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

from PIL import Image

BRAND = Path(__file__).resolve().parent
IMAGES = BRAND.parent / "images"
FONTS = BRAND / "fonts"
FONT_NAMES = ["runescape.ttf", "runescape_bold.ttf", "runescape_small.ttf"]
PAGES = ["features", "settings"]
EDGE_COLOUR = (107, 85, 39)
SCALE = 2
CHROME_CANDIDATES = [
    Path(r"C:\Program Files\Google\Chrome\Application\chrome.exe"),
    Path(r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"),
    Path(r"C:\Program Files\Microsoft\Edge\Application\msedge.exe"),
]


def main():
    chrome = find_chrome()
    extract_fonts()
    for page in sys.argv[1:] or PAGES:
        render(chrome, BRAND / f"{page}.html", IMAGES / f"{page}.webp")


def find_chrome():
    found = shutil.which("chrome") or shutil.which("google-chrome")
    if found:
        return found
    for candidate in CHROME_CANDIDATES:
        if candidate.exists():
            return str(candidate)
    sys.exit("Chrome or Edge not found")


def extract_fonts():
    if all((FONTS / name).exists() for name in FONT_NAMES):
        return
    jars = sorted(Path.home().glob(".gradle/caches/modules-2/files-2.1/net.runelite/client/*/*/client-*.jar"))
    jars = [jar for jar in jars if "sources" not in jar.name]
    if not jars:
        sys.exit("No RuneLite client jar in the Gradle cache: run ./gradlew build once")
    FONTS.mkdir(exist_ok=True)
    with zipfile.ZipFile(jars[-1]) as jar:
        for name in FONT_NAMES:
            (FONTS / name).write_bytes(jar.read(f"net/runelite/client/ui/{name}"))


def render(chrome, page, target):
    with tempfile.TemporaryDirectory() as profile:
        width, height = measure_size(chrome, page, profile)
        png = Path(profile) / "card.png"
        run_chrome(chrome, page, profile, f"--window-size={width},{height}", f"--screenshot={png}")
        save_webp(png, target)
    print(f"{target.relative_to(BRAND.parent.parent)}: {width * SCALE}x{height * SCALE}")


def save_webp(png, target):
    """Chrome leaves stray colours in the see-through corner pixels, which show as specks in viewers that
    scale without weighting by alpha. Every pixel that is not fully opaque takes the card's edge colour."""
    image = Image.open(png).convert("RGBA")
    edge = Image.new("RGBA", image.size, EDGE_COLOUR + (0,))
    edge.putalpha(image.getchannel("A"))
    opaque = image.getchannel("A").point(lambda alpha: 255 if alpha == 255 else 0)
    edge.paste(image, mask=opaque)
    edge.save(target, lossless=True, exact=True, method=6)


def measure_size(chrome, page, profile):
    dom = run_chrome(chrome, page, profile, "--virtual-time-budget=2000", "--dump-dom",
                     "--run-all-compositor-stages-before-draw", capture=True)
    match = re.search(r'data-size="(\d+)x(\d+)"', dom)
    if not match:
        sys.exit(f"Could not measure {page.name}")
    return int(match.group(1)), int(match.group(2))


def run_chrome(chrome, page, profile, *args, capture=False):
    command = [
        chrome, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--no-first-run",
        f"--user-data-dir={profile}", "--allow-file-access-from-files",
        f"--force-device-scale-factor={SCALE}", "--default-background-color=00000000",
        *args, page.as_uri(),
    ]
    result = subprocess.run(command, check=True, capture_output=True, text=True, encoding="utf-8")
    return result.stdout if capture else ""


if __name__ == "__main__":
    main()
