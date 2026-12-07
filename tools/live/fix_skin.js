// Skin pipeline, end to end at the protocol level.
//
// What a vanilla client does to put a skin on a player entity:
//   1. it keeps the profile from ClientboundPlayerInfoUpdatePacket (ADD_PLAYER) keyed by UUID,
//   2. it spawns the entity with ClientboundAddEntityPacket, whose UUID must be that same UUID,
//   3. it resolves the skin from the profile's `textures` property it stored in step 1.
// So if the clone's profile carries the owner's exact textures value, and the entity carries the
// clone profile's UUID, the client has everything it needs to render the owner's skin.
//
// This suite proves all three steps on the wire, for two players with *different* synthetic skins.
// It cannot prove how the skin looks on screen - there is no rendering client in this environment -
// and it says so in docs/TESTING.md.
const L = require('./lib');

const NAMES = ['Alice', 'Bob', 'Carol', 'Dave'];

/** A realistic Mojang textures payload (SKIN + slim model + CAPE), base64 encoded. */
function skinPayload(hash, model) {
  return Buffer.from(JSON.stringify({
    timestamp: Date.now(),
    profileId: '069a79f444e94726a5befca90e38aaf5',
    profileName: 'Notch',
    textures: {
      SKIN: { url: `http://textures.minecraft.net/texture/${hash}`, metadata: { model } },
      CAPE: { url: 'http://textures.minecraft.net/texture/2340c0e03dd24a11b15a8b33c2a7e9e32abb2051b2481d0ba7defd635ca7a933' },
    },
  })).toString('base64');
}
const ALICE_SKIN = skinPayload('292009a4925b58f02c77dadc3f4d54b46a9150f2e9f7d1b0ac6eb1b2e4d6e0b1', 'slim');
const BOB_SKIN = skinPayload('b8e5cd3a2e6a2b0d6b1e0d0f1c2a3b4c5d6e7f8091a2b3c4d5e6f708192a3b4c', 'classic');

const decode = (value) => {
  try { return JSON.parse(Buffer.from(value, 'base64').toString('utf8')); } catch (e) { return null; }
};
const skinOf = (b64) => {
  const json = decode(b64 || '');
  return json && json.textures && json.textures.SKIN ? json.textures.SKIN : null;
};

(async () => {
  const rcon = L.rcon();
  await L.sleep(400);
  await rcon.cmd('maceroulette stop');
  // This suite proves that a skin injected into the *player profile* reaches the clone. A stand-in
  // skin plugin that still remembers a skin from an earlier suite would win the lookup (the plugin
  // API is the first source), so any leftover is cleared before the profiles are the only sources.
  for (const n of NAMES) await rcon.cmd(`clearsskin ${n}`);
  for (const n of NAMES) await rcon.cmd('deop ' + n);
  await rcon.cmd('op Alice');
  await L.sleep(1200);
  await rcon.cmd('maceroulette setup');
  await L.sleep(2200);

  const testStart = L.markLog();
  const bots = {};
  for (const n of NAMES) bots[n] = await L.join(n);
  await L.sleep(900);

  // Everything the clients are told about a profile, plus the spawn packets, in arrival order.
  const entries = [];   // { name, uuid, props: [{name, value, signature}], seq }
  const spawns = [];    // { entityId, uuid, type, seq }
  const events = [];    // ordered markers: 'info:<uuid>' / 'spawn:<entityId>'
  let seq = 0;
  for (const n of NAMES) {
    bots[n]._client.on('player_info', (packet) => {
      for (const entry of packet.data || []) {
        const profile = entry.player || {};
        const props = (profile.properties || []).map((p) => ({
          name: p.name, value: p.value, signature: p.signature,
        }));
        entries.push({ name: profile.name, uuid: entry.uuid, props, seq: seq++ });
        events.push(`info:${entry.uuid}`);
      }
    });
    bots[n]._client.on('spawn_entity', (packet) => {
      if (packet.entityId < 2000000) return;
      spawns.push({ entityId: packet.entityId, uuid: packet.objectUUID, type: packet.type, seq: seq++ });
      events.push(`spawn:${packet.entityId}`);
    });
  }

  const before = L.markLog();
  await rcon.cmd(`addskin Alice ${ALICE_SKIN}`);
  await L.sleep(400);
  await rcon.cmd(`addskin Bob ${BOB_SKIN}`);
  await L.sleep(700);
  const injected = L.logSinceMark(before);
  L.record('two players got different synthetic skins injected into their server profiles',
    injected.includes('injected textures property for Alice')
      && injected.includes('injected textures property for Bob'), 'Alice + Bob');

  L.resetChat();
  for (const n of NAMES) bots[n].chat('/mr join');
  await L.sleep(1000);
  bots.Alice.chat('/mr start');
  const started = await L.waitChat(/MACE ROULETTE - \d+ players/, 40000);
  if (!started) { console.log('FAIL  match did not start'); process.exit(1); }
  await L.sleep(3500);

  const skinLog = L.logSinceMark(before).split('\n')
    .filter((l) => /\[clones\] skin (for|for \w+ stays)/.test(l) || /skin for \w+ stays/.test(l));
  // The newest statement about this player's clone: the skin is re-asserted while the round is
  // being prepared, so an early "default" line (before the texture was injected) is superseded by
  // the later "stays: custom" line. Judging the first line would test the race, not the fix.
  const line = (who) => {
    const all = skinLog.filter((l) => new RegExp(`skin for ${who}(:| stays:)`).test(l));
    return (all[all.length - 1] || '').replace(/^.*\[clones\]/, '[clones]');
  };
  // The line now also names the source and describes the winning property, so the suite can tell
  // "a signed texture was used" from "the profile happened to have something".
  L.record('the plugin reports both clones as carrying a signed custom skin',
    ['Alice', 'Bob'].every((n) => /custom \(.*(value=\d+ chars, signed=true, model=(slim|classic)|-char signed textures)/
      .test(line(n))),
    `Alice: ${line('Alice') || 'none'} | Bob: ${line('Bob') || 'none'}`);
  L.record('players without a skin are still reported as default (not an error)',
    ['Carol', 'Dave'].every((n) => /default \(no signed textures property/.test(line(n))),
    `Carol: ${line('Carol') || 'none'} | Dave: ${line('Dave') || 'none'}`);

  // ---- the real players' own announcements: the reference payload we must reproduce exactly
  const joinLog = L.logSinceMark(testStart);
  const realUuid = {};
  for (const n of NAMES) {
    const m = new RegExp(`UUID of player ${n} is ([0-9a-f-]{36})`).exec(joinLog);
    realUuid[n] = m ? m[1] : null;
  }
  /** The newest player_info entry for this name announced under its *real* server UUID. */
  const realEntry = (name) => entries.filter((e) => e.name === name && e.uuid === realUuid[name]).pop();
  /**
   * The clone's profile entry: the server announces the clone under the player's name but with a
   * UUID the player never had. Every clone is announced that way, whether or not it has textures,
   * so the entry is selected on the UUID alone (entries that carry properties win when a later
   * UPDATE_LISTED packet repeats the profile without them).
   */
  const cloneEntry = (name) => {
    const candidates = entries.filter((e) => e.name === name && e.uuid !== realUuid[name]);
    const withProps = candidates.filter((e) => e.props.length > 0);
    return (withProps.length ? withProps : candidates).pop();
  };

  L.record('the clone is announced as its own profile (a UUID the player does not have)',
    NAMES.every((n) => !!realUuid[n]) && !!cloneEntry('Alice') && !!cloneEntry('Bob')
      && cloneEntry('Alice').uuid !== cloneEntry('Bob').uuid,
    NAMES.map((n) => `${n} real=${realUuid[n]} clone=${(cloneEntry(n) || {}).uuid || '-'}`).join(' '));

  const aliceCloneSkin = cloneEntry('Alice') ? skinOf(cloneEntry('Alice').props.find((p) => p.name === 'textures').value) : null;
  const bobCloneSkin = cloneEntry('Bob') ? skinOf(cloneEntry('Bob').props.find((p) => p.name === 'textures').value) : null;
  L.record('the clone payload is a decodable Mojang textures blob with the right skin URL',
    !!aliceCloneSkin && aliceCloneSkin.url.endsWith(JSON.parse(Buffer.from(ALICE_SKIN, 'base64'))
      .textures.SKIN.url.split('/').pop())
      && !!bobCloneSkin && bobCloneSkin.url !== aliceCloneSkin.url,
    `Alice: ${aliceCloneSkin ? aliceCloneSkin.url.slice(-16) : 'none'}`
      + ` | Bob: ${bobCloneSkin ? bobCloneSkin.url.slice(-16) : 'none'} (different: `
      + `${!!aliceCloneSkin && !!bobCloneSkin && aliceCloneSkin.url !== bobCloneSkin.url})`);

  L.record('the skin model (slim/classic) is preserved',
    !!aliceCloneSkin && aliceCloneSkin.metadata && aliceCloneSkin.metadata.model === 'slim'
      && !!bobCloneSkin && bobCloneSkin.metadata && bobCloneSkin.metadata.model === 'classic',
    `Alice model=${aliceCloneSkin && aliceCloneSkin.metadata && aliceCloneSkin.metadata.model}`
      + ` Bob model=${bobCloneSkin && bobCloneSkin.metadata && bobCloneSkin.metadata.model}`);

  // The strongest non-visual statement available: the payload on the clone is exactly the payload
  // that was put into the player's server-side profile - nothing is re-signed, re-encoded or lost.
  //
  // On an offline-mode server the *real* player's profile is announced at login, long before the
  // synthetic texture is injected, and the server never re-announces it - so there is no "real"
  // entry carrying textures to compare against here. On an online-mode server the texture is part
  // of the login profile and that comparison becomes possible, so it is done whenever an entry with
  // textures exists for the player's own UUID.
  const cloneTexValue = (name) => {
    const clone = cloneEntry(name);
    return clone ? (clone.props.find((p) => p.name === 'textures') || {}).value : null;
  };
  const aliceValue = cloneTexValue('Alice');
  const bobValue = cloneTexValue('Bob');
  L.record('the clone payload is exactly the textures value that is in the player profile',
    aliceValue === ALICE_SKIN && bobValue === BOB_SKIN,
    `Alice identical=${aliceValue === ALICE_SKIN} (${(aliceValue || '').length} chars, `
      + `Alice ${(aliceValue || '').length} chars, Bob ${(bobValue || '').length} chars`);
  const realTexEntry = ['Alice', 'Bob'].map((n) => ({ n, entry: realEntry(n) }))
    .filter((x) => x.entry && x.entry.props.some((p) => p.name === 'textures'));
  L.record('where the server announces a texture for the real player, the clone carries the same value',
    realTexEntry.length === 0 || realTexEntry.every((x) => cloneTexValue(x.n)
      === x.entry.props.find((p) => p.name === 'textures').value),
    realTexEntry.length === 0
      ? 'no real-player texture announced (offline-mode profile is fixed at login) - checked on the injected value instead'
      : realTexEntry.map((x) => `${x.n}: identical=` + (cloneTexValue(x.n)
        === x.entry.props.find((p) => p.name === 'textures').value)).join(' '));

  // ---- the client-side link: spawn UUID == profile UUID, and the profile arrives first
  const cloneSpawn = (name) => {
    const entry = cloneEntry(name);
    if (!entry) return null;
    return spawns.find((s) => s.uuid === entry.uuid) || null;
  };
  const linked = NAMES.map((n) => {
    const entry = cloneEntry(n);
    const spawn = cloneSpawn(n);
    if (!entry || !spawn) return { n, ok: false, why: entry ? 'no matching spawn UUID' : 'no profile' };
    const infoAt = events.indexOf(`info:${entry.uuid}`);
    const spawnAt = events.indexOf(`spawn:${spawn.entityId}`);
    return { n, ok: infoAt >= 0 && spawnAt >= 0 && infoAt < spawnAt, why: `info@${infoAt} spawn@${spawnAt}` };
  });
  L.record('every clone entity is spawned with its profile UUID, after that profile was announced',
    linked.every((l) => l.ok), linked.map((l) => `${l.n}:${l.ok ? 'ok' : l.why}`).join(' '));

  // ---- the skin survives the round transitions (the clone is repositioned, not re-created)
  const chosen = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 40000);
  const assassin = chosen ? chosen[1] : 'Alice';
  const victim = NAMES.find((n) => n !== assassin && n !== 'Alice') || NAMES.find((n) => n !== assassin);
  await L.waitChat(/YOU HAVE THE MACE/, 30000);
  await L.sleep(600);
  const aliceCloneBefore = cloneEntry('Alice');
  await L.smash(rcon, bots[assassin], bots[victim]);
  await L.waitChat(new RegExp(`${victim} was eliminated by the`), 12000);
  const nextRound = await L.waitChat(/THE MACE HAS CHOSEN (\w+)!/, 60000);
  await L.waitChat(/YOU HAVE THE MACE/, 30000);
  await L.sleep(700);
  const aliceCloneAfter = cloneEntry('Alice');
  L.record('a new round starts after the elimination', !!nextRound,
    nextRound ? nextRound[1] : 'no next round');
  {
    const before = aliceCloneBefore ? (aliceCloneBefore.props.find((p) => p.name === 'textures') || {}).value : null;
    const after = aliceCloneAfter ? (aliceCloneAfter.props.find((p) => p.name === 'textures') || {}).value : null;
    L.record('the clone still carries the owner\'s skin in the next round',
      !!aliceCloneAfter && after === ALICE_SKIN && after === before,
      aliceCloneAfter ? `uuid ${aliceCloneAfter.uuid} value identical=${after === ALICE_SKIN}`
        + ` unchanged=${after === before}` : 'no clone profile after the round change');
  }

  // ---- unchanged behaviour: the clone is still mirrored
  const watcher = NAMES.find((n) => n !== assassin) || 'Carol';
  const real = bots.Alice.entity.position;
  const clone = Object.values(bots[watcher].entities)
    .find((e) => e.username === 'Alice' && e.id !== bots.Alice.entity.id);
  L.record('the clone is still mirrored at Q = 2C - P',
    !!clone && Math.abs(clone.position.x - (1 - real.x)) < 1.2
      && Math.abs(clone.position.z - (1 - real.z)) < 1.2,
    clone ? `clone ${clone.position.x.toFixed(1)},${clone.position.z.toFixed(1)}`
      + ` vs q ${(1 - real.x).toFixed(1)},${(1 - real.z).toFixed(1)}` : 'no clone');

  await rcon.cmd('maceroulette stop');
  await L.sleep(1500);
  for (const n of NAMES) { try { bots[n].quit(); } catch (e) {} }
  rcon.close();
  setTimeout(() => process.exit(L.summary() ? 0 : 1), 700);
})().catch((e) => { console.error('FATAL', e); process.exit(2); });
