"""The comment word filter, the filter setting and request validation (#21, D-054)."""

import pytest
from pydantic import ValidationError

from tests.conftest import make_settings
from watify.api.routers.comments import NewComment
from watify.domain.comments import MAX_BODY_LENGTH, find_blocked_word, normalize_words


@pytest.mark.parametrize(
    "body",
    ["This is BADWORD", "badword", "you badword.", "(badword)", "BÁDWORD"],
)
def test_filter_finds_whole_words_ignoring_case_accents_and_punctuation(body: str) -> None:
    assert find_blocked_word(body, ["badword"]) == "badword"


@pytest.mark.parametrize("body", ["badwords", "a badwordy day", "bad word", "", "scunthorpe"])
def test_filter_never_blocks_the_middle_of_a_word(body: str) -> None:
    assert find_blocked_word(body, ["badword", "hell"]) is None


def test_filter_matches_phrases_as_whole_words() -> None:
    assert find_blocked_word("so Two   words, ok", ["two words"]) == "two words"
    assert find_blocked_word("two or words", ["two words"]) is None


def test_filter_list_ignores_blanks_and_duplicates() -> None:
    assert normalize_words(["  Bad  ", "", "bad", "!!!"]) == ("bad",)
    assert find_blocked_word("anything", []) is None
    assert find_blocked_word("anything", ["", " "]) is None


def test_setting_reads_a_comma_separated_list() -> None:
    assert make_settings(comment_blocked_words="foo, bar baz,,").comment_blocked_words == [
        "foo",
        "bar baz",
    ]
    assert make_settings(comment_blocked_words="").comment_blocked_words == []
    assert make_settings().comment_blocked_words == []


def test_new_comment_trims_and_limits_the_body() -> None:
    assert NewComment(body="  hi  ").body == "hi"
    assert NewComment(body="x" * MAX_BODY_LENGTH).parent_id is None
    for bad in ("", "   ", "x" * (MAX_BODY_LENGTH + 1)):
        with pytest.raises(ValidationError):
            NewComment(body=bad)
