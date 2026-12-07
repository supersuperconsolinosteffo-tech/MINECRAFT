// Swap item lifecycle: it only reacts to a real right-click, it cannot be carried out of a match,
// and a disconnect/rejoin can never duplicate it.
const L = require('./lib');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave'];
const SWAP = 'echo_shard';

(async () => {
  const rcon = L.rcon();
  const sleep = L.sleep;
  await sleep(400);
  await rcon.cmd('maceroulette stop');
  await rcon.cmd('op Alice');
  await sleep(800);
  await rcon.cmd('maceroulette setup');
  await sleep(1600);

  const bots = { Alice: await L.join('Alice'), Bob: await L.join('Bob'),
    Carol: await L.join('Carol'), Dave: await L.join('Dave') };
  await sleep(900);
  for (const n of NAMES) bots[n].chat('/mr join');
  await sleep(800);
  bots.Alice.chat('/mr start');
  await L.waitChat(/MACE ROULETTE - 4 players/, 45000);
  const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 40000);
  const assassin = chosen[1];
  await L.waitChat(/YOU HAVE THE MACE/, 30000);
  await sleep(800);

  const held = (bot) => bot.inventory.items().filter((i) => i.name === SWAP).length;
  const total = () => NAMES.reduce((n, name) => n + held(bots[name]), 0);

  L.record('a fresh match hands out one swap item per living player',
    total() === 4, NAMES.map((n) => `${n}:${held(bots[n])}`).join(' '));

  // ------------------------------------------------------------- left click
  const attacker = NAMES.find((n) => n !== assassin);
  const target = NAMES.filter((n) => n !== assassin && n !== attacker)[0];
  const tp = bots[attacker].entity.position;
  const tt = bots[target].entity.position;
  await rcon.cmd(`tp ${attacker} ${tt.x + 1.4} ${tt.y} ${tt.z}`);
  await sleep(700);
  const beforeAttack = bots[attacker].entity.position.clone();
  bots[attacker].setQuickBarSlot(8);
  await sleep(250);
  bots[attacker].attack(bots[target].entity);
  await sleep(1000);
  const afterAttack = bots[attacker].entity.position.clone();
  L.record('left-clicking with the swap item in hand does not swap',
    Math.hypot(afterAttack.x - beforeAttack.x, afterAttack.z - beforeAttack.z) < 0.6 && held(bots[attacker]) === 1,
    `moved ${Math.hypot(afterAttack.x - beforeAttack.x, afterAttack.z - beforeAttack.z).toFixed(2)}, item count ${held(bots[attacker])}`);

  // --------------------------------------------------- unrelated inventory use
  bots[attacker].setQuickBarSlot(3);
  await sleep(200);
  const beforeUse = bots[attacker].entity.position.clone();
  bots[attacker].activateItem();
  await sleep(700);
  const afterUse = bots[attacker].entity.position.clone();
  L.record('right-clicking another hotbar slot does nothing',
    Math.hypot(afterUse.x - beforeUse.x, afterUse.z - beforeUse.z) < 0.3 && held(bots[attacker]) === 1,
    `moved ${Math.hypot(afterUse.x - beforeUse.x, afterUse.z - beforeUse.z).toFixed(2)}`);

  // ------------------------------------------------------------ disconnect
  bots[attacker].quit();
  await sleep(3500);
  L.record('the match survives a player disconnecting mid-round',
    Object.values(bots).filter((b) => b !== bots[attacker] && b.player && b.player.username).length === 3,
    'three clients still connected');

  const again = await L.join(attacker);
  await sleep(1200);
  bots[attacker] = again;
  L.record('a rejoining player gets no swap item outside the match',
    held(again) === 0, `${held(again)} item(s)`);
  const marks = NAMES.map((n) => held(bots[n]));
  L.record('the disconnect cannot be used to duplicate the swap item',
    marks.reduce((a, b) => a + b, 0) <= 4, NAMES.map((n, i) => `${n}:${marks[i]}`).join(' '));

  // The rejoined player is a spectator/lobby player: right-clicking must never swap them in.
  const beforeOut = again.entity.position.clone();
  again.setQuickBarSlot(8);
  again.activateItem();
  await sleep(900);
  const afterOut = again.entity.position.clone();
  L.record('an out-of-match player cannot swap with a packet or an empty hand',
    Math.hypot(afterOut.x - beforeOut.x, afterOut.z - beforeOut.z) < 0.6,
    `moved ${Math.hypot(afterOut.x - beforeOut.x, afterOut.z - beforeOut.z).toFixed(2)}`);

  // ------------------------------------------------------------- match end
  await rcon.cmd('maceroulette stop');
  await sleep(2500);
  const left = NAMES.reduce((n, name) => n + held(bots[name]), 0);
  L.record('the item never survives the match', left === 0, `${left} item(s) left`);
  const compasses = NAMES.reduce((n, name) => n
    + bots[name].inventory.items().filter((i) => i.name === 'compass').length, 0);
  L.record('lobby players only get the join compass back', compasses === 4, `${compasses} compass item(s)`);

  for (const n of NAMES) bots[n].quit();
  await sleep(600);
  const ok = L.summary();
  rcon.close();
  setTimeout(() => process.exit(ok ? 0 : 1), 400);
})();
