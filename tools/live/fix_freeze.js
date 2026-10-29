// Round-start freeze: from the formation until the mace is handed over, and the exact release.
//
// The state machine is read from the plugin itself (`maceroulette info` prints State), positions come
// from the server (RCON `data get entity ... Pos`), so nothing here depends on client-side
// interpolation. The check that matters is the synchronisation point:
//   frozen for as long as the state is ROUND_INTRO / ASSASSIN_ANNOUNCE / MACE_TRAVEL,
//   able to move the moment the state is ATTACK (which only happens after the items are granted).
const L = require('./lib');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave'];
const FROZEN_STATES = ['ROUND_INTRO', 'ASSASSIN_ANNOUNCE', 'MACE_TRAVEL'];

(async () => {
  const rcon = L.rcon();
  const sleep = L.sleep;
  await sleep(400);
  await rcon.cmd('maceroulette stop');
  await rcon.cmd('op Alice');
  await sleep(800);
  await rcon.cmd('maceroulette setup');
  await sleep(1600);

  const info = async () => L.clean(await rcon.cmd('maceroulette info'));
  const state = async () => {
    const m = /State: (\w+)/.exec(await info());
    return m ? m[1] : 'UNKNOWN';
  };
  const alive = async () => {
    const m = /Alive: (\d+)/.exec(await info());
    return m ? Number(m[1]) : -1;
  };
  async function pos(name) {
    const raw = (await rcon.cmd(`data get entity ${name} Pos`)).replace(/\u0000/g, '');
    const m = /\[([-\d.]+)d, ([-\d.]+)d, ([-\d.]+)d\]/.exec(raw);
    return m ? { x: Number(m[1]), y: Number(m[2]), z: Number(m[3]) } : null;
  }
  const distance = (a, b) => (a && b ? Math.hypot(a.x - b.x, a.y - b.y, a.z - b.z) : 99);
  async function waitState(wanted, timeout = 25000) {
    const start = Date.now();
    while (Date.now() - start < timeout) {
      const now = await state();
      if (Array.isArray(wanted) ? wanted.includes(now) : now === wanted) return now;
      await sleep(70);
    }
    return null;
  }

  const bots = {};
  for (const n of NAMES) bots[n] = await L.join(n);
  await sleep(900);
  let assassin = null;
  const connected = new Set(NAMES);

  /** Drives the bots for `ms` with the given controls and returns the largest displacement. */
  async function tryMove(names, controls, ms) {
    const before = {};
    for (const n of names) before[n] = await pos(n);
    for (const n of names) for (const c of controls) bots[n].setControlState(c, true);
    const observed = new Set();
    const deadline = Date.now() + ms;
    while (Date.now() < deadline) {
      observed.add(await state());
      await sleep(150);
    }
    for (const n of names) for (const c of controls) bots[n].setControlState(c, false);
    await sleep(250);
    let worst = 0;
    const perPlayer = {};
    for (const n of names) {
      const after = await pos(n);
      const d = distance(before[n], after);
      perPlayer[n] = Number(d.toFixed(2));
      worst = Math.max(worst, d);
    }
    return { worst, perPlayer, states: [...observed] };
  }

  // ============================================================ A. THE FREEZE ITSELF
  {
    for (const n of NAMES) bots[n].chat('/mr join');
    await sleep(900);
    bots.Alice.chat('/mr start');
    const started = await L.waitChat(/MACE ROULETTE - \d+ players/, 45000);
    L.record('a 4-player match starts', !!started, started ? started[0] : 'no start');
    const intro = await waitState(FROZEN_STATES, 8000);
    L.record('the round starts in a frozen state', intro !== null, `state=${intro}`);

    const walk = await tryMove(NAMES, ['forward'], 900);
    L.record('a frozen player cannot walk', walk.worst < 0.08,
      `max displacement ${walk.worst.toFixed(2)} (states seen: ${walk.states.join(',')})`);

    const sprint = await tryMove(NAMES, ['forward', 'sprint'], 800);
    L.record('a frozen player cannot sprint',
      sprint.worst < 0.08, `max displacement ${sprint.worst.toFixed(2)}`);

    const jump = await tryMove(NAMES, ['jump'], 800);
    L.record('a frozen player cannot jump', jump.worst < 0.08,
      `max displacement ${jump.worst.toFixed(2)}`);

    // knockback: a wind charge detonating on the frozen players must not shift them
    {
      const before = {};
      for (const n of NAMES) before[n] = await pos(n);
      const p = before.Alice;
      await rcon.cmd(`summon minecraft:wind_charge ${p.x} ${(p.y + 2.2).toFixed(2)} ${p.z} `
        + '{Motion:[0.0d,-0.7d,0.0d]}');
      await sleep(1100);
      let worst = 0;
      for (const n of NAMES) worst = Math.max(worst, distance(before[n], await pos(n)));
      const now = await state();
      L.record('knockback cannot shift a frozen player', worst < 0.15,
        `max displacement ${worst.toFixed(2)} after a wind charge burst (state=${now})`);
    }

    // formation is untouched by all of the above
    {
      const points = [];
      const radii = [];
      for (const n of NAMES) {
        const p = await pos(n);
        points.push(`${p.x.toFixed(2)}:${p.z.toFixed(2)}`);
        radii.push(Math.hypot(p.x - 0.5, p.z - 0.5));
      }
      const spread = Math.max(...radii) - Math.min(...radii);
      L.record('the formation is unchanged by the movement attempts',
        new Set(points).size === NAMES.length && spread < 0.05,
        `${new Set(points).size}/${NAMES.length} distinct, radius ${Math.min(...radii).toFixed(2)}`
        + `..${Math.max(...radii).toFixed(2)}`);
    }

    // ---------------------------------------------------------- the release
    const stillFrozen = await state();
    L.record('still frozen just before the grant', FROZEN_STATES.includes(stillFrozen),
      `state=${stillFrozen}`);
    const attack = await waitState('ATTACK', 20000);
    L.record('the round reaches ATTACK (items granted)', attack === 'ATTACK', `state=${attack}`);

    // the assassin must actually hold exactly one mace and one wind charge
    const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 5000);
    assassin = chosen ? chosen[1] : null;
    // The grant and the state change happen in the same tick, but the client still has to receive
    // the two slot updates: poll for a moment instead of sampling a single instant (this raced once
    // and reported four players holding only their swap item while the round was already in ATTACK).
    const readInventories = () => Object.values(bots).map((b) => ({
      name: b.username,
      items: b.inventory.items().map((i) => `${i.name || i.type}x${i.count}`),
    }));
    let inventories = readInventories();
    for (let i = 0; i < 20 && !inventories.some((inv) => inv.items.some((x) => /mace/.test(x))); i++) {
      await sleep(150);
      inventories = readInventories();
    }
    const holder = inventories.find((i) => i.items.some((x) => /mace/.test(x)));
    L.record('exactly one mace and one wind charge exist, on one player',
      !!holder && holder.items.filter((x) => /mace/.test(x)).length === 1
        && holder.items.filter((x) => /wind_charge/.test(x)).length === 1
        && inventories.filter((i) => i.items.some((x) => /mace/.test(x))).length === 1,
      inventories.map((i) => `${i.name}:[${i.items.join(',')}]`).join(' '));

    // release must be immediate: no wait, no extra tick-wise delay
    const released = await tryMove(NAMES, ['forward'], 700);
    L.record('movement is unlocked exactly when the mace is granted', released.worst > 0.4,
      `max displacement ${released.worst.toFixed(2)} (per player ${JSON.stringify(released.perPlayer)})`);
    L.record('the release happens in the ATTACK state, never before it',
      released.states.every((s) => s === 'ATTACK'), `states seen: ${released.states.join(',')}`);
  }

  // ============================================================ B. NEXT ROUND + DISCONNECT
  {
    // resolve the current round with a real smash so a new round starts
    const victim = NAMES.find((n) => n !== assassin);
    await L.smash(rcon, bots[assassin], bots[victim]);
    const eliminated = await L.waitChat(new RegExp(`${victim} was eliminated`), 12000);
    L.record('the round resolves with a real smash (regression)', !!eliminated,
      eliminated ? eliminated[0] : 'no elimination');

    const survivors = NAMES.filter((n) => n !== victim);
    // right after the round the survivors must be able to move (nobody stays frozen between rounds)
    const between = await tryMove(survivors, ['forward'], 500);
    L.record('no player stays frozen while the round is resolving', between.worst > 0.25,
      `max displacement ${between.worst.toFixed(2)} (states ${between.states.join(',')})`);

    const intro = await waitState('ROUND_INTRO', 20000);
    L.record('the next round starts frozen again', intro === 'ROUND_INTRO', `state=${intro}`);
    const frozenAgain = await tryMove(survivors, ['forward'], 600);
    L.record('the smaller round re-freezes the survivors', frozenAgain.worst < 0.08,
      `max displacement ${frozenAgain.worst.toFixed(2)} (${survivors.length} players)`);

    // a disconnect in the middle of the freeze must not freeze anybody else
    const quitter = survivors.find((n) => n !== assassin) || survivors[0];
    bots[quitter].quit();
    connected.delete(quitter);
    await sleep(1100);
    const aliveNow = await alive();
    L.record('a disconnect during the freeze removes the player from the round',
      aliveNow === survivors.length - 1, `alive=${aliveNow} after ${quitter} left`);

    const attack = await waitState('ATTACK', 20000);
    L.record('the round still reaches ATTACK after the disconnect', attack === 'ATTACK',
      `state=${attack}`);
    const remain = survivors.filter((n) => n !== quitter);
    const afterQuit = await tryMove(remain, ['forward'], 700);
    L.record('the remaining players are not left frozen by the disconnect',
      afterQuit.worst > 0.4, `max displacement ${afterQuit.worst.toFixed(2)} `
        + `(per player ${JSON.stringify(afterQuit.perPlayer)})`);

    // the disconnected player's clone must be gone
    const watcher = bots[remain[0]];
    const ghost = Object.values(watcher.entities)
      .filter((e) => e.id >= 2000000 && e.username === quitter);
    L.record('the disconnected player\'s clone is removed', ghost.length === 0,
      `${ghost.length} clone entities left for ${quitter}`);
  }

  // ============================================================ C. TIME-OUT NEVER FREEZES
  {
    // fresh match: the attack timer must resolve the round without leaving anybody stuck
    await rcon.cmd('maceroulette stop');
    await sleep(2600);
    // Re-join whoever the disconnect test removed - which player quits depends on the random
    // assassin, so this must never assume it was Carol (that mistake made the timeout section run
    // with three players, where no match can start at all).
    for (const n of NAMES) {
      if (!connected.has(n)) {
        bots[n] = await L.join(n);
        connected.add(n);
        await sleep(400);
      }
    }
    await sleep(600);
    for (const n of NAMES) bots[n].chat('/mr join');
    await sleep(900);
    bots.Alice.chat('/mr start');
    const started = await L.waitChat(/MACE ROULETTE - \d+ players/, 45000);
    L.record('a fresh match starts for the timeout test', !!started, started ? started[0] : 'no start');
    const attack = await waitState('ATTACK', 30000);
    L.record('the fresh round reaches ATTACK', attack === 'ATTACK', `state=${attack}`);

    const wasAttacking = await state();
    const left = await waitState(['ROUND_RESOLVING', 'SHRINKING', 'ROUND_INTRO',
      'MATCH_DECIDED', 'WAITING'], 45000);
    L.record('the attack timer ends the round on its own',
      wasAttacking === 'ATTACK' && left !== null && left !== 'ATTACK',
      `was ${wasAttacking}, now ${left}`);
    const aliveNames = [...connected];
    const movable = await tryMove(aliveNames, ['forward'], 700);
    L.record('the attack timeout leaves nobody frozen', movable.worst > 0.4,
      `max displacement ${movable.worst.toFixed(2)} `
        + `(per player ${JSON.stringify(movable.perPlayer)})`);
  }

  await rcon.cmd('maceroulette stop');
  await sleep(2200);
  for (const b of Object.values(bots)) { try { b.quit(); } catch (e) { /* already gone */ } }
  await sleep(600);

  const ok = L.summary();
  rcon.close();
  setTimeout(() => process.exit(ok ? 0 : 1), 400);
})();
