// Verifies the wind charge fix: it must launch when aiming at a block AND at the air, push the
// player, be consumed exactly once and be unusable by non-assassins.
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

  const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 60000);
  if (!chosen) { L.record('an assassin is drawn', false, 'none'); process.exit(1); }
  const name = chosen[1];
  const a = bots[name];
  L.record('an assassin is drawn', true, name);
  await L.waitChat(/YOU HAVE THE MACE/, 30000);
  await L.sleep(800);

  const items = a.inventory.items().map((i) => `${i.slot}:${i.name}`);
  L.record('the assassin got a mace and exactly one wind charge',
    items.filter((s) => s.endsWith(':mace')).length === 1
      && items.filter((s) => s.endsWith(':wind_charge')).length === 1, items.join(', '));

  a.setQuickBarSlot(1);
  await L.sleep(400);
  L.record('the wind charge is in hand', !!a.heldItem && a.heldItem.name === 'wind_charge',
    a.heldItem ? a.heldItem.name : 'none');

  const pos = async () => {
    const raw = await rcon.cmd(`data get entity ${name} Pos`);
    const m = /\[([-\d.]+)d, ([-\d.]+)d, ([-\d.]+)d\]/.exec(raw);
    return m ? { x: +m[1], y: +m[2], z: +m[3] } : null;
  };
  const charges = async () => {
    const out = await rcon.cmd('execute if entity @e[type=minecraft:wind_charge]');
    const m = /count: (\d+)/.exec(out);
    return out.includes('Test passed') ? (m ? +m[1] : 1) : 0;
  };
  let logMark = L.markLog();
  const interactLines = () => L.logSinceMark(logMark).split('\n').filter((l) => l.includes('[probe] INTERACT'));
  const launchLines = () => L.logSinceMark(logMark).split('\n').filter((l) => l.includes('[probe] LAUNCH'));
  const resetMark = () => { logMark = L.markLog(); };

  // ---- 1) aiming at the arena floor: a real client sends USE_ITEM_ON for a block
  // (bot.activateBlock sends exactly the packet a client sends when clicking the floor)
  const floor = a.blockAt(a.entity.position.offset(0, -1, 0));
  await a.look(a.entity.yaw, Math.PI / 2.2, false);
  await L.sleep(700);
  L.resetChat();
  resetMark();
  const before = await pos();
  const launchesBefore = launchLines().length;
  await a.activateBlock(floor);
  await L.sleep(1500);
  const lines = interactLines();
  const blockClick = lines.find((l) => l.includes('RIGHT_CLICK_BLOCK'));
  const launchedOnBlock = launchLines().length > launchesBefore;
  L.record('a block-aimed use reaches the server as RIGHT_CLICK_BLOCK',
    !!blockClick, blockClick ? blockClick.slice(blockClick.indexOf('action=')) : lines.map((l) => l.slice(l.indexOf('action='))).join(' | '));
  L.record('the plugin no longer denies the item use on a block',
    !!blockClick && !/useItem=DENY/.test(blockClick),
    blockClick ? blockClick.slice(blockClick.indexOf('useItem=')) : 'no block click');
  // Vanilla Paper 1.21.1 does not throw from the block packet itself: the server answers PASS and
  // the *client* then sends USE_ITEM (verified with a clean vanilla server, no plugin involved).
  // So the real check is: the block click is no longer denied, and the follow-up use_item throws.
  await L.sleep(200);
  const markLaunch = launchLines().length;
  a.activateItem();
  await L.sleep(700);
  L.record('the follow-up use_item (what a vanilla client sends after a block click) throws the charge',
    launchLines().length > markLaunch, `new launches=${launchLines().length - markLaunch}`);
  L.record('the wind charge launch is confirmed to the player in chat',
    L.chatTexts().some((t) => /Wind charge spent/.test(t)),
    L.chatTexts().filter((t) => /Wind charge/.test(t)).slice(-1)[0] || 'none');

  // the charge explodes at the player's feet -> the player must be pushed (vanilla mobility effect)
  let peak = -99;
  for (let i = 0; i < 20; i++) {
    const p = await pos();
    if (p) peak = Math.max(peak, p.y);
    await L.sleep(70);
  }
  L.record('the wind charge actually moves the assassin (knockback intact)',
    before != null && peak > before.y + 0.4,
    `peak y=${peak.toFixed(2)} from ${before ? before.y.toFixed(2) : '?'}`);

  // ---- 2) item handling: exactly one charge, no duplication
  await L.sleep(2500); // let any wind charge entity expire
  const left = a.inventory.items().filter((i) => i.name === 'wind_charge');
  L.record('the used wind charge is consumed (none left in the hotbar)', left.length === 0,
    left.map((i) => `${i.slot}:${i.name}`).join(',') || 'empty');
  L.resetChat();
  resetMark();
  const launchesThen = launchLines().length;
  L.record('no wind charge entity is left over from the first throw',
    (await charges()) === 0, `projectiles=${await charges()}`);
  await a.activateBlock(floor);
  a.activateItem();
  await L.sleep(1200);
  L.record('a second use cannot create a second projectile',
    launchLines().length === launchesThen,
    `new launches=${launchLines().length - launchesThen}`);

  // ---- 3) the mace is still there and still works (no interference with the attack item)
  a.setQuickBarSlot(0);
  await L.sleep(300);
  L.record('the mace is still in the hotbar after using the wind charge',
    !!a.heldItem && a.heldItem.name === 'mace', a.heldItem ? a.heldItem.name : 'none');

  // ---- 4) a non-assassin cannot use the assassin ability
  const other = NAMES.find((n) => n !== name);
  bots[other].setQuickBarSlot(1);
  await L.sleep(300);
  const otherHasCharge = bots[other].inventory.items().some((i) => i.name === 'wind_charge');
  L.record('a non-assassin does not receive a wind charge at all', !otherHasCharge,
    otherHasCharge ? 'has one!' : 'none');

  await rcon.cmd('maceroulette stop');
  await L.sleep(1500);
  for (const n of NAMES) { try { bots[n].quit(); } catch (e) {} }
  rcon.close();
  setTimeout(() => process.exit(L.summary() ? 0 : 1), 700);
})().catch((e) => { console.error('FATAL', e); process.exit(2); });
