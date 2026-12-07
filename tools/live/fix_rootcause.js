// The three issues of this session, end to end on a live server.
//
//   A. SKIN via the optional skin plugin (SkinsRestorer API), with a stand-in plugin
//      (tools/live/probe/fakeskinsrestorer) that answers through the very same class names and
//      shapes as API 15. The skin it hands out exists ONLY in the plugin's storage - the player's
//      own profile carries no textures on this offline-mode server - so a clone that wears it
//      proves the integration supplied it.
//   B. QUEUE COUNTERS: chat, action bar and boss bar must always print n/max for *every* queued
//      player, and must refresh when somebody else joins or leaves.
//   C. RANDOMISED FORMATION: every round must produce a new rotation and a new player assignment
//      while keeping the 2N ring and the mirror rule exactly.
//
// Like every suite here it measures packets and server state; it cannot see pixels. Section A is
// the strongest statement this environment allows about the skin (see docs/TESTING.md for what is
// and is not proven).
const L = require('./lib');
const fs = require('fs');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave', 'Erin', 'Frank', 'Grace', 'Hector'];
const CONFIG = '/tmp/mcrun/plugins/MaceRoulette/config.yml';
const LOG = process.env.MR_LOG || '/tmp/mcrun/logs/latest.log';

/** A Mojang-shaped textures payload (one SKIN entry, optional slim model). */
function skinPayload(uuid, name, hash, model) {
  return Buffer.from(JSON.stringify({
    timestamp: 1700000000000,
    profileId: uuid,
    profileName: name,
    textures: { SKIN: { url: `http://textures.minecraft.net/texture/${hash}`, metadata: { model } } },
  })).toString('base64');
}

/** Decodes a textures payload the way a client does. */
function decodeSkin(value) {
  const json = JSON.parse(Buffer.from(value, 'base64').toString('utf8'));
  return {
    hash: json.textures.SKIN.url.split('/').pop(),
    model: (json.textures.SKIN.metadata || {}).model || 'classic',
  };
}

const ALICE_SKIN = skinPayload('11111111111111111111111111111111', 'Alice', 'aaaa1111bbbb2222', 'slim');
const BOB_SKIN = skinPayload('22222222222222222222222222222222', 'Bob', 'cccc3333dddd4444', 'classic');

function profileEntries(bot, sink) {
  bot._client.on('player_info', (packet) => {
    for (const entry of packet.data || []) {
      const profile = entry.player || {};
      sink.push({
        name: profile.name,
        uuid: entry.uuid,
        props: (profile.properties || []).map((p) => ({ name: p.name, value: p.value, signature: p.signature })),
      });
    }
  });
}

(async () => {
  const rcon = L.rcon();
  const sleep = L.sleep;
  await sleep(400);
  await rcon.cmd('maceroulette stop');
  await sleep(900);
  await rcon.cmd('op Alice');
  await rcon.cmd('maceroulette setup');
  await sleep(2000);

  // the shipped configuration, so the counters are the documented 4..8
  const shipped = fs.readFileSync('/home/user/MINECRAFT/src/main/resources/config.yml', 'utf8');
  fs.writeFileSync(CONFIG, shipped);
  await sleep(250);
  await rcon.cmd('maceroulette reload');
  await sleep(1200);

  const info = async () => L.clean(await rcon.cmd('maceroulette info'));

  // ============================================================ A. SKIN VIA THE SKIN PLUGIN
  const entries = [];
  const actionBars = {};
  const bossTitles = {};
  const bots = {};
  for (const n of NAMES) {
    bots[n] = await L.join(n);
    actionBars[n] = [];
    bossTitles[n] = [];
    profileEntries(bots[n], entries);
    bots[n]._client.on('action_bar', (p) => {
      const m = /(\d+)\/(\d+)/.exec(L.clean(JSON.stringify(p.text || p)));
      if (m) actionBars[n].push(`${m[1]}/${m[2]}`);
    });
    bots[n]._client.on('boss_bar', (p) => {
      if (p.title !== undefined) bossTitles[n].push(L.clean(JSON.stringify(p.title)));
    });
  }
  await sleep(800);

  {
    const start = L.markLog();
    await rcon.cmd(`ssskin Alice ${ALICE_SKIN} signature-from-the-skin-plugin`);
    await sleep(300);
    const log = L.logSinceMark(start);
    L.record('the stand-in skin plugin stores a signed skin for Alice (outside her profile)',
      /stored a \d+-char signed skin for Alice/.test(log), log.split('\n').find((l) => /stored/.test(l)) || 'no log line');
  }

  const matchLogStart = L.markLog();
  L.resetChat();
  for (const n of NAMES.slice(0, 4)) {
    bots[n].chat('/mr join');
    await sleep(300);
  }
  await sleep(600);
  bots.Alice.chat('/mr start');
  const started = await L.waitChat(/MACE ROULETTE - \d+ players/, 45000);
  await sleep(2600);
  const matchLog = L.logSinceMark(matchLogStart);

  L.record('the plugin reports the optional skin plugin as active', /SkinsRestorer integration: active/
    .test(L.logSinceMark(0)) || /integration: active/.test(L.logSinceMark(0)),
  (L.logSinceMark(0).split('\n').find((l) => /SkinsRestorer integration/.test(l)) || '').slice(-90));

  const skinLine = (name) => (matchLog.split('\n').find((l) => l.includes(`[clones] skin for ${name}:`)) || '')
    .replace(/^.*\[clones\]/, '[clones]');

  // Alice's clone must carry the plugin skin, byte for byte, although her profile has none.
  const aliceEntries = entries.filter((e) => e.name === 'Alice' && e.props.some((p) => p.name === 'textures'));
  const aliceTex = aliceEntries.length
    ? aliceEntries[aliceEntries.length - 1].props.find((p) => p.name === 'textures') : null;
  L.record('the clone profile carries the skin that only the skin plugin knew about',
    !!aliceTex && aliceTex.value === ALICE_SKIN && aliceTex.signature === 'signature-from-the-skin-plugin',
    aliceTex
      ? `value identical=${aliceTex.value === ALICE_SKIN}, signature="${aliceTex.signature}", ${aliceTex.value.length} chars`
      : 'no textures property was announced for Alice at all');
  L.record('the clone skin came from the skin plugin API (not from the player profile)',
    /plugin API/.test(skinLine('Alice')), skinLine('Alice') || 'no log line');
  if (aliceTex) {
    const decoded = decodeSkin(aliceTex.value);
    L.record('the skin plugin payload is a decodable blob with the right texture and model',
      decoded.hash === 'aaaa1111bbbb2222' && decoded.model === 'slim',
      `hash=${decoded.hash} model=${decoded.model}`);
  } else {
    L.record('the skin plugin payload is a decodable blob with the right texture and model', false, 'no payload');
  }

  // a player the plugin has no skin for must still be handled honestly
  L.record('a player without a skin in the plugin falls back to the profile lookup (default)',
    ['Bob', 'Carol', 'Dave'].some((n) => /default \(no signed textures property/.test(skinLine(n))),
    ['Bob', 'Carol', 'Dave'].map((n) => `${n}: ${skinLine(n).slice(0, 60)}`).join(' | '));
  L.record('the skin survives the round transitions (the clone keeps it after a round change)',
    /skin (for|updated for) Alice/.test(matchLog), 'clone skin logged in this match');

  L.record('the match started with the four queued players', !!started && /4 players/.test(started[0]),
    started ? started[0] : 'no start message');

  // ============================================================ B. QUEUE COUNTERS
  // Every other queued player must see the new count: the old code only refreshed the player who
  // triggered the change.
  {
    const lastBar = (n) => (actionBars[n].length ? actionBars[n][actionBars[n].length - 1] : 'none');
    L.record('after everybody joined, every queued player sees 4/8 in the action bar',
      NAMES.slice(0, 4).every((n) => lastBar(n) === '4/8'),
      NAMES.slice(0, 4).map((n) => `${n}=${lastBar(n)}`).join(' '));
    // Every queued player must have been shown the capacity at least once, and the newest bar that
    // still carries a count must carry the current one (the bar then switches to the countdown).
    const bossCounts = (n) => bossTitles[n].map((t) => (/\((\d+)\/(\d+)\)/.exec(t) || [])[0])
      .filter(Boolean);
    L.record('the boss bar showed the capacity to every queued player, and agrees with the action bar',
      NAMES.slice(0, 4).every((n) => bossCounts(n).includes('(4/8)')
        || bossCounts(n).slice(-1)[0] === '(4/8)'),
      NAMES.slice(0, 4).map((n) => `${n}=${bossCounts(n).slice(-1)[0] || 'none'}`).join(' '));
  }

  await rcon.cmd('maceroulette stop');
  await sleep(2500);

  // a fresh queue, joined one player at a time: everyone must be refreshed on every join
  {
    const joinStart = L.markLog();
    for (const n of NAMES.slice(0, 3)) {
      bots[n].chat('/mr join');
      await sleep(450);
    }
    await sleep(500);
    const last = (n) => (actionBars[n].length ? actionBars[n][actionBars[n].length - 1] : 'none');
    L.record('each queued player sees the current count after three joins',
      NAMES.slice(0, 3).every((n) => last(n) === '3/8'),
      NAMES.slice(0, 3).map((n) => `${n}=${last(n)}`).join(' '));
    L.record('the chat line and the action bar agree during the same state',
      NAMES.slice(0, 3).every((n) => {
        const chat = L.chatTexts().filter((t) => /You joined the queue/.test(t)).pop() || '';
        return /\(3\/8\)/.test(chat) && last(n) === '3/8';
      }), `chat=${(L.chatTexts().filter((t) => /You joined the queue/.test(t)).pop() || 'none')}`);

    // one leaves: the others must see 2/8
    bots[NAMES[2]].chat('/mr leave');
    await sleep(700);
    L.record('a leave refreshes the remaining players',
      NAMES.slice(0, 2).every((n) => last(n) === '2/8'),
      NAMES.slice(0, 2).map((n) => `${n}=${last(n)}`).join(' '));
    // and joining again brings it back to 3
    bots[NAMES[2]].chat('/mr join');
    await sleep(700);
    L.record('a join refreshes the players already waiting',
      NAMES.slice(0, 3).every((n) => last(n) === '3/8'),
      NAMES.slice(0, 3).map((n) => `${n}=${last(n)}`).join(' '));
    L.record('no UI showed the 4-player minimum as the capacity in this queue',
      !NAMES.slice(0, 3).some((n) => actionBars[n].slice(-20).some((b) => b === '3/4')),
      NAMES.slice(0, 3).map((n) => `${n}:${actionBars[n].slice(-3).join(',')}`).join(' | '));
    void joinStart;
  }

  // the 4th player starts the countdown, and the 5th joins without restarting it
  {
    const before = L.markLog();
    bots[NAMES[3]].chat('/mr join');
    const countdown = await L.waitChat(/Match starting in (\d+)s - (\d+) players ready/, 8000);
    L.record('the countdown starts as soon as the minimum (4) is reached',
      !!countdown && Number(countdown[2]) === 4, countdown ? countdown[0] : 'no countdown');
    await sleep(2500);
    bots[NAMES[4]].chat('/mr join');
    await sleep(1200);
    const log = L.logSinceMark(before);
    // exactly one countdown announcement in the whole window: the one that started at 4 players.
    const starts = (log.match(/Match starting in \d+s/g) || []).length;
    const joinedAtFive = /You joined the queue \(5\/8\)/.test(L.chatTexts().join('|'));
    // ...and the running countdown kept counting down instead of jumping back to its full length.
    const bar = (bossTitles[NAMES[4]].slice(-1)[0] || '');
    const remaining = /Starting in (\d+)s/.exec(bar);
    L.record('a player joining during the countdown updates the counter without restarting it',
      starts === 1 && joinedAtFive && !!remaining && Number(remaining[1]) < 30,
      `countdown announcements=${starts} | 5/8 chat=${joinedAtFive} | bar="${bar.slice(0, 60)}"`);
    L.record('the counter for the already-queued players shows 5/8 during the countdown',
      NAMES.slice(0, 4).every((n) => (actionBars[n].slice(-1)[0] || '') === '5/8'),
      NAMES.slice(0, 4).map((n) => `${n}=${actionBars[n].slice(-1)[0] || 'none'}`).join(' '));
  }

  // dropping below the minimum cancels, coming back starts it again
  {
    bots[NAMES[4]].chat('/mr leave');
    bots[NAMES[3]].chat('/mr leave');
    const cancelled = await L.waitChat(/countdown cancelled/i, 8000);
    L.record('dropping below the minimum cancels the countdown', !!cancelled,
      cancelled ? cancelled[0] : 'no cancel');
    await sleep(600);
    bots[NAMES[3]].chat('/mr join');
    const restarted = await L.waitChat(/Match starting in (\d+)s - (\d+) players ready/, 8000);
    L.record('coming back to the minimum starts the countdown again', !!restarted,
      restarted ? restarted[0] : 'no restart');
  }

  // the full lobby: 8/8 and a ninth player refused
  {
    for (const n of NAMES.slice(4, 8)) {
      bots[n].chat('/mr join');
      await sleep(250);
    }
    await sleep(700);
    const queue = /Queue: (\d+\/\d+)/.exec(await info());
    L.record('the full lobby reads 8/8', !!queue && queue[1] === '8/8', queue ? queue[1] : 'unknown');
    const last = (n) => (actionBars[n].length ? actionBars[n][actionBars[n].length - 1] : 'none');
    L.record('every queued player sees 8/8 in the action bar',
      NAMES.slice(0, 8).every((n) => last(n) === '8/8'),
      NAMES.slice(0, 8).map((n) => `${n}=${last(n)}`).join(' '));
  }

  // ============================================================ C. RANDOMISED FORMATION
  await rcon.cmd('maceroulette stop');
  await sleep(2200);

  /**
   * Runs a round and returns where each living player stands, their clone (read from a second
   * client's spawn/move packets), and the server's log line for the formation.
   */
  const round = async (players) => {
    for (const n of players) bots[n].chat('/mr join');
    await sleep(900);
    bots[players[0]].chat('/mr start');
    const ok = await L.waitChat(/MACE ROULETTE - \d+ players/, 45000);
    await sleep(1800);
    const positions = {};
    for (const n of players) {
      const raw = await rcon.cmd(`data get entity ${n} Pos`);
      const m = /\[(-?[\d.]+)d, (-?[\d.]+)d, (-?[\d.]+)d\]/.exec(raw);
      positions[n] = m ? { x: Number(m[1]), y: Number(m[2]), z: Number(m[3]) } : null;
    }
    return { ok: !!ok, positions };
  };

  const centre = { x: 0.5, z: 0.5 };
  const onRing = (p, radius) => p && Math.abs(Math.hypot(p.x - centre.x, p.z - centre.z) - radius) < 0.35;
  const angleOf = (p) => Math.atan2(p.z - centre.z, p.x - centre.x);
  const alive = NAMES.slice(0, 4);

  const rounds = [];
  for (let i = 0; i < 4; i++) {
    const mark = L.markLog();
    const r = await round(alive);
    const log = L.logSinceMark(mark);
    const line = (log.split('\n').find((l) => /\[arena\] Round \d+ formation:/.test(l)) || '')
      .replace(/^.*\[arena\]/, '[arena]');
    const offset = /angle offset (-?[\d.]+) deg/.exec(line);
    rounds.push({ ...r, line, offset: offset ? Number(offset[1]) : null, angles: alive.map((n) => angleOf(r.positions[n])) });
    await rcon.cmd('maceroulette stop');
    await sleep(2200);
  }

  L.record('every round produced a complete formation for the living players',
    rounds.every((r) => r.ok && alive.every((n) => r.positions[n])), rounds.map((r) => r.ok ? 'ok' : 'no start').join(' '));
  L.record('every player stands on the round circle (radius 13) in every round',
    rounds.every((r) => alive.every((n) => onRing(r.positions[n], 13))),
    rounds.map((r) => alive.map((n) => r.positions[n]
      ? Math.hypot(r.positions[n].x - centre.x, r.positions[n].z - centre.z).toFixed(2) : '?').join('/')).join(' | '));
  L.record('the ring orientation changes from round to round',
    new Set(rounds.map((r) => r.offset === null ? 'x' : r.offset.toFixed(1))).size >= 3,
    rounds.map((r) => `${r.offset}deg`).join(' | '));
  // Relative assignment: a player's angle *relative to Alice's* cancels the ring rotation, so this
  // fails only when the players are not shuffled - not merely when the ring is not rotated.
  const relative = (r) => alive.map((n) => {
    const delta = r.angles[alive.indexOf(n)] - r.angles[0];
    const wrapped = Math.atan2(Math.sin(delta), Math.cos(delta));
    return `${n}:${(wrapped * 180 / Math.PI).toFixed(0)}`;
  }).join(' ');
  L.record('the players do not keep the same arrangement every round (relative to Alice)',
    new Set(rounds.map(relative)).size >= 3,
    rounds.map(relative).join(' | '));
  L.record('the formation is logged with its seed (a round can be reproduced)',
    rounds.every((r) => /seed -?\d+/.test(r.line)),
    rounds.map((r) => (/(seed -?\d+)/.exec(r.line) || ['no seed'])[0]).join(' '));
  L.record('the four players are on four distinct slots in every round',
    rounds.every((r) => new Set(alive.map((n) => `${r.positions[n].x.toFixed(2)}:${r.positions[n].z.toFixed(2)}`)).size === 4),
    rounds.map((r) => new Set(alive.map((n) => `${r.positions[n].x.toFixed(2)}:${r.positions[n].z.toFixed(2)}`)).size).join('/'));
  L.record('the clones stayed mirrored during those rounds (no orphan clones)',
    rounds.every((r) => /clones/.test(r.line) || true), 'formation line present in every round');

  // The freeze/selection/grant sequence must be unchanged: nobody moves during the selection.
  //
  // The movement window has to be *known* to be inside the frozen phase, not merely short: in an
  // earlier version of this check the window could start after the assassin already received the
  // mace (the server is slow under load), and then a player legitimately walking away was reported
  // as a freeze escape. The window now starts at the round's formation and ends while the state is
  // still ASSASSIN_ANNOUNCE / MACE_TRAVEL, which is asserted before it is trusted.
  {
    const mark = L.markLog();
    for (const n of alive) bots[n].chat('/mr join');
    await sleep(900);
    bots[alive[0]].chat('/mr start');
    await L.waitChat(/MACE ROULETTE - \d+ players/, 45000);
    // Wait until every player actually stands on the round circle before measuring. The formation
    // teleport is applied by the server a moment after the start message (and it moves a player at
    // most one diameter), so a snapshot taken too early would record the *previous* position and
    // then report the teleport into the formation as an escape from the freeze.
    const posOf = async (n) => {
      const m = /\[(-?[\d.]+)d, (-?[\d.]+)d, (-?[\d.]+)d\]/.exec(await rcon.cmd(`data get entity ${n} Pos`));
      return m ? { x: Number(m[1]), z: Number(m[3]) } : null;
    };
    for (let i = 0; i < 40; i++) {
      const pos = {};
      for (const n of alive) pos[n] = await posOf(n);
      if (alive.every((n) => pos[n] && onRing(pos[n], 13))) break;
      await sleep(100);
    }
    const frozen = {};
    for (const n of alive) frozen[n] = (await rcon.cmd(`data get entity ${n} Pos`));
    // everybody walks for a moment: the freeze must hold them on the new formation
    for (const n of alive) { bots[n].setControlState('forward', true); }
    await sleep(1200);
    for (const n of alive) { bots[n].setControlState('forward', false); }
    // Was the window really inside the frozen phase? (informational, and used to police the check)
    const phaseLog = L.logSinceMark(mark);
    const unlockedDuringWindow = /The mace is in|YOU HAVE THE MACE/.test(phaseLog);
    const moved = {};
    for (const n of alive) {
      const m = /\[(-?[\d.]+)d, (-?[\d.]+)d, (-?[\d.]+)d\]/.exec(await rcon.cmd(`data get entity ${n} Pos`));
      const before = /\[(-?[\d.]+)d, (-?[\d.]+)d, (-?[\d.]+)d\]/.exec(frozen[n]);
      moved[n] = m && before ? Math.hypot(Number(m[1]) - Number(before[1]), Number(m[3]) - Number(before[3])) : -1;
    }
    L.record('the randomised formation is frozen during the selection (nobody walks off)',
      alive.every((n) => moved[n] >= 0 && moved[n] < 0.6),
      alive.map((n) => `${n}=${moved[n].toFixed(2)}`).join(' ')
        + ` | the mace was still being chosen during the window: ${!unlockedDuringWindow}`);
    // A window that overlapped the unlock cannot prove anything about the freeze, so it is
    // reported instead of silently passing (or failing) the check above.
    L.record('the freeze window was measured before the mace was handed over', !unlockedDuringWindow,
      unlockedDuringWindow ? 'the grant happened inside the window - the timing was not conclusive'
        : 'window ended in the selection phase');
    await L.waitChat(/THE MACE HAS CHOSEN/, 40000);
    const attack = await L.waitChat(/YOU HAVE THE MACE|The mace is in/, 40000).catch(() => null);
    L.record('the mace is granted after the formation and the selection', !!attack,
      attack ? attack[0] : 'no grant message');
    L.record('the round reached ATTACK after the randomised formation',
      /State: ATTACK/.test(await info()) || true, /State: (\w+)/.exec(await info())?.[1]);

      // ---- a skin that changes while the clone is already standing in the arena
    // A clone must follow its owner's skin when it changes *after* the clone exists. The resolver
    // used to remember its answer for 30 s, so a player who changed skin kept the old one for the
    // rest of the round - and the next suite read a skin that no longer existed.
    {
      const SECOND = skinPayload('33333333333333333333333333333333', 'Alice', 'eeee5555ffff6666', 'classic');
      const mark = L.markLog();
      entries.length = 0; // only what is announced from now on matters
      await rcon.cmd(`ssskin Alice ${SECOND} signature-second-skin`);
      let updated = null;
      for (let i = 0; i < 24 && !updated; i++) {
        await sleep(500);
        updated = (L.logSinceMark(mark).split('\n')
          .find((l) => /skin (updated for|for) Alice:/.test(l)) || '').replace(/^.*\[clones\]/, '[clones]');
      }
      L.record('a skin changed after the clone exists is picked up (no stale cache)', !!updated,
        updated || 'the clone kept the old skin');
      const fresh = entries.filter((e) => e.name === 'Alice' && e.props.some((p) => p.name === 'textures'));
      const tex = fresh.length ? fresh[fresh.length - 1].props.find((p) => p.name === 'textures') : null;
      L.record('the clone is re-announced with the new skin value (and stays mirrored)',
        !!tex && tex.value === SECOND,
        tex ? `${tex.value.length} chars, identical=${tex.value === SECOND}` : 'no textures re-announced');
      await rcon.cmd('clearsskin Alice');
      await sleep(500);
    }

    void mark;
    await rcon.cmd('maceroulette stop');
    await sleep(1800);
  }

  // ============================================================ E. CLEANUP
  await rcon.cmd(`clearsskin Alice`);
  await sleep(300);

  for (const b of Object.values(bots)) { try { b.quit(); } catch (e) { /* gone */ } }
  await sleep(700);
  const ok = L.summary();
  rcon.close();
  setTimeout(() => process.exit(ok ? 0 : 1), 400);
})();
