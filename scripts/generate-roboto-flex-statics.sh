#!/usr/bin/env bash
#
# Regenerates the fdroid flavor's bundled brand font (#336):
#   app/src/fdroid/res/font/roboto_flex_regular.ttf  (wght 400)
#   app/src/fdroid/res/font/roboto_flex_medium.ttf   (wght 500)
#   app/src/fdroid/res/font/roboto_flex_bold.ttf     (wght 700)
#
# Source: the official Roboto Flex 3.200 release of googlefonts/roboto-flex
# (SIL OFL 1.1, no Reserved Font Name; license text in
# licenses/RobotoFlex-OFL.txt). The variable font carries 13 axes and weighs
# 1.7 MB; the app only needs three weights at the default width / optical
# size, so we pin every axis with fontTools' instancer and ship three static
# instances (~95 KB each). Static files also give real weights on API 24-25,
# where `fontVariationSettings` is not available. The glyph set is kept
# whole (Latin, Greek, Cyrillic); Hangul / CJK fall back to the platform font.
#
# Needs python3 and curl. Installs a pinned fontTools into a temp venv. The
# output is byte-for-byte reproducible (head.modified is not recalculated).

set -euo pipefail

ROOT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
OUT_DIR="$ROOT_DIR/app/src/fdroid/res/font"
ZIP_URL="https://github.com/googlefonts/roboto-flex/releases/download/3.200/roboto-flex-fonts.zip"
ZIP_SHA256="6b2b14e11308c7d3e8388b623cf740c46b872e7519198e0cff8062e52b75239b"
VF_NAME="RobotoFlex[GRAD,XOPQ,XTRA,YOPQ,YTAS,YTDE,YTFI,YTLC,YTUC,opsz,slnt,wdth,wght].ttf"
VF_SHA256="a55c1e67f6dcf27f2bb71dc3e4c03d3abcbc5054411aac943b2f94985195825e"
FONTTOOLS_VERSION="4.69.1"

WORK_DIR=$(mktemp -d)
trap 'rm -rf "$WORK_DIR"' EXIT

verify_sha256() {
  local actual
  actual=$(shasum -a 256 "$1" | awk '{print $1}')
  if [ "$actual" != "$2" ]; then
    echo "SHA-256 mismatch for $1: expected $2, got $actual" >&2
    exit 1
  fi
}

curl -fsSL -o "$WORK_DIR/roboto-flex-fonts.zip" "$ZIP_URL"
verify_sha256 "$WORK_DIR/roboto-flex-fonts.zip" "$ZIP_SHA256"
unzip -q -j "$WORK_DIR/roboto-flex-fonts.zip" "roboto-flex-fonts/fonts/variable/*.ttf" -d "$WORK_DIR/src"
verify_sha256 "$WORK_DIR/src/$VF_NAME" "$VF_SHA256"

python3 -m venv "$WORK_DIR/venv"
"$WORK_DIR/venv/bin/pip" install --quiet --disable-pip-version-check "fonttools==$FONTTOOLS_VERSION"

mkdir -p "$OUT_DIR"
"$WORK_DIR/venv/bin/python" -I - "$WORK_DIR/src/$VF_NAME" "$OUT_DIR" <<'PY'
import os
import sys

from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

src, out_dir = sys.argv[1], sys.argv[2]
FAMILY = "Roboto Flex"
# (resource name, wght, style name, RIBBI subfamily, bold)
INSTANCES = [
    ("roboto_flex_regular", 400, "Regular", "Regular", False),
    ("roboto_flex_medium", 500, "Medium", "Regular", False),
    ("roboto_flex_bold", 700, "Bold", "Bold", True),
]

for res_name, wght, style, ribbi, bold in INSTANCES:
    font = TTFont(src, recalcTimestamp=False)
    axes = {axis.axisTag: axis.defaultValue for axis in font["fvar"].axes}
    axes["wght"] = wght
    font = instantiateVariableFont(font, axes, static=True)

    # Name the instance as a static family member. Medium is not a RIBBI
    # style, so it gets its own legacy family name plus typographic names.
    legacy_family = FAMILY if style in ("Regular", "Bold") else f"{FAMILY} {style}"
    ps_name = f"RobotoFlex-{style}"
    name = font["name"]
    name.removeNames(nameID=25)
    for name_id in (16, 17):
        name.removeNames(nameID=name_id)
    name.setName(legacy_family, 1, 3, 1, 0x409)
    name.setName(ribbi, 2, 3, 1, 0x409)
    name.setName(f"{FAMILY} {style}", 4, 3, 1, 0x409)
    name.setName(ps_name, 6, 3, 1, 0x409)
    if legacy_family != FAMILY:
        name.setName(FAMILY, 16, 3, 1, 0x409)
        name.setName(style, 17, 3, 1, 0x409)
    name.removeNames(platformID=1)

    os2 = font["OS/2"]
    os2.usWeightClass = wght
    # fsSelection: bit 0 italic, bit 5 bold, bit 6 regular.
    os2.fsSelection &= ~((1 << 0) | (1 << 5) | (1 << 6))
    os2.fsSelection |= (1 << 5) if bold else (1 << 6)
    font["head"].macStyle = 1 if bold else 0

    font.save(os.path.join(out_dir, f"{res_name}.ttf"))
    print(f"{res_name}.ttf: wght {wght}")
PY
