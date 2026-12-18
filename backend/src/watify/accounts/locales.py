"""The account locale and the request language fallback for email."""

import re
from typing import Literal, cast, get_args

Locale = Literal["en", "pl", "fr", "de", "es"]
SUPPORTED_LOCALES = get_args(Locale)

_LANGUAGE_RANGE = re.compile(
    r"([a-z]{1,8})(?:-[a-z0-9]{1,8})*"
    r"(?:[ \t]*;[ \t]*q=(0(?:\.[0-9]{0,3})?|1(?:\.0{0,3})?))?"
)


def locale_from_accept_language(header: str) -> Locale:
    """Choose the supported primary tag with the highest positive weight."""
    best: Locale = "en"
    best_weight = 0.0
    for entry in header.split(","):
        match = _LANGUAGE_RANGE.fullmatch(entry.strip().lower())
        if match is None:
            continue
        primary, quality = match.groups()
        if primary in SUPPORTED_LOCALES:
            weight = float(quality) if quality is not None else 1.0
            if weight > best_weight:
                best, best_weight = cast(Locale, primary), weight
    return best
