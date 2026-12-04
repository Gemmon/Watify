"""The legal texts that ship with the API (#27, D-038).

Each terms version has a folder `texts/<version>/` holding `terms.md`, `privacy.md` and
`copyright.md`. The folder name is the `terms_versions.version` it belongs to, so the API
serves the text of the version users accept. The files are package data, which is what
puts them in the Docker image; `docs/legal/` holds the same drafts for people to read and
a test keeps both copies identical.
"""

from pathlib import Path
from typing import Final

TEXTS_DIR: Final = Path(__file__).parent / "texts"

# Public name in the URL -> file name inside a version folder.
DOCUMENTS: Final = {
    "terms": "terms.md",
    "privacy": "privacy.md",
    "copyright": "copyright.md",
}


def read_text(version: str, doc: str) -> str | None:
    """The Markdown of `doc` in `version`, or None when this build does not ship it."""
    filename = DOCUMENTS.get(doc)
    # Versions come from the database; never let one climb out of the texts folder.
    if filename is None or "/" in version or "\\" in version or version.startswith("."):
        return None
    path = TEXTS_DIR / version / filename
    return path.read_text(encoding="utf-8") if path.is_file() else None
