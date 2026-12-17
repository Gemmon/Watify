#!/bin/sh
set -eu

android_dir=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
python3 - "$android_dir/app/src/main" <<'PY'
import re
import sys
from pathlib import Path

root = Path(sys.argv[1])
literal = re.compile(
    r'\b(?:Text\s*\(\s*(?:text\s*=\s*)?|contentDescription\s*=\s*)'
    r'(?:"""(?P<raw>[\s\S]*?)"""|"(?P<quoted>(?:\\.|[^"\\\n])*)")'
)
failed = False
for path in sorted(root.rglob("*.kt")):
    source = path.read_text(encoding="utf-8")
    for match in literal.finditer(source):
        value = match["raw"] if match["raw"] is not None else match["quoted"]
        if any(character.isalpha() for character in value):
            line = source.count("\n", 0, match.start()) + 1
            print(f"{path.relative_to(root)}:{line}: use a string resource", file=sys.stderr)
            failed = True
sys.exit(int(failed))
PY
