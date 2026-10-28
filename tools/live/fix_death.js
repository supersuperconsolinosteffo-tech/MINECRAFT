// The bug found in the live logs: the arena shrank out from under a player who then died of fall
// damage and was eliminated without any mace smash. Also covers /kill and big falls.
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
  await L.sleep(2000);
  const mark = L.markLog();

  const bots = {};
  for (const n of NAMES) bots[n] = await L.join(n);
  await L.sleep(900);
  const mode = (n) => bots[n].game.gameMode;
  const yOf = async (n) => {
    const raw = await rcon.cmd(`data get entity ${n} Pos`);
    const m = /\[([-\d.]+)d, ([-\d.]+)d, ([-\d.]+)d\]/.exec(raw);
    return m ? +m[2] : null;
  };
  const mark2 = () => L.chatTexts().length;
  const since = (m) => L.chatTexts().slice(m);

  for (const n of NAMES) bots[n].chat('/mr join');
  await L.sleep(900);
  L.resetChat();
  bots.Alice.chat('/mr start');
  const started = await L.waitChat(/MACE ROULETTE - 4 players/, 45000);
  L.record('a match starts', !!started);
  const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 40000);
  const assassin = chosen[1];
  await L.waitChat(/YOU HAVE THE MACE/, 30000);
  await L.sleep(600);

  // ---- (a) stand on the outermost ring, then let the arena shrink away underneath
  const edge = NAMES.find((n) => n !== assassin);
  const victim = NAMES.find((n) => n !== assassin && n !== edge);
  await rcon.cmd(`tp ${edge} 14.4 101 0.5`);
  await L.sleep(900);
  const yBefore = await yOf(edge);
  const mEdge = mark2();
  // end the round with a real smash (the proven path) so the arena shrinks by one block
  const v = bots[victim].entity.position;
  await rcon.cmd(`tp ${assassin} ${v.x} ${v.y + 6} ${v.z}`);
  await L.sleep(440);
  await bots[assassin].lookAt(bots[victim].entity.position.offset(0, 1.0, 0), true);
  await L.sleep(90);
  bots[assassin].attack(bots[victim].entity);
  const killMsg = await L.waitChat(new RegExp(`${victim} was eliminated by the`), 9000);
  L.record('the round is decided by a real smash', !!killMsg, killMsg ? killMsg[0] : 'no elimination');
  const shrinkMsg = await L.waitChat(/arena is shrinking|Arena radius/, 30000);
  await L.sleep(2500);
  const yAfter = await yOf(edge);
  const eliminatedAtEdge = since(mEdge).some((t) => new RegExp(`${edge} was eliminated`).test(t));
  L.record('the arena shrinks while a player stands on the outer ring', !!shrinkMsg,
    shrinkMsg ? shrinkMsg[0] : 'no shrink');
  L.record('a player standing on the removed ring is not killed or eliminated',
    mode(edge) !== 'spectator' && !eliminatedAtEdge,
    `${edge}=${mode(edge)} y ${yBefore} -> ${yAfter} eliminated=${eliminatedAtEdge}`);

  // ---- (b) a big fall must not kill (fall damage is cancelled for participants)
  const mFall = mark2();
  await rcon.cmd(`tp ${edge} 0.5 145 0.5`);
  await L.sleep(4500);
  const yLand = await yOf(edge);
  L.record('a 45-block fall cannot kill or eliminate a participant',
    mode(edge) !== 'spectator' && !since(mFall).some((t) => /was eliminated/.test(t)),
    `${edge}=${mode(edge)} landed y=${yLand}`);

  // ---- (c) /kill during a match must not eliminate either
  const mKill = mark2();
  await rcon.cmd(`kill ${edge}`);
  await L.sleep(2500);
  L.record('/kill during a match cannot eliminate a living player',
    mode(edge) !== 'spectator' && !since(mKill).some((t) => /was eliminated/.test(t)),
    `${edge}=${mode(edge)} (damage cancellation means no death happens at all)`);

  const log = L.logSinceMark(mark).split('\n');
  const bad = log.filter((l) => /SEVERE|Exception/.test(l)
    && !/yggdrasil|MinecraftClientException|SSLHandshake|EOFException/.test(l));
  L.record('no exceptions in the server log', bad.length === 0, bad.slice(0, 2).join(' | ') || 'clean');

  await rcon.cmd('maceroulette stop');
  await L.sleep(1500);
  for (const n of NAMES) { try { bots[n].quit(); } catch (e) {} }
  rcon.close();
  setTimeout(() => process.exit(L.summary() ? 0 : 1), 700);
})().catch((e) => { console.error('FATAL', e); process.exit(2); });
