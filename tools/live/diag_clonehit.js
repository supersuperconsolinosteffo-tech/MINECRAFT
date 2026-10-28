// Diagnostic for the "swing at a mirror image" path: prints the round state, every player's
// position, the item in hand and the chat reply for each attempt, so a miss can be attributed.
const L = require('./lib');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave'];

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
  const n = 3;
  for (let round = 1; round <= n; round++) {
    const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 45000);
    const assassin = chosen[1];
    await L.waitChat(/YOU HAVE THE MACE/, 30000);
    await sleep(700);

    const info = (await rcon.cmd('maceroulette info')).replace(/\u0000/g, '');
    const state = (/State: (\w+)/.exec(info) || [])[1] || '?';
    const living = NAMES.filter((p) => bots[p].game.gameMode !== 'spectator');
    const owner = living.find((p) => p !== assassin);
    const clone = Object.values(bots[assassin].entities)
      .filter((e) => e.username === owner && e.id !== bots[owner].entity.id)[0];
    if (!clone) { console.log(`round ${round}: no clone visible`); continue; }

    const c = clone.position;
    const dx = c.x - 0.5;
    const dz = c.z - 0.5;
    const len = Math.hypot(dx, dz) || 1;
    await rcon.cmd(`tp ${assassin} ${(c.x - (dx / len) * 2).toFixed(2)} ${c.y.toFixed(2)} ${(c.z - (dz / len) * 2).toFixed(2)}`);
    await sleep(800);

    const hand = (await rcon.cmd(`data get entity ${assassin} SelectedItem`)).replace(/\u0000/g, '');
    const positions = living.map((p) => {
      const pos = bots[p].entity.position;
      return `${p}@${pos.x.toFixed(1)},${pos.y.toFixed(1)},${pos.z.toFixed(1)}`;
    }).join(' ');
    console.log(`round ${round} state=${state} assassin=${assassin} owner=${owner}`
      + ` clone=${c.x.toFixed(2)},${c.y.toFixed(2)},${c.z.toFixed(2)}`);
    console.log(`   players: ${positions}`);
    console.log(`   hand: ${hand.slice(0, 120)}`);

    for (let attempt = 1; attempt <= 3; attempt++) {
      const mark = L.chatTexts().length;
      const logMark = L.markLog();
      await L.lookAt(bots[assassin], clone.position.offset(0, 1.1, 0));
      await sleep(300);
      bots[assassin].attack(clone);
      await sleep(1200);
      const swings = L.logSinceMark(logMark).split('\n').filter((l) => l.includes('[probe] SWING')).length;
      const reply = L.chatTexts().slice(mark).map((t) => t.replace(/§./g, '')).join(' | ') || '(no chat)';
      const me = bots[assassin].entity.position;
      const stateNow = (/State: (\w+)/.exec((await rcon.cmd('maceroulette info')).replace(/\u0000/g, '')) || [])[1];
      console.log(`   attempt ${attempt}: pos=${me.x.toFixed(2)},${me.y.toFixed(2)},${me.z.toFixed(2)}`
        + ` yaw=${(bots[assassin].entity.yaw * 180 / Math.PI).toFixed(1)}`
        + ` pitch=${(bots[assassin].entity.pitch * 180 / Math.PI).toFixed(1)}`
        + ` swings=${swings} stateAfter=${stateNow} reply=${reply}`);
      if (!/no chat/.test(reply)) break;
    }
    await rcon.cmd('maceroulette stop');
    await sleep(2500);
    for (const p of NAMES) bots[p].chat('/mr join');
    await sleep(700);
    bots.Alice.chat('/mr start');
    await L.waitChat(/MACE ROULETTE - 4 players/, 45000);
  }

  for (const p of NAMES) bots[p].quit();
  await sleep(500);
  rcon.close();
  setTimeout(() => process.exit(0), 300);
})();
