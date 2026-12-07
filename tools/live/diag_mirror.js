// Diagnostic: does the clone a client renders stay at the mirror position Q = 2C - P?
// Samples one clone from a second client while its owner is teleported around.
const L = require('./lib');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave'];
const C = { x: 0.5, z: 0.5 };

(async () => {
  const rcon = L.rcon();
  const sleep = L.sleep;
  await sleep(400);
  await rcon.cmd('maceroulette stop');
  await rcon.cmd('op Alice');
  await sleep(800);
  await rcon.cmd('maceroulette setup');
  await sleep(1500);
  const bots = {};
  for (const n of NAMES) bots[n] = await L.join(n);
  await sleep(800);
  for (const n of NAMES) bots[n].chat('/mr join');
  await sleep(700);
  bots.Alice.chat('/mr start');
  await L.waitChat(/MACE ROULETTE - 4 players/, 45000);
  const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 40000);
  const assassin = chosen[1];
  await L.waitChat(/YOU HAVE THE MACE/, 30000);
  await sleep(800);

  const owner = NAMES.find((n) => n !== assassin);
  const viewer = NAMES.find((n) => n !== owner && n !== assassin) || assassin;

  const seen = () => {
    const real = bots[owner].entity.position;
    const ex = 2 * C.x - real.x;
    const ez = 2 * C.z - real.z;
    const list = Object.values(bots[viewer].entities)
      .filter((e) => e.username === owner && e.id !== bots[owner].entity.id);
    const clone = list[0];
    return {
      real: `${real.x.toFixed(2)},${real.y.toFixed(2)},${real.z.toFixed(2)}`,
      expected: `${ex.toFixed(2)},${real.y.toFixed(2)},${ez.toFixed(2)}`,
      got: clone ? `${clone.position.x.toFixed(2)},${clone.position.y.toFixed(2)},${clone.position.z.toFixed(2)}` : 'none',
      err: clone ? Math.hypot(clone.position.x - ex, clone.position.z - ez) : -1,
      dy: clone ? clone.position.y - real.y : 0,
      candidates: list.length,
    };
  };

  const sample = async (label, n = 5) => {
    for (let i = 0; i < n; i++) {
      const s = seen();
      console.log(`${label.padEnd(22)} err=${s.err.toFixed(2)} dy=${s.dy.toFixed(2)}`
        + ` real=${s.real} expected=${s.expected} got=${s.got} n=${s.candidates}`);
      await sleep(150);
    }
  };

  console.log(`owner=${owner} viewer=${viewer} assassin=${assassin}`);
  await sample('idle');
  // Move through normal walking speed: small steps that a relative packet can carry.
  const start = bots[owner].entity.position;
  for (let i = 1; i <= 10; i++) {
    await rcon.cmd(`tp ${owner} ${(start.x + i * 0.4).toFixed(2)} ${start.y.toFixed(2)} ${start.z.toFixed(2)}`);
    await sleep(120);
  }
  await sample('after 4-block walk');
  // A single jump too large for one relative packet, but still inside the arena (leaving the
  // arena on purpose would end the round and remove the clones, which is a different test).
  await rcon.cmd(`tp ${owner} -10.5 ${start.y.toFixed(2)} 0.5`);
  await sleep(900);
  await sample('after 21-block jump');
  await rcon.cmd(`tp ${owner} 10.5 ${start.y.toFixed(2)} 0.5`);
  await sleep(900);
  await sample('after jump back');
  await sleep(2000);
  await sample('2s later');

  // ---- rotation: the clone's yaw must stay at mirrorYaw(ownerYaw) = ownerYaw + 180
  const wrap = (a) => {
    let v = a % 360;
    if (v > 180) v -= 360;
    if (v <= -180) v += 360;
    return v;
  };
  const yawErr = () => {
    const clone = Object.values(bots[viewer].entities)
      .filter((e) => e.username === owner && e.id !== bots[owner].entity.id)
      .sort((a, b) => Math.abs(a.position.y - bots[owner].entity.position.y)
        - Math.abs(b.position.y - bots[owner].entity.position.y))[0];
    if (!clone) return { err: -1 };
    const expected = wrap(bots[owner].entity.yaw + 180);
    return { err: Math.abs(wrap(clone.yaw - expected)), got: clone.yaw, expected,
      ownerYaw: bots[owner].entity.yaw };
  };
  await rcon.cmd(`tp ${owner} ${start.x.toFixed(2)} ${start.y.toFixed(2)} ${start.z.toFixed(2)}`);
  await sleep(700);
  for (const yawDeg of [0, 90, 180, -90, 45, -135, 0]) {
    await bots[owner].look(yawDeg, 0, true);
    await sleep(450);
    const r = yawErr();
    console.log(`rotation yaw=${String(yawDeg).padStart(4)} ownerYaw=${(r.ownerYaw || 0).toFixed(1)}`
      + ` expected=${r.expected === undefined ? '?' : r.expected.toFixed(1)}`
      + ` cloneYaw=${r.got === undefined ? '?' : r.got.toFixed(1)} err=${r.err.toFixed(2)}`);
  }

  for (const n of NAMES) bots[n].quit();
  await sleep(500);
  rcon.close();
  setTimeout(() => process.exit(0), 300);
})();
