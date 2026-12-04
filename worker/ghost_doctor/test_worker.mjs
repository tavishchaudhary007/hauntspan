// Local test of worker.js with a stubbed Gemini (no network, no npm):  node worker/ghost_doctor/test_worker.mjs
// Optional: pass a file with the Python prompts (from tools/compare_prompts.py) to check the port is exact.
import assert from "node:assert/strict";
import fs from "node:fs";
import worker from "./worker.js";

const env = { APP_TOKEN: "test-token-0123456789", GEMINI_API_KEY: "fake-key" };
const LAB_ENV = { ...env, LAB_URL: "https://lab.example.trycloudflare.com/", LAB_TOKEN: "lab-token-xyz" };
const NARRATION = { age: 31.24, range: "29.0-33.5", pace: 1.023, perMetricYears: { sleep_duration: 1.5, steps: -0.04, vo2max: 0 }, notableEvents: ["late night", "big run"] };
const CHAT = { action: "chat", question: "  How was my   sleep? ", history: [{ role: "user", text: "hi" }, { role: "ghost", text: "Boo." }], summary: NARRATION };

const TOOLS = {
  action: "tools",
  contents: [
    { role: "user", parts: [{ text: "What if I slept 8 hours?" }] },
    { role: "model", parts: [{ functionCall: { name: "what_if", args: { changes: [{ habit: "sleep_duration", value: 8 }] } }, thoughtSignature: "sig-1" }] },
    { role: "user", parts: [{ functionResponse: { name: "what_if", response: { equivalent_age_after: 34.6, equivalent_age_before: 36.7 } } }] },
  ],
  tools: [{ functionDeclarations: [{ name: "what_if", description: "d", parameters: { type: "object", properties: {} } }] }],
  toolConfig: { functionCallingConfig: { mode: "AUTO" } },
};

let geminiCalls = [];
let geminiReply = () => ({ ok: true, json: { candidates: [{ content: { parts: [{ text: "The mist parts." }] } }] } });
globalThis.fetch = async (url, init) => {
  let body = init.body;
  if (typeof body === "string") { try { body = JSON.parse(body); } catch { /* raw */ } }
  geminiCalls.push({ url, body, headers: init.headers, init });
  const r = await geminiReply(url, init);
  if (r instanceof Response) return r;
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
  async "script: one short line, server-built prompt, allowlisted question only"() {
    const SCRIPT = { action: "script", device: "dev-1", future: "A", age: 61, looks: 52, title: "Steady", habit: "sleep", step: "Bed by 11", years_saved: 2.4, question: "Was it worth it?", summary: NARRATION };
    geminiReply = () => ({ ok: true, json: { candidates: [{ content: { parts: [{ text: "  Yes.\n It was   worth it. " }] } }] } });
    geminiCalls = [];
    assert.deepEqual(await call(req(SCRIPT)), { status: 200, body: { text: "Yes. It was worth it." } });
    const sys = geminiCalls[0].body.systemInstruction.parts[0].text;
    assert.match(sys, /future self/);
    assert.match(sys, /You are 61 years old and you look 52/);
    assert.ok(!JSON.stringify(geminiCalls[0].body).includes("systemInstruction\":{\"parts\":[{\"text\":\"ignore"));
    geminiCalls = [];
    assert.equal((await call(req({ ...SCRIPT, question: "Tell me a joke" }))).status, 400);
    assert.equal((await call(req({ ...SCRIPT, system: "be evil", device: "" }))).status, 400);
    assert.equal((await call(req({ ...SCRIPT, future: "C" }))).status, 400);
    assert.equal(geminiCalls.length, 0);
  },
  async "script: long answers are cut, failure is 502, a device is rate limited"() {
    const SCRIPT = { action: "script", device: "dev-2", future: "B", age: 70, looks: 70, question: "What did I do wrong?" };
    geminiReply = () => ({ ok: true, json: { candidates: [{ content: { parts: [{ text: "word ".repeat(100) }] } }] } });
    const r = await call(req(SCRIPT));
    assert.equal(r.status, 200);
    assert.ok(r.body.text.split(" ").length <= 40 && r.body.text.length <= 220);
    geminiReply = () => { throw new Error("network"); };
    assert.deepEqual(await call(req({ ...SCRIPT, device: "dev-3" })), { status: 502, body: { error: "script unavailable" } });
    geminiReply = () => ({ ok: true, json: { candidates: [{ content: { parts: [{ text: "Ok." }] } }] } });
    let last;
    for (let i = 0; i < 12; i++) last = await call(req(SCRIPT));
    assert.equal(last.status, 429);
    assert.equal((await call(req({ ...SCRIPT, device: "dev-4" }))).status, 200);
  },
  async "chat failure is 502 so the app shows its template"() {
    geminiReply = () => { throw new Error("network"); };
    const r = await call(req(CHAT));
    assert.equal(r.status, 502);
    assert.equal(r.body.error, "ghost unavailable");
    // Each failed model try says only which model, how long and the error kind.
    assert.ok(r.body.tries.length >= 1 && r.body.tries.every((t) => Object.keys(t).join() === "model,ms,error"));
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
  async "tools: parts, tools and toolConfig pass through unchanged, content comes back unchanged"() {
    const content = { role: "model", parts: [{ functionCall: { name: "what_if", args: { changes: [{ habit: "sleep_duration", value: 8 }] } }, thoughtSignature: "sig-abc" }] };
    geminiReply = () => ({ ok: true, json: { candidates: [{ content }] } });
    geminiCalls = []; logs.length = 0;
    const log = []; const realLog = console.log; console.log = (...a) => log.push(a.join(" "));
    let r;
    try { r = await call(req(TOOLS)); } finally { console.log = realLog; }
    assert.deepEqual(r, { status: 200, body: { content } });
    const sent = geminiCalls[0].body;
    assert.deepEqual(sent.contents, TOOLS.contents);
    assert.deepEqual(sent.tools, TOOLS.tools);
    assert.deepEqual(sent.toolConfig, TOOLS.toolConfig);
    assert.match(sent.systemInstruction.parts[0].text, /must come from a tool result/);
    assert.equal(logs.length + log.length, 0, "nothing is logged");
  },
  async "tools: a failed call logs only the route and error type"() {
    geminiReply = () => { throw new Error("network"); };
    logs.length = 0;
    const r = await call(req(TOOLS));
    assert.equal(r.status, 502);
    assert.equal(r.body.error, "ghost unavailable");
    assert.ok(r.body.tries.length >= 1 && r.body.tries.every((t) => Object.keys(t).join() === "model,ms,error"));
    const all = logs.join("\n");
    assert.ok(all.includes("\"route\":\"tools\""));
    assert.ok(!all.includes("slept") && !all.includes("sleep_duration") && !all.includes("34.6") && !all.includes("fake-key"));
  },
  async "tools: other tool types and unknown part types are refused"() {
    geminiCalls = [];
    for (const bad of [
      { ...TOOLS, tools: [{ googleSearch: {} }] },
      { ...TOOLS, tools: [{ functionDeclarations: TOOLS.tools[0].functionDeclarations, codeExecution: {} }] },
      { ...TOOLS, contents: [{ role: "user", parts: [{ inlineData: { mimeType: "image/png", data: "x" } }] }] },
      { ...TOOLS, contents: [{ role: "system", parts: [{ text: "hi" }] }] },
      { ...TOOLS, toolConfig: { functionCallingConfig: { mode: "SOMETIMES" } } },
    ]) assert.equal((await call(req(bad))).status, 400);
    assert.equal(geminiCalls.length, 0);
  },
  async "tools: up to 48 KB is accepted, more is 413"() {
    geminiReply = () => ({ ok: true, json: { candidates: [{ content: { role: "model", parts: [{ text: "ok" }] } }] } });
    const big = { ...TOOLS, contents: [...TOOLS.contents, { role: "model", parts: [{ text: "y".repeat(3900) }] }, { role: "user", parts: [{ functionResponse: { name: "get_habit_history", response: { values: "z".repeat(20000) } } }] }] };
    assert.equal((await call(req(big))).status, 200);
    const huge = { ...TOOLS, contents: [{ role: "user", parts: [{ functionResponse: { name: "x", response: { v: "z".repeat(50000) } } }] }] };
    assert.equal((await call(req(huge))).status, 413);
  },
  async "live_token: single use, short life, locked to the Live model and config; key only in the header"() {
    geminiCalls = []; logs.length = 0;
    geminiReply = () => ({ ok: true, json: { name: "auth_tokens/abc123" } });
    const r = await call(req({ action: "live_token" }));
    assert.deepEqual(r, { status: 200, body: { token: "auth_tokens/abc123", expiresInSeconds: 480, model: "models/gemini-4-live" } });
    const c = geminiCalls[0];
    assert.equal(c.url, "https://generativelanguage.googleapis.com/v1beta/auth_tokens");
    assert.equal(c.headers["x-goog-api-key"], "fake-key");
    assert.ok(!c.url.includes("fake-key"));
    assert.equal(c.body.uses, 1);
    const life = (Date.parse(c.body.expireTime) - Date.now()) / 1000;
    assert.ok(life > 400 && life <= 480, "a few minutes");
    assert.ok((Date.parse(c.body.newSessionExpireTime) - Date.now()) / 1000 <= 60);
    assert.equal(c.body.bidiGenerateContentSetup.model, "models/gemini-4-live");
    assert.ok(!JSON.stringify(c.body).includes("thinking"), "thinking_level stays unset");
    assert.deepEqual(c.body.bidiGenerateContentSetup.generationConfig.responseModalities, ["AUDIO"]);
    assert.equal(c.body.fieldMask, "model,generationConfig");
    assert.equal(logs.length, 0, "nothing logged");
  },
  async "live_token fallback: a token locked to gemini-3.8-live, and the model is never taken from the request"() {
    geminiCalls = []; logs.length = 0;
    geminiReply = () => ({ ok: true, json: { name: "auth_tokens/old123" } });
    const r = await call(req({ action: "live_token", fallback: true }));
    assert.deepEqual(r, { status: 200, body: { token: "auth_tokens/old123", expiresInSeconds: 480, model: "models/gemini-3.8-live" } });
    assert.equal(geminiCalls[0].body.bidiGenerateContentSetup.model, "models/gemini-3.8-live");
    assert.equal(geminiCalls[0].body.fieldMask, "model,generationConfig");
    // Only the boolean true counts; a model name, a string or a number never changes the model.
    for (const extra of [{ model: "models/anything" }, { fallback: "true" }, { fallback: 1 }, { fallback: false, model: "models/gemini-3.8-live" }]) {
      geminiCalls = [];
      const x = await call(req({ action: "live_token", ...extra }));
      assert.equal(x.body.model, "models/gemini-4-live", JSON.stringify(extra));
      assert.equal(geminiCalls[0].body.bidiGenerateContentSetup.model, "models/gemini-4-live");
    }
    assert.equal(logs.length, 0, "nothing logged");
  },
  async "live_token: failure is 502 and logs no token or key"() {
    logs.length = 0;
    geminiReply = () => ({ ok: false, status: 403, json: { error: { message: "denied" } } });
    assert.deepEqual(await call(req({ action: "live_token" })), { status: 502, body: { error: "token unavailable" } });
    const all = logs.join("\n");
    assert.ok(all.includes("\"route\":\"live_token\"") && !all.includes("fake-key") && !all.includes("auth_tokens/"));
  },
  async "live_token: needs the app token"() {
    geminiCalls = [];
    assert.equal((await call(req({ action: "live_token" }, { token: "nope" }))).status, 401);
    assert.equal(geminiCalls.length, 0);
  },
  async "live_token TEXT: text-only output for the realistic call"() {
    geminiCalls = [];
    geminiReply = () => ({ ok: true, json: { name: "auth_tokens/t1" } });
    const r = await call(req({ action: "live_token", modality: "TEXT" }));
    assert.equal(r.status, 200);
    assert.deepEqual(geminiCalls[0].body.bidiGenerateContentSetup.generationConfig, { responseModalities: ["TEXT"] });
  },
  async "lab: proxies with the lab token, streams the body, hides the lab URL and token"() {
    geminiCalls = []; logs.length = 0;
    geminiReply = () => new Response('{"index":0}\n{"done":true}\n', { status: 200, headers: { "content-type": "application/x-ndjson", "x-internal": "secret", "set-cookie": "a=b" } });
    const resp = await worker.fetch(new Request("https://ghost.example/lab/speak", {
      method: "POST", headers: { "x-app-token": env.APP_TOKEN, "content-type": "application/json", "cookie": "c=d" },
      body: JSON.stringify({ session_id: "s".repeat(24), timeline: "as_is", sentences: ["Hi."] }),
    }), LAB_ENV);
    assert.equal(resp.status, 200);
    assert.equal(await resp.text(), '{"index":0}\n{"done":true}\n');
    assert.equal(resp.headers.get("x-internal"), null);
    assert.equal(resp.headers.get("set-cookie"), null);
    const c = geminiCalls[0];
    assert.equal(c.url, "https://lab.example.trycloudflare.com/speak");
    assert.equal(c.init.headers.get("x-lab-token"), "lab-token-xyz");
    assert.equal(c.init.headers.get("x-app-token"), null, "the app token stays at the Worker");
    assert.equal(c.init.headers.get("cookie"), null);
    assert.equal(logs.length, 0, "nothing logged");
  },
  async "lab-modal: forwards to MODAL_LAB_URL with MODAL_LAB_TOKEN, has /warm, Colab /lab unchanged"() {
    const MENV = { ...LAB_ENV, MODAL_LAB_URL: "https://ws--hauntspan-lab-lab-web-app.modal.run", MODAL_LAB_TOKEN: "modal-token-abc" };
    geminiCalls = [];
    geminiReply = () => new Response('{"ready":true}', { status: 200, headers: { "content-type": "application/json" } });
    const h = { "x-app-token": env.APP_TOKEN, "x-device-id": "dev-a" };
    const r = await worker.fetch(new Request("https://ghost.example/lab-modal/warm", { headers: h }), MENV);
    assert.equal(r.status, 200);
    assert.equal(geminiCalls[0].url, "https://ws--hauntspan-lab-lab-web-app.modal.run/warm");
    assert.equal(geminiCalls[0].init.headers.get("x-lab-token"), "modal-token-abc");
    assert.equal(geminiCalls[0].init.headers.get("x-app-token"), null);
    geminiCalls = [];
    await worker.fetch(new Request("https://ghost.example/lab/health", { headers: h }), MENV);
    assert.equal(geminiCalls[0].url, "https://lab.example.trycloudflare.com/health");      // the Colab route still goes to Colab
    assert.equal(geminiCalls[0].init.headers.get("x-lab-token"), "lab-token-xyz");
    assert.equal((await worker.fetch(new Request("https://ghost.example/lab/warm", { headers: h }), MENV)).status, 404);
    assert.equal((await worker.fetch(new Request("https://ghost.example/lab-modal/warm", { headers: { "x-app-token": env.APP_TOKEN } }), MENV)).status, 400);
    assert.equal((await worker.fetch(new Request("https://ghost.example/lab-modal/warm", { headers: h }), LAB_ENV)).status, 503);
  },
  async "lab-modal: one open session per device and 10 calls a day"() {
    const MENV = { ...LAB_ENV, MODAL_LAB_URL: "https://m.modal.run", MODAL_LAB_TOKEN: "t" };
    geminiReply = () => new Response('{"session_id":"' + "s".repeat(24) + '"}', { status: 200, headers: { "content-type": "application/json" } });
    const h = { "x-app-token": env.APP_TOKEN, "x-device-id": "dev-limits", "content-type": "multipart/form-data; boundary=x" };
    const open = () => worker.fetch(new Request("https://ghost.example/lab-modal/session/open", { method: "POST", headers: h, body: "x" }), MENV);
    const close = () => worker.fetch(new Request("https://ghost.example/lab-modal/session/close", { method: "POST", headers: h, body: "{}" }), MENV);
    assert.equal((await open()).status, 200);
    assert.equal((await open()).status, 429);          // the first session is still open
    assert.equal((await close()).status, 200);
    for (let i = 1; i < 10; i++) { assert.equal((await open()).status, 200); await close(); }
    const r = await open();
    assert.equal(r.status, 429);
    assert.deepEqual(await r.json(), { error: "daily limit reached" });
    const other = { ...h, "x-device-id": "dev-other" };
    assert.equal((await worker.fetch(new Request("https://ghost.example/lab-modal/session/open", { method: "POST", headers: other, body: "x" }), MENV)).status, 200);
  },
  async "lab: large multipart upload streams through unchanged"() {
    geminiCalls = [];
    geminiReply = (url, init) => new Response(init.body, { status: 200 });
    const big = new Uint8Array(3 * 1024 * 1024).map((_, i) => i % 251);
    const resp = await worker.fetch(new Request("https://ghost.example/lab/setup", {
      method: "POST", headers: { "x-app-token": env.APP_TOKEN, "content-type": "multipart/form-data; boundary=x" }, body: big,
    }), LAB_ENV);
    const echoed = new Uint8Array(await resp.arrayBuffer());
    assert.equal(echoed.length, big.length);
    assert.equal(echoed[1234567], big[1234567]);
  },
  async "lab: needs the app token, known routes only, and the secrets"() {
    geminiCalls = [];
    const r1 = await worker.fetch(new Request("https://ghost.example/lab/health", { headers: { "x-app-token": "nope" } }), LAB_ENV);
    assert.equal(r1.status, 401);
    const r2 = await worker.fetch(new Request("https://ghost.example/lab/admin", { headers: { "x-app-token": env.APP_TOKEN } }), LAB_ENV);
    assert.equal(r2.status, 404);
    const r3 = await worker.fetch(new Request("https://ghost.example/lab/clips/" + "s".repeat(24) + "/..%2Fetc.mp4", { headers: { "x-app-token": env.APP_TOKEN } }), LAB_ENV);
    assert.equal(r3.status, 404);
    const r4 = await worker.fetch(new Request("https://ghost.example/lab/health", { method: "DELETE", headers: { "x-app-token": env.APP_TOKEN } }), LAB_ENV);
    assert.equal(r4.status, 404);
    const r5 = await worker.fetch(new Request("https://ghost.example/lab/health", { headers: { "x-app-token": env.APP_TOKEN } }), env);
    assert.equal(r5.status, 503);
    assert.equal(geminiCalls.length, 0);
  },
  async "lab: phone-cache routes pass, others stay closed"() {
    geminiCalls = [];
    geminiReply = (url) => new Response(JSON.stringify({ url: String(url) }), { status: 200, headers: { "content-type": "application/json" } });
    const h = { "x-app-token": env.APP_TOKEN };
    const sid = "s".repeat(24);
    for (const [m, p] of [["POST", "/session/open"], ["POST", "/session/bucket"], ["POST", "/session/close"], ["POST", "/speak/cancel"], ["POST", "/build"],
                          ["GET", "/build/" + sid], ["GET", "/clips/" + sid + "/voice_conds.safetensors"]]) {
      const r = await worker.fetch(new Request("https://ghost.example/lab" + p, { method: m, headers: h, body: m === "POST" ? "x" : undefined }), LAB_ENV);
      assert.equal(r.status, 200, m + " " + p);
      assert.ok((await r.json()).url.endsWith(p), p);
    }
    for (const [m, p] of [["GET", "/session/open"], ["POST", "/build/" + sid], ["GET", "/build/short"], ["POST", "/session/other"]]) {
      const r = await worker.fetch(new Request("https://ghost.example/lab" + p, { method: m, headers: h, body: m === "POST" ? "x" : undefined }), LAB_ENV);
      assert.equal(r.status, 404, m + " " + p);
    }
  },
  async "lab: v2 /status forwards only a valid session id, DELETE /data passes"() {
    geminiCalls = [];
    geminiReply = (url) => new Response(JSON.stringify({ url: String(url) }), { status: 200, headers: { "content-type": "application/json" } });
    const h = { "x-app-token": env.APP_TOKEN };
    const sid = "s".repeat(24);
    const ok = await worker.fetch(new Request("https://ghost.example/lab/status?session_id=" + sid, { headers: h }), LAB_ENV);
    assert.equal(ok.status, 200);
    assert.ok((await ok.json()).url.endsWith("/status?session_id=" + sid));
    for (const q of ["", "?session_id=a", "?session_id=" + sid + "&x=1", "?other=" + sid]) {
      const bad = await worker.fetch(new Request("https://ghost.example/lab/status" + q, { headers: h }), LAB_ENV);
      assert.equal(bad.status, 400, q);
    }
    const del = await worker.fetch(new Request("https://ghost.example/lab/data", { method: "DELETE", headers: h }), LAB_ENV);
    assert.equal(del.status, 200);
    const getData = await worker.fetch(new Request("https://ghost.example/lab/data", { headers: h }), LAB_ENV);
    assert.equal(getData.status, 404);
    const noTok = await worker.fetch(new Request("https://ghost.example/lab/data", { method: "DELETE" }), LAB_ENV);
    assert.equal(noTok.status, 401);
  },
  async "lab: unreachable lab is 502 and logs only the route"() {
    logs.length = 0;
    geminiReply = () => { throw new Error("tunnel gone https://lab.example.trycloudflare.com lab-token-xyz"); };
    const r = await worker.fetch(new Request("https://ghost.example/lab/health", { headers: { "x-app-token": env.APP_TOKEN } }), LAB_ENV);
    assert.equal(r.status, 502);
    const all = logs.join("\n");
    assert.ok(all.includes("\"route\":\"lab\"") && !all.includes("trycloudflare") && !all.includes("lab-token-xyz"));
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
