from __future__ import annotations

import getpass
import re
import sys
from datetime import datetime
from decimal import Decimal
from pathlib import Path
from urllib.parse import unquote, urlsplit

from bson import Decimal128
from pymongo import MongoClient
from pymongo.errors import PyMongoError


CARD_BALANCE = Decimal128(Decimal("1000000"))
CARD_SYSTEM = "TRANSCARIBE"
ACCESS_DATABASE_NAME = "digitrans_acceso_loadtest"
TRANSPORT_DATABASE_NAME = "digitrans_transporte_loadtest"
DEFAULT_EMAILS = (
    Path(__file__).resolve().parents[2]
    / "Orquestador"
    / "logs"
    / "performance"
    / "transport-test-accounts-emails.txt"
)
URI_PATTERN = re.compile(r"^mongodb(?:\+srv)?://", re.IGNORECASE)


def read_emails(path: Path) -> list[str]:
    if not path.is_file():
        raise ValueError(f"Email list was not found: {path}")
    emails = [line.strip() for line in path.read_text(encoding="utf-8-sig").splitlines()]
    emails = [email for email in emails if email and not email.startswith("#")]
    if not 1 <= len(emails) <= 100:
        raise ValueError("The list must contain between 1 and 100 test emails.")
    if len(set(email.lower() for email in emails)) != len(emails):
        raise ValueError("The list contains duplicate emails.")
    if any(not re.fullmatch(r"[^\s@]+@[^\s@]+", email) for email in emails):
        raise ValueError("The list contains an invalid email address.")
    return emails


def validate_uri(uri: str, expected_database: str) -> None:
    if "<" in uri or ">" in uri or not URI_PATTERN.match(uri):
        raise ValueError("MongoDB URI is invalid.")
    parsed = urlsplit(uri)
    database = unquote(parsed.path.lstrip("/").split("/", 1)[0])
    if not parsed.hostname or database != expected_database:
        raise ValueError(
            f"Canceled: URI must point exactly to '{expected_database}'."
        )


def card_number(index: int) -> str:
    return f"{index:010d}"


def cards_with_test_card(profile: dict, number: str) -> list[dict]:
    cards = list(profile.get("tarjetas") or [])
    for card in cards:
        if (card.get("numeroTarjeta") == number
                and card.get("sistemaTransporte", CARD_SYSTEM) == CARD_SYSTEM):
            card["saldo"] = CARD_BALANCE
            card.setdefault("fechaCreacion", datetime.now())
            return cards
    cards.append({
        "numeroTarjeta": number,
        "saldo": CARD_BALANCE,
        "sistemaTransporte": CARD_SYSTEM,
        "fechaCreacion": datetime.now(),
    })
    return cards


def main() -> int:
    try:
        emails_path = Path(sys.argv[1]).expanduser() if len(sys.argv) > 1 else DEFAULT_EMAILS
        if len(sys.argv) > 2:
            raise ValueError("Usage: seed-transport-loadtest-cards.py [email-list-path]")
        emails = read_emails(emails_path)

        access_uri = getpass.getpass("Access loadtest MongoDB URI (hidden): ").strip()
        validate_uri(access_uri, ACCESS_DATABASE_NAME)
        transport_uri = getpass.getpass("Transport loadtest MongoDB URI (hidden): ").strip()
        validate_uri(transport_uri, TRANSPORT_DATABASE_NAME)

        print(f"Will prepare {len(emails)} cards in {TRANSPORT_DATABASE_NAME}:")
        print(f"  Range: {card_number(1)} through {card_number(len(emails))}")
        print("  Initial balance per card: COP 1,000,000")
        if input("Type PREPARAR PRUEBAS to continue: ").strip() != "PREPARAR PRUEBAS":
            print("Canceled.")
            return 2

        with MongoClient(access_uri, serverSelectionTimeoutMS=15_000) as access_client, \
                MongoClient(transport_uri, serverSelectionTimeoutMS=15_000) as transport_client:
            access_client.admin.command("ping")
            transport_client.admin.command("ping")
            access_users = access_client[ACCESS_DATABASE_NAME]["usuarios"]
            profiles = transport_client[TRANSPORT_DATABASE_NAME]["perfiles_transporte"]
            matched = list(access_users.find({"correo": {"$in": emails}}, {"_id": 1, "correo": 1}))
            user_ids = {user.get("correo", "").lower(): str(user["_id"]) for user in matched}
            missing = [email for email in emails if email.lower() not in user_ids]
            if missing:
                raise ValueError(
                    f"Could not find {len(missing)} accounts in Access loadtest. "
                    "Check that this list belongs to the test account group."
                )

            assignments = [(email, card_number(index), user_ids[email.lower()])
                           for index, email in enumerate(emails, start=1)]
            for email, number, user_id in assignments:
                owner = profiles.find_one({
                    "tarjetas.numeroTarjeta": number,
                    "usuarioId": {"$ne": user_id},
                }, {"usuarioId": 1})
                if owner:
                    raise ValueError(f"Card {number} already belongs to another test profile.")

            for email, number, user_id in assignments:
                profile = profiles.find_one({"usuarioId": user_id}) or {
                    "_id": user_id,
                    "usuarioId": user_id,
                    "sitm": CARD_SYSTEM,
                    "tarjetas": [],
                    "rutas_favoritas": [],
                    "preferencias_notificacion_rutas": [],
                    "recargasAplicadas": [],
                }
                profiles.update_one(
                    {"usuarioId": user_id},
                    {
                        "$set": {
                            "sitm": CARD_SYSTEM,
                            "tarjetas": cards_with_test_card(profile, number),
                        },
                        "$setOnInsert": {
                            "_id": user_id,
                            "rutas_favoritas": [],
                            "preferencias_notificacion_rutas": [],
                            "recargasAplicadas": [],
                        },
                    },
                    upsert=True,
                )
                print(f"Prepared: {email} -> {number}")

        print("Preparation complete. Only Transport loadtest profiles were modified.")
        return 0
    except (OSError, ValueError, PyMongoError) as error:
        print(f"Could not prepare cards: {error}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("\nCanceled.", file=sys.stderr)
        return 130


if __name__ == "__main__":
    raise SystemExit(main())
