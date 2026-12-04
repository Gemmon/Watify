"""Outgoing email behind one interface, chosen by `MAIL_BACKEND`.

`console` logs each message with its links, for local runs and tests (#2). `smtp` sends
through any SMTP relay named by `SMTP_HOST` (the provider is configuration, D-006): the
standard library's smtplib, run in a thread so the event loop never blocks.
"""

import asyncio
import re
import smtplib
import ssl
from dataclasses import dataclass
from email.message import EmailMessage
from typing import Literal, Protocol

import structlog

from watify.settings import Settings

_LINK = re.compile(r"https?://[^\s<>\"']+")

SMTP_TIMEOUT_SECONDS = 15.0


@dataclass(frozen=True)
class Email:
    to: str
    subject: str
    body: str
    """Plain text; every link in the email appears here too."""
    html: str | None = None


class MailSender(Protocol):
    async def send(self, email: Email) -> None: ...


class ConsoleMailSender:
    """Writes the email, with every link found in it, to the API log."""

    def __init__(self) -> None:
        self._log = structlog.get_logger("watify.mail")

    async def send(self, email: Email) -> None:
        self._log.info(
            "email",
            to=email.to,
            subject=email.subject,
            links=_LINK.findall(email.body),
            body=email.body,
        )


class SmtpMailSender:
    """Sends over SMTP with STARTTLS (port 587), implicit TLS (465) or, for a local relay, none."""

    def __init__(
        self,
        *,
        host: str,
        port: int,
        sender: str,
        username: str | None = None,
        password: str | None = None,
        security: Literal["starttls", "tls", "none"] = "starttls",
    ) -> None:
        self.host = host
        self.port = port
        self.sender = sender
        self.username = username
        self.password = password
        self.security = security

    async def send(self, email: Email) -> None:
        await asyncio.to_thread(self._send, self.message(email))

    def message(self, email: Email) -> EmailMessage:
        message = EmailMessage()
        message["From"] = self.sender
        message["To"] = email.to
        message["Subject"] = email.subject
        message.set_content(email.body)
        if email.html is not None:
            message.add_alternative(email.html, subtype="html")
        return message

    def _send(self, message: EmailMessage) -> None:
        context = ssl.create_default_context()
        smtp: smtplib.SMTP
        if self.security == "tls":
            smtp = smtplib.SMTP_SSL(
                self.host, self.port, context=context, timeout=SMTP_TIMEOUT_SECONDS
            )
        else:
            smtp = smtplib.SMTP(self.host, self.port, timeout=SMTP_TIMEOUT_SECONDS)
        with smtp:
            if self.security == "starttls":
                smtp.starttls(context=context)
            if self.username:
                smtp.login(self.username, self.password or "")
            smtp.send_message(message)


def make_mail_sender(settings: Settings) -> MailSender:
    if settings.mail_backend == "console":
        return ConsoleMailSender()
    assert settings.smtp_host is not None  # Settings refuses smtp without a host
    return SmtpMailSender(
        host=settings.smtp_host,
        port=settings.smtp_port,
        sender=settings.mail_from,
        username=settings.smtp_user,
        password=settings.smtp_password.get_secret_value() if settings.smtp_password else None,
        security=settings.smtp_security,
    )
