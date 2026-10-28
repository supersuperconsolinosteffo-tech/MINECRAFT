// Pure-server behaviour: a non-participant holding a wind charge in the lobby (plugin does not touch it).
const L = require('./lib');
(async () => {
  const rcon = L.rcon(); await L.sleep(400);
  await rcon.cmd('maceroulette stop'); await L.sleep(1000);
  const b = await L.join('Zed');
  await L.sleep(800);
  await rcon.cmd('give Zed minecraft:wind_charge 5');
  await L.sleep(900);
  L.readLog();
  const has = () => b.inventory.items().some(i => i.name === 'wind_charge');
  console.log('has wind charge: ' + has());
  const launches = () => L.probeLines().filter(l => l.includes('LAUNCH') && l.includes('WIND_CHARGE')).length;
  await b.look(b.entity.yaw, 1.5, true);
  await L.sleep(500);
  const below = b.blockAt(b.entity.position.offset(0, -1, 0));
  console.log('block below: ' + (below ? below.name : 'none'));
  await b.activateBlock(below);
  await L.sleep(700);
  console.log('launches after use_item_on (block): ' + launches());
  await L.sleep(500);
  b.activateItem();
  await L.sleep(700);
  console.log('launches after use_item (air): ' + launches());
  // how many charges are left?
  console.log('charges left: ' + b.inventory.items().filter(i => i.name === 'wind_charge').map(i => i.count).reduce((a,c)=>a+c,0));
  b.quit(); rcon.close(); setTimeout(()=>process.exit(0), 400);
})();
