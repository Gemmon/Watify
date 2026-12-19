"""The shipped legal texts (#27, #28, D-038): complete, the approved one same as docs/legal/."""

from pathlib import Path

import pytest

from watify import legal

DOCS_LEGAL = Path(__file__).resolve().parents[3] / "docs" / "legal"
VERSIONS = sorted(path for path in legal.TEXTS_DIR.iterdir() if path.is_dir())
DRAFT = "2026-12-04-draft"
APPROVED = "2026-12-19"


def test_a_version_folder_ships() -> None:
    assert VERSIONS


@pytest.mark.parametrize("version", VERSIONS, ids=lambda path: path.name)
def test_every_version_has_every_document(version: Path) -> None:
    for doc in legal.DOCUMENTS:
        text = legal.read_text(version.name, doc)
        assert text, f"{version.name}/{doc}"
        assert f"Version: `{version.name}`" in text


def test_the_draft_stays_marked_as_a_draft() -> None:
    for doc in legal.DOCUMENTS:
        text = legal.read_text(DRAFT, doc)
        assert text
        assert "DRAFT. Not legal advice. Pending owner approval (#28)" in text


@pytest.mark.parametrize("doc", list(legal.DOCUMENTS))
def test_the_approved_texts_hold_no_placeholder_or_draft_mark(doc: str) -> None:
    text = legal.read_text(APPROVED, doc)
    assert text
    lowered = text.lower()
    assert "draft" not in lowered
    assert "owner to confirm" not in lowered
    assert "[" not in text and "]" not in text
    assert "notificationmail23@gmail.com" in text


def test_the_approved_texts_equal_the_copies_in_docs_legal() -> None:
    for doc, filename in legal.DOCUMENTS.items():
        shipped = legal.read_text(APPROVED, doc)
        assert shipped == (DOCS_LEGAL / filename).read_text(encoding="utf-8"), (
            f"{filename}: edit docs/legal and backend/src/watify/legal/texts together"
        )


def test_the_approved_version_is_the_newest_folder() -> None:
    assert VERSIONS[-1].name == APPROVED


@pytest.mark.parametrize(
    ("version", "doc"),
    [("../x", "terms"), ("..\\x", "terms"), (".hidden", "terms"), (APPROVED, "../x")],
)
def test_read_text_refuses_paths_and_unknown_documents(version: str, doc: str) -> None:
    assert legal.read_text(version, doc) is None


def test_an_unknown_version_has_no_text() -> None:
    assert legal.read_text("1999-01-01-none", "terms") is None
