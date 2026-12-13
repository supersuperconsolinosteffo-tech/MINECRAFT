// Disposable-server regression for two independent runtimes in one Paper JVM.
// Run only against a throw-away server: this suite changes arenas and player state.
const L = require('./lib');
const GROUP_A = ['Mra', 'Mrb', 'Mrc', 'Mrd'];
const GROUP_B = ['Mre', 'Mrf', 'Mrg', 'Mrh'];
const bots = {};

const record = (name, ok, detail = '') => L.record(name, !!ok, detail);
const joinQueue = async (names) => {
  for (const name of names) bots[name].chat('/mr join');
  await L.sleep(800);
};
const status = async (rcon) => L.clean(await rcon.cmd('maceroulette matches'));

(async () => {
  const rcon = L.rcon();
  await L.sleep(500);
  await rcon.cmd('maceroulette stop');
  await rcon.cmd('op Mra');
  await rcon.cmd('op Mre');
  await rcon.cmd('maceroulette setup');
  await L.sleep(1800);
  for (const name of [...GROUP_A, ...GROUP_B]) bots[name] = await L.join(name);

  await joinQueue(GROUP_A);
  bots.Mra.chat('/mr start');
  const firstStart = await L.waitChat(/MACE ROULETTE - 4 players/, 15000);
  record('first four start match #1', !!firstStart, firstStart?.[0] || 'no match-start message');
  await L.sleep(1000);

  await joinQueue(GROUP_B);
  const countdown = await L.waitChat(/Match starting in \d+s/, 5000);
  record('four more players enter a second joinable instance', !!countdown,
    countdown?.[0] || 'no second countdown');
  const queuedStatus = await status(rcon);
  record('status exposes both instance IDs and 4/8 queues',
    /#1/.test(queuedStatus) && /#2/.test(queuedStatus) && /#2 COUNTDOWN.*4\/8/.test(queuedStatus),
    queuedStatus.replace(/\s+/g, ' ').slice(0, 350));

  bots.Mre.chat('/mr start');
  const secondStart = await L.waitChat(/MACE ROULETTE - 4 players/, 15000);
  record('second match starts independently in the same server process', !!secondStart,
    secondStart?.[0] || 'no second match-start message');
  await L.sleep(1000);
  const activeStatus = await status(rcon);
  record('both matches remain independently active',
    /#1 (?:ROUND_INTRO|ASSASSIN_ANNOUNCE|MACE_TRAVEL|ATTACK|ROUND_RESOLVING|SHRINKING)/.test(activeStatus)
      && /#2 (?:ROUND_INTRO|ASSASSIN_ANNOUNCE|MACE_TRAVEL|ATTACK|ROUND_RESOLVING|SHRINKING)/.test(activeStatus),
    activeStatus.replace(/\s+/g, ' ').slice(0, 350));

  // A backend reconnect is intentionally a forfeit/spectator rejoin under current Mace Roulette
  // rules; it must not be admitted into another match or restore a second inventory snapshot.
  try { bots.Mrf.quit(); } catch (ignored) { }
  await L.sleep(1200);
  bots.Mrf = await L.join('Mrf');
  await L.sleep(900);
  record('disconnect/rejoin returns the player to their original match as a spectator',
    bots.Mrf.game.gameMode === 'spectator', `mode=${bots.Mrf.game.gameMode}`);

  // Stop only match #1 using its member/admin. Match #2 must keep ticking.
  bots.Mra.chat('/mr stop');
  await L.sleep(1800);
  const afterReset = await status(rcon);
  record('one match resets without clearing the other match',
    /#1 WAITING.*0\/8/.test(afterReset) && /#2 (?:ROUND_INTRO|ASSASSIN_ANNOUNCE|MACE_TRAVEL|ATTACK|ROUND_RESOLVING|SHRINKING)/.test(afterReset),
    afterReset.replace(/\s+/g, ' ').slice(0, 350));

  // The completed player must be sent to a different existing eligible ID, or a newly scaled-out
  // runtime. The resetting source cannot receive Play Again until its barrier has completed.
  bots.Mra.chat('/mr playagain');
  await L.sleep(1200);
  const playAgainStatus = await status(rcon);
  record('Play Again allocates outside the completed source runtime',
    /#3/.test(playAgainStatus) && /#3 (?:WAITING|COUNTDOWN).*1\/8/.test(playAgainStatus),
    playAgainStatus.replace(/\s+/g, ' ').slice(0, 420));

  // Back to Lobby is a local operation when no proxy destination is configured.
  bots.Mra.chat('/mr lobby');
  await L.sleep(800);
  record('Back to Lobby returns the player to the configured local lobby',
    bots.Mra.entity && bots.Mra.entity.position.y > 110,
    bots.Mra.entity ? `y=${bots.Mra.entity.position.y.toFixed(1)}` : 'player has no entity');

  await rcon.cmd('maceroulette stop');
  bots.Mre.chat('/mr stop');
  for (const bot of Object.values(bots)) { try { bot.quit(); } catch (ignored) { } }
  rcon.close();
  setTimeout(() => process.exit(L.summary() ? 0 : 1), 700);
})().catch((error) => {
  console.error('FATAL', error);
  for (const bot of Object.values(bots)) { try { bot.quit(); } catch (ignored) { } }
  process.exit(2);
});
