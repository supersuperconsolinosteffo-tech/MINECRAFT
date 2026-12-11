'use strict';

// Regressions for Minecraft 1.21.4's real client protocol: entity_velocity is
// { entityId, velocity: { x, y, z } }, and a server switch re-enters
// CONFIGURATION where the client must send settings again. Older Mineflayer /
// minecraft-protocol combinations used obsolete velocity fields and omitted
// client settings on reconfiguration. Exercise the pinned protocol decoder,
// Mineflayer entity handler, and minecraft-protocol configuration state logic;
// do not patch or sanitize physics.
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const mineflayer = require('mineflayer');
const minecraftData = require('minecraft-data');
const { createDeserializer } = require('minecraft-protocol/src/transforms/serializer');
const protocolPlay = require('minecraft-protocol/src/client/play');
const protocolStates = require('minecraft-protocol/src/states');
const injectEntities = require('mineflayer/lib/plugins/entities');
const injectSettings = require('mineflayer/lib/plugins/settings');

assert.equal(require('mineflayer/package.json').version, '4.39.0');

const bot = new EventEmitter();
bot.version = '1.21.4';
bot.registry = minecraftData(bot.version);
bot._client = new EventEmitter();
bot._client.username = 'MRVelocityRegression';
bot.supportFeature = feature => feature === 'entityVelocityIsLpVec3';
injectEntities(bot);
bot._client.emit('login', { entityId: 42 });

const parser = createDeserializer({ state: 'play', isServer: false, version: bot.version });
let decoded = false;
parser.on('data', packet => {
  const { name, params } = packet.data;
  assert.equal(name, 'entity_velocity');
  decoded = true;
  bot._client.emit(name, params);
});
parser.on('error', error => { throw error; });
// Play/entity_velocity packet id 0x5f for protocol 769; signed i16 velocity
// components are in 1/8000 block per tick units.
parser.write(Buffer.from([0x5f, 42, 0x02, 0x58, 0xfd, 0x12, 0x07, 0xd0]));
assert.equal(decoded, true);
assert.ok(Number.isFinite(bot.entity.velocity.x));
assert.ok(Number.isFinite(bot.entity.velocity.y));
assert.ok(Number.isFinite(bot.entity.velocity.z));
assert.ok(Math.abs(bot.entity.velocity.x - 0.075) < 1e-9);
assert.ok(Math.abs(bot.entity.velocity.y + 0.09375) < 1e-9);
assert.ok(Math.abs(bot.entity.velocity.z - 0.25) < 1e-9);

const settingsBot = new EventEmitter();
settingsBot._client = new EventEmitter();
settingsBot.settingsPackets = [];
settingsBot._client.write = (name, params) => settingsBot.settingsPackets.push({ name, params });
injectSettings(settingsBot, {});
settingsBot._client.emit('login');
const settingsPacket = settingsBot.settingsPackets.find(packet => packet.name === 'settings');
assert.ok(settingsPacket, 'Mineflayer emits client settings');
assert.equal(settingsPacket.params.particleStatus, 'all', '1.21.4 settings include the particle-status field');

// A transfer makes the client re-enter CONFIGURATION. Verify the protocol
// client sends settings in both initial configuration and reconfiguration.
const configClient = new EventEmitter();
configClient.version = '1.21.4';
configClient.state = protocolStates.LOGIN;
configClient.writes = [];
configClient.write = (name, params) => configClient.writes.push({ state: configClient.state, name, params });
protocolPlay(configClient, {});
configClient.emit('success', { uuid: '00112233-4455-6677-8899-aabbccddeeff', username: 'MRVelocityRegression' });
const settingsCount = () => configClient.writes.filter(packet =>
  packet.state === protocolStates.CONFIGURATION && packet.name === 'settings').length;
assert.equal(settingsCount(), 1, 'initial configuration sends client settings');
configClient.state = protocolStates.PLAY;
configClient.emit('start_configuration');
assert.equal(configClient.state, protocolStates.CONFIGURATION);
assert.equal(settingsCount(), 2, 'server transfer reconfiguration resends client settings');
assert.ok(configClient.writes.some(packet => packet.name === 'configuration_acknowledged'));
console.log('PASS: 1.21.4 velocity stays finite and transfer reconfiguration sends client settings');
