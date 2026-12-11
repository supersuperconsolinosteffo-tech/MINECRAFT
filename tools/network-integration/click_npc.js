#!/usr/bin/env node
'use strict';
const mineflayer = require('mineflayer');
const readline = require('node:readline');
const fs = require('node:fs');
const path = require('node:path');

const [host, portText, firstText, countText, npcName, roundTripText] = process.argv.slice(2);
if (!host || !portText || !firstText || !countText || !npcName) {
  console.error('usage: click_npc.js HOST PORT FIRST_INDEX COUNT NPC_NAME ROUND_TRIP_FIRST');
  process.exit(2);
}
const port = Number(portText);
const first = Number(firstText);
const count = Number(countText);
const roundTripFirst = roundTripText === 'true';
const bots = [];
const botByUsername = new Map();
const armedUsers = new Set();
let completed = 0;
let failed = false;

const traceDir = process.env.MACE_TRACE_DIR;
function emit(event, fields = {}) {
  const line = JSON.stringify({ at: new Date().toISOString(), event, ...fields });
  process.stdout.write(line + '\n');
  if (traceDir && fields.username) {
    fs.appendFileSync(path.join(traceDir, `${fields.username}.jsonl`), line + '\n');
  }
}

function npcEntity(bot) {
  return Object.values(bot.entities).find(entity => entity &&
    (entity.username === npcName || entity.name === npcName));
}

function vec3Json(position) {
  return position ? { x: position.x, y: position.y, z: position.z } : null;
}

function runBot(index) {
  const username = `MRTest${String(index).padStart(2, '0')}`;
  const bot = mineflayer.createBot({ host, port, username, auth: 'offline', version: '1.21.4' });
  bots.push(bot);
  botByUsername.set(username, bot);
  let stage = 'connecting';
  let joinedMatches = 0;
  let hadNpcBeforeTransfer = false;
  let sawNpcDisappear = false;
  let npcVisibleSince = 0;
  let returnRequested = false;
  let nextClick = 0;
  let lastTrackedNpcEntity = null;
  let outOfReachEntityId = null;
  let walkingNpcEntityId = null;
  let walkStarted = false;
  let lastWalkProgressAt = 0;
  let positionReady = false;
  let returnCommandAt = 0;
  let serverJoinCount = 0;
  let lastReportedHubJoinCount = 0;
  let returnSpawnAt = 0;
  let returnJoinAt = 0;
  let firstAdmissionAt = 0;
  let lastJoinGameAt = 0;
  let lastPlayerLoadedAt = 0;
  let returnPlanned = false;
  let returnCommandSent = false;
  let nonFiniteClientPositionReported = false;
  let lastServerPositionSync = null;
  let physicsTicks = 0;
  let physicsNonFiniteReported = false;
  let lastFinitePhysicsState = null;
  // Observe the actual Mineflayer physics simulation boundary without changing the entity state.
  // This captures the last finite input and first non-finite simulation result, if one occurs.
  function installPhysicsObserver() {
    if (!bot.physics || typeof bot.physics.simulatePlayer !== 'function'
        || bot.physics.simulatePlayer.__maceObserved) return;
    const physics = bot.physics;
    const simulatePlayer = physics.simulatePlayer.bind(physics);
    bot._client.on('position', packet => {
      const applied = {
        username, position: vec3Json(bot.entity?.position),
        velocity: vec3Json(bot.entity?.velocity), onGround: bot.entity?.onGround,
        packetFlags: packet.flags, teleportId: packet.teleportId ?? null
      };
      emit('CLIENT_POSITION_SYNC_APPLIED', { ...applied, reason: JSON.stringify(applied) });
    });
    const observedSimulatePlayer = (entity, world) => {
      physicsTicks++;
      const before = {
        position: vec3Json(entity.pos), velocity: vec3Json(entity.vel),
        yaw: entity.yaw, pitch: entity.pitch, onGround: entity.onGround,
        control: entity.control,
        movementSpeedAttribute: bot.physics?.movementSpeedAttribute ?? null,
        movementSpeed: entity.attributes?.[bot.physics?.movementSpeedAttribute] ?? null,
        effects: bot.entity?.effects ?? null
      };
      const finiteVector = value => value && [value.x, value.y, value.z].every(Number.isFinite);
      const inputFinite = finiteVector(entity.pos) && finiteVector(entity.vel)
        && Number.isFinite(entity.yaw) && Number.isFinite(entity.pitch);
      if (inputFinite) lastFinitePhysicsState = before;
      const result = simulatePlayer(entity, world);
      const resultFinite = finiteVector(result?.pos) && finiteVector(result?.vel);
      if (!resultFinite && !physicsNonFiniteReported) {
        physicsNonFiniteReported = true;
        const describeBlock = position => {
          if (!finiteVector(position)) return null;
          const block = bot.blockAt(position);
          return block ? { name: block.name, type: block.type, shapes: block.shapes,
            position: vec3Json(block.position) } : null;
        };
        const diagnostics = {
          username, uuid: bot.player?.uuid || bot.uuid || null, physicsTicks, stage,
          lastFinitePhysicsState, before,
          after: { position: vec3Json(result?.pos), velocity: vec3Json(result?.vel),
            onGround: result?.onGround },
          blocks: {
            feet: describeBlock(entity.pos), below: describeBlock(entity.pos?.offset(0, -1, 0)),
            belowCenter: describeBlock(entity.pos?.offset(0, -0.5, 0))
          }, lastServerPositionSync,
          physics: {
            playerHalfWidth: bot.physics.playerHalfWidth,
            playerHeight: bot.physics.playerHeight,
            gravity: bot.physics.gravity,
            airborneInertia: bot.physics.airborneInertia,
            waterInertia: bot.physics.waterInertia,
            airborneAcceleration: bot.physics.airborneAcceleration,
            movementSpeedAttribute: bot.physics.movementSpeedAttribute
          }
        };
        emit('PHYSICS_NONFINITE_RESULT', { ...diagnostics, reason: JSON.stringify(diagnostics) });
      }
      return result;
    };
    observedSimulatePlayer.__maceObserved = true;
    physics.simulatePlayer = observedSimulatePlayer;
    emit('CLIENT_PHYSICS_OBSERVER_INSTALLED', { username });
  }
  // Observe absolute/relative server teleports before and after Mineflayer applies them. A NaN
  // movement packet seen by Paper must be traced to the server position update or the client-side
  // physics step; this observer never changes the packet or the bot's movement.
  bot._client.on('position', packet => {
    const current = bot.entity?.position;
    lastServerPositionSync = {
      packetKeys: Object.keys(packet),
      x: packet.x, y: packet.y, z: packet.z,
      yaw: packet.yaw, pitch: packet.pitch, flags: packet.flags,
      teleportId: packet.teleportId ?? null,
      appliedPosition: vec3Json(current),
      appliedYaw: bot.entity?.yaw ?? null, appliedPitch: bot.entity?.pitch ?? null
    };
    emit('CLIENT_SERVER_POSITION_SYNC', {
      username, ...lastServerPositionSync,
      reason: JSON.stringify(lastServerPositionSync)
    });
    setImmediate(() => {
      if (![packet.x, packet.y, packet.z].every(Number.isFinite) || !bot.entity?.position) return;
      try {
        const Vec3 = bot.entity.position.constructor;
        const feet = new Vec3(packet.x, packet.y, packet.z);
        const describeBlock = position => {
          const block = bot.blockAt(position);
          return block ? { name: block.name, type: block.type, shapes: block.shapes,
            position: vec3Json(block.position) } : null;
        };
        const worldState = {
          feet: describeBlock(feet), below: describeBlock(feet.offset(0, -1, 0)),
          belowCenter: describeBlock(feet.offset(0, -0.5, 0)),
          west: describeBlock(feet.offset(-1, 0, 0)),
          east: describeBlock(feet.offset(1, 0, 0)),
          north: describeBlock(feet.offset(0, 0, -1)),
          south: describeBlock(feet.offset(0, 0, 1)),
          appliedPosition: vec3Json(bot.entity.position),
          appliedVelocity: vec3Json(bot.entity.velocity)
        };
        emit('CLIENT_POSITION_SYNC_WORLD_STATE', {
          username, position: vec3Json(feet), ...worldState,
          reason: JSON.stringify(worldState)
        });
      } catch (error) {
        emit('CLIENT_POSITION_SYNC_WORLD_STATE', {
          username, reason: `world state read failed: ${error.message}`
        });
      }
    });
  });
  bot._client.on('entity_velocity', packet => {
    if (bot.entity && packet.entityId === bot.entity.id) {
      const packetEvidence = {
        entityId: packet.entityId, velocityX: packet.velocityX,
        velocityY: packet.velocityY, velocityZ: packet.velocityZ,
        velocityBefore: vec3Json(bot.entity.velocity)
      };
      emit('CLIENT_SELF_VELOCITY_PACKET', {
        username, ...packetEvidence, reason: JSON.stringify(packetEvidence)
      });
    }
  });
  bot.on('move', oldPosition => {
    const position = bot.entity?.position;
    if (!nonFiniteClientPositionReported && position
        && (![position.x, position.y, position.z, bot.entity.yaw, bot.entity.pitch].every(Number.isFinite))) {
      nonFiniteClientPositionReported = true;
      const physics = bot.physics ?? null;
      const details = {
        username, uuid: bot.player?.uuid || bot.uuid || null,
        previousPosition: vec3Json(oldPosition), position: vec3Json(position),
        yaw: bot.entity.yaw, pitch: bot.entity.pitch,
        velocity: vec3Json(bot.entity.velocity), onGround: bot.entity.onGround === true,
        attributes: bot.entity.attributes ?? null, effects: bot.entity.effects ?? null,
        physics: physics ? {
          playerHalfWidth: physics.playerHalfWidth,
          playerHeight: physics.playerHeight,
          gravity: physics.gravity,
          airborneInertia: physics.airborneInertia,
          waterInertia: physics.waterInertia
        } : null,
        stage, lastServerPositionSync
      };
      emit('BOT_NONFINITE_POSITION_STATE', { ...details, reason: JSON.stringify(details) });
    }
  });
  const originalWrite = bot._client.write.bind(bot._client);
  bot._client.write = (name, data) => {
    if (name === 'use_entity') {
      emit('USE_ENTITY_PACKET_WRITE', {
        username, target: data.target, action: data.mouse, hand: data.hand ?? null,
        sneaking: data.sneaking, x: data.x ?? null, y: data.y ?? null, z: data.z ?? null,
        playerPosition: bot.entity ? bot.entity.position : null,
        targetPosition: bot.entities[data.target]?.position ?? null
      });
    }
    return originalWrite(name, data);
  };
  const deadline = Date.now() + 120_000;
  function fail(reason) {
    if (failed) return;
    failed = true;
    emit('BOT_FAILED', {
      username, uuid: bot.player?.uuid || bot.uuid || null, reason, stage,
      admissions: joinedMatches, clicks: nextClick, lastNpcEntityId: lastTrackedNpcEntity
    });
    for (const active of bots) {
      try { active.quit('integration test stopping'); } catch (_) { }
    }
    process.exitCode = 1;
    setTimeout(() => process.exit(1), 100).unref();
  }
  function sendPlayerLoaded(source) {
    // Paper requires this acknowledgement for each backend connection. Mineflayer may emit spawn
    // for a backend respawn before Velocity completes the return-to-hub switch, without another
    // spawn event after the new hub login; re-ack after that server's join message when necessary.
    bot._client.write('player_loaded', {});
    lastPlayerLoadedAt = Date.now();
    if (returnCommandAt > 0) returnSpawnAt = lastPlayerLoadedAt;
    emit('CLIENT_PLAYER_LOADED_SENT', {
      username, source, respawn: stage !== 'connecting', returnSpawnAt: returnSpawnAt || null
    });
  }
  function maybeRequestLobbyReturn() {
    if (!returnPlanned || returnCommandSent || firstAdmissionAt === 0
        || lastJoinGameAt === 0 || lastPlayerLoadedAt < lastJoinGameAt) return;
    returnCommandSent = true;
    returnCommandAt = Date.now();
    stage = 'waiting-return';
    bot.chat('/maceroulette:mrnetwork lobby');
    emit('LOBBY_RETURN_REQUESTED', { username, command: '/maceroulette:mrnetwork lobby' });
  }
  const timer = setInterval(() => {
    if (failed || completed === count) return;
    if (Date.now() > deadline) return fail(`timeout at ${stage}`);
    if (stage === 'spawned' || stage === 'waiting-return' || stage === 'settling-return') {
      const npc = npcEntity(bot);
      if (npc) {
        hadNpcBeforeTransfer = true;
        if (lastTrackedNpcEntity !== npc.id) {
          lastTrackedNpcEntity = npc.id;
          emit('NPC_ENTITY_TRACKED', {
            username, entityId: npc.id, npcUuid: npc.uuid ?? null,
            npcName: npc.username ?? npc.name ?? npcName,
            position: vec3Json(npc.position)
          });
        }
        const playerPosition = bot.entity?.position;
        const targetPosition = npc.position;
        if (!playerPosition || !targetPosition) return;
        const dx = playerPosition.x - targetPosition.x;
        const dy = playerPosition.y - targetPosition.y;
        const dz = playerPosition.z - targetPosition.z;
        const distanceSquared = dx * dx + dy * dy + dz * dz;
        if (positionReady && distanceSquared > 6.25) {
          positionReady = false;
          walkStarted = false;
          walkingNpcEntityId = null;
          outOfReachEntityId = null;
          emit('NPC_POSITION_LOST', {
            username, entityId: npc.id, playerPosition: vec3Json(playerPosition),
            targetPosition: vec3Json(targetPosition), distanceSquared,
            onGround: bot.entity.onGround === true, yaw: bot.entity.yaw
          });
        }
        if (!positionReady && bot.entity.onGround !== true) {
          bot.setControlState('forward', false);
          bot.setControlState('sprint', false);
          bot.setControlState('jump', false);
          if (Date.now() - lastWalkProgressAt >= 500) {
            lastWalkProgressAt = Date.now();
            emit('NPC_WAITING_FOR_GROUND', {
              username, entityId: npc.id, playerPosition: vec3Json(playerPosition),
              targetPosition: vec3Json(targetPosition), distanceSquared,
              onGround: false, yaw: bot.entity.yaw
            });
          }
          npcVisibleSince = 0;
          return;
        }
        if (!positionReady) {
          if (distanceSquared <= 6.25) {
            positionReady = true;
            bot.setControlState('forward', false);
            bot.setControlState('sprint', false);
            bot.setControlState('jump', false);
            emit('BOT_POSITIONED_FOR_NPC_CLICK', {
              username, entityId: npc.id, playerPosition: vec3Json(playerPosition),
              targetPosition: vec3Json(targetPosition), distanceSquared,
              clientOnGround: bot.entity.onGround === true
            });
          } else {
            if (walkingNpcEntityId !== npc.id) {
              walkingNpcEntityId = npc.id;
              emit('NPC_WALKING_STARTED', {
                username, entityId: npc.id, playerPosition: vec3Json(playerPosition),
                targetPosition: vec3Json(targetPosition), distanceSquared, mode: 'walk-only'
              });
            }
            if (!walkStarted) {
              walkStarted = true;
              bot.lookAt(targetPosition.offset(0, 0.5, 0), true).then(() => {
                if (failed || positionReady) return;
                bot.setControlState('sprint', false);
                bot.setControlState('jump', false);
                bot.setControlState('forward', true);
                emit('NPC_WALKING_FORWARD', { username, entityId: npc.id });
              }).catch(error => fail(`walking toward NPC failed: ${error.message}`));
            }
            if (distanceSquared > 6.25 && outOfReachEntityId !== npc.id) {
              outOfReachEntityId = npc.id;
              emit('NPC_OUT_OF_REACH', {
                username, entityId: npc.id, distanceSquared,
                playerPosition: vec3Json(playerPosition), targetPosition: vec3Json(targetPosition),
                onGround: bot.entity.onGround === true, yaw: bot.entity.yaw
              });
            }
            if (walkStarted && Date.now() - lastWalkProgressAt >= 500) {
              lastWalkProgressAt = Date.now();
              emit('NPC_WALKING_PROGRESS', {
                username, entityId: npc.id, playerPosition: vec3Json(playerPosition),
                targetPosition: vec3Json(targetPosition), distanceSquared,
                onGround: bot.entity.onGround === true, yaw: bot.entity.yaw
              });
            }
            npcVisibleSince = 0;
            return;
          }
        }
        if (distanceSquared > 6.25) {
          if (outOfReachEntityId !== npc.id) {
            outOfReachEntityId = npc.id;
            emit('NPC_OUT_OF_REACH', {
              username, entityId: npc.id, distanceSquared,
              playerPosition: vec3Json(playerPosition), targetPosition: vec3Json(targetPosition),
              onGround: bot.entity.onGround === true, yaw: bot.entity.yaw
            });
          }
          npcVisibleSince = 0;
          return;
        }
        outOfReachEntityId = null;
        if (!npcVisibleSince) { npcVisibleSince = Date.now(); return; }
        if (Date.now() - npcVisibleSince < 1000) return;
        if (stage === 'waiting-return' && sawNpcDisappear && !returnRequested) {
          returnRequested = true;
          stage = 'settling-return';
        }
        if (stage === 'settling-return' && sawNpcDisappear && returnCommandAt > 0
                && returnJoinAt >= returnCommandAt && returnSpawnAt >= returnCommandAt
                && returnJoinAt > 0 && returnSpawnAt > 0) {
          returnRequested = false;
          emit('RETURNED_TO_HUB', { username, npcEntityId: npc.id, joinedAt: returnJoinAt, loadedAt: returnSpawnAt });
          stage = 'spawned';
        }
        if (stage === 'spawned' && joinedMatches === nextClick
            && ((roundTripFirst && index === first) || armedUsers.has(username))
            && nextClick < (roundTripFirst && index === first ? 2 : 1)) {
          try {
            stage = 'aiming';
            bot.lookAt(npc.position.offset(0, 1, 0), true).then(async () => {
              if (failed) return;
              await bot.activateEntity(npc);
              if (index === first && nextClick === 0) {
                // Deliberately send a real duplicate interaction packet to exercise frontend dedupe.
                await bot.activateEntity(npc);
                emit('NPC_DUPLICATE_CLICK_SENT', { username, npcName, entityId: npc.id });
              }
              nextClick++;
              stage = 'clicked';
              emit('NPC_CLICKED', {
                username, uuid: bot.player?.uuid || bot.uuid || null,
                npcName, npcUuid: npc.uuid ?? null, entityId: npc.id, click: nextClick
              });
            }).catch(error => fail(`NPC interaction failed: ${error.message}`));
          } catch (error) { fail(`NPC click failed: ${error.message}`); }
        }
      } else if ((stage === 'waiting-return' || stage === 'settling-return') && hadNpcBeforeTransfer) {
        if (!sawNpcDisappear) emit('NPC_ENTITY_UNTRACKED', { username, entityId: lastTrackedNpcEntity });
        sawNpcDisappear = true;
        lastTrackedNpcEntity = null;
        npcVisibleSince = 0;
      }
    }
  }, 250);

  bot.on('login', () => emit('BOT_CONNECTED_TO_PROXY', {
    username, uuid: bot.player?.uuid || bot.uuid || null, initialServer: 'hub'
  }));
  bot.on('spawn', () => {
    installPhysicsObserver();
    // Paper 1.21.4 gates normal interaction packet dispatch until this vanilla client-load
    // acknowledgement arrives. Mineflayer 4.31.0 does not emit it itself.
    sendPlayerLoaded('spawn');
    maybeRequestLobbyReturn();
  });
  bot.once('spawn', () => {
    stage = 'spawned';
    emit('BOT_SPAWNED', { username, uuid: bot.player?.uuid || bot.uuid || null });
  });
  bot.on('messagestr', message => {
    emit('CHAT_MESSAGE', { username, message: message.slice(0, 240) });
    if (message === `${username} joined the game`) {
      lastJoinGameAt = Date.now();
      serverJoinCount++;
      emit('CLIENT_SERVER_JOIN_OBSERVED', { username, atMs: lastJoinGameAt, ordinal: serverJoinCount });
      const expectedAdmissions = roundTripFirst && index === first ? 2 : 1;
      if (returnCommandAt > 0 && returnJoinAt === 0 && serverJoinCount >= 3) {
        returnJoinAt = lastJoinGameAt;
        lastReportedHubJoinCount = serverJoinCount;
        emit('CLIENT_HUB_JOIN_OBSERVED', { username, atMs: returnJoinAt, source: 'lobby-command' });
        if (lastPlayerLoadedAt < lastJoinGameAt) sendPlayerLoaded('hub-join');
      } else if (joinedMatches >= expectedAdmissions
          && serverJoinCount >= expectedAdmissions * 2 + 1
          && serverJoinCount > lastReportedHubJoinCount) {
        lastReportedHubJoinCount = serverJoinCount;
        emit('CLIENT_HUB_JOIN_OBSERVED', {
          username, atMs: lastJoinGameAt, source: 'match-cleanup', ordinal: serverJoinCount
        });
        if (lastPlayerLoadedAt < lastJoinGameAt) sendPlayerLoaded('hub-join');
      }
      maybeRequestLobbyReturn();
    }
    const joined = message.match(/You joined Mace Roulette match (\d+)/);
    if (joined) {
      joinedMatches++;
      emit('MATCH_ADMITTED_MESSAGE', { username, matchId: Number(joined[1]), admission: joinedMatches });
      const willReturn = roundTripFirst && index === first && joinedMatches === 1;
      if (willReturn) {
        returnPlanned = true;
        firstAdmissionAt = Date.now();
        stage = 'waiting-return';
        maybeRequestLobbyReturn();
      } else {
        const expected = roundTripFirst && index === first ? 2 : 1;
        if (joinedMatches >= expected) {
          clearInterval(timer);
          completed++;
          emit('BOT_ACCEPTED', { username, admissions: joinedMatches, completed, total: count });
          if (completed === count) emit('ALL_BOTS_ACCEPTED', { total: count });
        } else {
          stage = 'spawned';
        }
      }
    }
  });
  bot.on('error', error => emit('BOT_ERROR', { username, message: error.message }));
  bot.on('kicked', reason => emit('BOT_KICKED', {
    username, reason: (typeof reason === 'string' ? reason : JSON.stringify(reason)).slice(0, 600)
  }));
  bot.on('end', reason => {
    clearInterval(timer);
    if (!failed && completed < count) fail(`connection ended before admission: ${reason || 'unknown'}`);
    else emit('BOT_CONNECTION_ENDED', { username, reason: reason || '' });
  });
}

for (let offset = 0; offset < count; offset++) {
  // Velocity's configured login-ratelimit is 3000 ms; stay safely outside it so the
  // concurrency exercise measures admission, not proxy login throttling.
  setTimeout(() => runBot(first + offset), offset * 4000);
}

const input = readline.createInterface({ input: process.stdin, terminal: false });
input.on('line', line => {
  const [command, username] = line.trim().split(/\s+/, 2);
  if (command === 'ARM' && /^MRTest(?:0[1-9]|1[0-6])$/.test(username || '')) {
    armedUsers.add(username);
    emit('BOT_ARMED_FOR_NPC_CLICK', { username });
  } else if (command === 'JOIN' && /^MRTest(?:0[1-9]|1[0-6])$/.test(username || '')) {
    const bot = botByUsername.get(username);
    if (!bot) return;
    bot.chat('/mr join');
    emit('BOT_COMMAND_JOIN_SENT', { username, command: '/mr join' });
    bot.chat('/mr join');
    emit('BOT_COMMAND_JOIN_DUPLICATE_SENT', { username, command: '/mr join' });
  } else if (command === 'QUIT' && /^MRTest(?:0[1-9]|1[0-6])$/.test(username || '')) {
    const bot = botByUsername.get(username);
    if (!bot) return;
    emit('BOT_QUIT_REQUESTED_FOR_MATCH_COMPLETION', { username });
    try { bot.quit('acceptance match completion'); } catch (_) { }
  } else if (command === 'STOP') {
    for (const bot of bots) { try { bot.quit('acceptance test complete'); } catch (_) { } }
    setTimeout(() => process.exit(failed ? 1 : 0), 250);
  }
});
