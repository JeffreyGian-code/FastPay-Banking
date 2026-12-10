const tabs = Array.from(document.querySelectorAll('[role="tab"]'));
const byId = (id) => document.getElementById(id);
const loginActions = byId("login-actions");
const loginNext = byId("login-next-tab");
const loginNextStatus = byId("login-next-status");
const loginCopyFallback = byId("login-copy-fallback");
let loginResponse = "";

function selectTab(selectedTab) {
    for (const tab of tabs) {
        const selected = tab === selectedTab;
        tab.setAttribute("aria-selected", String(selected));
        tab.tabIndex = selected ? 0 : -1;
        document.getElementById(tab.getAttribute("aria-controls")).hidden = !selected;
    }
}

for (const [index, tab] of tabs.entries()) {
    tab.addEventListener("click", () => selectTab(tab));
    tab.addEventListener("keydown", (event) => {
        let nextIndex;
        switch (event.key) {
            case "ArrowLeft":
                nextIndex = (index + tabs.length - 1) % tabs.length;
                break;
            case "ArrowRight":
                nextIndex = (index + 1) % tabs.length;
                break;
            case "Home":
                nextIndex = 0;
                break;
            case "End":
                nextIndex = tabs.length - 1;
                break;
            default:
                return;
        }

        event.preventDefault();
        selectTab(tabs[nextIndex]);
        tabs[nextIndex].focus();
    });
}

function formatBody(rawBody) {
    if (rawBody === "") return "Empty response body.";

    try {
        const response = JSON.parse(rawBody);
        if (response && Object.hasOwn(response, "accessToken")) {
            response.accessToken = "[redacted]";
        }
        return JSON.stringify(response, null, 2);
    } catch {
        return rawBody;
    }
}

for (const form of document.querySelectorAll("[data-request]")) {
    const operation = form.closest(".operation");
    const status = operation.querySelector("[data-status]");
    const body = operation.querySelector("[data-body]");
    const submit = form.querySelector('button[type="submit"]');
    const isLogin = form.id === "login-form";

    form.addEventListener("submit", async (event) => {
        event.preventDefault();
        if (submit.disabled) return;

        if (isLogin) {
            loginResponse = "";
            loginActions.hidden = true;
            loginNext.hidden = true;
            loginNextStatus.textContent = "";
            loginCopyFallback.hidden = true;
            loginCopyFallback.value = "";
        }
        const payload = Object.fromEntries(new FormData(form));
        submit.disabled = true;
        status.dataset.state = "pending";
        status.textContent = "Sending request…";
        body.textContent = "";

        try {
            const response = await fetch(form.action, {
                method: "POST",
                headers: { "Content-Type": "application/json", "Accept": "application/json, text/plain" },
                body: JSON.stringify(payload),
            });

            status.dataset.state = response.ok ? "success" : "error";
            status.textContent = [response.status, response.statusText].filter(Boolean).join(" ");
            try {
                const rawBody = await response.text();
                body.textContent = formatBody(rawBody);
                if (isLogin && response.ok) {
                    form.reset();
                    await showLoginDestination(rawBody);
                }
            } catch {
                body.textContent = "The response body could not be read.";
            }
        } catch (error) {
            status.dataset.state = "error";
            status.textContent = "Request failed";
            body.textContent = error.message;
        } finally {
            submit.disabled = false;
        }
    });
}

function tokenFromLogin(raw) {
    try {
        const { accessToken, tokenType } = JSON.parse(raw);
        if (tokenType === "Bearer" && typeof accessToken === "string" &&
                /^[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$/.test(accessToken)) {
            return accessToken;
        }
    } catch {
        // Report the same message for missing fields and malformed JSON.
    }
    throw new Error("Paste the complete login response from /auth.");
}

async function api(path, token, options = {}) {
    const response = await fetch(path, {
        ...options,
        cache: "no-store",
        headers: { Accept: "application/json", Authorization: `Bearer ${token}`, ...options.headers },
    });
    const payload = await response.json().catch(() => null);
    if (!response.ok) {
        const message = response.status === 401
            ? "Sign in again and paste the new login response."
            : payload?.message || `Request failed (HTTP ${response.status}).`;
        const error = new Error(message);
        error.status = response.status;
        error.retryAfter = response.headers.get("Retry-After");
        throw error;
    }
    if (payload === null) throw new Error("The response could not be read.");
    return payload;
}

function openTab(id) {
    const tab = byId(id);
    selectTab(tab);
    tab.focus();
}

async function showLoginDestination(rawBody) {
    loginResponse = rawBody;
    loginActions.hidden = false;
    try {
        const status = await api("/fastpay/users/me", tokenFromLogin(rawBody));
        if (!status.accountExists || status.accountStatus === "ACTIVE") {
            const destination = status.accountExists ? "dashboard" : "onboarding";
            loginNext.textContent = `Open /${destination}`;
            loginNext.onclick = () => openTab(`${destination}-tab`);
            loginNext.hidden = false;
        } else {
            loginNextStatus.textContent = `Your existing account is ${status.accountStatus.toLowerCase()}.`;
        }
    } catch (error) {
        loginNextStatus.textContent = error.message;
    }
}

byId("copy-login-response").addEventListener("click", async () => {
    try {
        await navigator.clipboard.writeText(loginResponse);
        loginNextStatus.textContent = "Login response copied.";
    } catch {
        loginCopyFallback.value = loginResponse;
        loginCopyFallback.hidden = false;
        loginCopyFallback.select();
    }
});

const onboardingAccess = byId("onboarding-access");
const dashboardAccess = byId("dashboard-access");
const personalDetails = byId("personal-details");
const mpinSetup = byId("mpin-setup");
const onboardingStatus = byId("onboarding-status");
const dashboardStatus = byId("dashboard-status");
const creationStatus = byId("creation-status");
const state = byId("state");
const postalCode = byId("postal-code");
const city = byId("city");
const postalStatus = byId("postal-status");
const dateOfBirth = byId("date-of-birth");
const ageOutput = byId("calculated-age");
const openDashboard = byId("open-dashboard");
const openOnboarding = byId("open-onboarding");
let onboardingToken;
let policyVersion;
let postalLookup;

openDashboard.addEventListener("click", () => openTab("dashboard-tab"));
openOnboarding.addEventListener("click", () => openTab("onboarding-tab"));

function showStatus(element, message, status = "") {
    element.textContent = message;
    element.dataset.state = status;
}

function setOptions(select, placeholder, options) {
    select.replaceChildren(new Option(placeholder, ""), ...options);
}

function clearLocalities() {
    postalLookup?.abort();
    setOptions(city, "Find localities by PIN code", []);
    showStatus(postalStatus, "");
}

function businessDate(timezone) {
    const parts = new Intl.DateTimeFormat("en", {
        timeZone: timezone, year: "numeric", month: "2-digit", day: "2-digit",
    }).formatToParts();
    const part = (type) => parts.find((part) => part.type === type).value;
    return `${part("year")}-${part("month")}-${part("day")}`;
}

function updateAge() {
    const birth = dateOfBirth.value;
    const today = dateOfBirth.max;
    dateOfBirth.setCustomValidity("");
    ageOutput.value = "—";
    if (!birth || !today || birth > today) return;
    const years = Number(today.slice(0, 4)) - Number(birth.slice(0, 4));
    const age = years - Number(today.slice(5) < birth.slice(5));
    ageOutput.value = String(age);
    if (age < 18) dateOfBirth.setCustomValidity("You must be at least 18 years old.");
}

async function loadReference(token, initialize = false) {
    const reference = await api("/fastpay/onboarding/reference", token);
    const policy = reference.privacyPolicy;
    policyVersion = policy.version;
    byId("privacy-title").textContent = `Privacy policy · ${policy.version}`;
    byId("privacy-notice").textContent = policy.notice;
    byId("privacy-acknowledged").checked = false;
    dateOfBirth.max = businessDate(reference.businessTimezone);
    updateAge();
    if (initialize) {
        setOptions(state, "Select state or territory", reference.states.map(({ name, code }) => new Option(name, code)));
    }
}

function showExistingAccount(status) {
    personalDetails.reset();
    mpinSetup.reset();
    personalDetails.hidden = true;
    mpinSetup.hidden = true;
    clearLocalities();
    onboardingToken = undefined;
    const active = status.accountStatus === "ACTIVE";
    openDashboard.hidden = !active;
    showStatus(onboardingStatus, active
        ? "Your account is active. Open /dashboard and paste your login response."
        : `Your existing account is ${status.accountStatus.toLowerCase()}.`, active ? "success" : "");
}

onboardingAccess.addEventListener("submit", async (event) => {
    event.preventDefault();
    const submit = event.submitter;
    if (submit.disabled) return;
    const input = byId("onboarding-login-response");
    submit.disabled = true;
    onboardingToken = undefined;
    openDashboard.hidden = true;
    personalDetails.hidden = true;
    mpinSetup.hidden = true;
    personalDetails.reset();
    mpinSetup.reset();
    clearLocalities();
    showStatus(onboardingStatus, "Checking account status…");
    try {
        const token = tokenFromLogin(input.value);
        const status = await api("/fastpay/users/me", token);
        if (status.accountExists) {
            showExistingAccount(status);
        } else {
            await loadReference(token, true);
            onboardingToken = token;
            showStatus(onboardingStatus, "");
            personalDetails.hidden = false;
            byId("first-name").focus();
        }
    } catch (error) {
        showStatus(onboardingStatus, error.message, "error");
    } finally {
        input.value = "";
        submit.disabled = false;
    }
});

dateOfBirth.addEventListener("input", updateAge);
state.addEventListener("change", clearLocalities);
postalCode.addEventListener("input", clearLocalities);
byId("lookup-postal-code").addEventListener("click", async () => {
    if (!onboardingToken || !state.reportValidity() || !postalCode.reportValidity()) return;
    clearLocalities();
    const lookup = new AbortController();
    postalLookup = lookup;
    const query = new URLSearchParams({ countryCode: byId("country").value, stateCode: state.value, postalCode: postalCode.value });
    showStatus(postalStatus, "Looking up localities…");
    try {
        const localities = await api(`/fastpay/locations/postal-codes?${query}`, onboardingToken, { signal: lookup.signal });
        if (lookup.signal.aborted) return;
        setOptions(city, "Select locality", localities.map(({ name }) => new Option(name, name)));
        showStatus(postalStatus, localities.length ? "" : "No localities match that state and PIN code.");
        if (localities.length) city.focus();
    } catch (error) {
        if (!lookup.signal.aborted) showStatus(postalStatus, error.message, "error");
    }
});

for (const [id, max] of [["first-name", 100], ["middle-name", 100], ["last-name", 100], ["address", 255]]) {
    const field = byId(id);
    const validate = () => {
        const value = field.value.trim();
        const message = field.required && !value ? "Enter a value." : "";
        field.setCustomValidity(Array.from(value).length > max ? `Use at most ${max} characters.` : message);
    };
    field.addEventListener("input", validate);
    personalDetails.addEventListener("reset", () => field.setCustomValidity(""));
    personalDetails.addEventListener("submit", validate);
}

personalDetails.addEventListener("submit", (event) => {
    event.preventDefault();
    if (!onboardingToken || !personalDetails.reportValidity()) return;
    personalDetails.hidden = true;
    mpinSetup.hidden = false;
    showStatus(creationStatus, "");
    byId("mpin").focus();
});

byId("back-to-details").addEventListener("click", () => {
    mpinSetup.reset();
    mpinSetup.hidden = true;
    personalDetails.hidden = false;
    byId("first-name").focus();
});

mpinSetup.addEventListener("submit", async (event) => {
    event.preventDefault();
    const submit = event.submitter;
    if (!onboardingToken || submit.disabled) return;
    const mpin = byId("mpin").value;
    const confirmMpin = byId("confirm-mpin").value;
    if (mpin !== confirmMpin) {
        showStatus(creationStatus, "The MPIN entries must match.", "error");
        return;
    }
    if (/^([0-9])\1{5}$/.test(mpin) || "012345678901234".includes(mpin) || "987654321098765".includes(mpin)) {
        showStatus(creationStatus, "Choose an MPIN without six repeated or consecutive digits.", "error");
        return;
    }
    const personal = Object.fromEntries(new FormData(personalDetails));
    const payload = {
        ...personal,
        middleName: personal.middleName.trim() || null,
        privacyAcknowledged: personal.privacyAcknowledged === "on",
        analyticsConsent: personal.analyticsConsent === "on",
        policyVersion, mpin, confirmMpin,
    };
    const token = onboardingToken;
    const accessSubmit = onboardingAccess.querySelector('button[type="submit"]');
    const back = byId("back-to-details");
    mpinSetup.reset();
    submit.disabled = accessSubmit.disabled = back.disabled = true;
    showStatus(creationStatus, "Creating your account…");
    try {
        const account = await api("/fastpay/accounts", token, {
            method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(payload),
        });
        showExistingAccount({ accountStatus: account.status });
    } catch (error) {
        const message = error.retryAfter ? `${error.message} Retry in ${error.retryAfter} seconds.` : error.message;
        showStatus(creationStatus, message, "error");
        if (error.status === 409 || error.status >= 500 || !error.status) {
            try {
                const status = await api("/fastpay/users/me", token);
                if (status.accountExists) {
                    showExistingAccount(status);
                } else if (error.status === 409) {
                    await loadReference(token);
                    mpinSetup.hidden = true;
                    personalDetails.hidden = false;
                    showStatus(onboardingStatus, message, "error");
                    byId("privacy-title").parentElement.open = true;
                    byId("privacy-title").focus();
                }
            } catch {
                showStatus(creationStatus, `${message} Use Check account status before retrying.`, "error");
            }
        }
    } finally {
        submit.disabled = accessSubmit.disabled = back.disabled = false;
    }
});

dashboardAccess.addEventListener("submit", async (event) => {
    event.preventDefault();
    const input = byId("dashboard-login-response");
    const submit = event.submitter;
    if (submit.disabled) return;
    submit.disabled = true;
    openOnboarding.hidden = true;
    byId("dashboard-account").hidden = true;
    byId("account-details").textContent = "";
    showStatus(dashboardStatus, "Checking account status…");
    try {
        const token = tokenFromLogin(input.value);
        const status = await api("/fastpay/users/me", token);
        if (!status.accountExists) {
            openOnboarding.hidden = false;
            showStatus(dashboardStatus, "Complete onboarding to open your savings account.");
        } else if (status.accountStatus === "ACTIVE") {
            const account = await api("/fastpay/accounts/me", token);
            byId("account-details").textContent = JSON.stringify(account, null, 2);
            byId("dashboard-account").hidden = false;
            showStatus(dashboardStatus, "Your account is active.", "success");
        } else {
            showStatus(dashboardStatus, `Your existing account is ${status.accountStatus.toLowerCase()}.`);
        }
    } catch (error) {
        showStatus(dashboardStatus, error.message, "error");
    } finally {
        input.value = "";
        submit.disabled = false;
    }
});
