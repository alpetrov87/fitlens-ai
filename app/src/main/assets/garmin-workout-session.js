// Runs only on the Garmin workout library. Never expose cookies, credentials, or workout lists to Android.
function (slot, operation, payload) {
    const expectedOrigin = "https://connect.garmin.com";
    if (location.origin !== expectedOrigin || !/^\/app\/workouts\/?$/.test(location.pathname)) return false;
    const base = "/app/proxy/workout-service";
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 15000);
    const request = (path, options = {}) => fetch(base + path, {
        credentials: "same-origin", mode: "same-origin", redirect: "error", cache: "no-store",
        signal: controller.signal, ...options,
        headers: {Accept: "application/json", ...options.headers}
    });
    const readJson = async response => {
        if (!response.ok || !(response.headers.get("content-type") || "").includes("application/json")) return null;
        return response.json();
    };
    const idOf = object => {
        const value = object && object.workoutId;
        if (typeof value !== "string" && !Number.isSafeInteger(value)) return null;
        return /^[1-9][0-9]{0,29}$/.test(String(value)) ? String(value) : null;
    };
    let mutationStarted = false;
    (async () => {
        const read = await request("/workouts?start=0&limit=1");
        if ([401, 403].includes(read.status)) return {state: "session", http: read.status};
        const list = await readJson(read);
        if (!Array.isArray(list) || list.some(item => !idOf(item))) return {state: "unavailable", http: read.status};
        if (operation === "probe") return {state: "ready"};
        if (operation !== "create") return {state: "unavailable"};

        mutationStarted = true;
        const created = await request("/workout", {
            method: "POST", headers: {"Content-Type": "application/json"}, body: payload
        });
        if ([401, 403].includes(created.status)) return {state: "session", http: created.status};
        if ([400, 422].includes(created.status)) return {state: "rejected", http: created.status};
        const id = idOf(await readJson(created));
        if (!id) return {state: "uncertain", http: created.status};
        try {
            const saved = await readJson(await request("/workout/" + id));
            if (idOf(saved) === id) return {state: "verified", id};
        } catch (_) {
            // The server already returned an ID. A failed readback must never trigger another POST.
        }
        return {state: "created", id};
    })().catch(() => ({state: mutationStarted ? "uncertain" : "unavailable"}))
        .then(result => { window[slot] = result; })
        .finally(() => clearTimeout(timer));
    return true;
}
