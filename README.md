# FastPay

A full-stack banking application built with Spring Boot and React. Version 1 covers the essentials: users can register, log in, check their balance and transfer money. Later versions will harden the application for production (see [Roadmap](#roadmap)).

> **Status:** The developer console supports registration, login, customer onboarding, and an active account dashboard. The backend also supports balance lookup, internal transfers, transaction history, and development funding. The React app is planned. [Core banking API and local funding](docs/core-banking.md)

---

## v1 Scope

| Area | Feature | Description |
|------|---------|-------------|
| Authentication | Registration | Create a user with a validated email and password |
| Authentication | Login | Authenticate with credentials, secured by Spring Security |
| Onboarding | Open a savings account | Validate an Indian address, record consent, and set an MPIN |
| Operations | Check balance | View the current balance of the logged-in user's account |
| Operations | Transfer money | Send money from the user's account to another account |
| Frontend | React app | UI for registration, login, balance and transfers |

---

## Tech Stack

| Layer | Technology |
|-------|------------|
| Language | Java 25 |
| Framework | Spring Boot 4.1.2 |
| Database | MySQL (run with Docker) |
| Frontend | React.js |
| Build | Maven (wrapper included: `mvnw` / `mvnw.cmd`) |

### Backend dependencies

| Dependency | Purpose |
|------------|---------|
| Spring Web MVC | Exposes the HTTP/REST API the frontend calls |
| Spring Data JPA | Reads and writes database records |
| MySQL Driver | Connects the application to MySQL |
| Spring Security | Authentication and authorization |
| Validation | Validates incoming request data |
| Flyway Migration | Versions and applies database schema changes |
| Lombok | Removes boilerplate Java code (getters, constructors, etc.) |
| Spring Boot Actuator | Health checks and monitoring endpoints |
| Spring AI (OpenAI) | AI integration through OpenAI models (version 2.0.1) |

---

## Project Structure

The codebase uses **package by feature**: each business feature has its own package that holds all of its layers (controller, service, repository, entity, DTOs), instead of grouping code by technical layer.

Planned layout:

```
src/main/java/com/banking/fastpay/
├── FastPayApplication.java
├── auth/            # registration, login, security config
├── onboarding/      # customer validation, account creation and account access
├── transfer/        # money transfers between accounts
└── common/          # shared exceptions, error handling, utilities

src/main/resources/
├── application.properties
└── db/migration/    # Flyway scripts (V1__INIT_DB.sql, V2__..., ...)
```

---

## Getting Started

### Prerequisites

- JDK 25
- Docker with the Compose plugin (included in Docker Desktop)

### Windows launcher

Run `.\run_application.bat` to start Docker Desktop if needed, start MySQL with Compose, and launch Spring Boot. On first setup the launcher creates `.env` with local MySQL passwords and generates separate JWT and MPIN secrets when needed. It opens the developer console once FastPay is ready. If you already have a MySQL volume but have lost `.env`, restore its matching settings before using the launcher.

Press Ctrl+C in the launcher terminal to stop the backend. MySQL keeps running in Docker.

### 1. Configure local settings

If you don't have a `.env` file, copy the example from the repository root:

```powershell
Copy-Item .env.example .env
```

Docker Compose and the default/development Spring configuration read `.env` from the repository root. Use one unquoted `KEY=value` pair per line with separate comment lines. Shell environment variables take precedence. Git ignores `.env`. Keep it private and restrict access to the current user on shared machines.

On a fresh setup, fill the four blank fields in `.env.example`'s local copy. Use a password manager to generate two independent random MySQL passwords, or use the following POSIX shell setup **in place of copying the example**. It creates a new owner-only file, refuses to overwrite an existing one and keeps values out of terminal output:

```sh
(
  set -euC
  umask 077
  db_password=$(openssl rand -hex 32)
  root_password=$(openssl rand -hex 32)
  jwt_key=$(openssl rand -base64 32)
  mpin_pepper=$(openssl rand -base64 32)
  printf '%s\n' "MYSQL_PASSWORD=$db_password" "MYSQL_ROOT_PASSWORD=$root_password" \
    "FASTPAY_JWT_SIGNING_KEY=$jwt_key" "FASTPAY_MPIN_PEPPER=$mpin_pepper" > .env
)
```

| Variable | Local host development |
| --- | --- |
| `MYSQL_PASSWORD` | Required by Compose and used by the host app unless `SPRING_DATASOURCE_PASSWORD` overrides it. |
| `MYSQL_ROOT_PASSWORD` | Required by Compose for MySQL. Only the database service needs it. |
| `FASTPAY_JWT_SIGNING_KEY`, `FASTPAY_MPIN_PEPPER` | Required by the app. Each encodes at least 32 independent random bytes in Base64. Keep both stable across restarts. |
| `MYSQL_DATABASE`, `MYSQL_USER`, `MYSQL_PORT` | Optional local defaults are `FastPayDB`, `FastPayAdmin` and host port `3307`. |
| `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | Optional per-field overrides of the local MySQL settings. For example, an app on a future Compose network would connect to `jdbc:mysql://mysql:3306/FastPayDB`. |
| `SERVER_PORT` | Optional HTTP port, default `8080`. |
| `FASTPAY_JWT_ISSUER`, `FASTPAY_JWT_AUDIENCE`, `FASTPAY_JWT_LIFETIME` | Optional defaults `https://fastpay.local`, `fastpay-api` and `15m`. |
| `FASTPAY_LOGIN_*`, `FASTPAY_ONBOARDING_*`, `FASTPAY_API_MAX_REQUEST_BODY_BYTES` | Optional request and rate-limit overrides listed in [the example](.env.example). |

### 2. Start MySQL

From the repository root, with Docker running:

```powershell
docker compose up -d --wait mysql
```

On first startup, Compose initializes `FastPayDB` and creates the `FastPayAdmin` user with the settings in `.env`. MySQL stores its data in a named volume. Flyway applies the versioned migrations on startup. Review the upgrade instructions before starting against an existing database. Hibernate checks the schema against mapped Java entities. Spring AI models are disabled, so startup requires no OpenAI API key. [V2 and V3 onboarding migrations](docs/decisions/fastpay-onboarding.md#database-upgrade) [V4 banking migration](docs/core-banking.md#posting-and-persistence)

Compose publishes MySQL on `127.0.0.1:3307`. To use a different host port, set `MYSQL_PORT` in `.env` before starting Compose and the backend.

**Existing volumes.** Keep Compose project `fastpay` and its `mysql-data` volume. The MySQL image applies initialization credentials only on an empty data directory. Editing `.env` or recreating the container will not change accounts inside an existing volume, and stale settings can fail the MySQL health check. First supply the credentials that match the existing volume. If credentials were weak or inherited old checked-in defaults, take a verified backup, stop app writers, and use an authenticated MySQL administrator session to rotate the existing app and root accounts for their correct host identities. Enter secrets through a protected operator session and avoid command-line arguments or captured transcripts. Update the private settings after the database change, then verify the new login, readiness, and existing data and migration history. If prior credentials are unavailable, recover access or restore a verified backup with an authorized operator. Volume deletion is destructive and is unnecessary for credential rotation.

### 3. Run the backend

```powershell
.\mvnw.cmd spring-boot:run
```

On macOS or Linux, run `sh ./mvnw spring-boot:run`. From the host:

```sh
curl -i http://localhost:8080/actuator/health/liveness
curl -i http://localhost:8080/actuator/health/readiness
```

Both return HTTP `200` and `{"status":"UP"}` when the process is live, startup is complete and MySQL is reachable. After a database outage on a running app, readiness should return `503` while liveness remains `200`. Responses contain status only. The aggregate `/actuator/health` endpoint is also available for local checks.

Open the developer console to register and sign in under `/auth`. Registration saves a user in MySQL with a normalized email and BCrypt password hash, then returns `201 Created` with `registration completed`. An existing email returns `409 Conflict` with `account already registered`. Invalid registration input returns `400 Bad Request` with validation feedback. [Developer console](http://localhost:8080/dev/index.html)

`POST /fastpay/auth/login` accepts JSON with `email` and `password` and returns `200 OK` with `accessToken`, `tokenType` (`Bearer`), and `expiresInSeconds`. The console redacts the displayed token. Use **Copy login response**, then paste it under `/onboarding` for a new account or `/dashboard` for an active account. API clients send the token in the `Authorization: Bearer <token>` header. [Onboarding API and security decisions](docs/decisions/fastpay-onboarding.md)

The frontend integration guide covers request and response examples, post-login routing, form validation, and error recovery. [Frontend integration guide](docs/frontend-integration.md)

### 4. Build and run the tests

With JDK 25 and a running Docker engine using Linux containers, run the Wrapper release check. Testcontainers starts disposable MySQL 8.4 instances with their own credentials and generated security secrets. Keep the local Compose database separate from regression testing.

```powershell
.\mvnw.cmd --version
.\mvnw.cmd clean verify
```

On macOS or Linux, run `sh ./mvnw --version` and `sh ./mvnw clean verify`. The Wrapper uses Maven 3.10.1 and verifies the SHA-256 of a fresh distribution download, including the shell Wrapper's tarball fallback when `unzip` is unavailable. After a successful build, run `java -jar target/fastpay-0.0.1-SNAPSHOT.jar` with the same runtime configuration. Separate unit development runs can use `.\mvnw.cmd "-Dtest=RegisterRequestTests,AuthServiceTests,AuthControllerValidationTests" test` without Docker.

### Production configuration contract

- Set `SPRING_PROFILES_ACTIVE=prod` in the process environment. The `prod` and `production` profiles both skip the local `.env` import and loopback datasource defaults, restrict the developer console and disable the funding runner, even when `dev` is also active.
- Supply `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `FASTPAY_JWT_SIGNING_KEY` and `FASTPAY_MPIN_PEPPER` from protected runtime configuration. Equivalent Spring properties can be mounted. Use verified database TLS and keep passwords out of the JDBC URL. Keep the JWT key consistent across replicas and plan for reauthentication when rotating it. Changing the MPIN pepper requires handling existing credentials that depend on it.
- Spring AI providers remain disabled. Flyway still applies migrations at startup and Hibernate validates the schema. Set `SPRING_FLYWAY_ENABLED=false` only once a separately verified migration step applies the release schema before app startup.
- Actuator exposes only health over HTTP. Keep it on the private probe path at ingress. Public routing must continue to exclude management and development endpoints and preserve the production transfer restriction.
- Spring Boot uses graceful shutdown with an explicit `30s` per lifecycle phase. This keeps the framework default, allows active HTTP requests time to finish, and bounds waiting in each phase. A future supervisor must drain traffic first and allow more time than the Spring phase budget for shutdown and teardown. Verify the lifecycle with real in-flight requests before deployment.

---

## Roadmap

v1 delivers the core features listed above. Later versions focus on making the application production-ready. See [roadmap.md](roadmap.md) for details.
