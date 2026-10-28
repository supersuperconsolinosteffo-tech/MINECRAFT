// A complete match played to the win condition using only real mace smashes, followed by a second
// match, to prove the new combat rules do not break the round/match lifecycle.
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
  const logMark = L.markLog();

  const bots = {};
  for (const n of NAMES) bots[n] = await L.join(n);
  await L.sleep(900);
  const living = () => NAMES.filter((n) => bots[n].game.gameMode !== 'spectator');
  const mode = (n) => bots[n].game.gameMode;

  let eliminations = 0;
  let rounds = 0;

  async function playMatch(label) {
    for (const n of NAMES) bots[n].chat('/mr join');
    await L.sleep(1200);
    L.resetChat();
    if (bots.Alice.entity) bots.Alice.chat('/mr start');
    const started = await L.waitChat(/MACE ROULETTE - \d+ players/, 40000);
    L.record(`${label}: the match starts`, !!started, started ? started[0] : 'no start');

    for (let round = 0; round < 8; round++) {
      const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 70000);
      if (!chosen) break;
      const assassin = chosen[1];
      const got = await L.waitChat(/YOU HAVE THE MACE/, 30000);
      if (!got) break;
      rounds++;
      await L.sleep(800);
      const targets = living().filter((n) => n !== assassin);
      if (targets.length === 0) break;
      const target = targets[0];
      // a genuine smash: drop from above the victim and hit while falling
      const t = bots[target].entity.position;
      await rcon.cmd(`tp ${assassin} ${t.x} ${t.y + 6} ${t.z}`);
      await L.sleep(440);
      const mark = L.chatTexts().length;
      await bots[assassin].lookAt(bots[target].entity.position.offset(0, 1.0, 0), true);
      await L.sleep(90);
      bots[assassin].attack(bots[target].entity);
      const killed = await L.waitChat(new RegExp(`${target} was eliminated by the`), 9000);
      if (killed) {
        eliminations++;
      } else {
        const dmg = L.logSinceMark(logMark).split('\n').filter((l) => l.includes('[probe] DAMAGE'));
        L.record(`${label}: round ${round + 1} smash eliminates ${target}`, false,
          (dmg[dmg.length - 1] || 'no damage event').slice(0, 160));
        break;
      }
      void mark;
      const win = await L.waitChat(/(\w+) WINS MACE ROULETTE/, 25000);
      if (win) {
        const winner = win[1];
        L.record(`${label}: a single winner is announced (${winner})`, living().length === 1,
          `living=${living().join(',')}`);
        L.record(`${label}: every other player is spectating`,
          NAMES.filter((n) => n !== winner).every((n) => mode(n) === 'spectator'),
          NAMES.map((n) => `${n}:${mode(n)}`).join(' '));
        // back to the lobby after the ending screen
        await L.sleep(11000);
        L.record(`${label}: everybody is back in the lobby`,
          NAMES.every((n) => bots[n].entity.position.y > 110),
          NAMES.map((n) => `${n}@${bots[n].entity.position.y.toFixed(0)}`).join(' '));
        L.record(`${label}: the clones are gone`,
          NAMES.every((n) => !Object.values(bots[n].entities)
            .some((e) => NAMES.includes(e.username) && e.id !== bots[e.username]?.entity?.id)));
        return true;
      }
    }
    return false;
  }

  const first = await playMatch('match 1');
  L.record('match 1 reached a winner through smashes only', first, `${rounds} rounds, ${eliminations} eliminations`);
  const second = await playMatch('match 2');
  L.record('a second match runs immediately afterwards', second, `${rounds} rounds total`);

  // server log hygiene
  const log = L.logSinceMark(logMark).split('\n');
  const errors = log.filter((l) => /SEVERE|Exception|ERROR\]/.test(l)
    && !/Failed to request yggdrasil|MinecraftClientException|SSLHandshakeException|EOFException/.test(l));
  L.record('no exceptions or SEVERE entries in the server log during the matches',
    errors.length === 0, errors.slice(0, 2).join(' | ') || 'clean');

  await rcon.cmd('maceroulette stop');
  await L.sleep(1500);
  for (const n of NAMES) { try { bots[n].quit(); } catch (e) {} }
  rcon.close();
  setTimeout(() => process.exit(L.summary() ? 0 : 1), 700);
})().catch((e) => { console.error('FATAL', e); process.exit(2); });
