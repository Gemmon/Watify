"""The account emails, each as plain text and HTML (#14).

Links point at the web app (`PUBLIC_WEB_URL`), whose pages post the token to the API:
a link that changed state on GET would be spent by mail scanners that open links.
"""

from html import escape
from urllib.parse import urlencode

from watify.mail import Email

SIGNATURE = "Watify"


def verify_link(web_url: str, token: str) -> str:
    return f"{web_url}/verify-email?{urlencode({'token': token})}"


def reset_link(web_url: str, token: str) -> str:
    return f"{web_url}/reset-password?{urlencode({'token': token})}"


def email_change_link(web_url: str, token: str) -> str:
    return f"{web_url}/confirm-email-change?{urlencode({'token': token})}"


def _email(to: str, subject: str, paragraphs: list[str], link: tuple[str, str] | None) -> Email:
    """Build both bodies from the same paragraphs and an optional (label, url) link."""
    text = list(paragraphs)
    html = [f"<p>{escape(p)}</p>" for p in paragraphs]
    if link is not None:
        label, url = link
        text.insert(1, f"{label}: {url}")
        html.insert(1, f'<p><a href="{escape(url)}">{escape(label)}</a></p>')
    text.append(f"-- {SIGNATURE}")
    html.append(f"<p>&mdash; {SIGNATURE}</p>")
    return Email(
        to=to,
        subject=subject,
        body="\n\n".join(text) + "\n",
        html="<!doctype html><html><body>" + "".join(html) + "</body></html>",
    )


def verification_email(to: str, display_name: str, link: str) -> Email:
    return _email(
        to,
        "Confirm your Watify email",
        [
            f"Hi {display_name}, confirm this address to finish creating your Watify account.",
            "The link works once and expires in 24 hours. If you did not sign up, ignore "
            "this email.",
        ],
        ("Confirm your email", link),
    )


def account_exists_email(to: str, web_url: str) -> Email:
    return _email(
        to,
        "Someone tried to sign up with your email",
        [
            "Someone tried to create a Watify account with this address, which already has "
            "one. If it was you, sign in, or reset your password if you forgot it.",
            "If it was not you, ignore this email: nothing has changed.",
        ],
        ("Reset your password", f"{web_url}/forgot-password"),
    )


def reset_email(to: str, link: str) -> Email:
    return _email(
        to,
        "Reset your Watify password",
        [
            "Someone asked to reset the password of the Watify account for this address.",
            "The link works once and expires in 1 hour. If you did not ask, ignore this "
            "email: your password stays the same.",
        ],
        ("Choose a new password", link),
    )


def email_change_email(to: str, display_name: str, link: str) -> Email:
    return _email(
        to,
        "Confirm your new Watify email",
        [
            f"Hi {display_name}, confirm this address to use it for your Watify account.",
            "The link works once and expires in 24 hours. Until you open it, the account keeps "
            "its old address. If you did not ask for this, ignore this email.",
        ],
        ("Confirm your new email", link),
    )


def email_changed_notice(to: str, new_address: str) -> Email:
    return _email(
        to,
        "Your Watify email was changed",
        [
            f"The email address of your Watify account is now {new_address}.",
            "If you did not do this, reset your password and contact us at once.",
        ],
        None,
    )
