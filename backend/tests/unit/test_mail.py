import asyncio
import smtplib
from email.message import EmailMessage
from typing import Any, Self

import pytest
from structlog.testing import capture_logs

from tests.conftest import make_settings
from watify.accounts import emails
from watify.accounts.locales import SUPPORTED_LOCALES, Locale, locale_from_accept_language
from watify.mail import ConsoleMailSender, Email, SmtpMailSender, make_mail_sender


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


def test_smtp_backend_is_configured_from_the_environment() -> None:
    sender = make_mail_sender(
        make_settings(
            mail_backend="smtp",
            smtp_host="smtp.example.com",
            smtp_port=465,
            smtp_user="watify",
            smtp_password="secret",
            smtp_security="tls",
            mail_from="Watify <hello@example.com>",
        )
    )

    assert isinstance(sender, SmtpMailSender)
    assert (sender.host, sender.port, sender.security) == ("smtp.example.com", 465, "tls")
    assert (sender.username, sender.password) == ("watify", "secret")


class FakeSmtp:
    sent: list[EmailMessage]
    calls: list[str]

    def __init__(self, host: str, port: int, timeout: float) -> None:
        self.calls = [f"connect {host}:{port}"]
        self.sent = []
        FakeSmtp.last = self

    def __enter__(self) -> Self:
        return self

    def __exit__(self, *args: object) -> None:
        self.calls.append("quit")

    def starttls(self, context: Any) -> None:
        self.calls.append("starttls")

    def login(self, user: str, password: str) -> None:
        self.calls.append(f"login {user}")

    def send_message(self, message: EmailMessage) -> None:
        self.calls.append("send")
        self.sent.append(message)

    last: FakeSmtp


def test_smtp_sender_sends_text_and_html_over_starttls(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(smtplib, "SMTP", FakeSmtp)
    sender = SmtpMailSender(
        host="smtp.example.com",
        port=587,
        sender="Watify <hello@example.com>",
        username="watify",
        password="secret",
    )
    email = emails.verification_email(
        "ada@example.com", "Ada <3", "https://watify.example/verify-email?token=t", locale="en"
    )

    asyncio.run(sender.send(email))

    smtp = FakeSmtp.last
    assert smtp.calls == [
        "connect smtp.example.com:587",
        "starttls",
        "login watify",
        "send",
        "quit",
    ]
    message = smtp.sent[0]
    assert message["To"] == "ada@example.com"
    assert message["From"] == "Watify <hello@example.com>"
    text_part = message.get_body(("plain",))
    html_part = message.get_body(("html",))
    assert text_part is not None and html_part is not None
    assert "https://watify.example/verify-email?token=t" in text_part.get_content()
    assert "Ada &lt;3" in html_part.get_content()  # names are escaped in HTML


@pytest.mark.parametrize("locale", SUPPORTED_LOCALES)
def test_every_account_email_renders_in_each_language(locale: Locale) -> None:
    web = "https://watify.example"
    to = "ada@example.com"
    name = "Ada Example"
    new_address = "new@example.com"
    for email, expected in (
        (emails.verification_email(to, name, "https://l/1", locale=locale), (name, "https://l/1")),
        (emails.reset_email(to, "https://l/2", locale=locale), ("https://l/2",)),
        (emails.account_exists_email(to, web, locale=locale), (f"{web}/forgot-password",)),
        (emails.email_change_email(to, name, "https://l/3", locale=locale), (name, "https://l/3")),
        (emails.email_changed_notice(to, new_address, locale=locale), (new_address,)),
    ):
        assert email.subject
        assert email.html is not None and f'<html lang="{locale}">' in email.html
        assert all(value in email.body and value in email.html for value in expected)
        assert all(
            "{" not in text and "}" not in text for text in (email.subject, email.body, email.html)
        )


@pytest.mark.parametrize(
    ("header", "expected"),
    [
        ("pl-PL,pl;q=0.9", "pl"),
        ("ja-JP,ja;q=0.9,*;q=0.2", "en"),
        ("", "en"),
        ("pl;q=0.2,FR-ca;q=0.8,de;q=0.8", "fr"),
        ("pl;q=0,fr;q=invalid,es;q=0.4", "es"),
        ("pl;q=1.5,de;q=0.5", "de"),
    ],
)
def test_locale_from_accept_language(header: str, expected: Locale) -> None:
    assert locale_from_accept_language(header) == expected
