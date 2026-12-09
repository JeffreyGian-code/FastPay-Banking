const tabs = Array.from(document.querySelectorAll('[role="tab"]'));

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

    form.addEventListener("submit", async (event) => {
        event.preventDefault();
        if (submit.disabled) return;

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
                body.textContent = formatBody(await response.text());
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
