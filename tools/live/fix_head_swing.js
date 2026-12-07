// BUG 1 + BUG 2: the clone's head follows the owner's look direction, and the clone's arm swings
// when the owner swings - purely visually, with no gameplay effect whatsoever.
//
// Conventions (this bit is easy to get wrong, and getting it wrong makes a correct mirror look
// broken):
//   * RCON `data get entity <name> Rotation` returns the *notchian* yaw/pitch the server stores.
//   * The client library reports yaw in radians as (180 - notchian) and pitch as (-notchian).
//   * The clone faces the mirror direction, i.e. notchian(yaw) + 180, so in client degrees the
//     expected head yaw is  (-serverYaw) mod 360  and the expected pitch is -serverPitch.
//
// The reference is the server-side rotation, not the client's local value: mineflayer snaps its
// local yaw/pitch instantly but transmits the rotation over several ticks, so comparing against the
// local value measures the client's smoothing instead of the plugin.
//
// Measurements are taken from an independent second client:
//   * head -> ClientboundRotateHeadPacket, decoded into entity.headYaw
//   * swing -> ClientboundAnimatePacket(action 0), decoded into the `entitySwingArm` event
const L = require('./lib');
const { Vec3 } = require('vec3');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave'];
const DEG = 180 / Math.PI;

(async () => {
  const rcon = L.rcon();
  const sleep = L.sleep;
  await sleep(400);
  await rcon.cmd('maceroulette stop');
  await rcon.cmd('op Alice');
  await sleep(800);
  await rcon.cmd('maceroulette setup');
  await sleep(1600);

  const logMark = L.markLog();
  const bots = {};
  for (const n of NAMES) bots[n] = await L.join(n);
  await sleep(900);

  // ------------------------------------------------------------------ helpers
  const toDeg = (rad) => (((rad * DEG) % 360) + 360) % 360;
  const signedDeg = (rad) => { const d = toDeg(rad); return d > 180 ? d - 360 : d; };
  /** Smallest absolute difference between two headings, in degrees. */
  const angleErr = (a, b) => Math.abs((((a - b) % 360) + 540) % 360 - 180);

  /** ClientboundRotateHeadPacket hits per entity id (the world is full of mobs that also rotate). */
  const headHits = [];
  /** ClientboundAnimatePacket(action 0) hits per entity id. */
  const swingHits = [];
  let viewer = null;
  let measured = null;
  let assassin = null;

  const headsFor = (id) => headHits.filter((h) => h.id === id).length;
  const resetHeads = () => { headHits.length = 0; };
  const swingsFor = (id) => swingHits.filter((x) => x === id).length;
  const resetSwings = () => { swingHits.length = 0; };

  // A later match can pick a different viewer (the assassin is random, and the viewer is never the
  // measured player). The old client stays connected, so leaving its listeners attached would count
  // every broadcast packet twice - that is exactly how this suite once reported 10/5 swings for five
  // swings. One viewer at a time, with a fresh counter.
  let attachedViewer = null;
  const onHeadPacket = (p) => headHits.push({ id: p.entityId, yaw: p.headYaw });
  const onSwingPacket = (e) => swingHits.push(e.id);
  function attachViewer() {
    if (attachedViewer === viewer) {
      return;
    }
    if (attachedViewer) {
      attachedViewer._client.removeListener('entity_head_rotation', onHeadPacket);
      attachedViewer.removeListener('entitySwingArm', onSwingPacket);
    }
    headHits.length = 0;
    swingHits.length = 0;
    attachedViewer = viewer;
    viewer._client.on('entity_head_rotation', onHeadPacket);
    viewer.on('entitySwingArm', onSwingPacket);
  }

  /** The clone entity of `measured`, as seen by the other client. */
  function cloneOf() {
    const real = bots[measured].entity;
    if (!real) return null;
    const ex = 1.0 - real.position.x;
    const ez = 1.0 - real.position.z;
    let best = null;
    let bestErr = Infinity;
    for (const e of Object.values(viewer.entities)) {
      if (e.id < 2000000 || e.username !== measured) continue;
      const err = Math.hypot(e.position.x - ex, e.position.z - ez);
      if (err < bestErr) { best = e; bestErr = err; }
    }
    return best;
  }

  /** The server-side (notchian) rotation of the measured player - the clone's input. */
  async function serverRotation() {
    const raw = L.clean(await rcon.cmd(`data get entity ${measured} Rotation`));
    const m = /\[([-\d.]+)f, ([-\d.]+)f\]/.exec(raw);
    return m ? { yaw: Number(m[1]), pitch: Number(m[2]), raw } : { yaw: null, raw };
  }

  /**
   * Polls until the transmitted rotation stops moving (the client ramps it over several ticks).
   * Gives up early when RCON stops answering instead of blocking for the whole timeout.
   */
  async function settledRotation(timeout = 2600) {
    let previous = null;
    let stable = 0;
    let unreadable = 0;
    const start = Date.now();
    while (Date.now() - start < timeout) {
      const rotation = await serverRotation();
      if (rotation.yaw === null) {
        unreadable += 1;
        if (unreadable >= 2) return previous;
        await sleep(80);
        continue;
      }
      unreadable = 0;
      if (previous && Math.abs(rotation.yaw - previous.yaw) < 0.5
          && Math.abs(rotation.pitch - previous.pitch) < 0.5) {
        stable += 1;
        if (stable >= 2) return rotation;
      } else {
        stable = 0;
      }
      previous = rotation;
      await sleep(80);
    }
    return previous;
  }

  /**
   * Waits until the clone itself stops changing, i.e. every packet the plugin was going to send has
   * arrived. Used as the settling signal when the RCON reference is unavailable.
   */
  async function cloneSettled(timeout = 1800) {
    let previous = null;
    let stable = 0;
    const start = Date.now();
    while (Date.now() - start < timeout) {
      const s = cloneOf();
      if (s) {
        const value = `${toDeg(s.headYaw).toFixed(1)}:${signedDeg(s.pitch).toFixed(1)}`;
        if (value === previous) {
          stable += 1;
          if (stable >= 2) return s;
        } else {
          stable = 0;
        }
        previous = value;
      }
      await sleep(120);
    }
    return cloneOf();
  }

  async function lookAndMeasure(dx, dy, dz) {
    const bot = bots[measured];
    const p = bot.entity.position;
    await L.lookAt(bot, new Vec3(p.x + dx, p.y + dy, p.z + dz));
    const rotation = await settledRotation(2200);
    const s = await cloneSettled();
    if (!s) return { ok: false, detail: 'clone not found' };
    // Preferred reference: the authoritative server rotation. Fallback: the client's own target,
    // converted into the same terms (the clone is the mirror, so its client-space head yaw is the
    // owner's client yaw minus 180 and its client-space pitch equals the owner's pitch).
    const hasServer = rotation && rotation.yaw !== null;
    const expectedYaw = hasServer ? ((-rotation.yaw) % 360 + 360) % 360
      : ((toDeg(bot.entity.yaw) - 180) % 360 + 360) % 360;
    const expectedPitch = hasServer ? -rotation.pitch : signedDeg(bot.entity.pitch);
    const headErr = angleErr(toDeg(s.headYaw), expectedYaw);
    const pitchErr = Math.abs(signedDeg(s.pitch) - expectedPitch);
    return {
      ok: true, headErr, pitchErr, rotation, state: s, hasServer,
      detail: (hasServer
        ? `server yaw ${rotation.yaw}° pitch ${rotation.pitch}°`
        : `client target yaw ${toDeg(bot.entity.yaw).toFixed(1)}° (server rotation unreadable)`)
        + ` -> expected head ${expectedYaw.toFixed(1)}°/${expectedPitch.toFixed(1)}° / clone head `
        + `${toDeg(s.headYaw).toFixed(1)}° pitch ${signedDeg(s.pitch).toFixed(1)}° (Δyaw `
        + `${headErr.toFixed(1)}°, Δpitch ${pitchErr.toFixed(1)}°)`,
    };
  }

  /** Joins everybody, starts a match and waits until the assassin holds the mace (ATTACK). */
  async function startMatch() {
    for (const n of NAMES) bots[n].chat('/mr join');
    await sleep(900);
    bots.Alice.chat('/mr start');
    const started = await L.waitChat(/MACE ROULETTE - \d+ players/, 45000);
    const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 40000);
    assassin = chosen ? chosen[1] : null;
    measured = NAMES.find((n) => n !== assassin) || NAMES[0];
    const viewerName = NAMES.find((n) => n !== measured);
    if (viewer === null || viewer.username !== viewerName) {
      viewer = bots[viewerName];
      attachViewer();
    }
    return started;
  }

  // ============================================================ A. FIRST ROUND
  {
    const started = await startMatch();
    L.record('a 4-player match starts', !!started, started ? started[0] : 'no start');

    // During the freeze the players cannot walk, but turning the head is allowed and must mirror.
    const east = await lookAndMeasure(12, 0, 0);
    L.record('frozen player: the clone head turns with the owner',
      east.ok && Math.abs(signedDeg(east.state.pitch)) < 60 && east.headErr <= 4,
      east.detail || '');
    const upFrozen = await lookAndMeasure(0, 12, 0);
    L.record('frozen player: the clone head looks up with the owner',
      upFrozen.ok && signedDeg(upFrozen.state.pitch) >= 60 && upFrozen.headErr <= 4
        && upFrozen.pitchErr <= 6, upFrozen.detail || '');

    // BUG 2 during the setup/freeze phase.
    {
      const clone = cloneOf();
      const id = clone ? clone.id : -1;
      const before = swingsFor(id);
      for (let i = 0; i < 3; i++) { bots[measured].swingArm('right'); await sleep(150); }
      await sleep(350);
      L.record('frozen player: the clone swings during the setup phase',
        swingsFor(id) - before === 3,
        `${swingsFor(id) - before}/3 swing packets on clone ${id}`);
    }

    await L.waitChat(/YOU HAVE THE MACE/, 30000);
    await sleep(600);
    L.record('the clone of the measured player is visible', !!cloneOf(),
      cloneOf() ? `entity ${cloneOf().id}` : 'missing');

    const left = await lookAndMeasure(12, 0, 0);
    L.record('the clone head turns left with the owner', left.ok && left.headErr <= 4,
      left.detail || '');
    const right = await lookAndMeasure(-12, 0, 0);
    L.record('the clone head turns right with the owner', right.ok && right.headErr <= 4,
      right.detail || '');
    const up = await lookAndMeasure(0, 12, 0);
    L.record('the clone head looks up with the owner',
      up.ok && signedDeg(up.state.pitch) >= 60 && up.headErr <= 4 && up.pitchErr <= 6,
      up.detail || '');
    const down = await lookAndMeasure(0, -8, 0);
    L.record('the clone head looks down with the owner',
      down.ok && signedDeg(down.state.pitch) <= -60 && down.headErr <= 4 && down.pitchErr <= 6,
      down.detail || '');

    // rapid changes
    {
      const clone = cloneOf();
      const id = clone ? clone.id : -1;
      resetHeads();
      const t0 = Date.now();
      const n = 6;
      for (let i = 0; i < n; i++) {
        const a = (i / n) * Math.PI * 2;
        const p = bots[measured].entity.position;
        await L.lookAt(bots[measured], new Vec3(p.x + 10 * Math.cos(a), p.y,
          p.z + 10 * Math.sin(a)));
        await sleep(110);
      }
      const rotation = await settledRotation();
      const s = await cloneSettled();
      const elapsed = Date.now() - t0;
      const bot = bots[measured];
      const expected = rotation && rotation.yaw !== null
        ? ((-rotation.yaw) % 360 + 360) % 360
        : ((toDeg(bot.entity.yaw) - 180) % 360 + 360) % 360;
      const err = angleErr(toDeg(s.headYaw), expected);
      const sent = headsFor(id);
      // the clone tick runs every tick (20/s), so one packet per 50 ms is the absolute ceiling
      const ceiling = Math.ceil(elapsed / 50) + 4;
      L.record(`${n} rapid head turns: the clone ends on the owner's direction`, err <= 5,
        `Δ ${err.toFixed(1)}°`);
      L.record(`${n} rapid head turns: never more than one packet per tick (no spam)`,
        sent >= 1 && sent <= ceiling, `${sent} head packets in ${elapsed} ms (ceiling ${ceiling})`);
    }

    // no spam while nothing changes
    {
      const clone = cloneOf();
      const id = clone ? clone.id : -1;
      resetHeads();
      await sleep(1400);
      L.record('a still owner sends no head packets (no jitter, no spam)', headsFor(id) === 0,
        `${headsFor(id)} head packets in 1.4 s idle (clone ${id}); ${headHits.length} packets for`
        + ' other entities in the same window');
    }

    await rcon.cmd('maceroulette stop');
    await sleep(2500);
  }

  // ============================================================ B. SECOND ROUND
  // A fresh round for the tests that need motion, so the 30 s attack window cannot expire midway.
  {
    const started = await startMatch();
    L.record('a second round starts for the movement tests', !!started,
      started ? started[0] : 'no start');
    await L.waitChat(/YOU HAVE THE MACE/, 30000);
    await sleep(600);

    // while moving: walk while looking at a fixed point, then measure once the rotation settled
    {
      const bot = bots[measured];
      const target = bot.entity.position.offset(6, 0, 6);
      await L.lookAt(bot, target);
      bot.setControlState('forward', true);
      const rotation = await settledRotation(1600);
      const s = await cloneSettled(600);
      bot.setControlState('forward', false);
      const expected = rotation && rotation.yaw !== null
        ? ((-rotation.yaw) % 360 + 360) % 360
        : ((toDeg(bot.entity.yaw) - 180) % 360 + 360) % 360;
      const err = angleErr(toDeg(s.headYaw), expected);
      const real = bot.entity.position;
      const posErr = Math.hypot(s.position.x - (1.0 - real.x), s.position.z - (1.0 - real.z));
      L.record('while moving: the clone head still follows the owner', err <= 6,
        `Δ ${err.toFixed(1)}° (server yaw ${rotation.yaw}°)`);
      L.record('while moving: the clone is still the mirror image (Q = 2C - P)', posErr <= 0.5,
        `position error ${posErr.toFixed(2)} blocks`);
      await sleep(300);
    }

    // while crouching
    {
      const bot = bots[measured];
      bot.setControlState('sneak', true);
      await sleep(300);
      const crouch = await lookAndMeasure(9, 0, 9);
      const s1 = cloneOf();
      L.record('while crouching: the clone head follows the owner',
        crouch.ok && crouch.headErr <= 4, crouch.detail || '');
      L.record('while crouching: the clone is still crouching',
        s1 && (s1.metadata[0] & 0x02) !== 0 && s1.metadata[6] === 5,
        s1 ? `flags=${s1.metadata[0]} pose=${s1.metadata[6]}` : 'no clone');
      bot.setControlState('sneak', false);
      await sleep(300);
    }

    // repeated rotations, alternating direction each time
    {
      let allOk = true;
      let worst = 0;
      for (let i = 0; i < 8; i++) {
        const a = (i % 2 === 0 ? 1 : -1) * (i + 1) * 0.6;
        const p = bots[measured].entity.position;
        await L.lookAt(bots[measured], new Vec3(p.x + 10 * Math.cos(a),
          p.y + (i % 2 === 0 ? 2 : -2), p.z + 10 * Math.sin(a)));
        await sleep(140);
        const rotation = await serverRotation();
        const s = cloneOf();
        if (rotation.yaw === null || !s) { continue; }
        // the client may still be transmitting the previous step, so only the final value is exact
        const yawErr = angleErr(toDeg(s.headYaw), ((-rotation.yaw) % 360 + 360) % 360);
        worst = Math.max(worst, yawErr);
        if (yawErr > 25) allOk = false;
      }
      const rotation = await settledRotation();
      const s = await cloneSettled();
      const bot = bots[measured];
      const hasServer = rotation && rotation.yaw !== null;
      const expectedYaw = hasServer ? ((-rotation.yaw) % 360 + 360) % 360
        : ((toDeg(bot.entity.yaw) - 180) % 360 + 360) % 360;
      const finalYaw = angleErr(toDeg(s.headYaw), expectedYaw);
      const finalPitch = Math.abs(signedDeg(s.pitch)
        - (hasServer ? -rotation.pitch : signedDeg(bot.entity.pitch)));
      L.record('8 repeated rotations in alternating directions all land on the mirror',
        allOk && finalYaw <= 5 && finalPitch <= 6,
        `final Δyaw ${finalYaw.toFixed(1)}°, Δpitch ${finalPitch.toFixed(1)}° (worst transient `
        + `${worst.toFixed(1)}°)`);
    }

    // ======================================================== C. BUG 2 - ARM SWING
    {
      const clone = cloneOf();
      const id = clone.id;
      const bot = bots[measured];
      // How many players are still alive at the start of this round: a match that has already had an
      // elimination continues with fewer players, so the "nobody was hurt" check must compare
      // against the count it started with instead of assuming four.
      const aliveBefore = Number((/Alive: (\d+)/.exec(L.clean(await rcon.cmd('maceroulette info')))
        || [])[1]);
      // The swing tests are about the *animation*, not about hitting anything. But the server also
      // treats an arm swing by the assassin as an attack attempt: if a mirrored clone happens to be
      // in the swing ray and no real player is in front of it, MatchListener.onSwing() resolves the
      // round as a clone hit and the assassin is eliminated - which made this suite flaky
      // ("nobody is hurt" failing with full health on everyone). Point the assassin at empty sky so
      // no body box is in reach, and the swings stay purely visual, which is what is being tested.
      await L.lookAt(bot, new Vec3(bot.entity.position.x, bot.entity.position.y + 40,
        bot.entity.position.z));
      await sleep(300);
      resetSwings();
      for (let i = 0; i < 5; i++) { bot.swingArm('right'); await sleep(130); }
      await sleep(350);
      L.record('the clone reproduces the owner arm swing (5 swings)',
        swingsFor(id) === 5, `${swingsFor(id)}/5 packets on clone ${id}`);

      resetSwings();
      for (let i = 0; i < 10; i++) { bot.swingArm('right'); await sleep(60); }
      await sleep(400);
      L.record('rapid swings are all mirrored (10 swings, 60 ms apart)',
        swingsFor(id) === 10, `${swingsFor(id)}/10 packets`);

      resetSwings();
      bot.setControlState('forward', true);
      for (let i = 0; i < 4; i++) { bot.swingArm('right'); await sleep(150); }
      bot.setControlState('forward', false);
      await sleep(400);
      L.record('swings while moving are mirrored', swingsFor(id) === 4,
        `${swingsFor(id)}/4 packets`);

      resetSwings();
      bot.setControlState('sneak', true);
      await sleep(250);
      for (let i = 0; i < 3; i++) { bot.swingArm('right'); await sleep(120); }
      await sleep(350);
      bot.setControlState('sneak', false);
      L.record('swings while crouching are mirrored', swingsFor(id) === 3,
        `${swingsFor(id)}/3 packets`);

      // purely visual: no damage, no elimination, no state change, no attempt spent
      const alive = L.clean(await rcon.cmd('maceroulette info'));
      const aliveCount = Number((/Alive: (\d+)/.exec(alive) || [])[1]);
      const stateNow = (/State: (\w+)/.exec(alive) || [])[1];
      const healthOk = Object.values(bots).every((b) => b.health === 20 || b.health === undefined);
      L.record('swing mirroring is purely visual: nobody is hurt by it',
        healthOk && aliveCount === aliveBefore, `alive=${aliveBefore}->${aliveCount} state=${stateNow} healths=`
          + Object.values(bots).map((b) => b.health).join('/'));
      L.record('swing mirroring does not end or advance the round', stateNow === 'ATTACK',
        `state=${stateNow}`);

      // a real smash still works afterwards - the swings spent no attempt and broke no rule
      const victim = NAMES.find((n) => n !== assassin && n !== measured)
        || NAMES.find((n) => n !== assassin);
      await L.smash(rcon, bots[assassin], bots[victim]);
      const eliminated = await L.waitChat(new RegExp(`${victim} was eliminated by the`), 9000);
      L.record('a real mace smash still eliminates after all those mirrored swings', !!eliminated,
        eliminated ? eliminated[0] : 'no elimination');
    }

    await rcon.cmd('maceroulette stop');
    await sleep(2500);
  }

  // ============================================================ D. SERVER SIDE ERRORS
  {
    const errors = L.logSinceMark(logMark).split('\n')
      .filter((l) => /\[clones\]/.test(l) && /(unavailable|failed|Exception)/.test(l));
    L.record('no clone packet errors in the server log', errors.length === 0,
      errors.slice(0, 2).join(' | '));
  }

  for (const b of Object.values(bots)) b.quit();
  await sleep(600);

  const ok = L.summary();
  rcon.close();
  setTimeout(() => process.exit(ok ? 0 : 1), 400);
})();
