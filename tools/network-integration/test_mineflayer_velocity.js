'use strict';

// Regression for Minecraft 1.21.4: the protocol decodes entity_velocity as
// { entityId, velocity: { x, y, z } }. Older Mineflayer releases read the
// pre-1.21 flat velocityX/Y/Z fields, producing undefined components and NaN
// physics velocity as soon as the server sends a velocity update (notably
// during transfer/teleport). Exercise the real pinned protocol decoder and the
// real Mineflayer entity packet handler; do not patch or sanitize physics.
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const mineflayer = require('mineflayer');
const minecraftData = require('minecraft-data');
const { createDeserializer } = require('minecraft-protocol/src/transforms/serializer');
const injectEntities = require('mineflayer/lib/plugins/entities');

assert.equal(require('mineflayer/package.json').version, '4.34.0');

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
console.log('PASS: 1.21.4 entity velocity packets preserve finite Mineflayer physics velocity');
