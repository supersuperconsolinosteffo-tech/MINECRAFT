// Does a bystander get eliminated by the *side effects* of somebody else's smash?
//
// A mace smash is an explosion: it knocks back (and can damage) every entity nearby. The rule is
// that a living player may only be eliminated by a smash aimed at them, so a bystander must come
// out of it alive, still in survival, and still in the round.
const L = require('./lib');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave'];

(async () => {
  const rcon = L.rcon();
  await L.sleep(400);
  await rcon.cmd('maceroulette stop');
  await L.sleep(600);
  await rcon.cmd('op Alice');
  await L.sleep(800);
  await rcon.cmd('maceroulette setup');
  await L.sleep(1800);

  const bots = {};
  for (const n of NAMES) bots[n] = await L.join(n);
  await L.sleep(900);

  for (const n of NAMES) bots[n].chat('/mr join');
  await L.sleep(900);
  L.resetChat();
  bots.Alice.chat('/mr start');
  const started = await L.waitChat(/MACE ROULETTE - 4 players/, 45000);
  L.record('a match starts', !!started);

  const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 40000);
  const assassin = chosen[1];
  await L.waitChat(/YOU HAVE THE MACE/, 30000);
  await L.sleep(700);

  const others = NAMES.filter((n) => n !== assassin);
  const victim = others[0];
  const bystander = others[1];
  const mode = (n) => bots[n].game.gameMode;
  const health = (n) => bots[n].health;

  // Put the bystander right next to the victim: well inside the smash explosion radius.
  const v = bots[victim].entity.position;
  await rcon.cmd(`tp ${bystander} ${v.x + 1.2} ${v.y} ${v.z}`);
  await L.sleep(700);
  L.record('the bystander stands next to the victim', true,
    `${bystander}@${bots[bystander].entity.position.x.toFixed(1)},${bots[bystander].entity.position.z.toFixed(1)}`);

  const healthBefore = health(bystander);
  const modeBefore = mode(bystander);
  const chatMark = L.chatTexts().length;

  // The assassin falls onto the victim and smashes them.
  await rcon.cmd(`tp ${assassin} ${v.x} ${v.y + 6} ${v.z}`);
  await L.sleep(440);
  await bots[assassin].lookAt(bots[victim].entity.position.offset(0, 1.0, 0), true);
  await L.sleep(90);
  bots[assassin].attack(bots[victim].entity);

  const killMsg = await L.waitChat(new RegExp(`${victim} was eliminated by the`), 9000);
  L.record('the smash eliminates the player it was aimed at', !!killMsg,
    killMsg ? killMsg[0] : 'no elimination');
  await L.sleep(1500);

  L.record('the bystander is not eliminated by the smash explosion',
    mode(bystander) === 'survival' && modeBefore === 'survival',
    `${bystander}: ${modeBefore} -> ${mode(bystander)}`);
  L.record('the bystander is not killed by the smash explosion', health(bystander) > 0,
    `health ${healthBefore} -> ${health(bystander)}`);
  L.record('the bystander is still in the round', mode(victim) === 'spectator' && mode(bystander) === 'survival',
    `${victim}=${mode(victim)} ${bystander}=${mode(bystander)}`);

  // Exactly one elimination, announced once per client (4 clients → 4 identical broadcasts).
  // Two broadcasts per elimination ("… eliminated by the Mace!" + "… eliminated. N remain."), each
  // delivered to every client: 2 lines x 4 clients = 8 for exactly one elimination.
  const eliminationLines = L.chatTexts().slice(chatMark).filter((t) => / was eliminated/.test(t));
  const expected = NAMES.length * 2;
  const allAboutVictim = eliminationLines.every((t) => t.includes(victim));
  L.record('exactly one elimination was announced to every client',
    eliminationLines.length === expected && allAboutVictim,
    `${eliminationLines.length}/${expected} line(s), all about ${victim}: ${allAboutVictim} — "${eliminationLines[0] || 'none'}"`);

  await rcon.cmd('maceroulette stop');
  await L.sleep(1500);
  for (const n of NAMES) bots[n].quit();
  await L.sleep(600);

  const ok = L.summary();
  rcon.close();
  setTimeout(() => process.exit(ok ? 0 : 1), 400);
})();
