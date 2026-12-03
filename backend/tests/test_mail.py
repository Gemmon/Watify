import asyncio

import pytest
from structlog.testing import capture_logs

from tests.conftest import make_settings
from watify.mail import ConsoleMailSender, Email, make_mail_sender


def test_console_sender_logs_the_email_with_its_links() -> None:
    email = Email(
        to="ada@example.com",
        subject="Verify your email",
        body="Open https://watify.example/verify?token=abc123 to confirm.",
    )

    with capture_logs() as logs:
        asyncio.run(ConsoleMailSender().send(email))

    assert logs[0]["to"] == "ada@example.com"
    assert logs[0]["links"] == ["https://watify.example/verify?token=abc123"]


def test_console_is_the_default_backend() -> None:
    assert isinstance(make_mail_sender(make_settings()), ConsoleMailSender)


def test_smtp_is_not_there_yet() -> None:
    with pytest.raises(NotImplementedError):
        make_mail_sender(make_settings(mail_backend="smtp"))
