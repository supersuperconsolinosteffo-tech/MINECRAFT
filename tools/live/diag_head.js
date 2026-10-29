// Wire diagnostic inside a real match: are head/animation packets addressed to the clone ids?
const L = require('./lib');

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
  console.log('start:', !!(await L.waitChat(/MACE ROULETTE - \d+ players/, 45000)));
  console.log('chosen:', !!(await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 40000)));
  console.log('delivered:', !!(await L.waitChat(/YOU HAVE THE MACE/, 30000)));
  await sleep(600);

  const viewer = bots.Dave;
  const cloneIds = () => Object.values(viewer.entities).filter((e) => e.id >= 2000000)
    .map((e) => ({ id: e.id, username: e.username, yaw: e.yaw, headYaw: e.headYaw,
      pitch: e.pitch, pos: e.position }));
  console.log('\nclones seen by Dave:', cloneIds());
  console.log('info state:', L.clean(await rcon.cmd('maceroulette info')).split('\n')[0]);

  const heads = [];
  const anims = [];
  viewer._client.on('entity_head_rotation', (p) => { if (p.entityId >= 2000000) heads.push(p); });
  viewer._client.on('animation', (p) => { if (p.entityId >= 2000000) anims.push(p); });
  viewer.on('entitySwingArm', (e) => { if (e.id >= 2000000) console.log('SWING EVENT', e.id, e.username); });

  console.log('\n--- Bob turns east ---');
  const p = bots.Bob.entity.position;
  await L.lookAt(bots.Bob, p.offset(10, 0, 0));
  await sleep(500);
  console.log('head packets:', heads);
  console.log('clone states now:', cloneIds());

  console.log('\n--- Bob swings ---');
  anims.length = 0;
  for (let i = 0; i < 3; i++) { bots.Bob.swingArm('right'); await sleep(150); }
  await sleep(400);
  console.log('animation packets:', anims);
  console.log('all animation packets (any id) seen by Dave in that window:');
  const all = [];
  viewer._client.on('animation', (q) => all.push(q));
  bots.Bob.swingArm('right');
  await sleep(400);
  console.log(all);

  await rcon.cmd('maceroulette stop');
  await sleep(1500);
  for (const b of Object.values(bots)) b.quit();
  rcon.close();
  setTimeout(() => process.exit(0), 400);
})();
