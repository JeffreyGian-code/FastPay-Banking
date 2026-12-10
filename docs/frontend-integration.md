# FastPay frontend integration

The flow is **register → sign in → check account status → onboard or open the dashboard**. The backend owns account status, balances, and identity. The frontend owns the current form step and displays server responses.

## Local development and API conventions

Run `.\run_application.bat` on Windows, or follow the manual setup in the README. The default API origin is `http://localhost:8080`. The developer console at `/dev/index.html` provides a working reference for registration, login, onboarding, and the dashboard. [Local setup](../README.md#getting-started)

For a frontend dev server on a different port, proxy `/fastpay/*` to the backend and preserve the request path and `Authorization` header. Use relative URLs in the frontend. FastPay does not currently configure cross-origin browser access. Deploy behind HTTPS.

- Send `Content-Type: application/json` for JSON POST requests.
- Send `Authorization: Bearer <accessToken>` on every protected request. Registration and login are public.
- Keep the access token in memory and use `expiresInSeconds` to inform session expiry. This API issues no refresh token. On a protected `401`, clear the session and prompt the user to sign in.
- Treat passwords, access tokens, the onboarding payload, and MPINs as sensitive. Keep them out of browser storage, URLs, client logs, analytics, and error reports. Clear both MPIN inputs after submission and when leaving that step.

## Registration and login

| Endpoint | JSON body | Success |
| --- | --- | --- |
| `POST /fastpay/auth/register` | `{"email":"asha@example.com","password":"ExampleA1","confirmPassword":"ExampleA1"}` | `201`, plain text `registration completed`. Send the user to login. |
| `POST /fastpay/auth/login` | `{"email":"asha@example.com","password":"ExampleA1"}` | `200`, JSON `{"accessToken":"<JWT>","tokenType":"Bearer","expiresInSeconds":900}`. The lifetime is configurable. |

Registration accepts an email of up to 254 characters. Password and confirmation must match exactly. The password needs at least six Unicode code points and four letters, including an uppercase and a lowercase letter, and must fit in 72 UTF-8 bytes. Preserve password whitespace. Registration returns `400` for validation errors and `409` for an existing email. Validation messages can be plain text. Login returns `400` for invalid input and a generic `401` for incorrect credentials.

## Routing from live account status

Call `GET /fastpay/users/me` after login and when restoring an authenticated route or checking a create request with an uncertain outcome. A success is `200` with three fields.

| `accountExists` | `onboardingStatus` | `accountStatus` | UI action |
| --- | --- | --- | --- |
| `false` | `"REQUIRED"` | `null` | Open onboarding. |
| `true` | `"COMPLETED"` | `"ACTIVE"` | Open the dashboard and load `GET /fastpay/accounts/me`. |
| `true` | `"COMPLETED"` | `"FROZEN"` or `"CLOSED"` | Show the current status and disable account creation and banking operations. |

Use this server response for route guards. Keep the user on a loading or error screen until the status check succeeds.

## Step 1 · Personal information and consent

Call `GET /fastpay/onboarding/reference`. The `200` response has this shape, with all supported states and union territories in `states`.

```json
{
  "states": [{ "code": "DL", "name": "Delhi" }],
  "privacyPolicy": { "version": "2026-12-09", "notice": "<privacy policy text>" },
  "businessTimezone": "Asia/Kolkata"
}
```

Display India as the only country option and send `IN`. Populate the state selector from `states` and submit its `code`. Start postal lookup once the user has selected a state and entered a six-digit PIN.

```http
GET /fastpay/locations/postal-codes?countryCode=IN&stateCode=DL&postalCode=110001
Authorization: Bearer <accessToken>
```

The `200` response contains a list of `{ "stateCode": "DL", "name": "New Delhi GPO" }` objects, with a separate entry for each match. Render every match and send the chosen `name` as `city`. A valid query can return `[]`. Clear the locality selection when the state or PIN changes, and ignore stale results for a previous search.

| Field | Frontend validation |
| --- | --- |
| `firstName`, `lastName` | Required, trimmed, 1–100 characters. Allow Unicode letters and marks, spaces, hyphens, and apostrophes. |
| `middleName` | Optional, same rules when entered. Send `null` or omit it when empty. |
| `dateOfBirth` | `YYYY-MM-DD`. Show calculated age as read-only. Use the India business calendar and block future dates and ages below 18. For a February 29 birth, the eligibility date in a non-leap year is March 1. |
| `gender` | `MALE` or `FEMALE`. |
| `occupation` | `SALARIED`, `SELF_EMPLOYED`, `STUDENT`, `RETIRED`, `UNEMPLOYED`, `HOMEMAKER`, or `OTHER`. |
| `addressLine` | Required, trimmed, up to 255 characters. |
| `countryCode`, `stateCode`, `postalCode`, `city` | Use the country, selected state code, six-digit PIN string, and selected locality from the lookup. |
| `privacyAcknowledged`, `policyVersion` | Display `notice`. Start unchecked and require the user to check it before continuing. Send `true` with the version they saw. |
| `analyticsConsent` | Separate checkbox, unchecked by default. Send the boolean decision. Omitting the field defaults to `false`. |

Keep the first step in memory. Continue to MPIN setup once it is valid.

## Step 2 · Set MPIN and create the account

Mask both inputs and use a numeric keyboard hint. Each MPIN must be a string of six ASCII digits so leading zeros are preserved. Require matching entries and reject six repeated digits or a six-digit ascending or descending sequence, including wraparound such as `789012`.

Submit one `POST /fastpay/accounts` after both steps, with one request in flight at a time. The backend validates all fields again.

```json
{
  "firstName": "Asha",
  "middleName": null,
  "lastName": "Sharma",
  "dateOfBirth": "1995-07-14",
  "gender": "FEMALE",
  "occupation": "SALARIED",
  "addressLine": "10 Example Road",
  "countryCode": "IN",
  "stateCode": "DL",
  "postalCode": "110001",
  "city": "New Delhi GPO",
  "privacyAcknowledged": true,
  "policyVersion": "2026-12-09",
  "analyticsConsent": false,
  "mpin": "027819",
  "confirmMpin": "027819"
}
```

The `201 Created` response has the fields below. `GET /fastpay/accounts/me` returns the same shape with `200` and the current balance for the authenticated user's active account. Display `accountNumber` as an exact 12-character string generated by the server. Format the numeric balance as INR with two decimal places.

```json
{
  "accountNumber": "K7MQ9TX3PV6A",
  "accountType": "SAVINGS",
  "status": "ACTIVE",
  "currency": "INR",
  "balance": 0.00
}
```

After success, clear the onboarding form and open the dashboard. The account owner, public identifier, timestamps, initial balance, and status are assigned by the server.

## Errors and retry behavior

Onboarding errors generally use `application/problem+json` with `status`, `title`, and `detail`. Error bodies may be empty or use plain text or generic JSON, so branch on the HTTP status and use a fallback message if a safe `detail` is unavailable. The onboarding API provides request-level feedback without a structured field-error map.

| Status | Frontend behavior |
| --- | --- |
| `400` | Show the validation message, keep editable personal details in memory, and let the user correct the request. |
| `401` | Clear the token and request a fresh login. |
| `403` | Show the ineligibility message during onboarding. If dashboard loading returns `403`, check `/fastpay/users/me` again for the latest status. |
| `409` | Check `/fastpay/users/me`. If an account exists, route by its status. If it is still absent, reload the reference endpoint, display the current policy, and request a new acknowledgement and MPIN entry. |
| `429` | Respect the `Retry-After` response header in seconds. The default limit is five account creation requests per user per 60-second fixed window. |
| `500`, timeout, or unreadable creation response | Check `/fastpay/users/me` before offering a retry. An existing account confirms creation. If the status check also fails, offer a status check again before sending another create request. |

The API currently supports account creation and active account details. Transfer operations, MPIN verification and reset, and analytics collection are outside this contract. [Backend design and deployment notes](decisions/fastpay-onboarding.md)
