// Starts two real Paper matches with per-player inventory markers, then asks the server to shut
// down while both matches are live. shutdown_verify.js checks the saved players after restart.
const L = require('./lib');
const A = ['S01', 'S02', 'S03', 'S04'];
const B = ['S05', 'S06', 'S07', 'S08'];
const bots = {};
const countDiamond = (bot) => bot.inventory.items().filter((item) => item.name === 'diamond')
  .reduce((sum, item) => sum + item.count, 0);
const status = async (rcon) => L.clean(await rcon.cmd('maceroulette matches'));

(async () => {
  const rcon = L.rcon();
  try {
    await L.sleep(500);
    await rcon.cmd('op S01');
    await rcon.cmd('op S05');
    for (const name of [...A, ...B]) bots[name] = await L.join(name);
    for (const [index, name] of [...A, ...B].entries()) {
      await rcon.cmd(`give ${name} minecraft:diamond ${index + 1}`);
    }
    await L.sleep(350);
    L.record('distinct ordinary inventories exist before match capture',
      [...A, ...B].every((name, index) => countDiamond(bots[name]) === index + 1));

    for (const name of A) bots[name].chat('/mr join');
    await L.sleep(500);
    bots.S01.chat('/mr start');
    const aStarted = await L.waitChat(/MACE ROULETTE - 4 players/, 12000);
    for (const name of B) bots[name].chat('/mr join');
    await L.sleep(500);
    bots.S05.chat('/mr start');
    const bStarted = await L.waitChat(/MACE ROULETTE - 4 players/, 12000);
    const current = await status(rcon);
    const bothLive = /#1 (?:ROUND_INTRO|ASSASSIN_ANNOUNCE|MACE_TRAVEL|ATTACK|ROUND_RESOLVING|SHRINKING)/.test(current)
      && /#2 (?:ROUND_INTRO|ASSASSIN_ANNOUNCE|MACE_TRAVEL|ATTACK|ROUND_RESOLVING|SHRINKING)/.test(current);
    L.record('server shutdown is staged with two independently active matches',
      !!aStarted && !!bStarted && bothLive, current.replace(/\s+/g, ' ').slice(0, 320));
    L.record('match entry cleared all eight marker inventories before shutdown',
      [...A, ...B].every((name) => countDiamond(bots[name]) === 0));
    if (!aStarted || !bStarted || !bothLive) {
      rcon.close();
      for (const bot of Object.values(bots)) { try { bot.quit(); } catch (ignored) { } }
      process.exit(1);
    }

    const ended = Object.values(bots).map((bot) => new Promise((resolve) => {
      if (bot._client.ended) return resolve();
      bot.once('end', resolve);
      setTimeout(resolve, 40000);
    }));
    // /stop runs the actual Paper shutdown path. Do not await an RCON reply because the server is
    // expected to close the control socket while it exits.
    rcon.cmd('stop').catch(() => {});
    await Promise.all(ended);
    rcon.close();
    const passed = L.summary();
    process.exit(passed ? 0 : 1);
  } catch (error) {
    console.error('FATAL', error);
    for (const bot of Object.values(bots)) { try { bot.quit(); } catch (ignored) { } }
    try { rcon.close(); } catch (ignored) { }
    process.exit(2);
  }
})();
