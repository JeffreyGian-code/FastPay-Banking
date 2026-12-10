# FastPay registration and login API

**Status** · Implemented

FastPay v1 uses email and password for signup and login. Registration creates a user. Login returns a short-lived JSON Web Token (JWT). Signed-in users can check their account status and open a savings account through the onboarding API. [Customer onboarding decision](fastpay-onboarding.md)

## Authentication controller

Use one `AuthController` in `com.banking.fastpay.auth` with the base path `/fastpay/auth`. Spring MVC combines the controller's base path with each handler's path.

| Handler | Method and URL | Access |
| --- | --- | --- |
| `register` | `POST /fastpay/auth/register` | Public |
| `login` | `POST /fastpay/auth/login` | Public |

The controller accepts the request DTOs and returns the HTTP responses. The authentication service handles registration, credential verification, and token issuance. Spring Security permits unauthenticated requests to these two POST routes.

## Java request and response classes

Place these data transfer objects in `com.banking.fastpay.auth.dto`. The field names are also the JSON property names.

| Class | Fields | Used by |
| --- | --- | --- |
| `RegisterRequest` | `String email`, `String password`, `String confirmPassword` | Registration request |
| `LoginRequest` | `String email`, `String password` | Login request |
| `LoginResponse` | `String accessToken`, `String tokenType`, `long expiresInSeconds` | Successful login |

Both requests require an email and password. Registration also requires `confirmPassword`. Trim surrounding whitespace from the email, validate it, and lowercase it with `Locale.ROOT` before lookup or storage. Compare password entries exactly as typed, including case and whitespace. Registration applies the new-password policy. Login checks the submitted password against the existing hash. Keep passwords, password confirmations, password hashes, and access tokens out of logs.

## Register

The signup form shows **Password** and **Confirm password** fields. React can show a mismatch before submission, and FastPay checks both entries again on the server.

```json
{
  "email": "asha@example.com",
  "password": "<chosen password>",
  "confirmPassword": "<chosen password>"
}
```

1. Require both password entries and check that they match before hashing the password or creating any records. Use `confirmPassword` only for this comparison, then encode `password` with Spring Security's `PasswordEncoder`.
2. Insert the user with the password hash and UTC registration timestamp.
3. Return `201 Created` with the plain-text body `registration completed`. The client can then direct the user to login.

Use `400 INVALID_INPUT` for invalid input and `409 ALREADY_REGISTERED` if the normalized email already exists. The database's unique email constraint resolves concurrent signup attempts for the same address. [API error contract](../frontend-integration.md#errors-and-retry-behavior)

## Log in

The login handler accepts JSON with `email` and `password`.

1. Look up the user by normalized email and verify the submitted password against `users.password_hash` through Spring Security.
2. Return `401 Unauthorized` with the same error message for an unknown email or an incorrect password.
3. After successful authentication, sign an access JWT and return `200 OK`.

```json
{
  "accessToken": "<signed JWT>",
  "tokenType": "Bearer",
  "expiresInSeconds": 900
}
```

## Use the access token

The JWT uses `sub` for the stable `users.id`, `iss` for the FastPay issuer, `aud` for the FastPay API, and `iat` and `exp` for issue and expiry times. FastPay keeps the signing key outside the repository. Spring Security validates the signature, expected issuer and audience, and expiry. JWT authentication then parses the subject as a positive Java `long` and verifies that the user exists in MySQL. The resulting `AuthenticatedUser` principal carries the verified ID in the stateless security context. Account and onboarding services use that ID to scope their MySQL queries and writes. [Spring Security JWT reference](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)

The filter chain explicitly allows registration, login, health, and the three developer console assets. It requires a bearer token for the listed onboarding, account, and banking routes and denies unclassified routes, even for authenticated users. CORS preflight uses the configured Spring MVC CORS policy. Spring Boot can render errors through an internal error dispatch to `/error`. [Core banking routes](../core-banking.md#api)

Protected authentication failures, including deleted users, return `401 AUTHENTICATION_REQUIRED` with `WWW-Authenticate: Bearer`. An authenticated caller receives `403 ACCESS_DENIED` on unclassified routes. The user model has no disabled-user flag. The account's `ACTIVE`, `FROZEN`, and `CLOSED` statuses continue to govern account access.

The developer console holds the access token in page memory and sends `Authorization: Bearer <token>` on protected requests. The copy button supports pasting the login response into the onboarding and dashboard tabs. An issued copy can be used until expiry while the user still exists. Reloading clears the console's in-memory copy.

## Login rate limits and request size

FastPay counts login POSTs before reading their JSON, including successful logins and malformed requests. The IP key comes from the peer address the servlet container reports. FastPay ignores forwarding headers. Failed password checks consume separate capacity per normalized email, including for unknown users. Each in-flight password check reserves a slot, so concurrent requests can temporarily exhaust the email budget. Successful authentication clears recorded email failures. Login requests over either limit return `429 RATE_LIMITED` with a whole-second `Retry-After` value.

| Spring property | Environment variable | Default |
| --- | --- | --- |
| `fastpay.login.rate-limit.email-failures` | `FASTPAY_LOGIN_EMAIL_FAILURES` | `5` |
| `fastpay.login.rate-limit.ip-attempts` | `FASTPAY_LOGIN_IP_ATTEMPTS` | `30` |
| `fastpay.login.rate-limit.window` | `FASTPAY_LOGIN_RATE_LIMIT_WINDOW` | `60s` rolling window |
| `fastpay.login.rate-limit.max-keys` | `FASTPAY_LOGIN_RATE_LIMIT_MAX_KEYS` | `10000` keys per limiter |
| `fastpay.api.max-request-body-bytes` | `FASTPAY_API_MAX_REQUEST_BODY_BYTES` | `16384` for registration, login, account creation, and transfers |

The in-memory counters reset on process restart and each replica tracks its own limits. During saturation, FastPay rejects unfamiliar keys until capacity becomes available, preserving existing limits. Clients behind a shared NAT or reverse proxy can share the IP budget. Apply ingress throttling for deployments that need a shared budget or use a proxy as the application peer.

## Remaining login security risks

- **Token replay.** Anyone holding a stolen access token can use it until it expires, up to 15 minutes by default. FastPay has no per-token revocation. Use HTTPS for login and protected requests, and keep bearer tokens out of logs, URLs, and persistent browser storage.
- **Distributed credential guessing.** Attempts spread across IPs, email addresses, and application replicas can stay within the local budgets.
- **Signing-key compromise.** Anyone with the HS256 signing key can issue tokens FastPay will accept. Store a separate, randomly generated key for each deployment in a secret manager, restrict access, and rotate it if compromised. Replacing the key invalidates outstanding tokens.

## Database mapping

| Existing table | Authentication use |
| --- | --- |
| `users` | Save the normalized `email` and one encoded `password_hash`. Use `id` as the JWT subject. |

Registration and login use the existing `users` table. Refresh tokens and server-side token revocation can be designed if FastPay later needs persistent sign-in. [FastPay data model](fastpay-data-model.md)
