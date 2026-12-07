// BUG 5: the player counts in chat, in the action bar and in the boss bar must all use the same
// capacity - the configured maximum (8), never the start minimum (4).
//
// The reported bug was exactly this pair:
//   chat       "You joined the queue (1/8)"
//   action bar "Waiting for players (1/4)"
// so the suite reads both messages from the client and requires them to agree, digit for digit.
const L = require('./lib');
const fs = require('fs');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave', 'Erin', 'Frank', 'Grace', 'Hector'];
const EXTRA = 'Iris';
const CONFIG = '/tmp/mcrun/plugins/MaceRoulette/config.yml';

(async () => {
  const rcon = L.rcon();
  const sleep = L.sleep;
  await sleep(400);
  await rcon.cmd('maceroulette stop');
  await rcon.cmd('op Alice');
  await sleep(900);
  await rcon.cmd('maceroulette setup');
  await sleep(1600);

  // Start from the configuration the plugin ships, not from whatever a previous (interrupted) run
  // left behind: the suite edits min-players and a stale edit made a later run restore *that* file.
  const SHIPPED_CONFIG = fs.readFileSync(
    '/home/user/MINECRAFT/src/main/resources/config.yml', 'utf8');
  fs.writeFileSync(CONFIG, SHIPPED_CONFIG);
  await sleep(300);
  await rcon.cmd('maceroulette reload');
  await sleep(1200);

  const info = async () => L.clean(await rcon.cmd('maceroulette info'));
  const queueOf = async () => {
    const m = /Queue: (\d+)\/(\d+)/.exec(await info());
    return m ? { size: Number(m[1]), max: Number(m[2]) } : null;
  };
  const stateOf = async () => {
    const m = /State: (\w+)/.exec(await info());
    return m ? m[1] : 'UNKNOWN';
  };
  /** The text of the first boss bar a client is showing. */
  function bossText(bot) {
    const bar = (bot.bossBars || [])[0];
    if (!bar || !bar.title) return null;
    const t = bar.title;
    if (typeof t === 'string') return L.clean(t);
    if (typeof t.toString === 'function' && t.toString !== Object.prototype.toString) {
      const text = L.clean(t.toString());
      if (text && !/^\[object/.test(text)) return text;
    }
    const parts = [];
    const walk = (node) => {
      if (node == null) return;
      if (typeof node === 'string') { parts.push(node); return; }
      if (Array.isArray(node)) { node.forEach(walk); return; }
      if (typeof node === 'object') {
        if (typeof node.text === 'string') parts.push(node.text);
        if (node.extra) walk(node.extra);
      }
    };
    walk(t);
    return L.clean(parts.join('')) || null;
  }

  // the queue must be clean before the counts are meaningful
  for (let i = 0; i < 20 && (await queueOf()).size !== 0; i++) await sleep(300);
  const startQueue = await queueOf();
  L.record('the queue starts empty', startQueue.size === 0, `${startQueue.size}/${startQueue.max}`);

  /**
   * Text of a chat component.
   *
   * mineflayer hands the 1.21.1 action-bar and boss-bar components over as protodef *NBT nodes*
   * (`{type:'compound', value:{text:{type:'string', value:'...'}, extra:{...}}}`), not as plain
   * JSON, so the traversal has to understand both shapes.
   */
  function nbtText(node) {
    if (node == null) return '';
    if (typeof node === 'string') return node;
    if (typeof node === 'number' || typeof node === 'boolean') return String(node);
    if (Array.isArray(node)) return node.map(nbtText).join('');
    if (typeof node !== 'object') return '';
    if (node.type && node.value !== undefined) {
      if (node.type === 'compound') return nbtText(node.value);
      if (node.type === 'list') {
        const items = node.value && node.value.value;
        return Array.isArray(items) ? items.map(nbtText).join('') : '';
      }
      return nbtText(node.value);
    }
    let out = '';
    if (node.text !== undefined) out += nbtText(node.text);
    if (node.extra !== undefined) out += nbtText(node.extra);
    return out;
  }
  /** Every action bar line a client received (the packet is separate from chat on 1.21.1). */
  const actionBars = [];
  function watchActionBar(bot) {
    bot._client.on('action_bar', (p) => actionBars.push(L.clean(nbtText(p.text))));
  }

  const bots = {};
  /** Titles of the boss bars *created* for the client since the last reset (the ADD packet). */
  const bossAdds = [];
  const joinOne = async (name) => {
    bots[name] = await L.join(name);
    watchActionBar(bots[name]);
    bots[name]._client.on('boss_bar', (p) => {
      if (p.action === 0 && p.title !== undefined) {
        bossAdds.push(L.clean(nbtText(p.title)));
      }
    });
    await sleep(350);
    L.resetChat();
    actionBars.length = 0;
    bossAdds.length = 0;
    bots[name].chat('/mr join');
    const chat = await L.waitChat(/You joined the queue \((\d+)\/(\d+)\)/, 8000);
    // The action bar and the boss bar are separate packets sent right after the chat line, so both
    // are polled for a moment instead of being read at the instant the chat arrives.
    let bar = null;
    for (let i = 0; i < 25 && !bar; i++) {
      bar = /Waiting for players \((\d+)\/(\d+)\)/.exec(actionBars.join(' | '));
      if (!bar) await sleep(100);
    }
    // The boss bar is read from the ADD packet of this join, not from the live bar: the eighth
    // player completes the minimum, so the same tick that shows "Waiting for players (8/8)" also
    // starts the countdown and rewrites the title to "Starting in 30s".
    let boss = null;
    for (let i = 0; i < 25 && !boss; i++) {
      for (const title of bossAdds) {
        boss = /(\d+\/\d+)/.exec(title);
        if (boss) break;
      }
      if (!boss) await sleep(100);
    }
    return { chat, bar, boss: boss ? boss[1] : null, bossLine: bossAdds.join(' | ') };
  };

  // ============================================================ A. ONE TO EIGHT PLAYERS
  // min-players is temporarily raised to 8 so the queue stays in WAITING all the way to a full
  // queue; the shipped value (4) would start the countdown already at four.
  const original = fs.readFileSync(CONFIG, 'utf8');
  fs.writeFileSync(CONFIG, original.replace(/(\n\s*min-players:\s*)4(\s*)/, '$18$2'));
  await sleep(300);
  await rcon.cmd('maceroulette reload');
  await sleep(1200);
  L.record('the reloaded configuration reports the 8-player capacity',
    (await queueOf()).max === 8, `queue ${(await queueOf()).size}/8`);

  const details = [];
  let agree = true;
  for (let i = 0; i < NAMES.length; i++) {
    const { chat, bar, boss } = await joinOne(NAMES[i]);
    const want = `${i + 1}/8`;
    const chatOk = !!chat && `${chat[1]}/${chat[2]}` === want;
    const barOk = !!bar && `${bar[1]}/${bar[2]}` === want;
    const bossOk = boss === want;
    agree = agree && chatOk && barOk && bossOk;
    details.push(`${NAMES[i]} chat=${chat ? `${chat[1]}/${chat[2]}` : 'none'}`
      + ` bar=${bar ? `${bar[1]}/${bar[2]}` : 'none'} boss=${boss || 'none'}`);
  }
  L.record('chat, action bar and boss bar agree at every count 1..8 and all use the 8-player capacity',
    agree, details.join(' | '));

  // the 8th player completes the (raised) minimum: a countdown with all eight must start
  const countdown = await L.waitChat(/Match starting in (\d+)s - (\d+) players ready/, 15000);
  L.record('the countdown reports all eight queued players',
    !!countdown && Number(countdown[2]) === 8, countdown ? countdown[0] : 'no countdown message');
  await sleep(400);
  L.record('the countdown boss bar shows the countdown text',
    !!bossText(bots.Alice) && /Starting in \d+s/.test(bossText(bots.Alice)),
    bossText(bots.Alice) || 'no bar');

  // a ninth player must be refused, not silently overfill the queue
  const ninth = await L.join(EXTRA);
  await sleep(400);
  L.resetChat();
  ninth.chat('/mr join');
  const full = await L.waitChat(/queue is full/i, 6000);
  const queueAfterNinth = await queueOf();
  L.record('a 9th player is refused because the queue is full',
    !!full && queueAfterNinth.size === 8, full ? full[0] : `no message (queue ${queueAfterNinth.size})`);
  ninth.quit();
  await sleep(500);

  // leaving below the minimum cancels the countdown (still with the raised minimum)
  L.resetChat();
  for (const name of [NAMES[7], NAMES[6], NAMES[5], NAMES[4], NAMES[3]]) {
    bots[name].chat('/mr leave');
    await sleep(350);
  }
  const cancelled = await L.waitChat(/countdown cancelled/i, 9000);
  L.record('leaving below the minimum cancels the countdown', !!cancelled,
    cancelled ? cancelled[0] : 'no cancel message');
  const afterLeave = await queueOf();
  L.record('the queue size after those leaves is 3 (and still out of 8)',
    afterLeave.size === 3, `${afterLeave.size}/${afterLeave.max}`);

  // ============================================================ B. THE SHIPPED CONFIGURATION
  fs.writeFileSync(CONFIG, SHIPPED_CONFIG);
  await sleep(300);
  const mark = L.markLog(); // the plugin reports the configuration it loaded on every (re)load
  await rcon.cmd('maceroulette reload');
  await sleep(1200);
  {
    const cfg = fs.readFileSync(CONFIG, 'utf8');
    const fileOk = /min-players:\s*4(\s|$)/.test(cfg);
    const running = /Players: (\d+)-(\d+)/.exec(L.logSinceMark(mark)) || [];
    L.record('the shipped configuration is back in effect (minimum 4, maximum 8)',
      fileOk && running[1] === '4' && running[2] === '8',
      `file min-players=4: ${fileOk} | running: ${running[1] || '?'}-${running[2] || '?'}`);
  }

  L.resetChat();
  actionBars.length = 0;
  const { chat: rejoinChat, bar: rejoinBar } = await (async () => {
    bots[NAMES[3]].chat('/mr join');
    const chat = await L.waitChat(/You joined the queue \((\d+)\/(\d+)\)/, 8000);
    let bar = null;
    for (let i = 0; i < 30 && !bar; i++) {
      bar = /Waiting for players \((\d+)\/(\d+)\)/.exec(actionBars.join(' | '));
      if (!bar) await sleep(100);
    }
    return { chat, bar };
  })();
  L.record('with the shipped minimum (4) chat and action bar still agree at 4/8',
    !!rejoinChat && !!rejoinBar && `${rejoinChat[1]}/${rejoinChat[2]}` === '4/8'
      && `${rejoinBar[1]}/${rejoinBar[2]}` === '4/8',
    `chat=${rejoinChat ? rejoinChat[0] : 'none'} bar=${rejoinBar ? rejoinBar[0] : 'none'}`);

  const countdown4 = await L.waitChat(/Match starting in (\d+)s - (\d+) players ready/, 12000);
  L.record('the countdown starts again at the minimum with the real player count',
    !!countdown4 && Number(countdown4[2]) === 4, countdown4 ? countdown4[0] : 'no countdown');

  // ============================================================ C. MATCH AND BETWEEN MATCHES
  bots.Alice.chat('/mr start');
  const started = await L.waitChat(/MACE ROULETTE - \d+ players/, 45000);
  L.record('a 4-player match starts from the queue', !!started, started ? started[0] : 'no start');
  await sleep(900);
  const matchBar = bossText(bots.Alice);
  L.record('the in-match boss bar shows the round state, not a player capacity',
    !!matchBar && !/\/\d+\)/.test(matchBar), matchBar || 'no bar');

  await rcon.cmd('maceroulette stop');
  await sleep(2800);
  L.record('the server is back in WAITING after the match', (await stateOf()) === 'WAITING',
    `state=${await stateOf()}`);

  // between matches the counts must be consistent again, from a clean queue
  L.resetChat();
  actionBars.length = 0;
  bots.Alice.chat('/mr join');
  const betweenChat = await L.waitChat(/You joined the queue \((\d+)\/(\d+)\)/, 8000);
  let betweenBar = null;
  for (let i = 0; i < 30 && !betweenBar; i++) {
    betweenBar = /Waiting for players \((\d+)\/(\d+)\)/.exec(actionBars.join(' | '));
    if (!betweenBar) await sleep(100);
  }
  L.record('between matches the chat and the action bar agree again (1/8)',
    !!betweenChat && !!betweenBar && `${betweenChat[1]}/${betweenChat[2]}` === '1/8'
      && `${betweenBar[1]}/${betweenBar[2]}` === '1/8',
    `chat=${betweenChat ? betweenChat[0] : 'none'} bar=${betweenBar ? betweenBar[0] : 'none'}`);

  // ============================================================ D. NOTHING EVER SHOWS THE MINIMUM
  {
    const bad = [...L.chatTexts(), ...actionBars].filter((t) => /\(\d+\/4\)/.test(t));
    const barsSeen = Object.values(bots).map(bossText).filter(Boolean);
    const badBars = barsSeen.filter((t) => /\/4\)/.test(t));
    L.record('no UI ever showed the 4-player minimum as the capacity',
      bad.length === 0 && badBars.length === 0,
      [...bad.slice(0, 2), ...badBars.slice(0, 2)].join(' | ') || 'none found');
  }

  // ============================================================ E. UPGRADING AN EXISTING SERVER
  // The reported screenshot was taken on a server that had been started with an older release:
  // the jar was upgraded but plugins/MaceRoulette/messages.yml was not, so queue.waiting still said
  // {min} and the action bar below the chat line "(1/8)" read "(1/4)". This section reproduces that
  // exact file and proves the plugin now migrates it on start/reload.
  {
    const MESSAGES = '/tmp/mcrun/plugins/MaceRoulette/messages.yml';
    const shipped = fs.readFileSync(MESSAGES, 'utf8');
    // rebuild the 1.2.1 file: capacity placeholders back to {min}, and no version marker
    const legacy = shipped
      .split('\n')
      .filter((line) => !line.startsWith('messages-version:'))
      .map((line) => (line.startsWith('queue.waiting:') || line.startsWith('bossbar.waiting:')
        ? line.replace('{max}', '{min}') : line))
      .join('\n');
    fs.writeFileSync(MESSAGES, legacy);
    const markBefore = L.markLog();
    await rcon.cmd('maceroulette reload');
    await sleep(1400);

    const migrations = L.logSinceMark(markBefore).split('\n')
      .filter((line) => line.includes('[messages] Migrated'));
    L.record('an old messages.yml is migrated on reload (the screenshot scenario)',
      migrations.some((l) => l.includes('queue.waiting')) && migrations.some((l) => l.includes('bossbar.waiting')),
      migrations.map((l) => l.slice(l.indexOf('[messages]'))).join(' | ') || 'no migration logged');

    const after = fs.readFileSync(MESSAGES, 'utf8');
    const queueLine = after.split('\n').find((l) => l.startsWith('queue.waiting:')) || '';
    const bossLine = after.split('\n').find((l) => l.startsWith('bossbar.waiting:')) || '';
    L.record('the migrated file uses {max} for the capacity and keeps the version marker',
      queueLine.includes('{max}') && !queueLine.includes('{min}')
        && bossLine.includes('{max}') && !bossLine.includes('{min}')
        && /^messages-version:\s*1$/m.test(after),
      `${queueLine.trim()} / ${bossLine.trim()}`);

    const backups = fs.existsSync(MESSAGES + '.v0.bak');
    L.record('the previous messages.yml is kept as a .bak', backups,
      backups ? 'messages.yml.v0.bak' : 'missing');

    // and the UI really shows the capacity, on a client that joins after the migration
    const late = await L.join(EXTRA);
    watchActionBar(late);
    await sleep(400);
    actionBars.length = 0;
    L.resetChat();
    late.chat('/mr join');
    const lateChat = await L.waitChat(/You joined the queue \((\d+)\/(\d+)\)/, 8000);
    let lateBar = null;
    for (let i = 0; i < 25 && !lateBar; i++) {
      lateBar = /Waiting for players \((\d+)\/(\d+)\)/.exec(actionBars.join(' | '));
      if (!lateBar) await sleep(100);
    }
    L.record('after the migration the action bar agrees with the chat line (no 1/4 anymore)',
      !!lateChat && !!lateBar && `${lateChat[1]}/${lateChat[2]}` === `${lateBar[1]}/${lateBar[2]}`
        && lateBar[2] === '8',
      `chat=${lateChat ? lateChat[0] : 'none'} bar=${lateBar ? lateBar[0] : 'none'}`);
    late.quit();
    await sleep(400);
    // restore the shipped file so the rest of the battery sees a clean install
    fs.writeFileSync(MESSAGES, shipped);
    await rcon.cmd('maceroulette reload');
    await sleep(1200);
  }

  // make sure the temporary configuration edit never survives the suite
  fs.writeFileSync(CONFIG, SHIPPED_CONFIG);
  await rcon.cmd('maceroulette reload');
  await sleep(1200);

  for (const b of Object.values(bots)) { try { b.quit(); } catch (e) { /* gone */ } }
  await sleep(700);
  const ok = L.summary();
  rcon.close();
  setTimeout(() => process.exit(ok ? 0 : 1), 400);
})();
