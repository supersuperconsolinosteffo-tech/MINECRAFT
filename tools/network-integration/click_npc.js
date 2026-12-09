#!/usr/bin/env node
'use strict';
const mineflayer = require('mineflayer');
const readline = require('node:readline');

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
let completed = 0;
let failed = false;

function emit(event, fields = {}) {
  process.stdout.write(JSON.stringify({ at: new Date().toISOString(), event, ...fields }) + '\n');
}

function npcEntity(bot) {
  return Object.values(bot.entities).find(entity => entity &&
    (entity.username === npcName || entity.name === npcName));
}

function fail(bot, reason) {
  if (failed) return;
  failed = true;
  emit('BOT_FAILED', { username: bot.username, reason });
  for (const active of bots) {
    try { active.quit('integration test stopping'); } catch (_) { }
  }
  process.exitCode = 1;
  setTimeout(() => process.exit(1), 100).unref();
}

function runBot(index) {
  const username = `MRTest${String(index).padStart(2, '0')}`;
  const bot = mineflayer.createBot({ host, port, username, auth: 'offline', version: '1.21.4' });
  bots.push(bot);
  let stage = 'connecting';
  let joinedMatches = 0;
  let hadNpcBeforeTransfer = false;
  let sawNpcDisappear = false;
  let npcVisibleSince = 0;
  let returnRequested = false;
  let nextClick = 0;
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
  const timer = setInterval(() => {
    if (failed || completed === count) return;
    if (Date.now() > deadline) return fail(bot, `timeout at ${stage}`);
    if (stage === 'spawned' || stage === 'waiting-return') {
      const npc = npcEntity(bot);
      if (npc) {
        hadNpcBeforeTransfer = true;
        if (!npcVisibleSince) { npcVisibleSince = Date.now(); return; }
        if (Date.now() - npcVisibleSince < 1000) return;
        if (stage === 'waiting-return' && sawNpcDisappear && !returnRequested) {
          returnRequested = true;
          stage = 'settling-return';
          emit('RETURNED_TO_HUB', { username });
          // Let Velocity's server switch and Citizens' entity re-tracking fully settle before
          // attempting re-entry; the initial transfer has a different, already-stable connection.
          setTimeout(() => { if (!failed) stage = 'spawned'; }, 5000);
        }
        if (stage === 'spawned' && joinedMatches === nextClick && nextClick < (roundTripFirst && index === first ? 2 : 1)) {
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
              emit('NPC_CLICKED', { username, npcName, entityId: npc.id, click: nextClick });
            }).catch(error => fail(bot, `NPC interaction failed: ${error.message}`));
          } catch (error) { fail(bot, `NPC click failed: ${error.message}`); }
        }
      } else if (stage === 'waiting-return' && hadNpcBeforeTransfer) {
        sawNpcDisappear = true;
      }
    }
  }, 250);

  bot.on('spawn', () => {
    // Paper 1.21.4 gates normal interaction packet dispatch until this vanilla client-load
    // acknowledgement arrives. Mineflayer 4.31.0 does not emit it itself.
    bot._client.write('player_loaded', {});
    emit('CLIENT_PLAYER_LOADED_SENT', { username, respawn: stage !== 'connecting' });
  });
  bot.once('spawn', () => {
    stage = 'spawned';
    emit('BOT_SPAWNED', { username, uuid: bot.player?.uuid || bot.uuid || null });
  });
  bot.on('messagestr', message => {
    emit('CHAT_MESSAGE', { username, message: message.slice(0, 240) });
    const joined = message.match(/You joined Mace Roulette match (\d+)/);
    if (joined) {
      joinedMatches++;
      emit('MATCH_ADMITTED_MESSAGE', { username, matchId: Number(joined[1]), admission: joinedMatches });
      const willReturn = roundTripFirst && index === first && joinedMatches === 1;
      if (willReturn) {
        stage = 'waiting-return';
        setTimeout(() => {
          if (!failed && bot.entity) {
            // Bypass the identically named Velocity admin command and invoke the backend Paper plugin's
            // player-safe lobby flow, which detaches/restores match membership before proxy transfer.
            bot.chat('/maceroulette:mrnetwork lobby');
            emit('LOBBY_RETURN_REQUESTED', { username, command: '/maceroulette:mrnetwork lobby' });
          }
        }, 750);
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
    if (!failed && completed < count) fail(bot, `connection ended before admission: ${reason || 'unknown'}`);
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
  if (line.trim() === 'STOP') {
    for (const bot of bots) { try { bot.quit('acceptance test complete'); } catch (_) { } }
    setTimeout(() => process.exit(failed ? 1 : 0), 250);
  }
});
