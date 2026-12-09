# FastPay

A full-stack banking application built with Spring Boot and React. Version 1 covers the essentials: users can register, log in, check their balance and transfer money. Later versions will harden the application for production (see [Roadmap](#roadmap)).

> **Status:** early development. The Spring Boot backend supports user registration. Login, balance checks, transfers, and the React app are planned.

---

## v1 Scope

| Area | Feature | Description |
|------|---------|-------------|
| Authentication | Registration | Create a new customer account with validated input |
| Authentication | Login | Authenticate with credentials, secured by Spring Security |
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
├── account/         # account entity, balance lookup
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

Run `.\run_application.bat` to start Docker Desktop if needed, start MySQL with Compose, and launch Spring Boot. The launcher creates `.env` with local MySQL passwords if the file is missing and generates a local JWT signing key when needed. It opens the developer console in your default browser once FastPay is healthy.

Press Ctrl+C in the launcher terminal to stop the backend. MySQL keeps running in Docker.

### 1. Configure local settings

If you don't have a `.env` file, copy the example from the repository root:

```powershell
Copy-Item .env.example .env
```

Docker Compose and Spring Boot both read `.env`. Use one unquoted `KEY=value` pair per line and put comments on separate lines. Shell environment variables take precedence. Commit `.env.example` with disposable defaults only. Git ignores your local `.env`.

For manual setup, set `FASTPAY_JWT_SIGNING_KEY` to at least 32 cryptographically random bytes encoded as Base64. For example, generate a local value with `openssl rand -base64 32`. Use a secret manager to supply a separate key in each deployed environment. Spring Boot requires a valid key at startup. Set `FASTPAY_JWT_ISSUER`, `FASTPAY_JWT_AUDIENCE`, and `FASTPAY_JWT_LIFETIME` to override the defaults of `https://fastpay.local`, `fastpay-api`, and `15m`.

### 2. Start MySQL

From the repository root, with Docker running:

```powershell
docker compose up -d --wait mysql
```

On first startup, Compose initializes `FastPayDB` and creates the `FastPayAdmin` user with the settings in `.env`. MySQL stores its data in a named volume. When the backend starts, Flyway applies `V1__INIT_DB.sql` to create the `users`, `accounts`, and `transfers` tables. Hibernate checks the schema against any mapped Java entities. Spring AI models are disabled, so startup requires no OpenAI API key.

Compose publishes MySQL on `127.0.0.1:3307`. To use a different host port, set `MYSQL_PORT` in `.env` before starting Compose and the backend. MySQL applies database and user settings when it first initializes the volume.

### 3. Run the backend

```powershell
.\mvnw.cmd spring-boot:run
```

On macOS or Linux, run `./mvnw spring-boot:run`. Check `http://localhost:8080/actuator/health` for `{"status":"UP"}`.

Open the [developer console](http://localhost:8080/dev/index.html) to send registration and login requests and inspect their HTTP status and response body. Registration saves a user in MySQL with a normalized email and BCrypt password hash, then returns `201 Created` with `registration completed`. An existing email returns `409 Conflict` with `account already registered`. Invalid registration input returns `400 Bad Request` with validation feedback. Bank account creation is planned.

`POST /fastpay/auth/login` accepts JSON with `email` and `password` and returns `200 OK` with `accessToken`, `tokenType` (`Bearer`), and `expiresInSeconds`. The console redacts the access token. API clients send it in `Authorization: Bearer <token>` on protected requests.

### 4. Run the tests

Start Docker Desktop before running the full suite. Testcontainers starts a disposable MySQL 8.4 database for the Spring Boot tests. The suite uses its own database and does not require the Compose database or local credentials.

```powershell
.\mvnw.cmd test
```

On macOS or Linux, run `./mvnw test`. Run only the registration unit tests with `.\mvnw.cmd "-Dtest=RegisterRequestTests,AuthServiceTests,AuthControllerValidationTests" test`. Those tests do not require Docker.

---

## Roadmap

v1 delivers the core features listed above. Later versions focus on making the application production-ready. See [roadmap.md](roadmap.md) for details.
