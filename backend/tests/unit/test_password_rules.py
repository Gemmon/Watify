import pytest
from pydantic import ValidationError

from watify.accounts.passwords import password_problems
from watify.api.routers.auth import RegisterRequest, ResetPasswordRequest


@pytest.mark.parametrize(
    "password",
    ["66666666", "password", "PASSWORD1", "Password1", "pass word1", "Ab1!", "abcdefg1!"],
)
def test_weak_passwords_are_refused(password: str) -> None:
    assert password_problems(password)
    with pytest.raises(ValidationError):
        ResetPasswordRequest(token="t", password=password)


@pytest.mark.parametrize("password", ["Password1!", "Correct horse battery 1", "Zażółć1#gęślą"])
def test_passwords_meeting_the_rules_are_accepted(password: str) -> None:
    assert password_problems(password) == []
    RegisterRequest(email="a@example.com", password=password, display_name="A", terms_version="v")


def test_the_error_names_what_is_missing() -> None:
    assert password_problems("password") == [
        "an uppercase letter",
        "a digit",
        "a symbol (anything other than a letter or digit, a space counts)",
    ]
