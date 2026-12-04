"""The shipped legal texts (#27, D-038): complete, marked as drafts, same as docs/legal/."""

from pathlib import Path

import pytest

from watify import legal

DOCS_LEGAL = Path(__file__).resolve().parents[3] / "docs" / "legal"
VERSIONS = sorted(path for path in legal.TEXTS_DIR.iterdir() if path.is_dir())


def test_a_version_folder_ships() -> None:
    assert VERSIONS


@pytest.mark.parametrize("version", VERSIONS, ids=lambda path: path.name)
def test_every_version_has_every_document(version: Path) -> None:
    for doc in legal.DOCUMENTS:
        text = legal.read_text(version.name, doc)
        assert text, f"{version.name}/{doc}"
        assert f"Version: `{version.name}`" in text


def test_the_documents_are_not_legal_advice_drafts_until_the_owner_approves() -> None:
    for doc in legal.DOCUMENTS:
        text = legal.read_text("2026-12-04-draft", doc)
        assert text
        assert "DRAFT. Not legal advice. Pending owner approval (#28)" in text
        assert "[CONTACT EMAIL]" in text


def test_the_shipped_drafts_equal_the_copies_in_docs_legal() -> None:
    for doc, filename in legal.DOCUMENTS.items():
        shipped = legal.read_text("2026-12-04-draft", doc)
        assert shipped == (DOCS_LEGAL / filename).read_text(encoding="utf-8"), (
            f"{filename}: edit docs/legal and backend/src/watify/legal/texts together"
        )


@pytest.mark.parametrize(
    ("version", "doc"),
    [("../x", "terms"), ("..\\x", "terms"), (".hidden", "terms"), ("2026-12-04-draft", "../x")],
)
def test_read_text_refuses_paths_and_unknown_documents(version: str, doc: str) -> None:
    assert legal.read_text(version, doc) is None


def test_an_unknown_version_has_no_text() -> None:
    assert legal.read_text("1999-01-01-none", "terms") is None
