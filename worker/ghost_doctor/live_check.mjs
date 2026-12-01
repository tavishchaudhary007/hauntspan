// Live check of the deployed Ghost Doctor Worker. Reads the URL and app token from ../../local.properties
// and never prints the token. Usage: node worker/ghost_doctor/live_check.mjs
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";

const here = dirname(fileURLToPath(import.meta.url));
const props = Object.fromEntries(readFileSync(join(here, "../../local.properties"), "utf8").split(/\r?\n/)
  .filter((l) => l.includes("=") && !l.trim().startsWith("#")).map((l) => [l.slice(0, l.indexOf("=")).trim(), l.slice(l.indexOf("=") + 1).trim()]));
const url = props.GHOST_DOCTOR_URL;
const token = props.GHOST_DOCTOR_TOKEN;
if (!url || !token) { console.log("missing GHOST_DOCTOR_URL or GHOST_DOCTOR_TOKEN"); process.exit(1); }

async function post(name, body, headers = { "x-app-token": token }) {
  const t0 = Date.now();
  const r = await fetch(url, { method: "POST", headers: { "content-type": "application/json", ...headers }, body: JSON.stringify(body) });
  const text = await r.text();
  console.log(`${name}: HTTP ${r.status} in ${((Date.now() - t0) / 1000).toFixed(1)} s`);
  return { status: r.status, text };
}

const narration = JSON.parse(readFileSync(join(here, "samples/narration.json"), "utf8"));
const chat = JSON.parse(readFileSync(join(here, "samples/chat.json"), "utf8"));

const n = await post("consult narration", narration);
try { const j = JSON.parse(n.text); console.log("  text:", String(j.text ?? j.narration ?? "").slice(0, 160)); } catch { console.log("  body:", n.text.slice(0, 160)); }

const tools = await post("tools route", {
  action: "tools",
  contents: [{ role: "user", parts: [{ text: "What if I slept 8 hours?" }] }],
  tools: [{ functionDeclarations: [{ name: "what_if", description: "Equivalent age after habit changes.",
    parameters: { type: "OBJECT", properties: { changes: { type: "ARRAY", items: { type: "OBJECT",
      properties: { habit: { type: "STRING" }, value: { type: "NUMBER" } }, required: ["habit", "value"] } } }, required: ["changes"] } }] }],
});
try {
  const j = JSON.parse(tools.text);
  const parts = j.candidates?.[0]?.content?.parts ?? [];
  const call = parts.find((p) => p.functionCall)?.functionCall;
  console.log("  model asked for:", call ? `${call.name} ${JSON.stringify(call.args)}` : (parts.map((p) => p.text).join(" ").slice(0, 160) || tools.text.slice(0, 160)));
} catch { console.log("  body:", tools.text.slice(0, 160)); }

const c = await post("old chat route", chat);
console.log("  body:", c.text.slice(0, 120).replace(/\s+/g, " "));

await post("wrong token", narration, { "x-app-token": "nope" });

const lt = await post("live token", { action: "live_token" });
console.log("  token minted:", /"token"\s*:\s*"[^"]+"/.test(lt.text) || /"name"\s*:/.test(lt.text));
