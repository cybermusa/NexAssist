// Runs the real Worker locally and walks two phones through every path that matters.
import { spawn } from "node:child_process";
import assert from "node:assert/strict";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import WebSocket from "ws";

const PORT = 8799;
const KEY = "test-operator-key-123";
const dev = spawn(
  "npx",
  ["wrangler", "dev", "--port", String(PORT), "--persist-to", mkdtempSync(`${tmpdir()}/nx-`),
    "--var", `OPERATOR_KEY:${KEY}`, "--var", "RELAY_CAP_GB:900"],
  { stdio: "pipe", detached: true, env: { ...process.env, WRANGLER_SEND_METRICS: "false" } },
);
let log = "";
dev.stdout.on("data", (d) => (log += d));
dev.stderr.on("data", (d) => (log += d));

const base = `127.0.0.1:${PORT}`;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function connect(query, key) {
  return new Promise((resolve) => {
    const ws = new WebSocket(`ws://${base}/ws?${query}`, { headers: key ? { Authorization: `Bearer ${key}` } : {} });
    const inbox = [];
    const waiters = [];
    ws.on("message", (m) => {
      const msg = JSON.parse(m);
      const w = waiters.shift();
      w ? w(msg) : inbox.push(msg);
    });
    const peer = {
      ws,
      inbox,
      send: (m) => ws.send(JSON.stringify(m)),
      next: () =>
        inbox.length
          ? Promise.resolve(inbox.shift())
          : Promise.race([new Promise((r) => waiters.push(r)), sleep(5000).then(() => assert.fail("no message in 5 s"))]),
    };
    ws.on("open", () => resolve(peer));
    ws.on("unexpected-response", (_, res) => resolve({ status: res.statusCode }));
    ws.on("error", () => {});
  });
}

const tests = {
  async "full session, relaying only after consent"() {
    const c = await connect("role=client");
    const { code } = await c.next();
    assert.match(code, /^\d{6}$/);
    const h = await connect(`role=helper&code=${code}&name=Musa`, KEY);
    assert.equal((await h.next()).t, "waiting");
    assert.deepEqual(await c.next(), { t: "request", name: "Musa" });
    h.send({ t: "offer", sdp: "early" });
    await sleep(200);
    assert.equal(c.inbox.length, 0, "nothing may pass before the client agrees");
    c.send({ t: "accept" });
    const ready = await c.next();
    assert.equal(ready.t, "ready");
    assert.ok(ready.ice.length);
    assert.equal((await h.next()).t, "ready");
    c.send({ t: "offer", sdp: "x" });
    assert.deepEqual(await h.next(), { t: "offer", sdp: "x" });
    h.send({ t: "answer", sdp: "y" });
    assert.deepEqual(await c.next(), { t: "answer", sdp: "y" });
    c.send({ t: "evil" });
    c.send({ t: "bye" });
    assert.equal((await h.next()).t, "bye");
    await sleep(200);
    assert.equal((await connect(`role=helper&code=${code}`, KEY)).status, 404, "code is single use");
  },
  async "client can reject, code stays usable"() {
    const c = await connect("role=client");
    const { code } = await c.next();
    const h = await connect(`role=helper&code=${code}`, KEY);
    await h.next();
    await c.next();
    c.send({ t: "reject" });
    assert.equal((await h.next()).t, "rejected");
    await sleep(200);
    const h2 = await connect(`role=helper&code=${code}`, KEY);
    assert.equal((await h2.next()).t, "waiting");
    c.ws.close();
  },
  async "both phones can come back after losing the network"() {
    const c = await connect("role=client");
    const { code, token } = await c.next();
    const h = await connect(`role=helper&code=${code}`, KEY);
    const helperToken = (await h.next()).token;
    await c.next();
    c.send({ t: "accept" });
    await c.next();
    await h.next();
    c.ws.terminate();
    assert.equal((await h.next()).t, "peer_lost");
    const c2 = await connect(`role=client&code=${code}&token=${token}`);
    assert.equal((await c2.next()).resumed, true);
    assert.equal((await h.next()).t, "peer_back");
    // Helper reconnects before the server noticed the old socket was gone.
    const h2 = await connect(`role=helper&code=${code}&token=${helperToken}`, KEY);
    assert.equal((await h2.next()).resumed, true);
    assert.equal((await c2.next()).t, "peer_back");
    c2.send({ t: "ice", candidate: "z" });
    assert.equal((await h2.next()).t, "ice");
    assert.equal((await connect(`role=client&code=${code}&token=wrong`)).status, 410);
    assert.equal((await connect(`role=helper&code=${code}`, KEY)).status, 409, "a second helper is refused");
    h2.send({ t: "bye" });
    assert.equal((await c2.next()).t, "bye");
  },
  async "cancelled request is reported"() {
    const c = await connect("role=client");
    const { code } = await c.next();
    const h = await connect(`role=helper&code=${code}`, KEY);
    await c.next();
    h.ws.close();
    assert.equal((await c.next()).t, "request_cancelled");
    c.ws.close();
  },
  async "wrong operator key is refused, then rate limited"() {
    for (let i = 0; i < 10; i++) assert.equal((await connect("role=helper&code=123456", "nope")).status, 401);
    assert.equal((await connect("role=helper&code=123456", KEY)).status, 429);
  },
};

let failed = 0;
try {
  for (let i = 0; ; i++) {
    if (await fetch(`http://${base}/health`).then((r) => r.ok, () => false)) break;
    if (i > 60) throw new Error(`server did not start\n${log}`);
    await sleep(500);
  }
  for (const [name, run] of Object.entries(tests)) {
    try {
      await run();
      console.log(`ok    ${name}`);
    } catch (e) {
      failed++;
      console.log(`FAIL  ${name}\n${e.stack}`);
    }
  }
} finally {
  process.kill(-dev.pid);
}
if (failed) console.log(log);
process.exit(failed ? 1 : 0);
