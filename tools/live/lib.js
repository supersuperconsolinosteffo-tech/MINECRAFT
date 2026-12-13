// Shared helpers: RCON client, bot factory, chat log with a monotonic cursor, server-log reader.
const mineflayer = require('mineflayer');
const net = require('net');
const fs = require('fs');

// Connection settings can be overridden from the environment:
//   MR_HOST, MR_PORT, MR_RCON_PORT, MR_RCON_PASS, MR_LOG
const HOST = process.env.MR_HOST || '127.0.0.1';
const PORT = Number(process.env.MR_PORT || 25565);
const RCON_PORT = Number(process.env.MR_RCON_PORT || 25575);
const RCON_PASS = process.env.MR_RCON_PASS || 'testrcon';
const LOG = process.env.MR_LOG || '/tmp/mcrun/logs/latest.log';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const clean = (s) => s.replace(/§./g, '').replace(/\u0000/g, '');

function rcon() {
  let id = 0; const pending = new Map(); let buf = Buffer.alloc(0); let ready = false;
  let authId = null;
  let resolveAuth; let rejectAuth;
  const authenticated = new Promise((resolve, reject) => {
    resolveAuth = resolve;
    rejectAuth = reject;
  });
  const sock = net.createConnection({ host: HOST, port: RCON_PORT });
  sock.on('connect', () => { authId = send(3, RCON_PASS); });
  sock.on('error', (error) => { if (!ready) rejectAuth(error); });
  sock.on('data', (chunk) => {
    buf = Buffer.concat([buf, chunk]);
    while (buf.length >= 4) {
      const len = buf.readInt32LE(0);
      if (buf.length < 4 + len) break;
      const body = buf.subarray(8, 4 + len - 2).toString('utf8');
      const rid = buf.readInt32LE(4);
      buf = buf.subarray(4 + len);
      if (!ready) {
        if (rid === -1) {
          rejectAuth(new Error(`RCON authentication failed: ${body}`));
        } else if (rid === authId) {
          ready = true;
          resolveAuth();
        }
        continue;
      }
      const cb = pending.get(rid); pending.delete(rid); if (cb) cb(body);
    }
  });
  function send(type, text) {
    id += 1;
    const b = Buffer.from(text, 'utf8');
    const p = Buffer.alloc(8 + b.length + 2);
    p.writeInt32LE(id, 0); p.writeInt32LE(type, 4); b.copy(p, 8);
    const h = Buffer.alloc(4); h.writeInt32LE(p.length, 0);
    sock.write(Buffer.concat([h, p]));
    return id;
  }
  return {
    cmd: async (c) => {
      await authenticated;
      return new Promise((res) => {
        const r = send(2, c); pending.set(r, res);
        setTimeout(() => { if (pending.has(r)) { pending.delete(r); res('<timeout>'); } }, 8000);
      });
    },
    close: () => sock.end(),
  };
}

// one shared append-only chat log + a cursor so successive waits never re-match old lines
const chat = [];
let cursor = 0;
function attach(bot, name) {
  bot.on('message', (m) => chat.push({ name, text: clean(m.toString()) }));
  bot.on('error', () => {});
  return bot;
}
async function join(name) {
  const bot = attach(mineflayer.createBot({
    host: HOST, port: PORT, username: name, auth: 'offline', version: '1.21.1',
  }), name);
  // Never wait forever: a refused join (server full, whitelist, kick) must surface as an error in
  // the suite instead of hanging it, which also made a misconfigured server look like a slow test.
  await new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error(`${name}: no spawn within 30s (join refused?)`)), 30000);
    bot.once('spawn', () => { clearTimeout(timer); resolve(); });
    bot.once('kicked', (reason) => {
      clearTimeout(timer);
      reject(new Error(`${name}: kicked during join: ${JSON.stringify(reason)}`));
    });
  });
  await sleep(200);
  return bot;
}
/** Waits for a chat line matching `re` that arrived after the last successful wait. */
async function waitChat(re, timeout = 30000) {
  const start = Date.now();
  while (Date.now() - start < timeout) {
    for (let i = cursor; i < chat.length; i++) {
      const hit = re.exec(chat[i].text);
      if (hit) { cursor = i + 1; return hit; }
    }
    await sleep(120);
  }
  return null;
}

/**
 * Turns a bot and waits until the server has actually been told about the rotation.
 *
 * `<bot>.lookAt(point, true)` looks tempting but is a trap: mineflayer updates its local yaw/pitch
 * and sets the "already sent" marker to the *new* values, so the physics tick that transmits
 * rotations sees no change and never sends a packet. A human client would turn, the server would
 * still see the old rotation, and any server-side ray-cast (swing at a clone, wind charge aim) is
 * evaluated against a direction the client never had. Passing `false` uses the normal rotation path
 * and the returned promise resolves once the rotation is on the wire.
 */
async function lookAt(bot, point) {
  await bot.lookAt(point, false);
}


/**
 * Drops a bot onto a target and swings while it falls, until the round resolves.
 *
 * A mace smash needs the attacker to be *within reach* (about 3 blocks) **and** to have fallen more
 * than 1.5 blocks, and that window is short: waiting a fixed time from outside means the bot often
 * lands first, which turns the swing into a harmless flat hit (fall distance back to 0). Flat hits
 * cost nothing and do not spend the round's single attempt, so swinging a few times during the drop
 * is both safe and deterministic.
 *
 * The look-down is sent while the bot is still on the ground (`lookAt` waits for the packet), so the
 * server has the right pitch for the whole fall.
 */
async function smash(rcon, bot, target, options = {}) {
  const height = options.height || 7;
  const swings = options.swings || 8;
  const gap = options.gap || 90;
  await lookAt(bot, target.entity.position.offset(0, 1.0, 0));
  const p = target.entity.position;
  await rcon.cmd(`tp ${bot.username} ${p.x} ${p.y + height} ${p.z}`);
  for (let i = 0; i < swings; i++) {
    await sleep(gap);
    bot.attack(target.entity);
  }
}

function resetChat() { cursor = chat.length; }
function chatTexts() { return chat.map((c) => c.text); }

// server log reader with its own cursor
let logOffset = 0;
function readLog() {
  try {
    const fd = fs.openSync(LOG, 'r');
    const size = fs.fstatSync(fd).size;
    if (size <= logOffset) { fs.closeSync(fd); return ''; }
    const buf = Buffer.alloc(size - logOffset);
    fs.readSync(fd, buf, 0, buf.length, logOffset);
    fs.closeSync(fd);
    logOffset = size;
    return buf.toString('utf8');
  } catch (e) { return ''; }
}
/** Non-consuming log mark: logSinceMark(mark) returns everything logged after it. */
function markLog() {
  try { return fs.fstatSync(fs.openSync(LOG, 'r')).size; } catch (e) { return 0; }
}
function logSinceMark(mark) {
  try {
    const fd = fs.openSync(LOG, 'r');
    const size = fs.fstatSync(fd).size;
    if (size <= mark) { fs.closeSync(fd); return ''; }
    const buf = Buffer.alloc(size - mark);
    fs.readSync(fd, buf, 0, buf.length, mark);
    fs.closeSync(fd);
    return buf.toString('utf8');
  } catch (e) { return ''; }
}
function probeLines(since = 0) {
  return readLog().split('\n').filter((l) => l.includes('[probe]'));
}

/** The plugin's own console/log lines, e.g. arena build/restore. */
function logLines(filter) {
  return readLog().split('\n').filter((l) => (filter ? l.includes(filter) : true));
}

const results = [];
function record(name, ok, detail) {
  results.push({ name, ok, detail });
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? '  — ' + detail : ''}`);
  if (!ok) {
    const commandSafe = (value) => String(value || '').replace(/%/g, '%25')
      .replace(/\r/g, '%0D').replace(/\n/g, '%0A');
    console.log(`::error title=Live Paper acceptance failed::${commandSafe(name)} — ${commandSafe(detail)}`);
  }
}
function summary() {
  const passed = results.filter((r) => r.ok).length;
  console.log(`\n passed: ${passed}   failed: ${results.length - passed}`);
  return passed === results.length;
}

module.exports = {
  HOST, PORT, sleep, clean, rcon, join, waitChat, resetChat, chatTexts,
  readLog, probeLines, logLines, markLog, logSinceMark, record, summary, results, lookAt, smash,
};
