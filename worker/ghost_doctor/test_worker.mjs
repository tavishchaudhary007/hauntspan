// Local test of worker.js with a stubbed Gemini (no network, no npm):  node worker/ghost_doctor/test_worker.mjs
// Optional: pass a file with the Python prompts (from tools/compare_prompts.py) to check the port is exact.
import assert from "node:assert/strict";
import fs from "node:fs";
import worker from "./worker.js";

const env = { APP_TOKEN: "test-token-0123456789", GEMINI_API_KEY: "fake-key" };
const NARRATION = { age: 31.24, range: "29.0-33.5", pace: 1.023, perMetricYears: { sleep_duration: 1.5, steps: -0.04, vo2max: 0 }, notableEvents: ["late night", "big run"] };
const CHAT = { action: "chat", question: "  How was my   sleep? ", history: [{ role: "user", text: "hi" }, { role: "ghost", text: "Boo." }], summary: NARRATION };

let geminiCalls = [];
let geminiReply = () => ({ ok: true, json: { candidates: [{ content: { parts: [{ text: "The mist parts." }] } }] } });
globalThis.fetch = async (url, init) => {
  geminiCalls.push({ url, body: JSON.parse(init.body), headers: init.headers });
  const r = await geminiReply(url, init);
  return { ok: r.ok, status: r.status || 200, json: async () => r.json };
};
const logs = [];
console.error = (...a) => logs.push(a.join(" "));

function req(body, { token = env.APP_TOKEN, method = "POST", raw } = {}) {
  const headers = { "content-type": "application/json" };
  if (token !== null) headers["x-app-token"] = token;
  return new Request("https://ghost.example/", { method, headers, body: method === "POST" ? raw ?? JSON.stringify(body) : undefined });
}
async function call(r) {
  const resp = await worker.fetch(r, env);
  return { status: resp.status, body: await resp.json() };
}

const tests = {
  async "bad or missing token is 401 and never calls Gemini"() {
    for (const token of [null, "", "wrong"]) {
      geminiCalls = [];
      assert.equal((await call(req(NARRATION, { token }))).status, 401);
      assert.equal(geminiCalls.length, 0);
    }
  },
  async "no APP_TOKEN configured rejects everything"() {
    const resp = await worker.fetch(req(NARRATION, { token: "" }), { GEMINI_API_KEY: "k" });
    assert.equal(resp.status, 401);
  },
  async "GET is 405"() {
    assert.equal((await call(req(null, { method: "GET" }))).status, 405);
  },
  async "body over 16 KB is 413"() {
    assert.equal((await call(req(null, { raw: JSON.stringify({ q: "x".repeat(17000) }) }))).status, 413);
  },
  async "bad JSON is 400 with the Python error"() {
    assert.deepEqual(await call(req(null, { raw: "{nope" })), { status: 400, body: { error: "Invalid JSON body" } });
  },
  async "narration shape and prompt"() {
    geminiCalls = [];
    const r = await call(req(NARRATION));
    assert.deepEqual(r, { status: 200, body: { message: "The mist parts." } });
    const prompt = geminiCalls[0].body.contents[0].parts[0].text;
    assert.match(prompt, /Patient biological age: 31\.2 years \(range: 29\.0-33\.5, pace: 1\.02\u00D7\)/);
    assert.match(prompt, /  - sleep_duration: \+1\.5 years\n  - steps: -0\.0 years\n  - vo2max: \+0\.0 years/);
    assert.match(prompt, /  \u2022 late night\n  \u2022 big run/);
    assert.equal(geminiCalls[0].headers["x-goog-api-key"], "fake-key");
    assert.ok(!geminiCalls[0].url.includes("fake-key"), "key must not be in the URL");
  },
  async "narration falls back to the template when Gemini fails"() {
    geminiReply = () => ({ ok: false, status: 503, json: { error: { message: "overloaded" } } });
    const r = await call(req(NARRATION));
    assert.equal(r.status, 200);
    assert.match(r.body.message, /The ghost-doctor peers through the mist/);
  },
  async "narration capped at 300 words"() {
    geminiReply = () => ({ ok: true, json: { candidates: [{ content: { parts: [{ text: "boo ".repeat(400) }] } }] } });
    const r = await call(req(NARRATION));
    assert.ok(r.body.message.split(/\s+/).filter(Boolean).length <= 300);
  },
  async "chat shape, sanitised summary and history"() {
    geminiReply = () => ({ ok: true, json: { candidates: [{ content: { parts: [{ text: "  Your sleep was short.  " }] } }] } });
    geminiCalls = [];
    const r = await call(req({ ...CHAT, summary: { ...NARRATION, rawHeartRate: [60, 61] } }));
    assert.deepEqual(r, { status: 200, body: { message: "Your sleep was short." } });
    const c = geminiCalls[0].body;
    assert.match(c.systemInstruction.parts[0].text, /^You are the Ghost Doctor/);
    assert.equal(c.generationConfig.thinkingConfig.thinkingBudget, 0);
    const all = JSON.stringify(c.contents);
    assert.ok(!all.includes("rawHeartRate"), "raw data must never reach the prompt");
    assert.equal(c.contents.at(-1).parts[0].text.endsWith("How was my sleep?"), true);
  },
  async "chat too long question is 400 with the refusal"() {
    const r = await call(req({ ...CHAT, question: "q".repeat(201) }));
    assert.deepEqual(r, { status: 400, body: { error: "Ask a shorter question, mortal." } });
  },
  async "chat failure is 502 so the app shows its template"() {
    geminiReply = () => { throw new Error("network"); };
    assert.deepEqual(await call(req(CHAT)), { status: 502, body: { error: "ghost unavailable" } });
  },
  async "location error is logged as location_not_supported"() {
    logs.length = 0;
    geminiReply = () => ({ ok: false, status: 400, json: { error: { message: "User location is not supported for the API use." } } });
    await call(req(CHAT));
    assert.ok(logs.some((l) => l.includes("location_not_supported")));
  },
  async "logs never hold the question, reply or key"() {
    logs.length = 0;
    geminiReply = () => { throw new Error("network"); };
    await call(req({ ...CHAT, question: "my secret question" }));
    const all = logs.join("\n");
    assert.ok(!all.includes("secret") && !all.includes("fake-key"));
    assert.ok(all.includes("\"route\":\"chat\""));
  },
  async "Gemini call is aborted after the timeout"() {
    geminiReply = (url, init) => new Promise((_, reject) => init.signal.addEventListener("abort", () => reject(Object.assign(new Error("aborted"), { name: "AbortError" }))));
    const realSetTimeout = globalThis.setTimeout;
    globalThis.setTimeout = (fn) => realSetTimeout(fn, 5); // run the 15 s timer fast
    try {
      const r = await call(req(NARRATION));
      assert.equal(r.status, 200); // template
    } finally {
      globalThis.setTimeout = realSetTimeout;
    }
  },
};

const pyPrompts = process.argv[2];
if (pyPrompts) {
  tests["prompts match the Python code exactly"] = async () => {
    const want = JSON.parse(fs.readFileSync(pyPrompts, "utf8"));
    geminiReply = () => ({ ok: true, json: { candidates: [{ content: { parts: [{ text: "x" }] } }] } });
    geminiCalls = [];
    await call(req(want.narration_payload));
    assert.equal(geminiCalls[0].body.contents[0].parts[0].text, want.narration_prompt);
    geminiCalls = [];
    await call(req(want.chat_payload));
    assert.deepEqual(geminiCalls[0].body.contents, want.chat_contents);
    assert.equal(geminiCalls[0].body.systemInstruction.parts[0].text, want.system_prompt);
  };
}

let failed = 0;
for (const [name, fn] of Object.entries(tests)) {
  try { await fn(); console.log("ok   " + name); }
  catch (e) { failed++; console.log("FAIL " + name + "\n     " + e.message); }
}
console.log(failed ? `${failed} failed` : `all ${Object.keys(tests).length} passed`);
process.exit(failed ? 1 : 0);
