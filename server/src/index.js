import { DurableObject } from "cloudflare:workers";

const MIN = 60_000;
const WAIT_TTL = 30 * MIN; // how long an unused code stays valid
const GRACE = 90_000; // time a phone has to come back after losing its network
const MAX_SESSION = 12 * 60 * MIN;
const TURN_TTL_S = 6 * 3600;
const MAX_MESSAGE = 128 * 1024;
const STUN = [{ urls: ["stun:stun.cloudflare.com:3478", "stun:stun.l.google.com:19302"] }];
const RELAYED = new Set(["offer", "answer", "ice", "restart"]);

const text = (body, status) => new Response(body, { status });

async function sameSecret(a, b) {
  const enc = new TextEncoder();
  const [x, y] = await Promise.all([a, b].map((s) => crypto.subtle.digest("SHA-256", enc.encode(s))));
  return crypto.subtle.timingSafeEqual(x, y);
}

function randomCode() {
  const n = new Uint32Array(1);
  do crypto.getRandomValues(n);
  while (n[0] >= 4_294_000_000); // drop the uneven tail so every code is equally likely
  return String(n[0] % 1_000_000).padStart(6, "0");
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/health") {
      return Response.json({
        ok: true,
        operatorKey: (env.OPERATOR_KEY ?? "").length >= 12,
        relay: relayConfigured(env),
      });
    }
    if (url.pathname !== "/ws") return text("NexAssist signaling server is running.", 200);
    if (request.headers.get("Upgrade")?.toLowerCase() !== "websocket") return text("WebSocket expected", 426);

    const role = url.searchParams.get("role");
    const code = url.searchParams.get("code");
    const token = url.searchParams.get("token");
    const ip = request.headers.get("CF-Connecting-IP") ?? "unknown";
    const meter = env.METER.getByName("global");
    if (code !== null && !/^\d{6}$/.test(code)) return text("bad_code", 400);

    const join = (roomCode) => {
      const target = new URL(request.url);
      target.searchParams.set("code", roomCode);
      return env.ROOM.getByName(roomCode).fetch(new Request(target, request));
    };

    if (role === "client") {
      if (code && token) return join(code);
      if (!(await meter.allow(`new:${ip}`, 60, true))) return text("rate_limited", 429);
      for (let i = 0; i < 8; i++) {
        const res = await join(randomCode());
        if (res.status !== 409) return res;
      }
      return text("busy", 503);
    }

    if (role === "helper") {
      if (!code) return text("bad_code", 400);
      if ((env.OPERATOR_KEY ?? "").length < 12) return text("server_not_set_up", 503);
      if (!(await meter.allow(`fail:${ip}`, 10, false))) return text("rate_limited", 429);
      const key = (request.headers.get("Authorization") ?? "").replace(/^Bearer /, "");
      if (!(await sameSecret(key, env.OPERATOR_KEY))) {
        await meter.allow(`fail:${ip}`, 10, true);
        return text("bad_key", 401);
      }
      return join(code);
    }
    return text("bad_role", 400);
  },
};

const relayConfigured = (env) =>
  [env.TURN_KEY_ID, env.TURN_KEY_API_TOKEN].every((v) => v && v.toLowerCase() !== "none");

/** One room per code. Holds at most one client (being helped) and one helper. */
export class Room extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
  }

  live(role) {
    return this.ctx.getWebSockets(role).filter((ws) => ws.readyState === 1).at(-1);
  }

  send(role, msg) {
    try {
      this.live(role)?.send(JSON.stringify(msg));
    } catch {
      // The socket died between the check and the send; its close handler takes over.
    }
  }

  async fetch(request) {
    const url = new URL(request.url);
    const role = url.searchParams.get("role");
    const code = url.searchParams.get("code");
    const token = url.searchParams.get("token");
    let room = await this.ctx.storage.get("room");

    if (role === "client") {
      if (token) {
        if (!room || room.clientToken !== token) return text("expired", 410);
      } else {
        if (room) return text("taken", 409);
        room = { code, clientToken: crypto.randomUUID(), helperToken: null, accepted: false, created: Date.now() };
      }
    } else {
      if (!room || !this.live("client")) return text("no_such_code", 404);
      if (token ? room.helperToken !== token : room.helperToken) return text("in_use", 409);
      if (!token) room.helperToken = crypto.randomUUID();
    }
    await this.ctx.storage.put("room", room);

    for (const old of this.ctx.getWebSockets(role)) old.close(4000, "replaced");
    const { 0: outer, 1: inner } = new WebSocketPair();
    this.ctx.acceptWebSocket(inner, [role]);
    inner.serializeAttachment({ role });

    if (role === "client") {
      inner.send(JSON.stringify({ t: "code", code, token: room.clientToken, resumed: !!token }));
    } else {
      const name = (url.searchParams.get("name") ?? "").replace(/[\p{C}]/gu, "").trim().slice(0, 40) || "Support agent";
      inner.send(JSON.stringify({ t: "waiting", token: room.helperToken, resumed: !!token }));
      if (!room.accepted) this.send("client", { t: "request", name });
    }
    if (token && room.accepted) this.send(role === "client" ? "helper" : "client", { t: "peer_back" });
    await this.ctx.storage.setAlarm(Date.now() + WAIT_TTL);
    return new Response(null, { status: 101, webSocket: outer });
  }

  async webSocketMessage(ws, raw) {
    if (typeof raw !== "string" || raw.length > MAX_MESSAGE) return ws.close(1009, "too_big");
    let msg;
    try {
      msg = JSON.parse(raw);
    } catch {
      return;
    }
    const { role } = ws.deserializeAttachment();
    const other = role === "client" ? "helper" : "client";
    const room = await this.ctx.storage.get("room");
    if (!room) return;

    if (msg.t === "bye") {
      this.send(other, { t: "bye" });
      return this.destroy();
    }
    if (role === "client" && !room.accepted && room.helperToken) {
      if (msg.t === "reject") {
        this.send("helper", { t: "rejected" });
        this.live("helper")?.close(4001, "rejected");
        room.helperToken = null;
        return this.ctx.storage.put("room", room);
      }
      if (msg.t === "accept") {
        room.accepted = true;
        room.started = Date.now();
        await this.ctx.storage.put("room", room);
        const ready = { t: "ready", ...(await this.iceServers()) };
        this.send("client", ready);
        this.send("helper", ready);
        return;
      }
    }
    if (!room.accepted) return; // nothing passes between the phones before the client agrees
    if (msg.t === "usage" && Number.isFinite(msg.bytes) && msg.bytes > 0) {
      await this.env.METER.getByName("global").addUsage(Math.min(msg.bytes, 2e9));
    } else if (RELAYED.has(msg.t)) {
      this.send(other, msg);
    }
  }

  async iceServers() {
    if (!relayConfigured(this.env)) return { ice: STUN, relay: false };
    const cap = (Number(this.env.RELAY_CAP_GB) || 900) * 1e9;
    if ((await this.env.METER.getByName("global").usage()) >= cap) return { ice: STUN, relay: false, capped: true };
    try {
      const res = await fetch(
        `https://rtc.live.cloudflare.com/v1/turn/keys/${this.env.TURN_KEY_ID}/credentials/generate-ice-servers`,
        {
          method: "POST",
          headers: { Authorization: `Bearer ${this.env.TURN_KEY_API_TOKEN}`, "Content-Type": "application/json" },
          body: JSON.stringify({ ttl: TURN_TTL_S }),
        },
      );
      if (!res.ok) throw new Error(`TURN ${res.status}`);
      const { iceServers } = await res.json();
      return { ice: [iceServers].flat(), relay: true };
    } catch (e) {
      console.error("Could not get relay credentials:", e.message);
      return { ice: STUN, relay: false };
    }
  }

  async webSocketClose(ws) {
    await this.dropped(ws);
  }
  async webSocketError(ws) {
    await this.dropped(ws);
  }

  async dropped(ws) {
    const { role } = ws.deserializeAttachment();
    if (this.live(role)) return; // already replaced by a newer connection
    const room = await this.ctx.storage.get("room");
    if (!room) return;
    if (role === "helper" && !room.accepted) {
      if (room.helperToken) {
        room.helperToken = null;
        await this.ctx.storage.put("room", room);
        this.send("client", { t: "request_cancelled" });
      }
      return;
    }
    if (room.accepted) this.send(role === "client" ? "helper" : "client", { t: "peer_lost" });
    await this.ctx.storage.setAlarm(Date.now() + GRACE);
  }

  async alarm() {
    const room = await this.ctx.storage.get("room");
    if (!room) return;
    const both = this.live("client") && this.live("helper");
    if (room.accepted && both && Date.now() - room.started < MAX_SESSION) {
      return this.ctx.storage.setAlarm(Date.now() + WAIT_TTL);
    }
    const msg = { t: room.accepted ? "bye" : "expired" };
    this.send("client", msg);
    this.send("helper", msg);
    await this.destroy();
  }

  async destroy() {
    await this.ctx.storage.deleteAlarm();
    await this.ctx.storage.deleteAll();
    for (const ws of this.ctx.getWebSockets()) {
      try {
        ws.close(1000, "ended");
      } catch {
        // already closed
      }
    }
  }
}

/** Counts relay traffic per month and limits repeated attempts per address. */
export class Meter extends DurableObject {
  attempts = new Map(); // in memory only: addresses are never stored

  allow(key, limit, count) {
    const now = Date.now();
    if (this.attempts.size > 5000) this.attempts.clear();
    let e = this.attempts.get(key);
    if (!e || e.until < now) e = { n: 0, until: now + 10 * MIN };
    if (e.n >= limit) return false;
    if (count) {
      e.n++;
      this.attempts.set(key, e);
    }
    return true;
  }

  month = () => `usage:${new Date().toISOString().slice(0, 7)}`;

  async usage() {
    return (await this.ctx.storage.get(this.month())) ?? 0;
  }

  async addUsage(bytes) {
    await this.ctx.storage.put(this.month(), (await this.usage()) + bytes);
  }
}
