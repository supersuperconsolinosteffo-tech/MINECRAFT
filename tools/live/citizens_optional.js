// Real Citizens runtime smoke test. Run only on the isolated CI/test server after a compatible
// Citizens2 build has loaded before Mace Roulette.
const L = require('./lib');
const NAME = 'NpcTest';
let bot;

(async () => {
  const rcon = L.rcon();
  try {
    await rcon.cmd(`op ${NAME}`);
    bot = await L.join(NAME);
    await L.sleep(500);
    L.resetChat();

    // Citizens' player-facing create command selects the NPC for its creator. Binding reads the
    // actual selected Citizens NPC through the optional reflective adapter.
    bot.chat('/npc create MaceRouletteTest');
    const created = await L.waitChat(/created|spawned|MaceRouletteTest/i, 8000);
    L.record('Citizens creates a selectable NPC through its real command', !!created,
      created?.[0] || 'no creation response');
    bot.chat('/mr npc bind');
    const bound = await L.waitChat(/Bound Citizens NPC id=\d+ uuid=/, 8000);
    L.record('Mace Roulette binds Citizens stable numeric ID and UUID', !!bound,
      bound?.[0] || 'no binding response');
    if (!bound) throw new Error('Selected NPC did not bind; cannot perform click test.');

    const npc = Object.values(bot.entities).find((entity) => entity.username === 'MaceRouletteTest');
    L.record('created Citizens NPC is streamed to the real test client', !!npc,
      npc ? `entity=${npc.id}` : 'NPC not visible to client');
    if (!npc) throw new Error('NPC not visible to player; cannot perform interaction test.');

    const opened = new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error('NPC click did not open the Mace Roulette selector')), 8000);
      bot.once('windowOpen', (window) => { clearTimeout(timer); resolve(window); });
    });
    bot.activateEntity(npc);
    const window = await opened;
    L.record('right-clicking the bound NPC opens the normal match selector',
      !!window && window.slots[49]?.name === 'nether_star',
      `quick-join=${window.slots[49]?.name || 'missing'}`);
    bot.closeWindow(window);

    bot.chat('/mr npc unbind');
    const unbound = await L.waitChat(/Unbound Citizens NPC id=\d+/, 8000);
    L.record('operator can unbind the selected NPC', !!unbound, unbound?.[0] || 'no unbind response');

    // Citizens failure is isolated: the actual plugin integration must have reported active before
    // this suite is invoked. It is not promoted to a hard dependency of the Paper plugin.
    bot.quit();
    rcon.close();
    setTimeout(() => process.exit(L.summary() ? 0 : 1), 500);
  } catch (error) {
    console.error('FATAL', error);
    if (bot) { try { bot.quit(); } catch (ignored) { } }
    try { rcon.close(); } catch (ignored) { }
    process.exit(2);
  }
})();
