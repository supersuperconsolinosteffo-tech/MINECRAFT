// Real Paper acceptance run: lobby setup, selector, two isolated matches, independent cleanup,
// allocation/reuse, and the per-match capacity boundary. Disposable servers only.
const L = require('./lib');
const GROUP_A = ['Mra', 'Mrb', 'Mrc', 'Mrd'];
const GROUP_B = ['Mre', 'Mrf', 'Mrg', 'Mrh'];
const ALL = [...GROUP_A, ...GROUP_B];
const bots = {};

const record = (name, ok, detail = '') => L.record(name, !!ok, detail);
const status = async (rcon) => L.clean(await rcon.cmd('maceroulette matches'));
const row = (text, id) => text.split(/[\n,]+/).find((line) => line.includes(`#${id} `)) || '';
const online = async (rcon, predicate, timeout = 15000) => {
  const end = Date.now() + timeout;
  let current = '';
  while (Date.now() < end) {
    current = await status(rcon);
    if (predicate(current)) return current;
    await L.sleep(400);
  }
  return current;
};
const count = (bot, item) => bot.inventory.items()
  .filter((stack) => stack.name === item).reduce((sum, stack) => sum + stack.count, 0);

async function selectMenuItem(bot, slot, expectedName) {
  const opened = new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error(`${bot.username}: selector did not open`)), 8000);
    bot.once('windowOpen', (window) => { clearTimeout(timer); resolve(window); });
  });
  bot.chat('/mr menu');
  const window = await opened;
  const item = window.slots[slot];
  const matches = !!item && (!expectedName || item.name === expectedName);
  if (!matches) {
    try { bot.closeWindow(window); } catch (ignored) { }
    throw new Error(`${bot.username}: selector slot ${slot} was ${item?.name || 'empty'}, expected ${expectedName}`);
  }
  await bot.clickWindow(slot, 0, 0);
  await L.sleep(300);
  return item;
}

(async () => {
  const rcon = L.rcon();
  try {
    await L.sleep(500);
    await rcon.cmd('maceroulette stop');
    await rcon.cmd('op Mra');
    await rcon.cmd('op Mre');
    L.resetChat();
    bots.Mra = await L.join('Mra');
    await L.sleep(600);
    record('status sidebar is sent to a real client',
      bots.Mra.scoreboard?.sidebar?.name === 'mrstatus',
      `sidebar=${bots.Mra.scoreboard?.sidebar?.name || 'none'}`);

    // Follow the owner guide on a clean generated data folder, using only in-game commands.
    await rcon.cmd('tp Mra 0.5 121 40.5');
    bots.Mra.chat('/mr setlobby');
    const lobbySet = await L.waitChat(/Lobby location set to your position/, 8000);
    await rcon.cmd('tp Mra 0.5 101 0.5');
    bots.Mra.chat('/mr setcenter');
    const centerSet = await L.waitChat(/Arena center set to/, 8000);
    bots.Mra.chat('/mr setup');
    const setupDone = await L.waitChat(/Setup complete: arena and lobby generated/, 15000);
    bots.Mra.chat('/mr join');
    await L.sleep(400);
    await rcon.cmd('tp Mra 15 130 55');
    bots.Mra.chat('/mr leave');
    const fallbackNotice = await L.waitChat(/custom hub is unset or unavailable/, 8000);
    await L.sleep(350);
    const localFallback = bots.Mra.entity && Math.abs(bots.Mra.entity.position.x - 0.5) < 1
      && Math.abs(bots.Mra.entity.position.y - 120) < 1 && Math.abs(bots.Mra.entity.position.z - 40.5) < 1;
    record('no-hub queue departure falls back to the generated local waiting area with an explanation',
      !!fallbackNotice && localFallback,
      `notice=${!!fallbackNotice}; local=${localFallback}; pos=${bots.Mra.entity?.position}`);
    await rcon.cmd('tp Mra 4.5 120 40.5 45 10');
    bots.Mra.chat('/mr sethub');
    const hubSet = await L.waitChat(/Central return hub set in/, 8000);
    const generated = process.env.MR_PLUGIN_DIR
      ? require('fs').existsSync(`${process.env.MR_PLUGIN_DIR}/config.yml`)
        && require('fs').existsSync(`${process.env.MR_PLUGIN_DIR}/messages.yml`)
      : true;
    record('clean install generated config and setup works using the documented owner flow',
      !!lobbySet && !!centerSet && !!setupDone && !!hubSet && generated,
      `lobby=${!!lobbySet} center=${!!centerSet} setup=${!!setupDone} hub=${!!hubSet} config=${generated}`);

    // Existing connected clients are not the representative new-player experience: move the
    // operator into the generated lobby and reconnect, then join the remaining clients after setup.
    await rcon.cmd('tp Mra 0.5 120 40.5');
    bots.Mra.quit();
    await L.sleep(400);
    bots.Mra = await L.join('Mra');
    for (const name of ALL.filter((playerName) => playerName !== 'Mra')) {
      bots[name] = await L.join(name);
    }
    await L.sleep(1000);
    const compasses = ALL.every((name) => count(bots[name], 'compass') > 0);
    record('fresh lobby joins after documented setup receive the selector compass', compasses,
      ALL.map((name) => `${name}:${count(bots[name], 'compass')}@${bots[name].entity.position.x.toFixed(1)},${bots[name].entity.position.z.toFixed(1)}`).join(' '));

    // Capture ordinary survival inventory before entering the game, so Match A cleanup must
    // restore only A's snapshots while Match B keeps its own match inventory.
    for (const name of ALL) await rcon.cmd(`give ${name} minecraft:diamond 1`);
    await L.sleep(300);
    record('all eight clients received pre-match inventory markers',
      ALL.every((name) => count(bots[name], 'diamond') === 1));

    for (const name of GROUP_A) await selectMenuItem(bots[name], 49, 'nether_star');
    let current = await online(rcon, (text) => /#1 COUNTDOWN.*4\/8/.test(text), 6000);
    record('four players create Match A and enter its countdown', /#1 COUNTDOWN.*4\/8/.test(current), row(current, 1));

    // A COUNTDOWN remains joinable. One of Match B's clients temporarily joins Match A through
    // its selector entry, then leaves; the countdown stays active and its start notice is not reset.
    const countdownNotices = () => L.chatTexts().filter((line) => /Match starting in \d+s/.test(line)).length;
    const noticesBefore = countdownNotices();
    await selectMenuItem(bots.Mre, 10, 'yellow_concrete');
    current = await online(rcon, (text) => /#1 COUNTDOWN.*5\/8/.test(text), 6000);
    await rcon.cmd('tp Mre 15 130 55');
    await selectMenuItem(bots.Mre, 4, 'barrier');
    await L.sleep(500);
    current = await status(rcon);
    const queueLeaveHub = bots.Mre.entity && Math.abs(bots.Mre.entity.position.x - 4.5) < 1
      && Math.abs(bots.Mre.entity.position.y - 120) < 1 && Math.abs(bots.Mre.entity.position.z - 40.5) < 1;
    record('selector Leave Queue is state-revalidated, removes the queued player, and returns to exact custom hub',
      /#1 COUNTDOWN.*4\/8/.test(current) && countdownNotices() === noticesBefore && queueLeaveHub,
      `${row(current, 1)}; hub=${queueLeaveHub}; pos=${bots.Mre.entity?.position}; countdown notices ${noticesBefore}->${countdownNotices()}`);

    bots.Mra.chat('/mr start');
    const firstStart = await L.waitChat(/MACE ROULETTE - 4 players/, 12000);
    record('Match A starts immediately with four players', !!firstStart, firstStart?.[0] || 'no start message');
    await selectMenuItem(bots.Mra, 4, 'barrier');
    current = await status(rcon);
    const stillInMatch = /#1 (?:ROUND_INTRO|ASSASSIN_ANNOUNCE|MACE_TRAVEL|ATTACK).*4\/4/.test(current)
      && bots.Mra.game.gameMode === 'survival' && bots.Mra.entity && bots.Mra.entity.position.y < 110;
    record('selector Leave Queue does not forfeit or teleport an active participant', stillInMatch,
      `${row(current, 1)}; mode=${bots.Mra.game.gameMode}; y=${bots.Mra.entity?.position.y}`);

    // Use Quick Join for the first B member (which creates a new runtime), then select Match #2
    // explicitly for the remaining three, proving both selector admission paths.
    await selectMenuItem(bots.Mre, 49, 'nether_star');
    for (const name of GROUP_B.slice(1)) await selectMenuItem(bots[name], 11, 'lime_concrete');
    current = await online(rcon, (text) => /#2 COUNTDOWN.*4\/8/.test(text), 8000);
    record('other four players are allocated to isolated Match B via Match #2',
      /#1 (?:ROUND_INTRO|ASSASSIN_ANNOUNCE|MACE_TRAVEL|ATTACK|ROUND_RESOLVING|SHRINKING)/.test(current)
        && /#2 COUNTDOWN.*4\/8/.test(current), current.replace(/\s+/g, ' ').slice(0, 260));

    bots.Mre.chat('/mr start');
    const secondStart = await L.waitChat(/MACE ROULETTE - 4 players/, 12000);
    record('Match B starts independently in the same Paper process', !!secondStart,
      secondStart?.[0] || 'no start message');
    current = await online(rcon, (text) => /#1 (?:ROUND_INTRO|ASSASSIN_ANNOUNCE|MACE_TRAVEL|ATTACK|ROUND_RESOLVING|SHRINKING)/.test(text)
      && /#2 (?:ROUND_INTRO|ASSASSIN_ANNOUNCE|MACE_TRAVEL|ATTACK|ROUND_RESOLVING|SHRINKING)/.test(text), 10000);
    record('both match runtimes are simultaneously active',
      /#1 (?:ROUND_INTRO|ASSASSIN_ANNOUNCE|MACE_TRAVEL|ATTACK|ROUND_RESOLVING|SHRINKING)/.test(current)
        && /#2 (?:ROUND_INTRO|ASSASSIN_ANNOUNCE|MACE_TRAVEL|ATTACK|ROUND_RESOLVING|SHRINKING)/.test(current),
      current.replace(/\s+/g, ' ').slice(0, 280));

    // Both active match APIs must be in ATTACK long enough to exercise real event routing and
    // inventory isolation. CI extends attack duration after checking the shipped default config.
    current = await online(rcon, (text) => /#1 ATTACK/.test(text) && /#2 ATTACK/.test(text), 18000);
    const bothAttacking = /#1 ATTACK/.test(current) && /#2 ATTACK/.test(current);
    record('both independent round timers reach ATTACK', bothAttacking, current.replace(/\s+/g, ' ').slice(0, 260));

    if (bothAttacking) {
      const healthBefore = bots.Mre.health;
      const crossDamage = await rcon.cmd('damage Mre 1 minecraft:player_attack by Mra');
      await L.sleep(250);
      const damageAttemptRejectedOrApplied = /applied .*damage to Mre|invulnerable to the given damage type/i.test(L.clean(crossDamage));
      record('real server damage event from Match A cannot damage Match B',
        damageAttemptRejectedOrApplied && Math.abs(bots.Mre.health - healthBefore) < 0.01,
        `recognized=${damageAttemptRejectedOrApplied}; health ${healthBefore}->${bots.Mre.health}; ${L.clean(crossDamage).slice(0, 140)}`);
    }

    const groupASwapBefore = GROUP_A.reduce((sum, name) => sum + count(bots[name], 'echo_shard'), 0);
    const groupBSwapBefore = GROUP_B.reduce((sum, name) => sum + count(bots[name], 'echo_shard'), 0);
    bots.Mra.chat('/swap');
    await L.sleep(350);
    const groupASwapAfter = GROUP_A.reduce((sum, name) => sum + count(bots[name], 'echo_shard'), 0);
    const groupBSwapAfter = GROUP_B.reduce((sum, name) => sum + count(bots[name], 'echo_shard'), 0);
    record('Match A inventory action consumes only its own swap item',
      groupASwapBefore === 4 && groupASwapAfter === 3 && groupBSwapBefore === 4 && groupBSwapAfter === 4,
      `A ${groupASwapBefore}->${groupASwapAfter}; B ${groupBSwapBefore}->${groupBSwapAfter}`);

    const matchBStateBefore = row(await status(rcon), 2).split(/\s+/)[1];
    bots.Mrf.quit();
    await L.sleep(900);
    bots.Mrf = await L.join('Mrf');
    await L.sleep(700);
    record('disconnect/reconnect is routed to its original Match B as spectator',
      bots.Mrf.game.gameMode === 'spectator', `mode=${bots.Mrf.game.gameMode}`);
    const bInventoryBefore = GROUP_B.map((name) => count(bots[name], 'echo_shard')).join(',');

    // Stop only A. This must restore its survival markers and not touch B's running instance,
    // B's swap inventories, timers, or participant state.
    bots.Mra.chat('/mr stop');
    await L.sleep(1200);
    current = await status(rcon);
    const restoredA = GROUP_A.every((name) => count(bots[name], 'diamond') === 1);
    const returnedA = GROUP_A.every((name) => bots[name].entity
      && Math.abs(bots[name].entity.position.x - 4.5) < 1
      && Math.abs(bots[name].entity.position.y - 120) < 1
      && Math.abs(bots[name].entity.position.z - 40.5) < 1);
    const untouchedB = GROUP_B.every((name) => count(bots[name], 'diamond') === 0)
      && GROUP_B.map((name) => count(bots[name], 'echo_shard')).join(',') === bInventoryBefore;
    record('Match A restores its players while Match B inventories remain isolated',
      /#1 WAITING.*0\/8/.test(current) && /#2 (?:ROUND_INTRO|ASSASSIN_ANNOUNCE|MACE_TRAVEL|ATTACK|ROUND_RESOLVING|SHRINKING)/.test(current)
        && restoredA && returnedA && untouchedB,
      `${row(current, 1)} | ${row(current, 2)}; A restored=${restoredA}, returned=${returnedA} B untouched=${untouchedB}`);
    record('Match B state/timer remains live after Match A cleanup',
      /#2 (?:ROUND_INTRO|ASSASSIN_ANNOUNCE|MACE_TRAVEL|ATTACK|ROUND_RESOLVING|SHRINKING)/.test(current)
        && matchBStateBefore !== 'WAITING', row(current, 2));

    // Safe reuse after cleanup, followed by Play Again which excludes the source when possible.
    bots.Mrb.chat('/mr join');
    await L.sleep(350);
    current = await status(rcon);
    record('a cleaned arena can be reused before any new runtime is allocated', /#1 COUNTDOWN.*1\/8|#1 WAITING.*1\/8/.test(current), row(current, 1));
    bots.Mrb.chat('/mr leave');
    await L.sleep(350);
    bots.Mre.chat('/mr stop');
    current = await online(rcon, (text) => /#2 WAITING.*0\/8/.test(text), 8000);
    bots.Mra.chat('/mr playagain');
    current = await online(rcon, (text) => /#2 (?:WAITING|COUNTDOWN).*1\/8/.test(text), 5000);
    record('Play Again avoids its previous match when another instance is available',
      /#2 (?:WAITING|COUNTDOWN).*1\/8/.test(current), row(current, 2));
    bots.Mra.chat('/mr lobby');
    await L.sleep(500);
    record('Back to Lobby returns to the configured local lobby',
      bots.Mra.entity && Math.abs(bots.Mra.entity.position.y - 120) < 3,
      bots.Mra.entity ? `y=${bots.Mra.entity.position.y.toFixed(1)}` : 'no player entity');

    // Stop primary Match #1, then fill it to its eight-player cap. A ninth test client explicitly
    // tries #1; the selector must reject it rather than exceed capacity or corrupt the queue.
    await rcon.cmd('maceroulette stop');
    for (const name of ALL) await selectMenuItem(bots[name], 10);
    current = await online(rcon, (text) => /#1 COUNTDOWN.*8\/8/.test(text), 8000);
    record('eight clients fit exactly in one match instance', /#1 COUNTDOWN.*8\/8/.test(current), row(current, 1));
    bots.Mri = await L.join('Mri');
    await L.sleep(250);
    await selectMenuItem(bots.Mri, 10, 'orange_concrete');
    await L.sleep(300);
    current = await status(rcon);
    record('ninth player cannot enter a full eight-player instance',
      /#1 COUNTDOWN.*8\/8/.test(current) && !/#1 .*9\/8/.test(current), row(current, 1));
    bots.Mra.chat('/mr start');
    const eightStart = await L.waitChat(/MACE ROULETTE - 8 players/, 12000);
    record('an eight-player match starts successfully', !!eightStart, eightStart?.[0] || 'no start message');

    // Inject one invalid block-data journal entry through a test-only Paper plugin. Real journal
    // restore fails and remains RESETTING; the normal /mr repair command retries, and the selector
    // must stay closed during both RESETTING and COMPLETE until the next scheduler turn.
    const probeStart = L.clean(await rcon.cmd('mrprobe fail-reset 1 Mri'));
    let probeResult = '';
    const probeDeadline = Date.now() + 15000;
    while (Date.now() < probeDeadline) {
      probeResult = L.clean(await rcon.cmd('mrprobe status'));
      if (/retryStable=true/.test(probeResult)) break;
      await L.sleep(300);
    }
    const barrierPass = /reset=true/.test(probeResult) && /deniedReset=true/.test(probeResult)
      && /failedRetryHeld=true/.test(probeResult) && /complete=true/.test(probeResult)
      && /deniedComplete=true/.test(probeResult) && /waiting=true/.test(probeResult)
      && /reopened=true/.test(probeResult) && /retryStable=true/.test(probeResult);
    record('failed cleanup remains blocked, repair succeeds, allocation opens only after COMPLETE',
      barrierPass && /PROBE_STARTED/.test(probeStart), `${probeResult} / ${probeStart.slice(0, 180)}`);

    for (const bot of Object.values(bots)) { try { bot.quit(); } catch (ignored) { } }
    rcon.close();
    setTimeout(() => process.exit(L.summary() ? 0 : 1), 600);
  } catch (error) {
    console.log(`::error title=Multi-match suite fatal::${String(error).replace(/%/g, '%25').replace(/[\r\n]/g, ' ')}`);
    console.error('FATAL', error);
    for (const bot of Object.values(bots)) { try { bot.quit(); } catch (ignored) { } }
    try { rcon.close(); } catch (ignored) { }
    process.exit(2);
  }
})();
