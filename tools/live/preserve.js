// Regression: everything that already worked must keep working after the combat/wind-charge fixes.
const L = require('./lib');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave'];

(async () => {
  const rcon = L.rcon();
  await L.sleep(400);
  await rcon.cmd('maceroulette stop');
  for (const n of NAMES) await rcon.cmd('deop ' + n);
  await rcon.cmd('op Alice');
  await L.sleep(1200);
  const mark = L.markLog();

  // ---- world generation
  const setupReply = L.clean(await rcon.cmd('maceroulette setup')).replace(/\u0000/g, '');
  await L.sleep(2500);
  const setupLog = L.logSinceMark(mark);
  L.record('/mr setup generates the lobby and the arena',
    /Setup complete/.test(setupReply) && /Built circular arena/.test(setupLog),
    setupReply.split('\n').slice(0, 2).join(' '));

  // Wait until the server is really idle before joining. A previous run of this suite (or the
  // suite before it in the battery) can still be inside its round-transition delay; joining during
  // that window made the match inherit a half-finished round, which showed up as phantom mirror /
  // display / delivery failures in whichever run happened to be unlucky.
  const stateNow = async () => {
    const m = /State: (\w+)/.exec(L.clean(await rcon.cmd('maceroulette info')));
    return m ? m[1] : 'UNKNOWN';
  };
  for (let i = 0; i < 40 && (await stateNow()) !== 'WAITING'; i++) {
    await L.sleep(500);
  }
  L.record('the server is idle (WAITING) before the match starts',
    (await stateNow()) === 'WAITING', await stateNow());

  const bots = {};
  const bars = [];
  for (const n of NAMES) bots[n] = await L.join(n);
  bots.Alice._client.on('boss_bar', (p) => bars.push(p));
  await L.sleep(900);
  for (const n of NAMES) bots[n].chat('/mr join');
  await L.sleep(800);
  L.resetChat();
  bots.Alice.chat('/mr start');
  const matchMark = L.markLog();
  const started = await L.waitChat(/MACE ROULETTE - 4 players/, 45000);
  L.record('a 4-player match still starts', !!started, started ? started[0] : 'no start');

  /** How many decorative item displays the server currently has (the flying mace). */
  const displayCount = async () => {
    const out = await rcon.cmd('execute if entity @e[type=minecraft:item_display]');
    const m = /count: (\d+)/.exec(out);
    return out.includes('Test passed') ? (m ? +m[1] : 1) : 0;
  };

  // The decorative mace only exists between the round intro and the arrival of the mace at the
  // assassin - a window of about four seconds that ends before some of the checks below finish.
  // Sampling once, after the "chosen" chat line, therefore raced the delivery and reported
  // "0 item displays" even though the display had been there the whole time. Sample continuously
  // from the match start instead and assert on what was observed during the selection.
  let displaySeen = 0;
  let samplingDisplays = true;
  const displaySampler = (async () => {
    while (samplingDisplays) {
      displaySeen = Math.max(displaySeen, await displayCount());
      await L.sleep(120);
    }
  })();
  await L.sleep(2500);

  // ---- clones mirror their owners while moving (Q = 2C - P), not just at spawn
  const cloneOf = (viewer, owner) => Object.values(bots[viewer].entities)
    .find((e) => e.username === owner && e.id !== bots[owner].entity.id);
  const mirrorOk = (viewer, owner) => {
    const p = bots[owner].entity.position;
    const c = cloneOf(viewer, owner);
    return c ? Math.hypot(c.position.x - (1 - p.x), c.position.z - (1 - p.z)) : 99;
  };
  for (const n of NAMES) {
    const p = bots[n].entity.position;
    await rcon.cmd(`tp ${n} ${(0.5 + (p.x - 0.5) * 1.15).toFixed(2)} ${p.y} ${(0.5 + (p.z - 0.5) * 1.15).toFixed(2)}`);
  }
  await L.sleep(1200);
  const errors = NAMES.map((n) => mirrorOk('Alice', n));
  L.record('clones stay mirrored while players move (Q = 2C - P)', errors.every((e) => e < 0.8),
    errors.map((e) => e.toFixed(2)).join(', '));
  L.record('every player has exactly one clone', NAMES.every((n) => !!cloneOf('Alice', n)),
    NAMES.map((n) => (cloneOf('Alice', n) ? 'ok' : 'missing')).join(','));

  // ---- boss bar reaches the clients (captured from match start)
  await L.sleep(2600);
  L.record('the boss bar is still sent to the clients', bars.length > 0, `${bars.length} boss_bar packet(s)`);

  // ---- centre mace display flies from the centre to the assassin
  const seenChosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 40000);
  await L.sleep(300);
  const delivered = await L.waitChat(/YOU HAVE THE MACE/, 30000);
  await L.sleep(500);
  samplingDisplays = false;
  await displaySampler;
  const displaysAtAttack = await displayCount();
  L.record('the decorative mace display exists while the mace travels',
    displaySeen > 0, `${displaySeen} item display(s) during the selection`);
  L.record('the decorative mace disappears once it reached the assassin',
    displaysAtAttack === 0, `${displaysAtAttack} item display(s) during the attack`);
  L.record('the mace is still delivered to the chosen player', !!delivered && !!seenChosen,
    seenChosen ? seenChosen[1] : 'none');

  // ---- /swap: once, mirror stays consistent
  //
  // The player who swaps must still be IN the round; otherwise the swap is refused (or succeeds and
  // the round is already over), and the three checks below report a mirror failure that is really
  // "this player was not in a state where a swap means anything".
  //
  // Note it is NOT enough to test "standing on the ring": this suite deliberately pushes every
  // player 15% outward to prove the clone keeps mirroring a moving owner, so by this point they are
  // all slightly outside it. Aliveness is what matters, and the server states it in the round chat.
  const assassin = seenChosen[1];
  // Only this match counts: the log still holds every earlier suite's eliminations.
  const eliminated = new Set((L.logSinceMark(matchMark).match(/\w+ was eliminated\./g) || [])
    .map((s) => s.split(' ')[0]));
  const candidates = NAMES.filter((n) => n !== assassin && !eliminated.has(n));
  const other = candidates[0];
  L.record('/swap is tested on a player who is still in the round', !!other,
    other ? `${other} (eliminated so far: ${[...eliminated].join(',') || 'nobody'})`
      : `only the assassin ${assassin} is left - the round state leaked, not a swap bug`);
  const beforeSwapPlayer = other ? { ...bots[other].entity.position } : { x: 0, z: 0 };
  const cloneBefore = other ? cloneOf(assassin, other) : null;
  const beforeSwapClone = cloneBefore ? { ...cloneBefore.position } : null;
  L.resetChat();
  if (other) bots[other].chat('/swap');
  const swapped = other ? await L.waitChat(/exchanged places with your mirror/, 8000) : null;
  await L.sleep(1500);
  const afterPlayer = other ? bots[other].entity.position : { x: 0, z: 0 };
  L.record('/swap still works', !!swapped, swapped ? swapped[0] : 'no message');
  L.record('/swap puts the player where the clone was',
    beforeSwapClone && Math.hypot(afterPlayer.x - beforeSwapClone.x, afterPlayer.z - beforeSwapClone.z) < 1.5,
    `player ${afterPlayer.x.toFixed(1)},${afterPlayer.z.toFixed(1)} vs clone ${beforeSwapClone ? beforeSwapClone.x.toFixed(1) + ',' + beforeSwapClone.z.toFixed(1) : '?'}`);
  L.record('/swap keeps the clone mirrored',
    Math.hypot(afterPlayer.x - (1 - (beforeSwapPlayer.x)), afterPlayer.z - (1 - (beforeSwapPlayer.z))) < 0.01
      ? true : mirrorOk('Alice', other) < 0.8,
    `mirror error ${mirrorOk('Alice', other).toFixed(2)}`);
  L.resetChat();
  bots[other].chat('/swap');
  const refusedSwap = await L.waitChat(/already used your swap/, 6000);
  L.record('/swap still refuses a second use', !!refusedSwap, refusedSwap ? refusedSwap[0] : 'no refusal');

  // ---- arena shrinks by exactly one block per round
  const radiusOf = async () => {
    const info = L.clean(await rcon.cmd('maceroulette info'));
    const m = /Arena radius: ([\d.]+)/.exec(info);
    return m ? +m[1] : null;
  };
  const r0 = await radiusOf();
  await L.waitChat(/Arena radius|arena is shrinking/i, 40000);
  await L.sleep(1500);
  const r1 = await radiusOf();
  L.record('the arena still shrinks by one block per round', r0 != null && r1 != null && Math.abs((r0 - r1) - 1) < 0.01,
    `${r0} -> ${r1}`);

  // ---- cleanup restores everything
  L.resetChat();
  await rcon.cmd('maceroulette stop');
  await L.sleep(2500);
  const stopLog = L.logSinceMark(mark);
  L.record('stopping the match restores the arena',
    /Restored \d+ block\(s\)/.test(stopLog),
    (stopLog.split('\n').find((l) => l.includes('Restored')) || '').trim().slice(0, 90));
  L.record('no clone entities are left behind',
    NAMES.every((n) => !cloneOf('Alice', n)), NAMES.map((n) => (cloneOf('Alice', n) ? 'left' : 'gone')).join(','));
  L.record('no decorative display is left behind', (await displayCount()) === 0);
  L.record('players are back in the lobby', NAMES.every((n) => bots[n].entity.position.y > 110),
    NAMES.map((n) => `${n}@${bots[n].entity.position.y.toFixed(0)}`).join(' '));

  // ---- the /forcestart feature from the previous release still works
  await rcon.cmd('maceroulette stop');
  await L.sleep(1500);
  for (const n of NAMES.slice(0, 2)) bots[n].chat('/mr join');
  await L.sleep(1200);
  L.resetChat();
  bots.Alice.chat('/mr fs');
  const forced = await L.waitChat(/MACE ROULETTE - 2 players/, 30000);
  L.record('/maceroulette forcestart still starts a 2-player match', !!forced, forced ? forced[0] : 'no start');
  await rcon.cmd('maceroulette stop');
  await L.sleep(1200);

  const log = L.logSinceMark(mark).split('\n');
  const bad = log.filter((l) => /SEVERE|Exception/.test(l)
    && !/yggdrasil|MinecraftClientException|SSLHandshake|EOFException/.test(l));
  L.record('no exceptions in the server log', bad.length === 0, bad.slice(0, 2).join(' | ') || 'clean');

  for (const n of NAMES) { try { bots[n].quit(); } catch (e) {} }
  rcon.close();
  setTimeout(() => process.exit(L.summary() ? 0 : 1), 700);
})().catch((e) => { console.error('FATAL', e); process.exit(2); });
