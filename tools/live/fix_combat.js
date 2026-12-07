// Verifies combat rules: normal hits never eliminate, only a real mace smash does, clones and
// unrelated damage never eliminate, and the single attempt is preserved.
const L = require('./lib');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave'];

(async () => {
  const rcon = L.rcon();
  await L.sleep(400);
  await rcon.cmd('maceroulette stop');
  for (const n of NAMES) await rcon.cmd('deop ' + n);
  await rcon.cmd('op Alice');
  await L.sleep(1200);
  await rcon.cmd('maceroulette setup');
  await L.sleep(2200);
  L.readLog();

  const bots = {};
  for (const n of NAMES) bots[n] = await L.join(n);
  await L.sleep(900);
  for (const n of NAMES) bots[n].chat('/mr join');
  await L.sleep(800);
  L.resetChat();
  bots.Alice.chat('/mr start');

  const living = () => NAMES.filter((n) => bots[n].game.gameMode !== 'spectator');
  const mode = (n) => bots[n].game.gameMode;

  async function nextAssassin() {
    const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 70000);
    if (!chosen) throw new Error('no assassin');
    const got = await L.waitChat(/YOU HAVE THE MACE/, 30000);
    if (!got) throw new Error('no items for ' + chosen[1]);
    await L.sleep(700);
    return chosen[1];
  }
  const tp = (name, x, y, z) => rcon.cmd(`tp ${name} ${x} ${y} ${z}`);
  const posOf = async (name) => {
    const raw = await rcon.cmd(`data get entity ${name} Pos`);
    const m = /\[([-\d.]+)d, ([-\d.]+)d, ([-\d.]+)d\]/.exec(raw);
    return m ? { x: +m[1], y: +m[2], z: +m[3] } : null;
  };
  const mark = () => L.chatTexts().length;
  const since = (m) => L.chatTexts().slice(m);
  const hit = async (attacker, victim) => {
    const v = bots[victim].entity;
    await L.lookAt(bots[attacker], v.position.offset(0, 1.1, 0));
    await L.sleep(150);
    bots[attacker].attack(v);
  };

  // ---------------------------------------------------------------- round 1
  let assassin = await nextAssassin();
  let target = living().find((n) => n !== assassin);
  L.record('round 1: an assassin and a living target exist', !!assassin && !!target,
    `${assassin} -> ${target}`);

  // (a) plain hit, standing on the ground
  const tp1 = bots[target].entity.position;
  await tp(assassin, tp1.x, tp1.y, tp1.z - 2);
  await L.sleep(1100);
  L.resetChat();
  await hit(assassin, target);
  await L.sleep(1500);
  const normalMsg = await L.waitChat(/A flat hit does nothing/, 5000);
  const damageAfterNormal = L.probeLines().filter((l) => l.includes('DAMAGE') && l.includes('victim=PLAYER'));
  L.record('a normal mace hit on a living opponent is refused with feedback', !!normalMsg,
    normalMsg ? normalMsg[0] : 'no message');
  L.record('a normal hit does not eliminate anybody', mode(target) === 'survival' && mode(assassin) === 'survival',
    `${target}=${mode(target)} ${assassin}=${mode(assassin)}`);
  L.record('the vanilla damage of a refused hit is cancelled',
    damageAfterNormal.length > 0 && damageAfterNormal.every((l) => l.includes('cancelled=true')),
    damageAfterNormal.length + ' damage event(s)');

  // (b) a small fall (below the 1.5 block smash threshold) must still not count
  await tp(assassin, tp1.x, tp1.y + 1.2, tp1.z - 1.4);
  await L.sleep(90); // still falling, below the smash threshold
  const markSmall = mark();
  await hit(assassin, target);
  await L.sleep(1200);
  const smallFallRefused = since(markSmall).some((t) => /A flat hit does nothing/.test(t));
  const falls = L.probeLines().filter((l) => l.includes('DAMAGE') && l.includes('fall='));
  L.record('a fall shorter than 1.5 blocks is not a smash and does not eliminate',
    mode(target) === 'survival', `${target}=${mode(target)}${smallFallRefused ? ' (refused)' : ''} ` +
    falls.map((l) => /fall=([\d.]+)/.exec(l)?.[1]).join(','));

  // (c) a genuine smash from a fall > 1.5 blocks must eliminate the target
  L.resetChat();
  await L.smash(rcon, bots[assassin], bots[target]);
  const eliminated = await L.waitChat(new RegExp(`${target} was eliminated by the`), 9000);
  L.record('a real mace smash eliminates the living opponent', !!eliminated,
    eliminated ? eliminated[0] : 'no elimination');
  L.record('the eliminated target becomes a spectator', mode(target) === 'spectator', mode(target));

  // (d) the single attempt is spent: no second elimination in this round
  const survivor = living().find((n) => n !== assassin);
  const markSecond = mark();
  await hit(assassin, survivor);
  await L.sleep(1500);
  L.record('a second attack in the same round cannot eliminate again',
    mode(survivor) !== 'spectator' && !since(markSecond).some((t) => /was eliminated by the/.test(t)),
    `${survivor}=${mode(survivor)}`);

  // (d2) an unrelated weapon must not eliminate either
  await rcon.cmd(`give ${assassin} minecraft:iron_sword 1`);
  await L.sleep(700);
  bots[assassin].setQuickBarSlot(2);
  await L.sleep(300);
  const markSword = mark();
  await hit(assassin, survivor);
  await L.sleep(1000);
  L.record('an unrelated weapon (sword) cannot eliminate anybody',
    mode(survivor) !== 'spectator' && !since(markSword).some((t) => /was eliminated/.test(t)),
    `${survivor}=${mode(survivor)}`);
  await rcon.cmd(`clear ${assassin}`);

  // ---------------------------------------------------------------- round 2: clones + unrelated damage
  await L.waitChat(/Arena radius|arena is shrinking/i, 30000).catch(() => null);
  assassin = await nextAssassin();
  const others = living().filter((n) => n !== assassin);
  const victim = others[0];

  // (e) a non-assassin attacking a living player must do nothing
  L.resetChat();
  await tp(others[1], bots[victim].entity.position.x, bots[victim].entity.position.y,
    bots[victim].entity.position.z - 2);
  await L.sleep(900);
  await hit(others[1], victim);
  await L.sleep(1200);
  const interference = L.chatTexts().some((t) => /Only the chosen player may fight/.test(t));
  L.record('a non-assassin cannot eliminate anybody', mode(victim) !== 'spectator',
    `${victim}=${mode(victim)}${interference ? ' (refused)' : ''}`);

  // (f) unrelated damage sources must never eliminate
  L.resetChat();
  const beforeFall = await posOf(victim);
  await rcon.cmd(`damage ${victim} 100 minecraft:fall`);
  await L.sleep(300);
  await rcon.cmd(`damage ${victim} 100 minecraft:magic`);
  await L.sleep(1200);
  const afterFall = await posOf(victim);
  L.record('environmental damage cannot kill or eliminate a participant',
    mode(victim) !== 'spectator' && afterFall && Math.abs(afterFall.y - beforeFall.y) < 8,
    `${victim}=${mode(victim)} y=${afterFall ? afterFall.y.toFixed(1) : '?'}`);

  // (g) hitting another player's mirror image must fail the round and eliminate nobody
  // The clone is the player-entity with the owner's name but a different entity id.
  // The client's entity list can still hold an old clone entity for the same name (a leftover
  // from a previous round, or one placed up at the spectator height), so the candidate closest to
  // the mathematical mirror Q = 2C - P is taken instead of the first match. C is the arena centre
  // from config.yml (0.5, ·, 0.5 on this server).
  const cloneOf = (viewer, ownerName) => {
    const real = bots[ownerName].entity;
    if (!real) return null;
    const ex = 1.0 - real.position.x;
    const ez = 1.0 - real.position.z;
    const candidates = Object.values(bots[viewer].entities)
      .filter((e) => e.username === ownerName && e.id !== real.id);
    if (!candidates.length) return null;
    const err = (e) => Math.hypot(e.position.x - ex, e.position.z - ez);
    return candidates.sort((a, b) => err(a) - err(b))[0];
  };

  /** Stands next to a clone but towards the arena centre, so the arena clamp leaves us alone. */
  const standNear = async (who, clone) => {
    const c = clone.position;
    const dx = c.x - 0.5;
    const dz = c.z - 0.5;
    const len = Math.hypot(dx, dz) || 1;
    const x = c.x - (dx / len) * 1.5;
    const z = c.z - (dz / len) * 1.5;
    await tp(who, x, c.y, z);
    await L.sleep(900);
  };

  {
    const owner = others[0];
    // Park every other living player well away from the swing corridor: with an even player count a
    // mirror position can coincide with another player's spawn point, and a real player standing in
    // front of the mace takes priority over the clone on purpose (the damage event decides that hit),
    // which would make this check test the wrong thing.
    const bystanders = living().filter((n) => n !== assassin && n !== owner);
    for (let i = 0; i < bystanders.length; i++) {
      const angle = (-Math.PI / 2) + (i + 1) * (Math.PI / 3);
      await tp(bystanders[i], 0.5 + 6 * Math.cos(angle), 101.0, 0.5 + 6 * Math.sin(angle));
    }
    await L.sleep(700);
    const clone = cloneOf(assassin, owner);
    if (clone) {
      await standNear(assassin, clone);
      const markClone = mark();
      const logMark = L.markLog();
      const beforeLook = bots[assassin].entity.position;
      const beforeYaw = bots[assassin].entity.yaw;
      await L.lookAt(bots[assassin], clone.position.offset(0, 1.1, 0));
      const afterYaw = bots[assassin].entity.yaw;
      console.log(`   [diag] cloneId=${clone.id} clone=${clone.position.x.toFixed(2)},`
        + `${clone.position.y.toFixed(2)},${clone.position.z.toFixed(2)}`
        + ` botBefore=${beforeLook.x.toFixed(2)},${beforeLook.y.toFixed(2)},${beforeLook.z.toFixed(2)}`
        + ` yawBefore=${(beforeYaw * 180 / Math.PI).toFixed(0)}`
        + ` yawAfterLook=${(afterYaw * 180 / Math.PI).toFixed(0)}`);
      await L.sleep(250);
      bots[assassin].attack(clone);
      await L.sleep(400);
      console.log(`   [diag] yawAfterSwing=${(bots[assassin].entity.yaw * 180 / Math.PI).toFixed(0)}`
        + ` botAfter=${bots[assassin].entity.position.x.toFixed(2)},`
        + `${bots[assassin].entity.position.y.toFixed(2)},${bots[assassin].entity.position.z.toFixed(2)}`);
      const failed = await L.waitChat(/mirror image|ATTACK FAILED/, 8000);
      let detail = failed ? failed[0] : 'no failure message';
      if (!failed) {
        // Diagnostics: did the swing even reach the server, and where was everybody?
        const swings = L.logSinceMark(logMark).split('\n')
          .filter((l) => l.includes('[probe] SWING')).length;
        const me = bots[assassin].entity.position;
        const c = clone.position;
        const server = await posOf(assassin);
        const all = Object.values(bots[assassin].entities)
          .filter((e) => e.username === owner)
          .map((e) => `${e.id}@${e.position.x.toFixed(1)},${e.position.y.toFixed(1)},${e.position.z.toFixed(1)}`);
        const ownerNow = bots[owner].entity
          ? `${bots[owner].entity.position.x.toFixed(1)},${bots[owner].entity.position.y.toFixed(1)},${bots[owner].entity.position.z.toFixed(1)}`
          : '?';
        console.log(`   [diag] owner=${owner} mode=${mode(owner)} ownerAt=${ownerNow}`
          + ` candidates=${all.join(' ')} living=${living().join(',')} assassin=${assassin}`);
        const near = living().filter((n) => n !== assassin
          && bots[n].entity.position.distanceTo(c) < 2.5);
        detail += ` | swings=${swings} near=${near.join(',') || 'none'}`
          + ` me=${me.x.toFixed(1)},${me.y.toFixed(1)},${me.z.toFixed(1)}`
          + ` server=${server ? `${server.x.toFixed(1)},${server.y.toFixed(1)},${server.z.toFixed(1)}` : '?'}`
          + ` clone=${c.x.toFixed(1)},${c.y.toFixed(1)},${c.z.toFixed(1)}`
          + ` dist=${me.distanceTo(c).toFixed(2)}`
          + ` yaw=${(bots[assassin].entity.yaw * 180 / Math.PI).toFixed(0)}`
          + ` pitch=${(bots[assassin].entity.pitch * 180 / Math.PI).toFixed(0)}`
          + ` info=${(await rcon.cmd('maceroulette info')).replace(/\u0000/g, '').split('\n')
            .filter((l) => /State:|Alive:|Round:/.test(l)).join(' / ')}`;
      }
      L.record('hitting a mirror image fails the round', !!failed, detail);
      L.record('hitting a mirror image eliminates nobody',
        living().every((n) => mode(n) === 'survival')
          && !since(markClone).some((t) => /was eliminated by the/.test(t)),
        living().map((n) => `${n}:${mode(n)}`).join(' '));
    } else {
      L.record('hitting a mirror image fails the round', false, 'mirror not visible to the client');
    }
  }

  // (h) a *falling* smash aimed at a mirror image must also eliminate nobody
  {
    const next = await nextAssassin();
    const owner = living().find((n) => n !== next);
    const clone = cloneOf(next, owner);
    if (clone) {
      const c = clone.position;
      const markCloneSmash = mark();
      await L.lookAt(bots[next], clone.position.offset(0, 1.0, 0));
      await tp(next, c.x, c.y + 6, c.z);
      // swing a few times during the fall: the first swing that is deep enough is the smash, and a
      // shallow swing at a clone still has to fail the round
      for (let i = 0; i < 4; i++) {
        await L.sleep(150);
        bots[next].attack(clone);
      }
      await L.sleep(1600);
      const failed = await L.waitChat(/mirror image|ATTACK FAILED/, 8000);
      const survivors = living().filter((n) => n !== next);
      L.record('a falling smash aimed at a mirror image eliminates no real player',
        survivors.every((n) => mode(n) === 'survival')
          && !since(markCloneSmash).some((t) => /was eliminated by the/.test(t)),
        `${failed ? failed[0] : 'no message'} | ` + survivors.map((n) => `${n}:${mode(n)}`).join(' '));
    } else {
      L.record('a falling smash aimed at a mirror image eliminates no real player', false, 'mirror not visible');
    }
  }

  await rcon.cmd('maceroulette stop');
  await L.sleep(1500);
  for (const n of NAMES) { try { bots[n].quit(); } catch (e) {} }
  rcon.close();
  setTimeout(() => process.exit(L.summary() ? 0 : 1), 700);
})().catch((e) => { console.error('FATAL', e); process.exit(2); });
