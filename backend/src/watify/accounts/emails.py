"""The account emails, each as plain text and HTML (#14).

Links point at the web app (`PUBLIC_WEB_URL`), whose pages post the token to the API:
a link that changed state on GET would be spent by mail scanners that open links.
"""

from html import escape
from urllib.parse import urlencode

from watify.accounts.email_texts import TEXTS, EmailKind
from watify.accounts.locales import Locale
from watify.mail import Email

SIGNATURE = "Watify"


def verify_link(web_url: str, token: str) -> str:
    return f"{web_url}/verify-email?{urlencode({'token': token})}"


def reset_link(web_url: str, token: str) -> str:
    return f"{web_url}/reset-password?{urlencode({'token': token})}"


def email_change_link(web_url: str, token: str) -> str:
    return f"{web_url}/confirm-email-change?{urlencode({'token': token})}"


def _email(
    to: str, locale: Locale, kind: EmailKind, link: str | None = None, **values: str
) -> Email:
    """Build both bodies from the same localized paragraphs and optional link."""
    template = TEXTS[locale][kind]
    text = [paragraph.format(**values) for paragraph in template.paragraphs]
    html = [f"<p>{escape(paragraph)}</p>" for paragraph in text]
    if link is not None and template.link_label is not None:
        label = template.link_label.format(**values)
        text.insert(1, f"{label}: {link}")
        html.insert(1, f'<p><a href="{escape(link)}">{escape(label)}</a></p>')
    text.append(f"-- {SIGNATURE}")
    html.append(f"<p>&mdash; {SIGNATURE}</p>")
    return Email(
        to=to,
        subject=template.subject.format(**values),
        body="\n\n".join(text) + "\n",
        html=f'<!doctype html><html lang="{locale}"><body>' + "".join(html) + "</body></html>",
    )


def verification_email(to: str, display_name: str, link: str, *, locale: Locale) -> Email:
    return _email(to, locale, "verify", link, display_name=display_name)


def account_exists_email(to: str, web_url: str, *, locale: Locale) -> Email:
    return _email(to, locale, "account_exists", f"{web_url}/forgot-password")


def reset_email(to: str, link: str, *, locale: Locale) -> Email:
    return _email(to, locale, "reset", link)


def email_change_email(to: str, display_name: str, link: str, *, locale: Locale) -> Email:
    return _email(to, locale, "email_change", link, display_name=display_name)


def email_changed_notice(to: str, new_address: str, *, locale: Locale) -> Email:
    return _email(to, locale, "email_changed", new_address=new_address)
