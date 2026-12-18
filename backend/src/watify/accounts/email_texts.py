"""Subjects, paragraphs and link labels for account emails."""

from dataclasses import dataclass
from typing import Literal

from watify.accounts.locales import Locale

EmailKind = Literal["verify", "account_exists", "reset", "email_change", "email_changed"]


@dataclass(frozen=True)
class EmailText:
    subject: str
    paragraphs: tuple[str, str]
    link_label: str | None = None


TEXTS: dict[Locale, dict[EmailKind, EmailText]] = {
    "en": {
        "verify": EmailText(
            "Confirm your Watify email",
            (
                "Hi {display_name}, confirm this address to finish creating your Watify account.",
                "The link works once and expires in 24 hours. If you did not sign up, ignore "
                "this email.",
            ),
            "Confirm your email",
        ),
        "account_exists": EmailText(
            "Someone tried to sign up with your email",
            (
                "Someone tried to create a Watify account with this address, which already has "
                "one. If it was you, sign in, or reset your password if you forgot it.",
                "If it was not you, ignore this email: nothing has changed.",
            ),
            "Reset your password",
        ),
        "reset": EmailText(
            "Reset your Watify password",
            (
                "Someone asked to reset the password of the Watify account for this address.",
                "The link works once and expires in 1 hour. If you did not ask, ignore this "
                "email: your password stays the same.",
            ),
            "Choose a new password",
        ),
        "email_change": EmailText(
            "Confirm your new Watify email",
            (
                "Hi {display_name}, confirm this address to use it for your Watify account.",
                "The link works once and expires in 24 hours. Until you open it, the account keeps "
                "its old address. If you did not ask for this, ignore this email.",
            ),
            "Confirm your new email",
        ),
        "email_changed": EmailText(
            "Your Watify email was changed",
            (
                "The email address of your Watify account is now {new_address}.",
                "If you did not do this, reset your password and contact us at once.",
            ),
        ),
    },
    "pl": {
        "verify": EmailText(
            "Potwierdź swój adres e-mail w Watify",
            (
                "Cześć, {display_name}! Potwierdź ten adres, aby dokończyć zakładanie konta "
                "w Watify.",
                "Link działa tylko raz i wygasa po 24 godzinach. Jeśli to nie Ty zakładasz "
                "konto, zignoruj tę wiadomość.",
            ),
            "Potwierdź adres e-mail",
        ),
        "account_exists": EmailText(
            "Ktoś próbował założyć konto z Twoim adresem e-mail",
            (
                "Ktoś próbował użyć tego adresu do założenia konta w Watify, ale jest już do "
                "niego przypisane konto. Jeśli to Ty, zaloguj się lub zresetuj hasło, jeśli go "
                "nie pamiętasz.",
                "Jeśli to nie Ty, zignoruj tę wiadomość. Nic się nie zmieniło.",
            ),
            "Zresetuj hasło",
        ),
        "reset": EmailText(
            "Zresetuj hasło do Watify",
            (
                "Ktoś poprosił o zresetowanie hasła do konta Watify powiązanego z tym adresem.",
                "Link działa tylko raz i wygasa po godzinie. Jeśli to nie Ty, zignoruj tę "
                "wiadomość. Twoje hasło pozostanie bez zmian.",
            ),
            "Ustaw nowe hasło",
        ),
        "email_change": EmailText(
            "Potwierdź swój nowy adres e-mail w Watify",
            (
                "Cześć, {display_name}! Potwierdź ten adres, aby używać go na swoim koncie "
                "w Watify.",
                "Link działa tylko raz i wygasa po 24 godzinach. Dopóki go nie otworzysz, "
                "na koncie pozostanie dotychczasowy adres. Jeśli to nie Ty, zignoruj tę wiadomość.",
            ),
            "Potwierdź nowy adres e-mail",
        ),
        "email_changed": EmailText(
            "Twój adres e-mail w Watify się zmienił",
            (
                "Nowy adres e-mail Twojego konta w Watify to {new_address}.",
                "Jeśli to nie Ty, zresetuj hasło i skontaktuj się z nami jak najszybciej.",
            ),
        ),
    },
    "fr": {
        "verify": EmailText(
            "Confirme ton adresse e-mail sur Watify",
            (
                "Salut {display_name} ! Confirme cette adresse pour terminer la création de "
                "ton compte Watify.",
                "Le lien ne fonctionne qu'une fois et expire au bout de 24 heures. Si tu n'as "
                "pas créé de compte, ignore ce message.",
            ),
            "Confirmer ton adresse e-mail",
        ),
        "account_exists": EmailText(
            "Quelqu'un a essayé de s'inscrire avec ton adresse e-mail",
            (
                "Quelqu'un a essayé de créer un compte Watify avec cette adresse, déjà liée à "
                "un compte. Si c'était toi, connecte-toi ou réinitialise ton mot de passe si tu "
                "l'as oublié.",
                "Si ce n'était pas toi, ignore ce message. Rien n'a changé.",
            ),
            "Réinitialiser ton mot de passe",
        ),
        "reset": EmailText(
            "Réinitialise ton mot de passe Watify",
            (
                "Quelqu'un a demandé à réinitialiser le mot de passe du compte Watify lié à "
                "cette adresse.",
                "Le lien ne fonctionne qu'une fois et expire au bout d'une heure. Si tu n'as "
                "rien demandé, ignore ce message. Ton mot de passe reste le même.",
            ),
            "Choisir un nouveau mot de passe",
        ),
        "email_change": EmailText(
            "Confirme ta nouvelle adresse e-mail sur Watify",
            (
                "Salut {display_name} ! Confirme cette adresse pour l'utiliser sur ton compte "
                "Watify.",
                "Le lien ne fonctionne qu'une fois et expire au bout de 24 heures. Tant que "
                "tu ne l'as pas ouvert, ton compte garde son ancienne adresse. Si tu n'as rien "
                "demandé, ignore ce message.",
            ),
            "Confirmer ta nouvelle adresse e-mail",
        ),
        "email_changed": EmailText(
            "Ton adresse e-mail sur Watify a changé",
            (
                "L'adresse e-mail de ton compte Watify est désormais {new_address}.",
                "Si ce n'était pas toi, réinitialise ton mot de passe et contacte-nous tout de "
                "suite.",
            ),
        ),
    },
    "de": {
        "verify": EmailText(
            "Bestätige deine E-Mail-Adresse bei Watify",
            (
                "Hallo {display_name}! Bestätige diese Adresse, um dein Watify-Konto fertig "
                "einzurichten.",
                "Der Link funktioniert nur einmal und läuft nach 24 Stunden ab. Falls du dich "
                "nicht registriert hast, ignoriere diese E-Mail.",
            ),
            "E-Mail-Adresse bestätigen",
        ),
        "account_exists": EmailText(
            "Jemand hat versucht, sich mit deiner E-Mail-Adresse zu registrieren",
            (
                "Jemand hat versucht, mit dieser Adresse ein Watify-Konto zu erstellen. Sie "
                "gehört bereits zu einem Konto. Wenn du das warst, melde dich an oder setze "
                "dein Passwort zurück, falls du es vergessen hast.",
                "Falls du das nicht warst, ignoriere diese E-Mail. Es hat sich nichts geändert.",
            ),
            "Passwort zurücksetzen",
        ),
        "reset": EmailText(
            "Setze dein Watify-Passwort zurück",
            (
                "Jemand hat darum gebeten, das Passwort für das Watify-Konto zu dieser Adresse "
                "zurückzusetzen.",
                "Der Link funktioniert nur einmal und läuft nach einer Stunde ab. Falls du das "
                "nicht angefordert hast, ignoriere diese E-Mail. Dein Passwort bleibt gleich.",
            ),
            "Neues Passwort wählen",
        ),
        "email_change": EmailText(
            "Bestätige deine neue E-Mail-Adresse bei Watify",
            (
                "Hallo {display_name}! Bestätige diese Adresse, um sie für dein Watify-Konto "
                "zu verwenden.",
                "Der Link funktioniert nur einmal und läuft nach 24 Stunden ab. Bis du ihn "
                "öffnest, behält dein Konto die alte Adresse. Falls du das nicht angefordert "
                "hast, ignoriere diese E-Mail.",
            ),
            "Neue E-Mail-Adresse bestätigen",
        ),
        "email_changed": EmailText(
            "Deine E-Mail-Adresse bei Watify wurde geändert",
            (
                "Die neue E-Mail-Adresse deines Watify-Kontos lautet {new_address}.",
                "Falls du das nicht warst, setze dein Passwort zurück und kontaktiere uns sofort.",
            ),
        ),
    },
    "es": {
        "verify": EmailText(
            "Confirma tu correo electrónico en Watify",
            (
                "¡Hola, {display_name}! Confirma esta dirección para terminar de crear tu "
                "cuenta de Watify.",
                "El enlace solo funciona una vez y caduca en 24 horas. Si no te registraste, "
                "ignora este correo.",
            ),
            "Confirmar tu correo electrónico",
        ),
        "account_exists": EmailText(
            "Alguien intentó registrarse con tu correo electrónico",
            (
                "Alguien intentó crear una cuenta de Watify con esta dirección, que ya está "
                "vinculada a una cuenta. Si fuiste tú, inicia sesión o restablece tu contraseña "
                "si la olvidaste.",
                "Si no fuiste tú, ignora este correo. Nada ha cambiado.",
            ),
            "Restablecer tu contraseña",
        ),
        "reset": EmailText(
            "Restablece tu contraseña de Watify",
            (
                "Alguien pidió restablecer la contraseña de la cuenta de Watify vinculada a "
                "esta dirección.",
                "El enlace solo funciona una vez y caduca en una hora. Si no lo pediste, "
                "ignora este correo. Tu contraseña seguirá siendo la misma.",
            ),
            "Elegir una contraseña nueva",
        ),
        "email_change": EmailText(
            "Confirma tu nuevo correo electrónico en Watify",
            (
                "¡Hola, {display_name}! Confirma esta dirección para usarla en tu cuenta de "
                "Watify.",
                "El enlace solo funciona una vez y caduca en 24 horas. Hasta que lo abras, tu "
                "cuenta conservará la dirección anterior. Si no lo pediste, ignora este correo.",
            ),
            "Confirmar tu nuevo correo electrónico",
        ),
        "email_changed": EmailText(
            "Ha cambiado tu correo electrónico en Watify",
            (
                "El nuevo correo electrónico de tu cuenta de Watify es {new_address}.",
                "Si no fuiste tú, restablece tu contraseña y ponte en contacto con nosotros "
                "de inmediato.",
            ),
        ),
    },
}
