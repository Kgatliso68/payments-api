# Payments API
 
![CI](https://github.com/Kgatliso68/payments-api/actions/workflows/ci.yml/badge.svg)
 
A simulated **payments and ledger REST API** built with Java 21, Spring Boot 4 and PostgreSQL. Users register, log in, open accounts and move money between them using **idempotent transfers**, a **double-entry ledger** and **concurrency-safe balance updates**.
 
> **Sandbox only.** No real money, cards or banks are involved. Accounts are created with a capped, self-assigned opening balance so the system can be tried out.
 
**Live demo:** https://payments-api-sn7z.onrender.com/swagger-ui.html
 
The demo runs on a free hosting tier, so the first request after a period of inactivity can take about a minute while the service wakes up.
 
![Swagger UI](docs/swagger-ui.png)
 
## Why this project
 
Payments code has to stay correct when things go wrong: requests get retried, users double-click, and many transfers hit the same account at the same time. This project focuses on exactly those problems, and proves the answers with automated tests that run against a real PostgreSQL database.
 
## Features
 
- **JWT authentication** with BCrypt-hashed passwords (register and login)
- **Account ownership:** users can only see and spend from their own accounts. Someone else's account looks like it doesn't exist (404, not 403)
- **Transfers between accounts** with currency and sufficient-funds checks
- **Idempotency keys:** retrying the same request never moves money twice. Keys are scoped per user
- **Double-entry ledger:** every transfer writes one DEBIT and one CREDIT entry in the same database transaction. Ledger rows are append-only
- **Concurrency safety:** row-level locking with a fixed lock order, so simultaneous transfers cannot lose updates, overdraw an account or deadlock
- **Database-enforced rules:** CHECK, UNIQUE and foreign key constraints back up the application code
- **OpenAPI / Swagger UI** for exploring and trying the API
- **One-command setup** with Docker Compose, and CI on every push
 
## Tech stack
 
| Area | Technology |
|---|---|
| Language / framework | Java 21, Spring Boot 4.2, Spring MVC |
| Security | Spring Security (OAuth2 resource server, HS256 JWT), BCrypt |
| Persistence | Spring Data JPA / Hibernate, PostgreSQL 17, Flyway migrations |
| API docs | springdoc-openapi (Swagger UI) |
| Testing | JUnit 5, Mockito, AssertJ, Testcontainers (real PostgreSQL) |
| Build / run | Maven, Docker (multi-stage build), Docker Compose |
| CI | GitHub Actions |
 
## Architecture
 
```mermaid
flowchart LR
    Client([Client or Swagger UI]) -->|HTTPS and Bearer JWT| Sec[Spring Security<br/>JWT resource server]
    Sec --> Ctrl[Controllers<br/>auth, accounts, transfers]
    Ctrl --> Svc[Services<br/>business rules and transactions]
    Svc --> Repo[Spring Data JPA<br/>repositories]
    Repo --> DB[(PostgreSQL<br/>schema managed by Flyway)]
```
 
### How a transfer works
 
```mermaid
sequenceDiagram
    participant C as Client
    participant API as TransferController
    participant S as TransferService
    participant DB as PostgreSQL
    C->>API: POST /api/v1/transfers with Bearer JWT and Idempotency-Key
    API->>S: transfer(userId, key, request)
    S->>DB: BEGIN transaction
    S->>DB: SELECT FOR UPDATE on both accounts in a fixed order
    S->>S: check the caller owns the source account
    S->>DB: look up this user's earlier request with the same key
    alt key already used for the same request
        S-->>API: original transfer
        API-->>C: 200 OK with Idempotent-Replayed true
    else new request
        S->>S: check currency and sufficient funds
        S->>DB: update both balances, insert transfer, insert DEBIT and CREDIT entries
        S->>DB: COMMIT
        API-->>C: 201 Created
    end
```
 
### Data model
 
```mermaid
erDiagram
    USERS ||--o{ ACCOUNTS : owns
    USERS ||--o{ TRANSFERS : initiates
    ACCOUNTS ||--o{ LEDGER_ENTRIES : has
    TRANSFERS ||--|{ LEDGER_ENTRIES : produces
    USERS {
        uuid id PK
        string email UK
        string password_hash
    }
    ACCOUNTS {
        uuid id PK
        uuid owner_id FK
        string currency
        numeric balance
        bigint version
    }
    TRANSFERS {
        uuid id PK
        uuid initiated_by FK
        string idempotency_key
        uuid from_account_id FK
        uuid to_account_id FK
        numeric amount
    }
    LEDGER_ENTRIES {
        uuid id PK
        uuid transfer_id FK
        uuid account_id FK
        string direction
        numeric amount
    }
```
 
## API overview
 
| Method | Endpoint | Auth | Description |
|---|---|---|---|
| POST | `/api/v1/auth/register` | No | Create a user |
| POST | `/api/v1/auth/login` | No | Log in and receive a JWT access token |
| POST | `/api/v1/accounts` | Yes | Open an account (sandbox opening balance, capped) |
| GET | `/api/v1/accounts` | Yes | List your accounts |
| GET | `/api/v1/accounts/{id}` | Yes | Get one of your accounts |
| POST | `/api/v1/transfers` | Yes | Transfer money. Requires an `Idempotency-Key` header |
| GET | `/actuator/health` | No | Health check |
 
Transfer responses:
 
| Status | Meaning |
|---|---|
| 201 | Transfer created |
| 200 | Same key and same request seen before. The original transfer is returned and `Idempotent-Replayed: true` is set |
| 409 | The idempotency key was already used for a different request |
| 404 | The source or destination account does not exist, or the source account is not yours |
| 422 | Insufficient funds or currency mismatch |
| 400 | Invalid input or missing `Idempotency-Key` |
| 401 | Missing, invalid or expired token |
 
## Quick start
 
You need Docker. No Java installation is required for this route.
 
```bash
git clone https://github.com/Kgatliso68/payments-api.git
cd payments-api
cp .env.example .env        # then put a random value of 32+ characters in JWT_SECRET
docker compose up -d --build
```
 
Open http://localhost:8080/swagger-ui.html
 
### Local development
 
```bash
docker compose up -d db     # start only the database
./mvnw spring-boot:run      # run the app (Java 21+)
```
 
## Try it
 
The easiest way is Swagger UI: log in, click **Authorize**, paste the `accessToken` (without the word "Bearer"), then call the other endpoints.
 
With curl:
 
```bash
BASE=http://localhost:8080
 
# 1. Register, then log in. Copy the accessToken from the response.
curl -X POST $BASE/api/v1/auth/register -H "Content-Type: application/json" \
  -d '{"email":"demo@example.com","fullName":"Demo User","password":"Password123"}'
 
curl -X POST $BASE/api/v1/auth/login -H "Content-Type: application/json" \
  -d '{"email":"demo@example.com","password":"Password123"}'
 
TOKEN=<paste the accessToken here>
 
# 2. Open two accounts. Copy each "id" from the responses.
curl -X POST $BASE/api/v1/accounts -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" -d '{"currency":"ZAR","initialBalance":1000.00}'
 
curl -X POST $BASE/api/v1/accounts -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" -d '{"currency":"ZAR","initialBalance":0.00}'
 
# 3. Transfer R100 from the first account to the second
curl -X POST $BASE/api/v1/transfers -H "Authorization: Bearer $TOKEN" \
  -H "Idempotency-Key: demo-001" -H "Content-Type: application/json" \
  -d '{"fromAccountId":"<FROM_ID>","toAccountId":"<TO_ID>","currency":"ZAR","amount":100.00}'
 
# 4. Send exactly the same request again.
#    You get 200 with "Idempotent-Replayed: true", and no second payment is made.
```
 
## Design decisions
 
- **Exact money.** Amounts are `BigDecimal` in Java and `NUMERIC(19,2)` in PostgreSQL, never floating point.
- **Double-entry ledger.** Each transfer produces a DEBIT and a CREDIT in the same transaction, so credits always equal debits. Ledger entries are append-only and have no setters.
- **Pessimistic locking over optimistic retries.** Transfers lock both account rows with `SELECT ... FOR UPDATE`. Concurrent transfers queue and all succeed, instead of failing with version conflicts and needing retries. A `@Version` column stays as a safety net.
- **Deadlock avoidance.** Both accounts are always locked in the same order (by id), so a transfer A to B and a simultaneous transfer B to A cannot deadlock.
- **Idempotency in two layers.** The service checks for an earlier request with the same key, and a `UNIQUE (initiated_by, idempotency_key)` constraint guarantees it at the database level. Reusing a key with different details returns 409 instead of silently doing something else.
- **No information leaks.** Another user's account returns 404, so account ids cannot be probed. Login failures use one message for "unknown email" and "wrong password", and BCrypt is still run for unknown emails to keep timing similar.
- **Stateless auth.** Spring Security validates HS256-signed JWTs, so there are no server-side sessions.
- **Constraints as a second line of defence.** `CHECK (balance >= 0)`, positive amounts, different source and destination, foreign keys and unique keys are enforced in the database.
- **Tests against the real thing.** Integration tests use Testcontainers with PostgreSQL, so locking behaviour is tested on the actual database engine, not an in-memory stand-in.
 
## Testing
 
```bash
./mvnw test        # needs Docker running (Testcontainers starts PostgreSQL)
```
 
19 automated tests:
 
| Type | Count | What they check |
|---|---|---|
| Unit (Mockito) | 9 | Transfer rules: funds, currency, ownership, idempotency, validation, balanced ledger entries |
| Concurrency (Testcontainers) | 4 | 100 simultaneous transfers lose no money. Opposite-direction transfers don't deadlock. The same idempotency key sent 20 times at once moves money once. 100 requests against a balance of 50 never overdraw |
| API / security (HTTP) | 5 | 401 without a valid token, registration and login rules, users cannot see or spend each other's money, retried payments apply once, idempotency keys are per user |
| Application context | 1 | The app starts on an empty database and every migration matches the entities |
 
GitHub Actions runs the build and all tests on every push, and also builds the Docker image.
 
## Known limitations
 
This is a learning and portfolio project, and these gaps are deliberate:
 
- Access tokens only: no refresh tokens and no revocation or logout
- No rate limiting on login or other endpoints
- Opening balances are a capped sandbox feature. They are not recorded as ledger entries, so the ledger proves that transfers balance but cannot rebuild balances from scratch
- Single currency per transfer, with no FX conversion
- No endpoint yet to list transfers or ledger entries, and no pagination
- HS256 uses one shared secret, which is fine for a single service but would be replaced by asymmetric keys with multiple services
 
## Roadmap
 
- Transfer and ledger history endpoints with pagination
- A proper deposit flow that writes ledger entries
- Refresh tokens and rate limiting
- Asynchronous notifications through a message broker
- Metrics with Micrometer and Prometheus
 
## Project structure
 
```
src/main/java/com/kgatliso/payments_api/
  account/    accounts: entity, repository, service, controller
  auth/       users, registration, login, token issuing
  transfer/   transfers, ledger entries, the transfer service
  security/   Spring Security and JWT configuration
  config/     OpenAPI configuration
  common/     shared exceptions and error handling
src/main/resources/db/migration/   Flyway migrations (V1 to V3)
src/test/                          unit, concurrency and API tests
Dockerfile                         multi-stage build
docker-compose.yml                 PostgreSQL and the app
```
 
## Author
 
Built by **Kgatliso** as a portfolio project for backend developer roles.
GitHub: [@Kgatliso68](https://github.com/Kgatliso68) | LinkedIn: www.linkedin.com/in/kgatliso-mmekoe-237526224