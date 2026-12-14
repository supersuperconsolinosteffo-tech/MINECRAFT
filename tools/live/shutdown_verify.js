// Reconnects after an active-match Paper shutdown and verifies that each player's pre-match
// inventory snapshot was restored and saved before the server process exited.
const L = require('./lib');
const NAMES = ['S01', 'S02', 'S03', 'S04', 'S05', 'S06', 'S07', 'S08'];
const bots = {};
const count = (bot, name) => bot.inventory.items().filter((item) => item.name === name)
  .reduce((sum, item) => sum + item.count, 0);

(async () => {
  const rcon = L.rcon();
  try {
    for (const name of NAMES) bots[name] = await L.join(name);
    await L.sleep(700);
    const markerResults = NAMES.map((name, index) => count(bots[name], 'diamond') === index + 1);
    L.record('Paper restart restored each online participant original inventory snapshot',
      markerResults.every(Boolean), NAMES.map((name, index) => `${name}:${count(bots[name], 'diamond')}/${index + 1}`).join(' '));
    const itemStatuses = [];
    for (const name of NAMES) {
      itemStatuses.push(L.clean(await rcon.cmd(`mrprobe item-status ${name}`)));
    }
    const itemCounts = itemStatuses.map((status) => {
      const match = status.match(/hubReturn=(\d+) gameMace=(\d+) windCharge=(\d+) gameSwap=(\d+) ordinaryMace=(\d+)/);
      return match ? match.slice(1).map(Number) : null;
    });
    L.record('shutdown cleanup removes match-tagged gear and preserves one tagged lobby return mace',
      itemCounts.every((counts) => counts && counts[0] === 1
        && counts[1] === 0 && counts[2] === 0 && counts[3] === 0 && counts[4] === 0),
      itemStatuses.map((status, index) => `${NAMES[index]}:${status}`).join(' | '));
    const states = L.clean(await rcon.cmd('maceroulette matches'));
    L.record('all runtimes restart in an allocatable WAITING state',
      !/#\d+ (?:RESETTING|COMPLETE|ATTACK|ROUND_INTRO|COUNTDOWN)/.test(states)
        && /#1 WAITING/.test(states), states.replace(/\s+/g, ' ').slice(0, 320));
    for (const bot of Object.values(bots)) { try { bot.quit(); } catch (ignored) { } }
    rcon.close();
    setTimeout(() => process.exit(L.summary() ? 0 : 1), 500);
  } catch (error) {
    console.error('FATAL', error);
    for (const bot of Object.values(bots)) { try { bot.quit(); } catch (ignored) { } }
    try { rcon.close(); } catch (ignored) { }
    process.exit(2);
  }
})();
