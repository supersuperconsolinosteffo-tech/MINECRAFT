// Focused diagnostic: pitch mirroring (up / down) - does the server see the pitch, and does the
// clone receive it? Compares the server-side Rotation of the owner with the clone entity's pitch.
const L = require('./lib');
const { Vec3 } = require('vec3');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave'];

(async () => {
  const rcon = L.rcon();
  const sleep = L.sleep;
  await sleep(300);
  await rcon.cmd('maceroulette stop');
  await rcon.cmd('op Alice');
  await sleep(700);
  await rcon.cmd('maceroulette setup');
  await sleep(1500);
  const bots = {};
  for (const n of NAMES) bots[n] = await L.join(n);
  await sleep(900);
  for (const n of NAMES) bots[n].chat('/mr join');
  await sleep(800);
  bots.Alice.chat('/mr start');
  await L.waitChat(/MACE ROULETTE - \d+ players/, 45000);
  const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 40000);
  await L.waitChat(/YOU HAVE THE MACE/, 30000);
  await sleep(700);

  const owner = bots[NAMES.find((n) => n !== (chosen ? chosen[1] : 'Alice'))];
  const viewer = Object.values(bots).find((b) => b !== owner);
  const cloneOfOwner = () => Object.values(viewer.entities)
    .filter((e) => e.id >= 2000000 && e.username === owner.username)
    .sort((a, b) => a.id - b.id)[0];

  const serverRot = async () => {
    const raw = (await rcon.cmd(`data get entity ${owner.username} Rotation`)).replace(/\u0000/g, '');
    const m = /\[([-\d.]+)f, ([-\d.]+)f\]/.exec(raw);
    return m ? { yaw: Number(m[1]), pitch: Number(m[2]) } : raw;
  };
  const DEG = 180 / Math.PI;

  async function sample(label) {
    const c = cloneOfOwner();
    const rot = await serverRot();
    console.log(label, JSON.stringify({
      clientYawDeg: +(owner.entity.yaw * DEG).toFixed(1),
      clientPitchDeg: +(owner.entity.pitch * DEG).toFixed(1),
      server: rot,
      cloneId: c && c.id,
      clonePitchDeg: c && +(c.pitch * DEG).toFixed(1),
      cloneYawDeg: c && +(c.yaw * DEG).toFixed(1),
    }));
  }

  const p = owner.entity.position;
  console.log('owner', owner.username, 'clone', cloneOfOwner() && cloneOfOwner().id);
  await L.lookAt(owner, new Vec3(p.x, p.y + 12, p.z - 0.001));
  for (let i = 0; i < 4; i++) { await sleep(300); await sample(`up +${(i + 1) * 300}ms`); }
  await L.lookAt(owner, new Vec3(p.x, p.y - 8, p.z - 0.001));
  for (let i = 0; i < 6; i++) { await sleep(300); await sample(`down +${(i + 1) * 300}ms`); }

  await rcon.cmd('maceroulette stop');
  await sleep(1500);
  for (const b of Object.values(bots)) b.quit();
  rcon.close();
  setTimeout(() => process.exit(0), 400);
})();
