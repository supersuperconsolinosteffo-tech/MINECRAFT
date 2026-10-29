// Spawn geometry: one alternating player/clone ring of 2N slots, and a re-formation at every round.
//
// For N living players the ring has 2N positions. Players hold the N consecutive slots 0..N-1 and
// their clones - which are always at Q = 2C - P - hold the opposite N slots, so no real player ever
// stands where a clone should be. The suite reads the *server-side* positions (RCON `data get
// entity ... Pos`) and the clones from the raw entity stream of a second client.
const L = require('./lib');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave', 'Erin', 'Frank', 'Grace', 'Hector'];
const CENTER = { x: 0.5, z: 0.5 };

(async () => {
  const rcon = L.rcon();
  const sleep = L.sleep;
  await sleep(400);
  await rcon.cmd('maceroulette stop');
  await rcon.cmd('op Alice');
  await sleep(900);
  await rcon.cmd('maceroulette setup');
  await sleep(1800);

  const num = (s) => Number(s);

  async function pos(name) {
    const raw = (await rcon.cmd(`data get entity ${name} Pos`)).replace(/\u0000/g, '');
    const m = /\[([-\d.]+)d, ([-\d.]+)d, ([-\d.]+)d\]/.exec(raw);
    return m ? { x: num(m[1]), y: num(m[2]), z: num(m[3]) } : null;
  }

  /** Clones the given client currently renders, mapped owner-name -> position. */
  function clonesOf(viewer) {
    const out = {};
    for (const e of Object.values(viewer.entities)) {
      if (e.id < 2000000) continue;
      if (!out[e.username]) out[e.username] = e.position;
    }
    return out;
  }

  const key = (p) => `${p.x.toFixed(2)}:${p.z.toFixed(2)}`;
  const radiusOf = (p) => Math.hypot(p.x - CENTER.x, p.z - CENTER.z);

  /**
   * Verifies the full formation for the given living players.
   * @returns {{players: object, clones: object, unique: number, noOverlap: boolean,
   *            opposite: boolean, onRing: boolean, alternating: boolean}}
   */
  async function formation(living, viewer, arenaRadius) {
    const players = {};
    for (const n of living) players[n] = await pos(n);
    await sleep(350); // let the clone packets settle after the re-formation
    const clones = clonesOf(viewer);
    const clonePositions = living.map((n) => clones[n]).filter(Boolean);
    const all = [...living.map((n) => key(players[n])), ...clonePositions.map(key)];
    let noOverlap = true;
    let opposite = true;
    // "On one ring" means: every player at the *same* radius, inside the platform (the spawn ring is
    // inset from the arena edge, so it is <= the arena radius), and every clone on that same circle.
    const playerRadii = living.map((n) => radiusOf(players[n]));
    const ringRadius = playerRadii.reduce((a, b) => a + b, 0) / Math.max(1, playerRadii.length);
    let onRing = ringRadius > 1.0 && ringRadius <= arenaRadius + 0.01;
    for (const n of living) {
      const p = players[n];
      const c = clones[n];
      if (Math.abs(radiusOf(p) - ringRadius) > 0.05) onRing = false;
      if (!c) { opposite = false; continue; }
      // Q = 2C - P
      const ex = 2 * CENTER.x - p.x;
      const ez = 2 * CENTER.z - p.z;
      if (Math.hypot(c.x - ex, c.z - ez) > 0.35) opposite = false;
      if (Math.abs(radiusOf(c) - ringRadius) > 0.35) onRing = false;
      // A player must never stand within 1.5 blocks of any clone (they are 5+ blocks apart on the ring).
      for (const other of living) {
        if (other === n) continue;
        if (Math.hypot(players[other].x - c.x, players[other].z - c.z) < 1.5) noOverlap = false;
      }
    }
    return {
      players, clones, noOverlap, opposite, onRing, ringRadius,
      unique: new Set(all).size,
      expected: 2 * living.length,
    };
  }

  async function startMatch(count) {
    const bots = {};
    for (let i = 0; i < count; i++) bots[NAMES[i]] = await L.join(NAMES[i]);
    await sleep(900);
    for (let i = 0; i < count; i++) bots[NAMES[i]].chat('/mr join');
    await sleep(900);
    bots.Alice.chat('/mr start');
    const started = await L.waitChat(/MACE ROULETTE - \d+ players/, 45000);
    return { bots, started };
  }

  async function stopAll(bots) {
    await rcon.cmd('maceroulette stop');
    await sleep(2200);
    for (const b of Object.values(bots)) b.quit();
    await sleep(700);
  }

  const radiusText = async () => {
    const info = (await rcon.cmd('maceroulette info')).replace(/\u0000/g, '');
    return Number((/Arena radius:.*?([\d.]+)/.exec(info) || [])[1] || 0);
  };

  // ============================================== 4 players
  {
    const { bots, started } = await startMatch(4);
    const living = NAMES.slice(0, 4);
    L.record('a 4-player match starts', !!started, started ? started[0] : 'no start');
    const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 40000);
    await L.waitChat(/YOU HAVE THE MACE/, 30000);
    await sleep(600);
    const radius = await radiusText();
    const f = await formation(living, bots.Alice, radius);
    L.record('4 players + 4 clones occupy 8 distinct ring positions',
      f.unique === f.expected, `${f.unique}/${f.expected} distinct`);
    L.record('4 players: every clone is exactly opposite its owner',
      f.opposite, living.map((n) => `${n}:${f.clones[n] ? 'ok' : 'missing'}`).join(' '));
    L.record('4 players: every player and clone sits on one ring inside the arena (arena r = '
      + radius + ')', f.onRing, `spawn ring r=${f.ringRadius.toFixed(2)}`);
    L.record('4 players: no player stands on any clone position', f.noOverlap, '');

    // --- the ring is re-formed at the start of the NEXT round (after a real smash)
    const assassin = chosen[1];
    const victim = living.find((n) => n !== assassin);
    // scatter everybody first: the formation must not depend on where the round ended
    for (let i = 0; i < living.length; i++) {
      const a = (i + 1) * 0.7;
      await rcon.cmd(`tp ${living[i]} ${(CENTER.x + 3 * Math.cos(a)).toFixed(2)} 101.5 ${(CENTER.z + 3 * Math.sin(a)).toFixed(2)}`);
    }
    await L.smash(rcon, bots[assassin], bots[victim]);
    const eliminated = await L.waitChat(new RegExp(`${victim} was eliminated by the`), 9000);
    L.record('the scatter/smash round still eliminates (regression)', !!eliminated,
      eliminated ? eliminated[0] : 'no elimination');
    const next = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 60000);
    await L.waitChat(/YOU HAVE THE MACE/, 30000);
    await sleep(700);
    const survivors = living.filter((n) => n !== victim);
    const radius2 = await radiusText();
    const f2 = await formation(survivors, bots.Alice, radius2);
    L.record('round 2 starts after the elimination', !!next, next ? next[1] : 'no next round');
    L.record('3 living players: the ring is re-formed with 6 slots (not left scattered)',
      f2.unique === f2.expected, `${f2.unique}/${f2.expected} distinct`);
    L.record('3 living players: clones are still exactly opposite their owners', f2.opposite, '');
    L.record('3 living players: still no player on a clone position', f2.noOverlap, '');
    L.record('3 living players: everyone was pulled back onto the new ring', f2.onRing,
      `spawn ring r=${f2.ringRadius.toFixed(2)} (arena r=${radius2})`);

    await stopAll(bots);
  }

  // ============================================== 6 and 8 players
  for (const count of [6, 8]) {
    const { bots, started } = await startMatch(count);
    const living = NAMES.slice(0, count);
    L.record(`a ${count}-player match starts`, !!started, started ? started[0] : 'no start');
    await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 40000);
    await L.waitChat(/YOU HAVE THE MACE/, 30000);
    await sleep(700);
    const radius = await radiusText();
    const f = await formation(living, bots.Alice, radius);
    L.record(`${count} players + ${count} clones occupy ${2 * count} distinct ring positions`,
      f.unique === f.expected, `${f.unique}/${f.expected} distinct`);
    L.record(`${count} players: every clone is exactly opposite its owner`, f.opposite, '');
    L.record(`${count} players: no player stands on any clone position`, f.noOverlap, '');
    L.record(`${count} players: whole formation lies on one ring`, f.onRing,
      `spawn ring r=${f.ringRadius.toFixed(2)} (arena r=${radius})`);
    // nearest player/clone pair distance: must never be small enough to look overlapping
    let minGap = 99;
    for (const a of living) {
      for (const b of living) {
        if (!f.clones[b]) continue;
        minGap = Math.min(minGap, Math.hypot(f.players[a].x - f.clones[b].x,
          f.players[a].z - f.clones[b].z));
      }
    }
    L.record(`${count} players: the closest player/clone pair is ${minGap.toFixed(2)} blocks apart`,
      minGap > 2.0, '');
    await stopAll(bots);
  }

  const ok = L.summary();
  rcon.close();
  setTimeout(() => process.exit(ok ? 0 : 1), 400);
})();
