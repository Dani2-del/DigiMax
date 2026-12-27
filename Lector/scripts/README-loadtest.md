# Lector load test fixtures

The Orquestador laboratory offers two Lector scenarios:

- **Consultar inventario RFID** reads the local card inventory.
- **Simular lectura RFID y débito** charges one Transcaribe fare per iteration and sends an immediate duplicate scan to verify Lector rejects it. This scenario writes to the isolated Lector and Billetera load-test databases.

Both scenarios require an account in isolated Access with `ROLE_ADMIN` or `ROLE_MODERATOR` assigned to `BILLETERA`, because Lector restricts its browser API to those roles. k6 signs in once during setup and reuses the session, so the run measures Lector rather than creating a login storm.

Before starting Orquestador, configure `LECTOR_MONGODB_URI` to point exactly to `digitrans_lector_loadtest`. The laboratory also needs the already isolated Access and Wallet URIs, Redis, JWT keys, and `LECTOR_API_KEY` configured in its environment. The preparation button starts Access, Wallet, and Lector on local test ports.

Prepare the 100 RFID fixtures once, after creating the Access test accounts and preparing their Wallet fixtures:

```powershell
python -m pip install -r .\Lector\scripts\requirements-seed.txt
python .\Lector\scripts\seed-lector-loadtest-cards.py
```

The fixture script reads the 100 test emails from `Orquestador/logs/performance/transport-test-accounts-emails.txt`. It asks for Access, Wallet, and Lector MongoDB URIs without echoing them, verifies every account has an active Wallet with enough balance for a Transcaribe fare, then asks for `PREPARAR PRUEBAS`. It only writes the `K6RFID000001`–`K6RFID000100` records in `digitrans_lector_loadtest`; Access and Wallet are read only.

In the laboratory, select **Lector**, press **Preparar Lector**, then choose a scenario. Enter the authorized test account and password. The read scenario needs the consent checkbox because every successful iteration debits one fare from a test Wallet. Use 1, 5, 10, then up to 100 VUs and the same number of total iterations. For a 100-read run, each VU gets its own card, and each card is charged once. If the inventory preflight returns HTTP 403, the account does not have the required isolated role/service assignment.
