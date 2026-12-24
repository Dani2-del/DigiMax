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
DEFAULT_EMAILS = (
    Path(__file__).resolve().parents[2]
    / "Orquestador"
    / "logs"
    / "performance"
    / "transport-test-accounts-emails.txt"
)
URI_PREFIX = re.compile(r"^mongodb(?:\+srv)?://", re.IGNORECASE)


def read_emails(path: Path) -> list[str]:
    if not path.is_file():
        raise ValueError(f"Email list was not found: {path}")
    emails = [line.strip() for line in path.read_text(encoding="utf-8-sig").splitlines()]
    emails = [email for email in emails if email and not email.startswith("#")]
    if not 1 <= len(emails) <= 100:
        raise ValueError("The list must contain between 1 and 100 test emails.")
    if len({email.casefold() for email in emails}) != len(emails):
        raise ValueError("The list contains duplicate emails.")
    if any(not re.fullmatch(r"[^\s@]+@[^\s@]+\.[^\s@]+", email) for email in emails):
        raise ValueError("The list contains an invalid email address.")
    return emails


def validate_uri(uri: str, database: str) -> None:
    if "<" in uri or ">" in uri or not URI_PREFIX.match(uri):
        raise ValueError("MongoDB URI is invalid.")
    parsed = urlsplit(uri)
    actual = unquote(parsed.path.lstrip("/").split("/", 1)[0])
    if not parsed.hostname or actual != database:
        raise ValueError(f"Canceled: URI must point exactly to '{database}'.")


def mongo_id(value: str) -> str | ObjectId:
    """Mirror Spring Data's String @Id conversion for 24-character ObjectIds."""
    return ObjectId(value) if ObjectId.is_valid(value) else value


def main() -> int:
    try:
        emails_path = Path(sys.argv[1]).expanduser() if len(sys.argv) > 1 else DEFAULT_EMAILS
        if len(sys.argv) > 2:
            raise ValueError("Usage: seed-wallet-loadtest.py [email-list-path]")
        emails = read_emails(emails_path)
        access_uri = getpass.getpass("Access loadtest MongoDB URI (hidden): ").strip()
        validate_uri(access_uri, ACCESS_DATABASE)
        wallet_uri = getpass.getpass("Wallet loadtest MongoDB URI (hidden): ").strip()
        validate_uri(wallet_uri, WALLET_DATABASE)

        print(f"Will prepare {len(emails)} wallet fixtures in {WALLET_DATABASE}:")
        print("  Initial balance per wallet: COP 1,000,000")
        print("  The selected loadtest wallet records and their movement histories will be reset.")
        if input("Type PREPARAR PRUEBAS to continue: ").strip() != "PREPARAR PRUEBAS":
            print("Canceled.")
            return 2

        with MongoClient(access_uri, serverSelectionTimeoutMS=15_000) as access_client, \
                MongoClient(wallet_uri, serverSelectionTimeoutMS=15_000) as wallet_client:
            access_client.admin.command("ping")
            wallet_client.admin.command("ping")
            access_users = access_client[ACCESS_DATABASE]["usuarios"]
            wallets = wallet_client[WALLET_DATABASE]["billeteras_universales"]
            users = list(access_users.find({"correo": {"$in": emails}}, {"_id": 1, "correo": 1}))
            user_ids = {user["correo"].casefold(): str(user["_id"]) for user in users}
            missing = [email for email in emails if email.casefold() not in user_ids]
            if missing:
                raise ValueError(
                    f"Could not find {len(missing)} accounts in Access loadtest. "
                    "Use emails from the isolated test account list."
                )

            assignments = [(email, user_ids[email.casefold()], f"9{index:09d}")
                           for index, email in enumerate(emails, start=1)]
            for _, user_id, card_number in assignments:
                owner = wallets.find_one({
                    "numero_tarjeta": card_number,
                    "_id": {"$nin": [user_id, mongo_id(user_id)]},
                }, {"_id": 1})
                if owner:
                    raise ValueError(f"Test card {card_number} already belongs to another wallet fixture.")
            # Earlier versions wrote ObjectId-backed Access identities as BSON strings.
            # Remove those stale test-only keys before replacing them with the native ID type.
            string_ids = [user_id for _, user_id, _ in assignments if isinstance(mongo_id(user_id), ObjectId)]
            if string_ids:
                wallets.delete_many({"_id": {"$in": string_ids}})
            for _, user_id, card_number in assignments:
                wallets.replace_one(
                    {"_id": mongo_id(user_id)},
                    {
                        "_id": mongo_id(user_id),
                        "numero_tarjeta": card_number,
                        "saldo": Decimal128("1000000.00"),
                        "activada_por_usuario": True,
                        "estado_tarjeta": "ACTIVA",
                        "diseno_tarjeta": "OCEANO",
                        "movimientos": [],
                        "tarjetas_desactivadas": [],
                    },
                    upsert=True,
                )
            print(f"Prepared {len(assignments)} wallet fixtures. Only Billetera loadtest was modified.")
        return 0
    except (OSError, ValueError, PyMongoError) as error:
        print(f"Could not prepare wallets: {error}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("\nCanceled.", file=sys.stderr)
        return 130


if __name__ == "__main__":
    raise SystemExit(main())
