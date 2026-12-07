"""Comment rules: size limits and the word filter (#21, D-009, D-029, D-054).

Pure Python: the database writes live in `watify.comments`.
"""

import re
import unicodedata
from collections.abc import Iterable
from typing import Final

MAX_BODY_LENGTH: Final = 2000
# Replies shown under one comment in a list (replies go one level deep).
MAX_REPLIES_SHOWN: Final = 100

_NON_WORD = re.compile(r"[^\w]+")


def _fold(text: str) -> str:
    """Lower case, accents and punctuation removed, so `Sp@m`-style tricks need more than case."""
    decomposed = unicodedata.normalize("NFKD", text.casefold())
    return "".join(ch for ch in decomposed if not unicodedata.combining(ch))


def normalize_words(words: Iterable[str]) -> tuple[str, ...]:
    """The configured filter list in folded form, blanks dropped."""
    folded = (_NON_WORD.sub(" ", _fold(word)).strip() for word in words)
    return tuple(dict.fromkeys(word for word in folded if word))


def find_blocked_word(body: str, blocked: Iterable[str]) -> str | None:
    """The first blocked word or phrase the text contains as whole words, else None.

    Both sides are folded (case, accents, punctuation), and a phrase must match whole
    words, so a short entry never blocks the middle of an innocent word.
    """
    padded = f" {_NON_WORD.sub(' ', _fold(body)).strip()} "
    for word in normalize_words(blocked):
        if f" {word} " in padded:
            return word
    return None
