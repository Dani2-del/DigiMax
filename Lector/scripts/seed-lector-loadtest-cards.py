from __future__ import annotations

import getpass
import re
import sys
from pathlib import Path
from urllib.parse import unquote, urlsplit

from bson import Decimal128, ObjectId
from pymongo import MongoClient
from pymongo.errors import PyMongoError


ACCESS_DATABASE = "digitrans_acceso_loadtest"
WALLET_DATABASE = "digitrans_billetera_loadtest"
LECTOR_DATABASE = "digitrans_lector_loadtest"
EMAILS_FILE = (
    Path(__file__).resolve().parents[2]
    / "Orquestador"
    / "logs"
    / "performance"
    / "transport-test-accounts-emails.txt"
)
UID_PREFIX = "K6RFID"


def load_emails() -> list[str]:
    if not EMAILS_FILE.is_file():
        raise ValueError(f"Test account list was not found: {EMAILS_FILE}")
    emails = [line.strip() for line in EMAILS_FILE.read_text(encoding="utf-8-sig").splitlines()]
    emails = [email for email in emails if email and not email.startswith("#")]
    if len(emails) != 100 or len({email.casefold() for email in emails}) != 100:
        raise ValueError("Expected exactly 100 distinct test account emails.")
    if any(not re.fullmatch(r"[^\s@]+@[^\s@]+\.[^\s@]+", email) for email in emails):
        raise ValueError("The test account list contains an invalid email address.")
    return emails


def validate_uri(uri: str, database: str) -> None:
    if "<" in uri or ">" in uri or not re.match(r"^mongodb(?:\+srv)?://", uri, re.IGNORECASE):
        raise ValueError("MongoDB URI is invalid.")
    parsed = urlsplit(uri)
    actual_database = unquote(parsed.path.lstrip("/").split("/", 1)[0])
    if not parsed.hostname or actual_database != database:
        raise ValueError(f"Canceled: URI must point exactly to '{database}'.")


def mongo_id(value: str) -> str | ObjectId:
    return ObjectId(value) if ObjectId.is_valid(value) else value


def numeric_balance(value: object) -> float:
    if isinstance(value, Decimal128):
        return float(value.to_decimal())
    try:
        return float(value)
    except (TypeError, ValueError):
        return 0.0


def main() -> int:
    try:
        if len(sys.argv) != 1:
            raise ValueError("Usage: seed-lector-loadtest-cards.py")
        emails = load_emails()
        access_uri = getpass.getpass("Access loadtest MongoDB URI (hidden): ").strip()
        validate_uri(access_uri, ACCESS_DATABASE)
        wallet_uri = getpass.getpass("Wallet loadtest MongoDB URI (hidden): ").strip()
        validate_uri(wallet_uri, WALLET_DATABASE)
        lector_uri = getpass.getpass("Lector loadtest MongoDB URI (hidden): ").strip()
        validate_uri(lector_uri, LECTOR_DATABASE)

        print(f"Will prepare 100 linked RFID cards in {LECTOR_DATABASE}:")
        print(f"  UID range: {UID_PREFIX}000001 to {UID_PREFIX}000100")
        print("  Access and Wallet are read only; only these Lector fixture UIDs are updated.")
        if input("Type PREPARAR PRUEBAS to continue: ").strip() != "PREPARAR PRUEBAS":
            print("Canceled.")
            return 2

        with MongoClient(access_uri, serverSelectionTimeoutMS=15_000) as access_client, \
                MongoClient(wallet_uri, serverSelectionTimeoutMS=15_000) as wallet_client, \
                MongoClient(lector_uri, serverSelectionTimeoutMS=15_000) as lector_client:
            access_client.admin.command("ping")
            wallet_client.admin.command("ping")
            lector_client.admin.command("ping")
            access_users = access_client[ACCESS_DATABASE]["usuarios"]
            wallets = wallet_client[WALLET_DATABASE]["billeteras_universales"]
            cards = lector_client[LECTOR_DATABASE]["tarjetas_rfid"]
            users = list(access_users.find({"correo": {"$in": emails}}, {"_id": 1, "correo": 1}))
            ids_by_email = {user["correo"].casefold(): str(user["_id"]) for user in users}
            missing = [email for email in emails if email.casefold() not in ids_by_email]
            if missing:
                raise ValueError(f"Could not find {len(missing)} accounts in Access loadtest.")

            assignments: list[tuple[str, str]] = []
            for index, email in enumerate(emails, start=1):
                user_id = ids_by_email[email.casefold()]
                wallet = wallets.find_one({"_id": mongo_id(user_id)}, {"estado_tarjeta": 1, "activada_por_usuario": 1, "saldo": 1})
                if not wallet or wallet.get("estado_tarjeta") != "ACTIVA" or not wallet.get("activada_por_usuario"):
                    raise ValueError(f"Wallet fixture is missing or inactive for {email}.")
                if numeric_balance(wallet.get("saldo")) < 3900:
                    raise ValueError(f"Wallet fixture balance is below the Transcaribe fare for {email}.")
                uid = f"{UID_PREFIX}{index:06d}"
                existing = cards.find_one({"_id": uid}, {"usuarioId": 1})
                if existing and existing.get("usuarioId") not in (None, user_id):
                    raise ValueError(f"RFID test UID {uid} is already linked to another user.")
                assignments.append((uid, user_id))

            for uid, user_id in assignments:
                cards.replace_one(
                    {"_id": uid},
                    {"_id": uid, "usuarioId": user_id, "activa": True},
                    upsert=True,
                )
            print("Prepared 100 linked RFID fixtures. Only digitrans_lector_loadtest was modified.")
        return 0
    except (OSError, ValueError, PyMongoError) as error:
        print(f"Could not prepare RFID fixtures: {error}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("\nCanceled.", file=sys.stderr)
        return 130


if __name__ == "__main__":
    raise SystemExit(main())
