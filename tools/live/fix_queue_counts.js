// Regression suite: the lobby player count must read "<current>/<capacity>" on EVERY surface.
//
// The bug this covers: chat announced (1/8) while the boss bar and the text above the hotbar
// announced (1/4) - the *minimum* to start a match, rendered where the *maximum* lobby capacity
// belongs. Chat, action bar and boss bar are three different packets:
//
//   chat        -> system_chat        (the join message)
//   above hotbar-> action_bar
//   boss bar    -> boss_bar           (action 0/2 carry the title)
//
// so this suite decodes each one separately and checks the numbers each one actually shows.
// It asserts on rendered text - what a player sees - not on a shared helper.
const L = require('./lib.js');

const rcon = L.rcon();
const sleep = L.sleep;

// Flattens the chat component the protocol hands back ({type:'compound', value:{...}}).
function flatten(node, out = []) {
  if (node == null) return out;
  if (typeof node === 'string') { out.push(node); return out; }
  if (Array.isArray(node)) { for (const n of node) flatten(n, out); return out; }
  if (typeof node !== 'object') return out;
  // Protocol wrapper {type, value}: the value is sometimes a string, sometimes an array of
  // further wrapped nodes (that array shape is easy to miss and silently drops the numbers).
  if ('type' in node && 'value' in node) {
    if (typeof node.value === 'string') out.push(node.value);
    else flatten(node.value, out);
    return out;
  }
  // Plain component container
  if (node.text !== undefined) flatten(node.text, out);
  if (node.extra !== undefined) flatten(node.extra, out);
  return out;
}
const plain = (node) => flatten(node).join('');

// Pulls "n/m" out of a rendered line. Returns {current, max} or null.
function ratio(text) {
  const m = /\(?(\d+)\s*\/\s*(\d+)\)?/.exec(text || '');
  return m ? { current: Number(m[1]), max: Number(m[2]) } : null;
}

(async () => {
  let bot;
  const actionBars = [];
  const bossTitles = [];
  const chatLines = [];
  try {
    const capacity = Number((/max-players:\s*(\d+)/.exec(
      require('fs').readFileSync('/tmp/mcrun/server.properties', 'utf8')) || [])[1] || 8);
    const configMax = Number((/max-players:\s*(\d+)/.exec(
      require('fs').readFileSync('/tmp/mcrun/plugins/MaceRoulette/config.yml', 'utf8')) || [])[1] || 0);
    const configMin = Number((/min-players:\s*(\d+)/.exec(
      require('fs').readFileSync('/tmp/mcrun/plugins/MaceRoulette/config.yml', 'utf8')) || [])[1] || 0);

    bot = await L.join('Alice');
    bot._client.on('action_bar', (p) => actionBars.push({ at: Date.now(), text: plain(p.text) }));
    // Boss bar actions: 0 = ADD, 1 = REMOVE, 2 = UPDATE_HEALTH, 3 = UPDATE_TITLE, 4 = UPDATE_STYLE,
    // 5 = UPDATE_FLAGS. A title change arrives as 3 - watching only 0/2 misses every update after
    // the bar is created, which is exactly what made this look like a stuck boss bar.
    bot._client.on('boss_bar', (p) => {
      const isTitle = p.action === 0 || p.action === 3;
      if (isTitle && p.title) bossTitles.push({ at: Date.now(), text: plain(p.title) });
    });
    await sleep(1500);

    const mark = L.markLog();
    // one player joins: still WAITING, because the minimum to start is higher than 1
    bot.chat('/mr join');
    await sleep(3500);

    const chat = L.chatTexts().filter((t) => /joined the queue/i.test(t)).pop() || '';
    chatLines.push(chat);

    const bar = actionBars.length ? actionBars[actionBars.length - 1].text : '';
    const boss = bossTitles.length ? bossTitles[bossTitles.length - 1].text : '';

    // ---- the three surfaces, compared against each other and against the capacity
    const rChat = ratio(chat);
    const rBar = ratio(bar);
    const rBoss = ratio(boss);

    L.record('the above-hotbar waiting text was received (action_bar packet)', !!bar,
      bar ? `"${bar}"` : 'no action_bar packet seen');
    L.record('the boss bar waiting title was received (boss_bar packet)', !!boss,
      boss ? `"${boss}"` : 'no boss_bar title seen');
    L.record('the chat join message was received', !!chat, chat || 'no chat line');

    L.record('chat shows the current count against the CAPACITY',
      !!rChat && rChat.max === configMax && rChat.current === 1,
      rChat ? `${rChat.current}/${rChat.max} (capacity ${configMax})` : 'no ratio in chat');
    L.record('the above-hotbar text shows the current count against the CAPACITY',
      !!rBar && rBar.max === configMax && rBar.current === 1,
      rBar ? `${rBar.current}/${rBar.max} (capacity ${configMax})` : 'no ratio above hotbar');
    L.record('the boss bar shows the current count against the CAPACITY',
      !!rBoss && rBoss.max === configMax && rBoss.current === 1,
      rBoss ? `${rBoss.current}/${rBoss.max} (capacity ${configMax})` : 'no ratio in boss bar');

    // ---- the actual bug: the minimum must never appear as the denominator
    L.record('no surface shows the minimum-to-start where the capacity belongs',
      rBar && rBoss && rBar.max !== configMin && rBoss.max !== configMin,
      `min=${configMin} max=${configMax} bar=${rBar && rBar.max} boss=${rBoss && rBoss.max}`);

    L.record('all three surfaces agree on the same n/m',
      !!rChat && !!rBar && !!rBoss
        && rChat.max === rBar.max && rBar.max === rBoss.max
        && rChat.current === rBar.current && rBar.current === rBoss.current,
      `chat=${chat && ratio(chat) && `${ratio(chat).current}/${ratio(chat).max}`} `
      + `bar=${rBar && `${rBar.current}/${rBar.max}`} boss=${rBoss && `${rBoss.current}/${rBoss.max}`}`);

    // ---- and it keeps up: a second player must move the numbers on every surface
    const bot2 = await L.join('Bob');
    bot2.chat('/mr join');
    await sleep(2500);
    const bar2 = actionBars.length ? actionBars[actionBars.length - 1].text : '';
    const boss2 = bossTitles.length ? bossTitles[bossTitles.length - 1].text : '';
    const rBar2 = ratio(bar2);
    const rBoss2 = ratio(boss2);
    L.record('after a second player every surface counts 2',
      !!rBar2 && rBar2.current === 2 && rBar2.max === configMax
        && !!rBoss2 && rBoss2.current === 2 && rBoss2.max === configMax,
      `bar=${bar2} boss=${boss2}`);
    try { bot2.quit(); } catch (_) {}
  } catch (e) {
    L.record('suite ran to completion', false, e && e.message ? e.message : String(e));
  } finally {
    try { bot && bot.quit(); } catch (_) {}
    const ok = L.summary();
    rcon.close();
    process.exit(ok ? 0 : 1);
  }
})();
