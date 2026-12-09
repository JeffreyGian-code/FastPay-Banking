# FastPay registration and login API

**Status** · Planned

FastPay v1 uses email and password for signup and login. Registration creates a customer and their bank account. Login returns a short-lived JSON Web Token (JWT) that React sends with protected API requests.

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
| `RegisterResponse` | `UUID accountPublicId` | Successful registration |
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
2. Insert the user and an active INR customer account with a zero balance in one database transaction. Generate the account's public UUID on the server.
3. Return `201 Created` after the transaction commits. React can then direct the user to login.

```json
{
  "accountPublicId": "6cca5779-454e-4522-8bf5-833cb723f21f"
}
```

Use `400 Bad Request` for invalid input. For a mismatch, show “Passwords do not match” on the confirmation field. Use `409 Conflict` if the normalized email already exists. The database's unique email constraint resolves concurrent signup attempts for the same address.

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

The JWT uses `sub` for the stable `users.id`, `iss` for the FastPay issuer, `aud` for the FastPay API, and `iat` and `exp` for issue and expiry times. FastPay keeps the signing key outside the repository. Spring Security validates the signature, expected issuer and audience, and expiry. Balance and transfer operations use the verified subject to look up account ownership. [Spring Security JWT reference](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)

React holds the access token in memory and sends `Authorization: Bearer <token>` on protected requests. Reloading the page or signing out clears the browser's copy. Any issued copy can be used until it expires. The user signs in again after a reload or expiry.

## Remaining login security risks

- **Token replay.** Anyone holding a stolen access token can use it until it expires, up to 15 minutes by default. FastPay has no per-token revocation. Use HTTPS for login and protected requests, and keep bearer tokens out of logs, URLs, and persistent browser storage.
- **Credential guessing.** The login endpoint has no application-level rate limiting. Before exposing it publicly, apply login-specific rate limits at the gateway or in the application to reduce brute-force and credential-stuffing attempts.
- **Signing-key compromise.** Anyone with the HS256 signing key can issue tokens FastPay will accept. Store a separate, randomly generated key for each deployment in a secret manager, restrict access, and rotate it if compromised. Replacing the key invalidates outstanding tokens.

## Database mapping

| Existing table | Authentication use |
| --- | --- |
| `users` | Save the normalized `email` and one encoded `password_hash`. Use `id` as the JWT subject. |
| `accounts` | Link the customer account through `user_id`. Return `public_id` as `accountPublicId`. |

The first version uses the existing [FastPay data model](fastpay-data-model.md) and needs no token table or additional migration. Refresh tokens and server-side token revocation can be designed if FastPay later needs persistent sign-in. The exact signup password rules and shared error response body are open implementation decisions.
