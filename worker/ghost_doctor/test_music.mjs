// Test of the /music relay (spec heartbeat-requiem-v2 HRV2-1) with fake sockets:  node worker/ghost_doctor/test_music.mjs
import assert from "node:assert/strict";
import worker from "./worker.js";

class FakeSocket {
  constructor() { this.sent = []; this.handlers = {}; this.closedWith = null; this.accepted = false; }
  accept() { this.accepted = true; }
  send(d) { this.sent.push(d); }
  close(code, reason) { if (!this.closedWith) this.closedWith = [code, reason]; }
  addEventListener(t, f) { (this.handlers[t] ||= []).push(f); }
  emit(t, data) { (this.handlers[t] || []).forEach((f) => f({ data })); }
}

function setup() {
  const client = new FakeSocket(), server = new FakeSocket(), upstream = new FakeSocket();
  const timers = [];
  let upstreamUrl = null;
  const env = {
    APP_TOKEN: "app-token-0123456789", GEMINI_API_KEY: "fake-key",
    MUSIC_DEPS: {
      connectUpstream: async (url) => { upstreamUrl = url; return upstream; },
      makePair: () => [client, server],
      respond: (c) => ({ status: 101, webSocket: c }),
      setTimer: (fn, ms) => { timers.push({ fn, ms }); return timers.length; },
      clearTimer: () => {},
    },
  };
  return { env, client, server, upstream, timers, url: () => upstreamUrl };
}
const wsReq = (token) => new Request("https://ghost.example/music", { headers: { upgrade: "websocket", ...(token ? { "x-app-token": token } : {}) } });

const tests = {
  async rejectsWithoutToken() {
    const s = setup();
    assert.equal((await worker.fetch(wsReq(null), s.env)).status, 401);
    assert.equal((await worker.fetch(wsReq("wrong"), s.env)).status, 401);
    assert.equal(s.url(), null);                       // never reached Google
  },
  async rejectsPlainHttp() {
    const s = setup();
    const r = await worker.fetch(new Request("https://ghost.example/music", { headers: { "x-app-token": s.env.APP_TOKEN } }), s.env);
    assert.equal(r.status, 426);
  },
  async relaysBothWays() {
    const s = setup();
    const r = await worker.fetch(wsReq(s.env.APP_TOKEN), s.env);
    assert.equal(r.status, 101);
    assert.ok(s.server.accepted);
    assert.ok(s.url().includes("BidiGenerateMusic") && s.url().includes("key=fake-key"));
    s.server.emit("message", '{"setup":{"model":"models/lyria-realtime-exp"}}');
    s.upstream.emit("message", '{"serverContent":{"audioChunks":[{"data":"AAA="}]}}');
    assert.deepEqual(s.upstream.sent, ['{"setup":{"model":"models/lyria-realtime-exp"}}']);
    assert.deepEqual(s.server.sent, ['{"serverContent":{"audioChunks":[{"data":"AAA="}]}}']);
  },
  async closesAfter120s() {
    const s = setup();
    await worker.fetch(wsReq(s.env.APP_TOKEN), s.env);
    assert.equal(s.timers.length, 1);
    assert.equal(s.timers[0].ms, 120000);
    s.timers[0].fn();
    assert.deepEqual(s.server.closedWith, [1000, "session limit"]);
    assert.deepEqual(s.upstream.closedWith, [1000, "session limit"]);
    s.server.emit("message", "late");                  // nothing relays after the close
    assert.deepEqual(s.upstream.sent, []);
  },
  async clientCloseClosesUpstream() {
    const s = setup();
    await worker.fetch(wsReq(s.env.APP_TOKEN), s.env);
    s.server.emit("close");
    assert.ok(s.upstream.closedWith);
  },
  async oversizeClientMessageCloses() {
    const s = setup();
    await worker.fetch(wsReq(s.env.APP_TOKEN), s.env);
    s.server.emit("message", "x".repeat(70 * 1024));
    assert.equal(s.upstream.closedWith[0], 1009);
  },
};

let failed = 0;
for (const [name, fn] of Object.entries(tests)) {
  try { await fn(); console.log("ok   " + name); }
  catch (e) { failed++; console.log("FAIL " + name + "\n     " + e.message); }
}
console.log(failed ? `${failed} failed` : `all ${Object.keys(tests).length} passed`);
process.exit(failed ? 1 : 0);
