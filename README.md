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

- Docker with Linux containers, BuildKit, and the Compose plugin (included in Docker Desktop)
- JDK 25 for running Spring Boot or the tests on the host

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

| Variable | Local development |
| --- | --- |
| `MYSQL_PASSWORD` | Required by Compose and used by the host app unless `SPRING_DATASOURCE_PASSWORD` overrides it. |
| `MYSQL_ROOT_PASSWORD` | Required by Compose for MySQL. Only the database service needs it. |
| `FASTPAY_JWT_SIGNING_KEY`, `FASTPAY_MPIN_PEPPER` | Required by the app. Each encodes at least 32 independent random bytes in Base64. Keep both stable across restarts. |
| `MYSQL_DATABASE`, `MYSQL_USER`, `MYSQL_PORT` | Optional local defaults are `FastPayDB`, `FastPayAdmin` and host port `3307`. |
| `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | Optional overrides when running on the host. Compose supplies these to the backend from the MySQL service name, internal port `3306`, database name and application user credentials. |
| `FASTPAY_PORT`, `SERVER_PORT` | Optional host port overrides. Use `FASTPAY_PORT` for Compose and `SERVER_PORT` for a host-run app. Both default to `8080`. |
| `SPRING_PROFILES_ACTIVE` | Optional profile selection. The default allows the local developer console. Funding has separate operator controls. |
| `FASTPAY_IMAGE_TAG`, `FASTPAY_SOURCE_REVISION` | Optional Compose image tag and OCI revision metadata. Use the full Git SHA for the revision when building a clean checkout. |
| `FASTPAY_JWT_ISSUER`, `FASTPAY_JWT_AUDIENCE`, `FASTPAY_JWT_LIFETIME` | Optional defaults `https://fastpay.local`, `fastpay-api` and `15m`. |
| `FASTPAY_LOGIN_*`, `FASTPAY_ONBOARDING_*`, `FASTPAY_API_MAX_REQUEST_BODY_BYTES` | Optional request and rate-limit overrides listed in [the example](.env.example). |

### 2. Run the complete backend with Docker Compose

From the repository root, start Docker and run:

```sh
docker compose up --build -d
docker compose ps
docker compose logs -f backend mysql
```

Compose starts the backend after MySQL passes its authenticated health check. On a fresh volume, MySQL initializes the schema and application user from `.env`. At backend startup, Flyway applies pending migrations and Hibernate validates the schema. Review the upgrade instructions before starting against an existing database. Spring AI models are disabled, so startup requires no OpenAI API key. [V2 and V3 onboarding migrations](docs/decisions/fastpay-onboarding.md#database-upgrade) [V4 banking migration](docs/core-banking.md#posting-and-persistence)

Both services share a Compose network. The backend connects to `mysql:3306`, and the database keeps its host mapping at `127.0.0.1:3307` for the host workflow. The backend is published at `127.0.0.1:8080` by default. Ctrl+C exits log following. Use `docker compose up --build --wait` to wait for both services to become healthy.

| Operation | Command |
| --- | --- |
| Check container state and health | `docker compose ps` |
| Stop both services and keep their containers | `docker compose stop` |
| Start existing services again | `docker compose up -d` |
| Restart the backend process with its existing configuration | `docker compose restart backend` |
| Rebuild and apply source or environment changes | `docker compose up --build -d` |
| Remove service containers and their network | `docker compose down` |

### Database persistence and credential rotation

`docker compose stop`, `restart` and plain `down` retain the named database volume. `docker compose down -v` deletes the volume and its database records. Keep the default Compose project name `fastpay` to continue using `fastpay_mysql-data`. A separate project name selects a separate named volume.

**Existing volumes.** Keep Compose project `fastpay` and its `mysql-data` volume. The MySQL image applies initialization credentials only on an empty data directory. Editing `.env` or recreating the container will not change accounts inside an existing volume, and stale settings can fail the MySQL health check. First supply the credentials that match the existing volume. If credentials were weak or inherited old checked-in defaults, take a verified backup, stop app writers, and use an authenticated MySQL administrator session to rotate the existing app and root accounts for their correct host identities. Enter secrets through a protected operator session and avoid command-line arguments or captured transcripts. Update the private settings after the database change, then verify the new login, readiness, and existing data and migration history. If prior credentials are unavailable, recover access or restore a verified backup with an authorized operator. Volume deletion is destructive and is unnecessary for credential rotation.

### 3. Run Spring Boot on the host

If the Compose backend is running, stop it first with `docker compose stop backend`. Start MySQL and wait for its readiness check:

```sh
docker compose up -d --wait mysql
```

```powershell
.\mvnw.cmd spring-boot:run
```

On macOS or Linux, run `sh ./mvnw spring-boot:run`. On Windows, `.\run_application.bat` can start Docker Desktop, fill missing local secrets, start MySQL and launch Spring Boot. If you already have a database volume but have lost `.env`, restore its matching settings before using the launcher. Ctrl+C stops the host app while MySQL keeps running.

### Check application health and use the API

With either workflow, check the endpoints from the host using the configured HTTP port:

```sh
curl -i http://127.0.0.1:8080/actuator/health/liveness
curl -i http://127.0.0.1:8080/actuator/health/readiness
```

Both return HTTP `200` and `{"status":"UP"}` when the process is live, startup is complete and MySQL is reachable. After a database outage on a running app, readiness should return `503` while liveness remains `200`. Responses contain status only. The aggregate `/actuator/health` endpoint is also available for local checks.

Open the developer console to register and sign in under `/auth`. Registration saves a user in MySQL with a normalized email and BCrypt password hash, then returns `201 Created` with `registration completed`. An existing email returns `409 Conflict` with `account already registered`. Invalid registration input returns `400 Bad Request` with validation feedback. [Developer console](http://localhost:8080/dev/index.html)

`POST /fastpay/auth/login` accepts JSON with `email` and `password` and returns `200 OK` with `accessToken`, `tokenType` (`Bearer`), and `expiresInSeconds`. The console redacts the displayed token. Use **Copy login response**, then paste it under `/onboarding` for a new account or `/dashboard` for an active account. API clients send the token in the `Authorization: Bearer <token>` header. [Onboarding API and security decisions](docs/decisions/fastpay-onboarding.md)

The frontend integration guide covers request and response examples, post-login routing, form validation, and error recovery. [Frontend integration guide](docs/frontend-integration.md)

### Fund an isolated local account

Use synthetic identities and funds in a separate Compose project. For the first run, use the generation steps above with `.env.funding` as the output file. Set `MYSQL_PORT=13307` and `FASTPAY_PORT=18080` in that file, or choose other free loopback ports. Reserve the project name for this exercise and keep its matching secrets for later runs. Start the isolated stack, then sign in and open an account using its developer console before running the funding command.

```sh
docker compose --env-file .env.funding -p fastpay-funding up --build --wait
docker compose --env-file .env.funding -p fastpay-funding run --rm backend \
  --spring.profiles.active=dev --fastpay.banking.dev-funding.enabled=true \
  --fund-account=KP8R32H7MN5A --fund-amount=500.00 --fund-key=local-funding-001
docker compose --env-file .env.funding -p fastpay-funding down
```

Replace the sample account number with the one you opened. Use a new funding key for each intended credit and reuse that key only when retrying the same credit. The one-shot funding runner exits after processing and requires explicit enablement. For the equivalent host command, use the isolated database's port and credentials. [Funding behavior and host command](docs/core-banking.md#fund-a-local-account)

### 4. Build and run the tests

With JDK 25 and a running Docker engine using Linux containers, run the Wrapper release check. Testcontainers starts disposable MySQL 8.4 instances with their own credentials and generated security secrets. Keep the local Compose database separate from regression testing.

```powershell
.\mvnw.cmd --version
.\mvnw.cmd clean verify
```

On macOS or Linux, run `sh ./mvnw --version` and `sh ./mvnw clean verify`. The Wrapper uses Maven 3.10.1 and verifies the SHA-256 of a fresh distribution download, including the shell Wrapper's tarball fallback when `unzip` is unavailable. Run the full suite separately from `docker compose build`, which packages the main sources. After a successful verification, you can run `java -jar target/fastpay-0.0.1-SNAPSHOT.jar` with the same runtime configuration. A focused host run can use `.\mvnw.cmd "-Dtest=RegisterRequestTests,AuthServiceTests,AuthControllerValidationTests" test` without Docker.

### Production configuration contract

- Set `SPRING_PROFILES_ACTIVE=prod` in the process environment. The `prod` and `production` profiles both skip the local `.env` import and loopback datasource defaults, restrict the developer console and disable the funding runner, even when `dev` is also active.
- Supply `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `FASTPAY_JWT_SIGNING_KEY` and `FASTPAY_MPIN_PEPPER` from protected runtime configuration. Equivalent Spring properties can be mounted. Use verified database TLS and keep passwords out of the JDBC URL. Keep the JWT key consistent across replicas and plan for reauthentication when rotating it. Changing the MPIN pepper requires handling existing credentials that depend on it.
- Spring AI providers remain disabled. Flyway still applies migrations at startup and Hibernate validates the schema. Set `SPRING_FLYWAY_ENABLED=false` only once a separately verified migration step applies the release schema before app startup.
- Actuator exposes only health over HTTP. Keep it on the private probe path at ingress. Public routing must continue to exclude management and development endpoints and preserve the production transfer restriction.
- Spring Boot uses graceful shutdown with an explicit `30s` per lifecycle phase. This keeps the framework default, allows active HTTP requests time to finish, and bounds waiting in each phase. A future supervisor must drain traffic first and allow more time than the Spring phase budget for shutdown and teardown. Verify the lifecycle with real in-flight requests before deployment.

---

## Roadmap

v1 delivers the core features listed above. Later versions focus on making the application production-ready. See [roadmap.md](roadmap.md) for details.
