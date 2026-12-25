from __future__ import annotations

import getpass
import re
import sys
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import unquote, urlsplit

from bson import Decimal128
from pymongo import MongoClient
from pymongo.errors import PyMongoError


ACCESS_DATABASE = "digitrans_acceso_loadtest"
MOBILE_DATABASE = "digitrans_recargas_loadtest"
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


def main() -> int:
    try:
        emails_path = Path(sys.argv[1]).expanduser() if len(sys.argv) > 1 else DEFAULT_EMAILS
        if len(sys.argv) > 2:
            raise ValueError("Usage: seed-mobile-loadtest-lines.py [email-list-path]")
        emails = read_emails(emails_path)
        access_uri = getpass.getpass("Access loadtest MongoDB URI (hidden): ").strip()
        validate_uri(access_uri, ACCESS_DATABASE)
        mobile_uri = getpass.getpass("Mobile recharge loadtest MongoDB URI (hidden): ").strip()
        validate_uri(mobile_uri, MOBILE_DATABASE)

        print(f"Will prepare {len(emails)} mobile recharge fixtures in {MOBILE_DATABASE}:")
        print("  One Claro SIM line per account; phone numbers 3000000001 onward")
        print("  A COP 3,000 simulated package will be available for k6")
        print("  Existing matching test fixtures will be updated; no users or transactions are deleted")
        if input("Type PREPARAR PRUEBAS to continue: ").strip() != "PREPARAR PRUEBAS":
            print("Canceled.")
            return 2

        with MongoClient(access_uri, serverSelectionTimeoutMS=15_000) as access_client, \
                MongoClient(mobile_uri, serverSelectionTimeoutMS=15_000) as mobile_client:
            access_client.admin.command("ping")
            mobile_client.admin.command("ping")
            users_collection = access_client[ACCESS_DATABASE]["usuarios"]
            mobile_database = mobile_client[MOBILE_DATABASE]
            users = list(users_collection.find({"correo": {"$in": emails}}, {"_id": 1, "correo": 1}))
            user_ids = {user["correo"].casefold(): str(user["_id"]) for user in users}
            missing = [email for email in emails if email.casefold() not in user_ids]
            if missing:
                raise ValueError(
                    f"Could not find {len(missing)} accounts in Access loadtest. "
                    "Use emails from the isolated test account list."
                )

            operators = mobile_database["operadores_movil"]
            operator = operators.find_one({"nombre": re.compile(r"^Claro$", re.IGNORECASE)})
            if operator is None:
                operator_id = "loadtest-claro"
                operators.update_one(
                    {"_id": operator_id},
                    {"$set": {"nombre": "Claro", "activo": True}},
                    upsert=True,
                )
            else:
                operator_id = operator["_id"]
                operators.update_one({"_id": operator_id}, {"$set": {"activo": True}})

            mobile_database["paquetes_movil"].update_one(
                {"_id": "loadtest-claro-paquete"},
                {"$set": {
                    "operadorId": operator_id,
                    "nombre": "Paquete de prueba k6",
                    "descripcion": "Paquete aislado para pruebas locales de carga; no se activa en la red del operador.",
                    "precio": Decimal128("3000.00"),
                    "categoria": "PAQUETE",
                    "activo": True,
                }},
                upsert=True,
            )

            lines = mobile_database["lineas_movil"]
            assignments = [(email, user_ids[email.casefold()], 3_000_000_000 + index)
                           for index, email in enumerate(emails, start=1)]
            now = datetime.now(timezone.utc)
            for _, user_id, phone in assignments:
                line_id = f"loadtest:{user_id}"
                lines.update_one(
                    {"_id": line_id},
                    {"$set": {
                        "usuarioId": user_id,
                        "operadorId": operator_id,
                        "telefono": str(phone),
                        "alias": "Prueba K6",
                        "creadaEn": now,
                    }},
                    upsert=True,
                )
            print(f"Prepared {len(assignments)} SIM line fixtures and one test package.")
            print(f"Operator fixture: {operator_id}; first phone: {assignments[0][2]}")
            print(f"Only {MOBILE_DATABASE} was modified; Access was read only.")
        return 0
    except (OSError, ValueError, PyMongoError) as error:
        print(f"Could not prepare mobile recharge fixtures: {error}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("\nCanceled.", file=sys.stderr)
        return 130


if __name__ == "__main__":
    raise SystemExit(main())
