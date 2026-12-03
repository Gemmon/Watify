"""Outgoing email behind one interface, chosen by `MAIL_BACKEND`.

`console` logs each message with its links, for local runs and tests. The SMTP sender
arrives with the email flows in #14.
"""

import re
from dataclasses import dataclass
from typing import Protocol

import structlog

from watify.settings import Settings

_LINK = re.compile(r"https?://[^\s<>\"']+")


@dataclass(frozen=True)
class Email:
    to: str
    subject: str
    body: str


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


def make_mail_sender(settings: Settings) -> MailSender:
    if settings.mail_backend == "console":
        return ConsoleMailSender()
    raise NotImplementedError("MAIL_BACKEND=smtp is implemented with the email flows in #14")
