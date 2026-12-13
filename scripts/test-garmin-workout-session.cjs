const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const vm = require("node:vm");

const script = fs.readFileSync(path.join(__dirname, "../app/src/main/assets/garmin-workout-session.js"), "utf8");

function response(status, value, contentType = "application/json") {
    return {
        status, ok: status >= 200 && status < 300,
        headers: { get: () => contentType },
        json: async () => value,
    };
}

async function run(operation, queue, origin = "https://connect.garmin.com", pathname = "/app/workouts") {
    const calls = [];
    const window = {};
    const execute = vm.runInNewContext(`(${script})`, {
        window, location: { origin, pathname }, AbortController, setTimeout, clearTimeout,
        fetch: async (url, options) => {
            calls.push([url, options]);
            const next = queue.shift();
            if (next instanceof Error) throw next;
            assert.ok(next, "unexpected request");
            return next;
        },
    });
    if (execute("result", operation, '{"workoutName":"bAIr"}')) {
        for (let i = 0; i < 10 && !window.result; i++) await new Promise(setImmediate);
        assert.ok(window.result);
    }
    return { calls, result: window.result && JSON.parse(JSON.stringify(window.result)) };
}

test("untrusted and sign-in origins never start a request", async () => {
    for (const [origin, pathname] of [
        ["https://evil.example", "/app/workouts"], ["https://connect.garmin.com", "/signin/"],
    ]) assert.deepEqual((await run("create", [], origin, pathname)).calls, []);
});

test("probe checks the library without exposing it or mutating", async () => {
    const { result, calls } = await run("probe", [response(200, [{ workoutId: 7, workoutName: "private" }])]);
    assert.deepEqual(result, { state: "ready" });
    assert.equal(calls.length, 1);
    assert.equal(calls[0][1].redirect, "error");
    assert.equal(calls[0][1].credentials, "same-origin");
});

test("expired sessions, redirects and unexpected HTML abort before sending POST", async () => {
    for (const [reply, expected] of [
        [response(401, {}), "session"],
        [response(200, {}, "text/html"), "unavailable"],
        [new TypeError("redirect"), "unavailable"],
    ]) {
        const { result, calls } = await run("create", [reply]);
        assert.equal(result.state, expected);
        assert.equal(calls.length, 1);
    }
});

test("confirmed creation POSTs once and verifies the returned ID by reading it back", async () => {
    const { result, calls } = await run("create", [
        response(200, []), response(201, { workoutId: 431 }), response(200, { workoutId: 431 }),
    ]);
    assert.deepEqual(result, { state: "verified", id: "431" });
    assert.deepEqual(calls.map(([url, opts]) => [url, opts.method || "GET"]), [
        ["/app/proxy/workout-service/workouts?start=0&limit=1", "GET"],
        ["/app/proxy/workout-service/workout", "POST"],
        ["/app/proxy/workout-service/workout/431", "GET"],
    ]);
    assert.equal(calls[1][1].body, '{"workoutName":"bAIr"}');
});

test("uncertain POST and invalid readback do not start a second POST", async () => {
    const scenarios = [
        [[new TypeError("lost response")], { state: "uncertain" }],
        [[response(201, { workoutId: "../other" })], { state: "uncertain", http: 201 }],
        [[response(201, { workoutId: 7 }), response(200, { workoutId: 9 })], { state: "created", id: "7" }],
        [[response(422, {})], { state: "rejected", http: 422 }],
    ];
    for (const [replies, expected] of scenarios) {
        const { result, calls } = await run("create", [response(200, []), ...replies]);
        assert.deepEqual(result, expected);
        assert.equal(calls.filter(([, options]) => options.method === "POST").length, 1);
    }
});
