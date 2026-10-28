// Polish pass: (A) clones mirror crouching, (B) the swap ability is an item, not a command.
//
// Crouch is verified at the protocol level: a *second* client inspects the clone entity's entity
// metadata. Vanilla renders the crouch from exactly those two entries (shared flags bit 0x02 and
// Pose.CROUCHING = 5), so this proves the client receives the state - it is not a human eyeballing
// the screen.
const L = require('./lib');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave'];
const SWAP_MATERIAL = 'echo_shard';

(async () => {
  const rcon = L.rcon();
  await L.sleep(400);
  await rcon.cmd('maceroulette stop');
  await rcon.cmd('op Alice');
  await L.sleep(800);
  await rcon.cmd('maceroulette setup');
  await L.sleep(1600);

  const bots = {};
  for (const n of NAMES) bots[n] = await L.join(n);
  await L.sleep(900);
  for (const n of NAMES) bots[n].chat('/mr join');
  await L.sleep(800);
  bots.Alice.chat('/mr start');
  const started = await L.waitChat(/MACE ROULETTE - 4 players/, 45000);
  L.record('a match starts', !!started);
  const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 40000);
  const assassin = chosen[1];
  await L.waitChat(/YOU HAVE THE MACE/, 30000);
  await L.sleep(600);

  // ---------------------------------------------------------------- helpers
  // A client can still hold an older clone entity for the same name, so pick the candidate that
  // sits closest to the mathematical mirror Q = 2C - P (arena centre is 0.5, ·, 0.5 on this server).
  const cloneIdOf = (name) => {
    const real = bots[name].entity;
    if (!real) return null;
    const ex = 1.0 - real.position.x;
    const ez = 1.0 - real.position.z;
    let best = null;
    let bestErr = Infinity;
    for (const bot of Object.values(bots)) {
      for (const e of Object.values(bot.entities)) {
        if (e.id < 2000000 || e.username !== name) continue;
        const err = Math.hypot(e.position.x - ex, e.position.z - ez);
        if (err < bestErr) { best = e.id; bestErr = err; }
      }
    }
    return best;
  };
  // A clone is observed by somebody else (clients do not render their own clone twice).
  const viewerOf = (name) => Object.values(bots).find(
    (b) => b.username !== name && Object.values(b.entities).some((e) => e.id >= 2000000 && e.username === name));
  const cloneState = (name) => {
    const viewer = viewerOf(name);
    const wanted = cloneIdOf(name);
    const e = viewer && wanted != null
      ? Object.values(viewer.entities).find((x) => x.id === wanted) : null;
    if (!e) return null;
    const meta = e.metadata || [];
    const flags = meta[0];
    return {
      flags: flags === null || flags === undefined ? null : flags,
      sneakBit: flags === null || flags === undefined ? null : (flags & 0x02) !== 0,
      pose: meta[6],
      position: e.position,
    };
  };
  const sleep = L.sleep;

  // ================================================================ A. CROUCH
  const owner = NAMES.find((n) => n !== assassin) || NAMES[0];
  const cloneId = cloneIdOf(owner);
  L.record('the clone of a living player is visible to the other clients', !!cloneId,
    `${owner} -> clone entity ${cloneId}`);

  const before = cloneState(owner);
  L.record('a standing player has a standing clone', !!before && before.sneakBit === false,
    before ? `flags=${before.flags} pose=${before.pose} sneak=${before.sneakBit}` : 'no clone');

  bots[owner].setControlState('sneak', true);
  await sleep(500);
  const crouched = cloneState(owner);
  L.record('the clone crouches when its player crouches',
    !!crouched && crouched.sneakBit === true && crouched.pose === 5,
    crouched ? `flags=${crouched.flags} pose=${crouched.pose} sneak=${crouched.sneakBit}` : 'no clone');

  bots[owner].setControlState('sneak', false);
  await sleep(500);
  const stood = cloneState(owner);
  L.record('the clone stands up when its player stands up',
    !!stood && stood.sneakBit === false && stood.pose === 0,
    stood ? `flags=${stood.flags} pose=${stood.pose} sneak=${stood.sneakBit}` : 'no clone');

  // Rapid toggling: 10 transitions, 120 ms apart, ending standing, then ending crouched.
  let allMatched = true;
  let detail = '';
  for (let i = 0; i < 10; i++) {
    const sneak = i % 2 === 0;
    bots[owner].setControlState('sneak', sneak);
    await sleep(120);
    const snapshot = cloneState(owner);
    const ok = !!snapshot && snapshot.sneakBit === sneak;
    if (!ok) {
      allMatched = false;
      detail = `toggle ${i} expected sneak=${sneak} got ${JSON.stringify(snapshot)}`;
    }
  }
  L.record('the clone keeps up with rapid crouch toggling', allMatched, detail || '10/10 toggles matched');
  bots[owner].setControlState('sneak', true);
  await sleep(400);
  const finalCrouch = cloneState(owner);
  L.record('the clone ends crouched after an odd number of toggles',
    !!finalCrouch && finalCrouch.sneakBit === true && finalCrouch.pose === 5,
    finalCrouch ? `flags=${finalCrouch.flags} pose=${finalCrouch.pose}` : 'no clone');

  // Crouching is visual only: the clone must stay exactly at Q = 2C - P.
  const playerPos = bots[owner].entity.position;
  const mirror = cloneState(owner).position;
  const centre = 0.5;
  const expected = { x: 2 * centre - playerPos.x, z: 2 * centre - playerPos.z };
  const err = Math.hypot(mirror.x - expected.x, mirror.z - expected.z);
  L.record('a crouching clone is still mirrored (Q = 2C - P)', err < 0.5, `error ${err.toFixed(2)}`);

  // The rendered clone must stay on the mirror while its owner actually walks: relative move
  // packets carry a delta, and if the reference position is not advanced the client accumulates
  // every delta and the clone drifts away (measured live: 21 blocks off after a 4-block walk).
  bots[owner].setControlState('forward', true);
  await sleep(1200);
  bots[owner].setControlState('forward', false);
  await sleep(300);
  const walked = cloneState(owner);
  const walkedPos = bots[owner].entity.position;
  const walkedErr = walked
    ? Math.hypot(walked.position.x - (2 * centre - walkedPos.x),
      walked.position.z - (2 * centre - walkedPos.z)) : 99;
  L.record('a clone keeps mirroring while its player walks', walkedErr < 0.15,
    `walked to ${walkedPos.x.toFixed(2)},${walkedPos.z.toFixed(2)} — clone error ${walkedErr.toFixed(2)}`);

  // No cross-talk: nobody else's clone may be crouching.
  const others = NAMES.filter((n) => n !== owner).map((n) => ({ n, s: cloneState(n) })).filter((o) => o.s);
  const crossTalk = others.filter((o) => o.s.sneakBit === true);
  L.record('only the crouching player\'s clone is crouching', crossTalk.length === 0,
    `${others.length} other clone(s) checked, ${crossTalk.length} wrong`);

  bots[owner].setControlState('sneak', false);
  await sleep(300);

  // ================================================================ B. SWAP ITEM
  const held = (bot) => bot.inventory.items().filter((i) => i.name === SWAP_MATERIAL);
  const slotOf = (bot) => bot.inventory.slots.findIndex((s) => s && s.name === SWAP_MATERIAL);
  const living = NAMES.filter((n) => bots[n].game.gameMode === 'survival');

  const items = living.map((n) => ({ n, count: held(bots[n]).length }));
  L.record('every living player carries exactly one swap item',
    items.every((i) => i.count === 1), items.map((i) => `${i.n}:${i.count}`).join(' '));

  const sampleItem = held(bots[living[0]])[0];
  const itemName = sampleItem ? JSON.stringify(sampleItem.customName || sampleItem.displayName || sampleItem.components || {}) : '';
  L.record('the swap item has the configured material', !!sampleItem && sampleItem.name === SWAP_MATERIAL,
    `${living[0]} holds ${sampleItem ? sampleItem.name : 'nothing'} — name/lore payload: ${itemName.slice(0, 160)}`);
  L.record('the swap item sits in its dedicated hotbar slot',
    slotOf(bots[living[0]]) === 36 + 8, `slot index ${slotOf(bots[living[0]])} (hotbar slot 8)`);

  // Use it exactly like a player would: select slot 8 and right-click.
  const swapper = living.find((n) => n !== assassin) || living[0];
  const beforePos = bots[swapper].entity.position.clone();
  const beforeMirror = { x: 2 * centre - beforePos.x, z: 2 * centre - beforePos.z };
  bots[swapper].setQuickBarSlot(8);
  await sleep(300);
  const chatMark = L.chatTexts().length;
  bots[swapper].activateItem();
  await sleep(1200);
  const afterPos = bots[swapper].entity.position.clone();
  const movedToMirror = Math.hypot(afterPos.x - beforeMirror.x, afterPos.z - beforeMirror.z) < 1.5;
  L.record('right-clicking the swap item swaps the player with the clone', movedToMirror,
    `${beforePos.x.toFixed(1)},${beforePos.z.toFixed(1)} -> ${afterPos.x.toFixed(1)},${afterPos.z.toFixed(1)} (mirror was ${beforeMirror.x.toFixed(1)},${beforeMirror.z.toFixed(1)})`);
  const swapChat = L.chatTexts().slice(chatMark).map((t) => t.replace(/§./g, ''));
  L.record('the swap is confirmed to the player', swapChat.some((t) => /swap/i.test(t)),
    swapChat.find((t) => /swap/i.test(t)) || 'no swap message');

  L.record('the swap item is consumed by the swap',
    held(bots[swapper]).length === 0, `${held(bots[swapper]).length} left`);

  // The ability itself must be gone: no item, and the command must be refused too.
  const mark2 = L.chatTexts().length;
  bots[swapper].activateItem();
  await sleep(800);
  const afterSecond = bots[swapper].entity.position.clone();
  L.record('a second right-click does nothing (and there is nothing to click)',
    Math.hypot(afterSecond.x - afterPos.x, afterSecond.z - afterPos.z) < 0.6,
    `moved ${Math.hypot(afterSecond.x - afterPos.x, afterSecond.z - afterPos.z).toFixed(2)} blocks`);
  bots[swapper].chat('/swap');
  await sleep(1200);
  const cmdChat = L.chatTexts().slice(mark2).map((t) => t.replace(/§./g, ''));
  const refused = cmdChat.some((t) => /already/i.test(t));
  const thirdPos = bots[swapper].entity.position.clone();
  L.record('/swap obeys the same one-use-per-match limit', refused && Math.hypot(thirdPos.x - afterPos.x, thirdPos.z - afterPos.z) < 0.6,
    (cmdChat.find((t) => /swap|already/i.test(t)) || 'no reply') + ` moved=${Math.hypot(thirdPos.x - afterPos.x, thirdPos.z - afterPos.z).toFixed(2)}`);

  // Dropping it must be refused (no item on the floor, no re-pickup, no duplication).
  const dropper = living.find((n) => n !== swapper && n !== assassin) || living[living.length - 1];
  const mark3 = L.chatTexts().length;
  const dropItem = held(bots[dropper])[0];
  if (dropItem) {
    bots[dropper].tossStack(dropItem);
    await sleep(900);
    const stillThere = held(bots[dropper]).length === 1;
    const dropChat = L.chatTexts().slice(mark3).map((t) => t.replace(/§./g, ''));
    L.record('the swap item cannot be dropped', stillThere,
      `${held(bots[dropper]).length} kept — "${dropChat.find((t) => /drop/i.test(t)) || 'no message'}"`);
  } else {
    L.record('the swap item cannot be dropped', false, 'no swap item to drop');
  }

  // ================================================================ C. CLEANUP
  // Eliminate a player who still holds the item (real mace smash, the only legal elimination).
  const victim = living.find((n) => n !== assassin && n !== swapper);
  if (victim) {
    await L.smash(rcon, bots[assassin], bots[victim]);
    const killed = await L.waitChat(new RegExp(`${victim} was eliminated by the`), 9000);
    L.record('the smash still eliminates (regression)', !!killed, killed ? killed[0] : 'no elimination');
    await sleep(1200);
    L.record('an eliminated player loses the swap item',
      held(bots[victim]).length === 0 && bots[victim].game.gameMode === 'spectator',
      `${held(bots[victim]).length} item(s), mode=${bots[victim].game.gameMode}`);
  }

  // ============================================ D. ROUND TRANSITION, NEW CLONES
  // Clone entities are reused across rounds (the server keeps one clone per player), so the
  // interesting question is whether a crouch survives the round change correctly.
  const survivors = NAMES.filter((n) => bots[n].game.gameMode === 'survival' && n !== victim);
  for (const n of survivors) bots[n].setControlState('sneak', true);
  const nextRound = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 60000);
  L.record('the next round starts after the elimination', !!nextRound,
    nextRound ? `round 2 assassin ${nextRound[1]}` : 'no next round');
  if (nextRound) {
    await L.waitChat(/YOU HAVE THE MACE/, 30000);
    await sleep(900);
    const crouched2 = survivors.map((n) => ({ n, s: cloneState(n) })).filter((o) => o.s);
    L.record('clones still mirror a crouch that started before the round change',
      crouched2.length > 0 && crouched2.every((o) => o.s.sneakBit === true && o.s.pose === 5),
      crouched2.map((o) => `${o.n}:flags=${o.n && o.s.flags},pose=${o.s.pose}`).join(' '));
    const sameId = cloneIdOf(survivors[0]) === cloneId;
    L.record('the clone entity is carried across rounds (informational)', true,
      `clone id ${sameId ? 'unchanged' : 'rebuilt'}: ${cloneId} -> ${cloneIdOf(survivors[0])}`);
    for (const n of survivors) bots[n].setControlState('sneak', false);
    await sleep(600);
    const stood2 = survivors.map((n) => ({ n, s: cloneState(n) })).filter((o) => o.s);
    L.record('standing back up still clears the pose in the new round',
      stood2.every((o) => o.s.sneakBit === false && o.s.pose === 0),
      stood2.map((o) => `${o.n}:flags=${o.s.flags},pose=${o.s.pose}`).join(' '));
  }

  await rcon.cmd('maceroulette stop');
  await sleep(2500);
  const leftover = NAMES.map((n) => held(bots[n]).length).reduce((a, b) => a + b, 0);
  L.record('no swap item survives the match', leftover === 0, `${leftover} left in ${NAMES.length} inventories`);
  const inLobby = NAMES.every((n) => Math.abs(bots[n].entity.position.y - 120) < 3);
  L.record('everybody is back in the lobby', inLobby,
    NAMES.map((n) => `${n}@${bots[n].entity.position.y.toFixed(0)}`).join(' '));

  for (const n of NAMES) bots[n].quit();
  await sleep(600);
  const ok = L.summary();
  rcon.close();
  setTimeout(() => process.exit(ok ? 0 : 1), 400);
})();
