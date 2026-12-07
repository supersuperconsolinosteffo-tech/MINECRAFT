// Which default skin does a client draw, and does the clone agree with its owner?
//
// THE BUG THIS SUITE PINS. A client paints a player from the `textures` property in the profile it
// received. With no property it does not draw "the default skin" - it draws
//     DefaultPlayerSkin.getDefaultSkin(uuid), i.e. isSlimSkin = (uuid.hashCode() & 1) == 1
// which picks ALEX when the hash is odd and STEVE when it is even. That decision is entirely
// client-side. A clone announced under UUID.randomUUID() therefore landed on alex-or-steve at
// random, so on any client that had to fall back, the real player and their clone showed two
// different skins. Reproduced in game: a premium player rendered as steve while their clone
// rendered as alex, on an offline-mode observer's screen.
//
// WHAT THIS SUITE CAN AND CANNOT SEE. It runs headless protocol clients, so it decodes exactly what
// the server sends for the real player and for each clone and applies the client's own rule to it.
// That proves the two now agree, which is the root cause. It is NOT a substitute for looking at the
// screen: no pixel is rendered here.
const L = require('./lib');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave'];

/** Vanilla client: DefaultPlayerSkin.isSlimSkin(uuid) -> alex, else steve. */
function uuidHash(uuid) {
  const h = uuid.replace(/-/g, '');
  const msb = BigInt('0x' + h.slice(0, 16));
  const lsb = BigInt('0x' + h.slice(16));
  const x = msb ^ lsb;
  const hi = Number(BigInt.asIntN(32, (x >> 32n) & 0xFFFFFFFFn));
  const lo = Number(BigInt.asIntN(32, x & 0xFFFFFFFFn));
  return (hi ^ lo) | 0;
}
const defaultSkin = (uuid) => (uuidHash(uuid) & 1) === 1 ? 'alex' : 'steve';

(async () => {
  const rcon = L.rcon();
  const sleep = L.sleep;
  await sleep(400);
  await rcon.cmd('maceroulette stop');
  for (const n of NAMES) await rcon.cmd(`clearsskin ${n}`);
  for (const n of NAMES) await rcon.cmd('deop ' + n);
  await rcon.cmd('op Alice');
  await sleep(1200);
  await rcon.cmd('maceroulette setup');
  await sleep(2200);

  const bots = {};
  const profiles = {};   // uuid -> { name, textures }  as any client would cache them
  const spawns = [];     // { entityId, uuid }
  for (const n of NAMES) bots[n] = await L.join(n);
  await sleep(900);
  for (const n of NAMES) {
    bots[n]._client.on('player_info', (packet) => {
      for (const entry of packet.data || []) {
        const profile = entry.player || {};
        const tex = (profile.properties || []).find((p) => p.name === 'textures');
        profiles[entry.uuid] = {
          name: profile.name,
          textures: tex ? tex.value : null,
          signed: !!(tex && tex.signature),
        };
      }
    });
    bots[n]._client.on('spawn_entity', (p) => spawns.push({ entityId: p.entityId, uuid: p.objectUUID }));
  }
  await sleep(1200);

  const realUuid = {};
  const joinLog = L.readLog();
  for (const n of NAMES) {
    const m = new RegExp(`UUID of player ${n} is ([0-9a-f-]{36})`).exec(joinLog);
    realUuid[n] = m ? m[1] : null;
  }

  // ---- A. offline-mode, no textures anywhere: this is the reported configuration
  L.record('no player has a texture property (offline-mode, nothing injected)',
    NAMES.every((n) => !profiles[realUuid[n]] || !profiles[realUuid[n]].textures),
    NAMES.map((n) => `${n}: ${profiles[realUuid[n]] ? (profiles[realUuid[n]].textures ? 'texture' : 'none') : 'no profile'}`).join(' | '));

  for (const n of NAMES) bots[n].chat('/mr join');
  await sleep(1500);
  bots.Alice.chat('/mr start');
  const started = await L.waitChat(/MACE ROULETTE - \d+ players/, 45000);
  L.record('the match started', !!started, started ? started[0] : 'no start');
  await sleep(3000);

  // Every clone's profile, matched to its owner by name (the clone carries the owner's name).
  const clonesOf = {};
  for (const [uuid, p] of Object.entries(profiles)) {
    for (const n of NAMES) {
      if (p.name === n && uuid !== realUuid[n]) clonesOf[n] = { uuid, ...p };
    }
  }

  // THE ASSERTION THAT MATTERS: on a client that must fall back, owner and clone draw the same skin.
  const pairs = NAMES.filter((n) => realUuid[n] && clonesOf[n]);
  L.record('every player has a clone profile to compare', pairs.length === NAMES.length,
    pairs.map((n) => `${n}: clone ${clonesOf[n] ? clonesOf[n].uuid.slice(0, 8) : 'MISSING'}`).join(' '));

  const mismatched = pairs.filter((n) => defaultSkin(realUuid[n]) !== defaultSkin(clonesOf[n].uuid));
  L.record('owner and clone fall back to the SAME default skin on a client with no textures',
    mismatched.length === 0,
    pairs.map((n) => `${n} owner=${defaultSkin(realUuid[n])} clone=${defaultSkin(clonesOf[n].uuid)}`).join(' | '));

  // The clone must still be its own profile: same UUID would make the client merge the two.
  L.record('the clone profile UUID is still distinct from the owner UUID',
    pairs.every((n) => clonesOf[n].uuid !== realUuid[n]),
    pairs.map((n) => `${n}: distinct=${clonesOf[n].uuid !== realUuid[n]}`).join(' '));
  L.record('clone profiles are still unique per clone (no two clones share a UUID)',
    new Set(pairs.map((n) => clonesOf[n].uuid)).size === pairs.length,
    [...new Set(pairs.map((n) => clonesOf[n].uuid))].length + ' unique of ' + pairs.length);

  // A clone entity must be spawned with the clone's profile UUID, or the client cannot link them.
  L.record('every clone is spawned under its own profile UUID (profile -> entity link intact)',
    pairs.every((n) => spawns.some((s) => s.uuid === clonesOf[n].uuid)),
    pairs.map((n) => `${n}: ${spawns.some((s) => s.uuid === clonesOf[n].uuid)}`).join(' '));

  // ---- B. the same comparison when the owner DOES have a signed texture (skin plugin path).
  const payload = (hash, model) => Buffer.from(JSON.stringify({
    timestamp: 1700000000000, profileId: '069a79f444e94726a5befca90e38aaf5', profileName: 'Notch',
    textures: { SKIN: { url: `http://textures.minecraft.net/texture/${hash}`, metadata: { model } } },
  })).toString('base64');
  const BOB_SKIN = payload('b8e5cd3a2e6a2b0d6b1e0d0f1c2a3b4c5d6e7f8091a2b3c4d5e6f708192a3b4c', 'classic');
  await rcon.cmd(`ssskin Bob ${BOB_SKIN} sig-fallback-test`);
  await sleep(4000);
  const bobClone = Object.entries(profiles)
    .find(([uuid, p]) => p.name === 'Bob' && uuid !== realUuid.Bob);
  L.record('a skin supplied through the plugin still reaches the clone (textures on the wire)',
    !!bobClone && bobClone[1].textures === BOB_SKIN && bobClone[1].signed,
    bobClone ? `identical=${bobClone[1].textures === BOB_SKIN}, signed=${bobClone[1].signed}` : 'no clone profile');
  L.record('when the clone has a real texture the fallback question does not arise',
    !!bobClone && !!bobClone[1].textures,
    'the client paints the texture, not a default');
  await rcon.cmd('clearsskin Bob');

  // ---- C. the premium case: the owner's profile carries a real texture, the clone must carry it too.
  // This is the configuration in the report (a premium player on an offline-mode server), except
  // that here the resolution succeeds, so the clone must be announced WITH the texture - and the
  // client then never consults its default at all.
  const ALICE_SKIN = payload('292009a4925b58f02c77dadc3f4d54b46a9150f2e9f7d1b0ac6eb1b2e4d6e0b1', 'slim');
  await rcon.cmd(`addskin Alice ${ALICE_SKIN}`);
  await sleep(4000);
  const aliceClone = Object.entries(profiles)
    .find(([uuid, p]) => p.name === 'Alice' && uuid !== realUuid.Alice);
  L.record('a texture the server resolved for the owner is copied onto the clone (premium case)',
    !!aliceClone && aliceClone[1].textures === ALICE_SKIN && aliceClone[1].signed,
    aliceClone ? `identical=${aliceClone[1].textures === ALICE_SKIN}, signed=${aliceClone[1].signed}` : 'no clone profile');
  L.record('with a texture present the client never falls back (owner and clone both textured)',
    !!aliceClone && aliceClone[1].textures === ALICE_SKIN,
    'both entities paint the same real skin');
  await rcon.cmd('clearsskin Alice');

  // ---- D. the diagnostic command must tell the truth about the same state
  L.resetChat();
  bots.Alice.chat('/mr skindiag');
  const diag = await L.waitChat(/fallback matches owner/i, 8000).catch(() => null);
  L.record('/mr skindiag explains each clone (what a client will paint, and why)', !!diag,
    diag ? diag[0].slice(0, 110) : 'no output');
  L.record('the diagnostic reports the fallback as matching for every clone',
    !!diag && !/fallback matches owner: NO/i.test(diag[0]),
    diag ? diag[0].replace(/^.*?:/, '').trim().slice(0, 90) : 'n/a');

  await rcon.cmd('maceroulette stop');
  await sleep(1500);
  for (const b of Object.values(bots)) { try { b.quit(); } catch (e) { /* gone */ } }
  await sleep(700);
  const ok = L.summary();
  rcon.close();
  setTimeout(() => process.exit(ok ? 0 : 1), 400);
})();
