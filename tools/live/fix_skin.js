// Skin pipeline: does a profile property on the real player reach the clone's player-info entry?
// Offline servers have no Mojang textures, so a *synthetic* property is injected by the probe
// plugin. This proves the copy+announce path works; it cannot prove how a skin looks on screen.
const L = require('./lib');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave'];
// {"textures":{"SKIN":{"url":"http://textures.minecraft.net/texture/<hash>"}}}
const TEXTURE = Buffer.from(JSON.stringify({
  textures: { SKIN: { url: 'http://textures.minecraft.net/texture/0000000000000000000000000000000000000000000000000000000000000000' } },
})).toString('base64');

(async () => {
  const rcon = L.rcon();
  await L.sleep(400);
  await rcon.cmd('maceroulette stop');
  for (const n of NAMES) await rcon.cmd('deop ' + n);
  await rcon.cmd('op Alice');
  await L.sleep(1200);
  await rcon.cmd('maceroulette setup');
  await L.sleep(2200);

  const testStart = L.markLog();
  const bots = {};
  for (const n of NAMES) bots[n] = await L.join(n);
  await L.sleep(900);

  // capture every player-info entry the client sees, before the clones are announced
  const seen = [];
  for (const n of NAMES) {
    bots[n]._client.on('player_info', (packet) => {
      for (const entry of packet.data || []) {
        const name = entry.player && entry.player.name;
        const props = (entry.player && entry.player.properties) || [];
        seen.push({ name, uuid: entry.uuid, props: props.map((p) => p.name) });
      }
    });
  }

  const before = L.markLog();
  await rcon.cmd(`addskin Alice ${TEXTURE}`);
  await L.sleep(700);
  const injected = L.logSinceMark(before).includes('injected textures property for Alice');
  L.record('the test injected a textures property into Alice\'s server-side profile', injected);

  L.resetChat();
  for (const n of NAMES) bots[n].chat('/mr join');
  await L.sleep(1000);
  bots.Alice.chat('/mr start');
  const started = await L.waitChat(/MACE ROULETTE - \d+ players/, 40000);
  if (!started) { console.log('FAIL  match did not start'); process.exit(1); }
  await L.sleep(3500);

  const skinLog = L.logSinceMark(before).split('\n').filter((l) => l.includes('[clones] skin for'));
  const aliceLine = skinLog.find((l) => l.includes('skin for Alice'));
  L.record('the plugin reports Alice\'s clone as having a custom skin',
    // the diagnostic line must show one signed texture property carrying the injected 180-char value
    !!aliceLine
      && /custom \(1 profile propert(y|ies), textures=yes, value=180 chars, signed=true\)/
        .test(aliceLine),
    aliceLine ? aliceLine.slice(aliceLine.indexOf('[clones]')) : 'no line');
  L.record('players without a skin are reported as default (not an error)',
    skinLog.filter((l) => l.includes('skin for') && !l.includes('Alice')).every((l) => /default \(no textures property/.test(l)),
    skinLog.filter((l) => l.includes('skin for') && !l.includes('Alice')).length + ' other(s)');

  // what did the clients actually receive? The real player keeps her own UUID, the clone gets a
  // fresh random one, so the two entries can be told apart.
  // The real player's UUID comes from the server log ("UUID of player Alice is ...").
  const joinLine = /UUID of player Alice is ([0-9a-f-]{36})/.exec(L.logSinceMark(testStart) || '');
  const realUuid = joinLine ? joinLine[1] : null;
  const aliceEntries = seen.filter((s) => s.name === 'Alice');
  const uuids = [...new Set(aliceEntries.map((s) => s.uuid))];
  const cloneEntries = aliceEntries.filter((s) => s.uuid !== realUuid);
  L.record('the clone is a separate profile from the real player (own UUID)',
    !!realUuid && uuids.length > 0 && !uuids.includes(realUuid),
    `real=${realUuid} clone entries=${uuids.join(', ')}`);
  L.record('the clone of Alice is announced with the textures property on the wire',
    cloneEntries.length > 0 && cloneEntries.some((s) => s.props.includes('textures')),
    `${cloneEntries.length} clone entries, ` +
      `${cloneEntries.filter((s) => s.props.includes('textures')).length} with textures`);
  const bobEntries = seen.filter((s) => s.name === 'Bob');
  L.record('a player without a skin is announced without a textures property',
    bobEntries.length > 0 && bobEntries.every((s) => !s.props.includes('textures')),
    `${bobEntries.length} Bob entries: ` + JSON.stringify(bobEntries.slice(-1)));

  // the clone itself must still be positioned/mirrored correctly (unchanged behaviour)
  const assassin = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 40000);
  const viewer = assassin ? assassin[1] : 'Alice';
  const real = bots.Alice.entity.position;
  const clone = Object.values(bots[viewer].entities).find((e) => e.username === 'Alice' && e.id !== bots.Alice.entity.id);
  L.record('the clone is still mirrored at Q = 2C - P',
    !!clone && Math.abs(clone.position.x - (1 - real.x)) < 1.2 && Math.abs(clone.position.z - (1 - real.z)) < 1.2,
    clone ? `clone ${clone.position.x.toFixed(1)},${clone.position.z.toFixed(1)} vs q ${(1 - real.x).toFixed(1)},${(1 - real.z).toFixed(1)}` : 'no clone');

  await rcon.cmd('maceroulette stop');
  await L.sleep(1500);
  for (const n of NAMES) { try { bots[n].quit(); } catch (e) {} }
  rcon.close();
  setTimeout(() => process.exit(L.summary() ? 0 : 1), 700);
})().catch((e) => { console.error('FATAL', e); process.exit(2); });
