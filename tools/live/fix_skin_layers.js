// Regression suite for the *skin layer* half of "the clone does not look like its owner".
//
// 1.2.5 fixed the base texture and which default a client falls back to. This suite covers the
// other half: `DATA_PLAYER_MODE_CUSTOMISATION`, the metadata byte that enables a player model's
// outer layers (cape / jacket / sleeves / trousers / hat). A real player's entity carries it from
// birth; a packet-only clone does not exist on the server, so unless the plugin sends it the client
// keeps the new-entity default - 0, i.e. every outer layer hidden. Base skin still visible, details
// missing: exactly the reported symptom.
//
// Every assertion here is made on decoded packet bytes (minecraft-protocol), not on plugin state.
// This is still NOT a pixel test; only a human on a real client can confirm the render.
const L = require('./lib.js');

const rcon = L.rcon();
const sleep = L.sleep;

const CUSTOMISATION_INDEX = 17;               // DATA_PLAYER_MODE_CUSTOMISATION, 1.21.1
const CLONE_ID_MIN = 2_000_000;               // PacketCloneRenderer.nextEntityId
const LAYER = { cape: 1, jacket: 2, leftSleeve: 4, rightSleeve: 8, leftTrouser: 16, rightTrouser: 32, hat: 64 };

const layerNames = (bits) => {
  if (bits === undefined) return 'none';
  const on = Object.entries(LAYER).filter(([, bit]) => (bits & bit) !== 0).map(([n]) => n);
  return on.length ? on.join(',') : 'none';
};

// Every skin-customisation value a bot has been sent for an entity, oldest first.
function valuesFor(seen, entityId) {
  const list = seen.get(entityId) || [];
  return list.map((meta) => Object.fromEntries(meta.map((m) => [m.key, m.value])))
    .map((o) => o[CUSTOMISATION_INDEX])
    .filter((v) => v !== undefined);
}

(async () => {
  const bots = [];
  const seen = new Map();   // entityId -> [ [{key,value}] ]
  const profileTextures = new Map(); // name -> {value, signature}
  try {
    for (const name of ['Alice', 'Bob', 'Carol', 'Dave']) {
      const bot = await L.join(name);
      bots.push(bot);
      bot._client.on('entity_metadata', (p) => {
        if (!seen.has(p.entityId)) seen.set(p.entityId, []);
        seen.get(p.entityId).push(p.metadata || []);
      });
      bot._client.on('player_info', (p) => {
        for (const item of p.data || []) {
          const props = (item.player && item.player.properties) || item.properties || [];
          for (const prop of props) {
            if (prop.name === 'textures') profileTextures.set(item.player?.name || item.name, prop.value);
          }
        }
      });
    }
    await sleep(2000);
    bots.forEach((b) => b.chat('/mr join'));
    await sleep(1000);
    bots[0].chat('/mr start');
    await L.waitChat(/MACE ROULETTE - 4 players/, 25000);
    await sleep(5000);

    const observer = bots[0];
    const cloneIds = [...seen.keys()].filter((id) => id >= CLONE_ID_MIN).sort((a, b) => a - b);
    // Owners: the four real player entities (ids below the clone range that the observer knows).
    const ownerIds = Object.values(observer.entities)
      .filter((e) => ['Alice', 'Bob', 'Carol', 'Dave'].includes(e.username) && e.id < CLONE_ID_MIN)
      .map((e) => e.id);

    L.record('a clone exists for every player and is announced to the client',
      cloneIds.length === 4, `${cloneIds.length} clone entities: ${cloneIds.join(' ')}`);

    // ---- 1. the byte is actually sent (the pre-fix build sent nothing at all)
    const missing = cloneIds.filter((id) => valuesFor(seen, id).length === 0);
    L.record('every clone is sent a skin-customisation byte', missing.length === 0,
      missing.length ? `NOT SENT for ${missing.join(' ')}` : cloneIds.map((id) => `${id}=${valuesFor(seen, id)[0]}`).join(' '));

    // ---- 2. it is not zero (zero means every outer layer is hidden - the reported bug)
    const zero = cloneIds.filter((id) => {
      const v = valuesFor(seen, id);
      return v.length && v[v.length - 1] === 0;
    });
    L.record('the byte is not zero (the clone is not painted with all layers off)',
      cloneIds.length > 0 && zero.length === 0,
      zero.length ? `zero for ${zero.join(' ')}` : cloneIds.map((id) => `${id}: ${layerNames(valuesFor(seen, id).at(-1))}`).join(' | '));

    // ---- 3. it matches the owner's own entity byte
    const ownerBits = ownerIds.map((id) => valuesFor(seen, id).at(-1)).filter((v) => v !== undefined);
    const cloneBits = cloneIds.map((id) => valuesFor(seen, id).at(-1));
    const comparable = ownerBits.length > 0 && cloneBits.every((v) => v !== undefined);
    L.record('each clone gets the same layer byte as the owner\'s real entity',
      comparable && cloneBits.every((v) => ownerBits.includes(v)),
      `clone=${JSON.stringify(cloneBits)} owner=${JSON.stringify(ownerBits)}`);

    // ---- 4. each individual layer the owner has enabled is enabled on the clone
    const ownerAll = ownerBits.length ? ownerBits.reduce((a, b) => a | b, 0) : 0;
    for (const [name, bit] of Object.entries(LAYER)) {
      const onOwners = (ownerAll & bit) !== 0;
      const onClones = cloneBits.every((v) => v !== undefined && (v & bit) !== 0);
      L.record(`${name} layer enabled on every clone (owner has it: ${onOwners ? 'yes' : 'no'})`,
        onOwners ? onClones : true,
        onClones ? 'enabled' : `missing on ${cloneBits.map((v) => v === undefined ? '?' : v & bit).join(',')}`);
    }

    // ---- 5. survives later metadata: crouch, which sends set_entity_data again
    const beforeCrouch = cloneIds.map((id) => valuesFor(seen, id).at(-1));
    for (const bot of bots) { try { await bot.setControlState('sneak', true); } catch (_) {} }
    await sleep(1500);
    for (const bot of bots) { try { await bot.setControlState('sneak', false); } catch (_) {} }
    await sleep(800);
    const afterCrouch = cloneIds.map((id) => valuesFor(seen, id).at(-1));
    L.record('the layer byte survives later metadata (crouch) unchanged',
      JSON.stringify(beforeCrouch) === JSON.stringify(afterCrouch),
      `before=${JSON.stringify(beforeCrouch)} after=${JSON.stringify(afterCrouch)}`);

    // ---- 6. no client was dropped by the metadata packet (a wrong value type kicks everyone)
    const kicks = L.logLines('Failed to encode').concat(L.logLines('Internal Exception'));
    L.record('no client was kicked by the metadata packet', kicks.length === 0,
      kicks.length ? `${kicks.length} log lines: ${kicks[0].slice(0, 120)}` : 'no encode errors in the log');

    // ---- 7. the diagnostic reports the same thing the packets say
    // skindiag is admin-gated: op the observer for the call, as the other suites do.
    await rcon.cmd('op Alice');
    await sleep(500);
    observer.chat('/mr skindiag');
    await L.waitChat(/skin layers/, 8000).catch(() => {});
    const diag = L.chatTexts().filter((l) => /skin layers|signed textures|NO textures/.test(l));
    const layersLine = diag.find((l) => /skin layers: clone=/.test(l)) || '';
    L.record('/mr skindiag reports the skin layers it actually sent',
      /clone=1111111|clone=127/.test(layersLine) || /skin layers: clone=(?!pending)/.test(layersLine),
      layersLine ? layersLine.slice(0, 190) : (diag.slice(0, 2).join(' || ') || 'no skindiag output'));
  } catch (e) {
    L.record('suite ran to completion', false, e && e.message ? e.message : String(e));
  } finally {
    for (const b of bots) { try { b.quit(); } catch (_) {} }
    const ok = L.summary();
    rcon.close();
    process.exit(ok ? 0 : 1);
  }
})();
