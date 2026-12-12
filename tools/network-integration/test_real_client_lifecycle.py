#!/usr/bin/env python3
"""Regression guards for real-client positioning and lifecycle acceptance evidence."""
from __future__ import annotations
import json
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
INTEGRATION = Path(__file__).resolve().parent


class RealClientLifecycleTests(unittest.TestCase):
    def test_clients_walk_toward_the_npc_without_teleports_or_extra_plugins(self):
        package = json.loads((INTEGRATION / "package.json").read_text(encoding="utf-8"))
        lock = json.loads((INTEGRATION / "package-lock.json").read_text(encoding="utf-8"))
        self.assertEqual(package["dependencies"]["mineflayer"], "4.39.0")
        self.assertEqual(lock["packages"][""]["dependencies"]["mineflayer"], "4.39.0")
        self.assertNotIn("mineflayer-pathfinder", package["dependencies"])

        client = (INTEGRATION / "click_npc.js").read_text(encoding="utf-8")
        self.assertIn("MRTest(?:0[1-9]|1[0-6])", client)
        self.assertIn("command === 'QUIT' && /^MRTest(?:0[1-9]|1[0-6])$/", client)
        self.assertIn("command === 'JOIN' && /^MRTest(?:0[1-9]|1[0-6])$/", client)
        self.assertIn("bot.chat('/mr join')", client)
        self.assertIn("BOT_COMMAND_JOIN_DUPLICATE_SENT", client)
        self.assertIn("bot.lookAt(targetPosition.offset(0, 0.5, 0), true)", client)
        self.assertIn("bot.setControlState('forward', true)", client)
        self.assertIn("bot.setControlState('sprint', false)", client)
        self.assertIn("bot.setControlState('jump', false)", client)
        self.assertIn("NPC_WALKING_STARTED", client)
        self.assertIn("NPC_WAITING_FOR_GROUND", client)
        self.assertIn("NPC_POSITION_LOST", client)
        self.assertIn("if (positionReady && distanceSquared > 6.25)", client)
        self.assertIn("bot.entity.onGround !== true", client)
        self.assertIn("function vec3Json(position)", client)
        self.assertNotIn("toJSON()", client)
        self.assertNotIn("bot.teleport", client)

    def test_acceptance_stages_all_members_before_starting_matches(self):
        runner = (INTEGRATION / "run.py").read_text(encoding="utf-8")
        probe = (INTEGRATION / "TestProbePlugin.java").read_text(encoding="utf-8")
        factory = (ROOT / "src/main/java/dev/maceroulette/game/MatchConfigFactory.java").read_text(encoding="utf-8")
        self.assertIn('"match.auto-start", base.getBoolean("match.auto-start", true)', factory)
        self.assertIn('"  auto-start: false", "explicitly staged concurrent matches"', runner)
        self.assertIn("mrtest force-start {match_id}", runner)
        self.assertIn('case "force-start" -> forceStart(args, sender)', probe)
        self.assertIn("MRTEST_MATCH_FORCE_START", probe)
        self.assertIn('transitionTo", lifecycleType).invoke(aggregate, countdown)', probe)
        self.assertIn('advanceCountdown", int.class).invoke(aggregate, countdownSeconds)', probe)
        self.assertIn('transitionTo", lifecycleType).invoke(aggregate, running)', probe)
        self.assertIn('invoke(arenaA, "centerLocation")', probe)
        self.assertIn("markerPresent=", probe)
        self.assertNotIn("int x = 1400", probe)
        self.assertIn('return field(entry, "runtime")', probe)
        self.assertIn("MRTEST_ISOLATION .*distinctWorlds=true markerPresent=true blockIsolated=true", runner)
        self.assertIn("backendState={state_line}", runner)
        self.assertIn('row.put("lifecycle",', probe)

    def test_start_match_uses_one_player_teleport_before_round_intro(self):
        source = (ROOT / "src/main/java/dev/maceroulette/game/GameManager.java").read_text(encoding="utf-8")
        start = source.index("private boolean startMatch(")
        end = source.index("private void beginRound(", start)
        start_match = source[start:end]
        self.assertIn("enterMatchState(player)", start_match)
        self.assertIn("beginRound(true)", start_match)
        self.assertNotIn("spawnLocations(", start_match)
        self.assertNotIn("player.teleport(", start_match)
        self.assertIn("plugin.freeze().teleport(player, target)", source)

    def test_click_waits_for_client_walk_and_server_range_verification(self):
        client = (INTEGRATION / "click_npc.js").read_text(encoding="utf-8")
        probe = (INTEGRATION / "TestProbePlugin.java").read_text(encoding="utf-8")
        runner = (INTEGRATION / "run.py").read_text(encoding="utf-8")
        self.assertIn("BOT_POSITIONED_FOR_NPC_CLICK", client)
        self.assertIn("if (!positionReady)", client)
        self.assertIn("let positionReady = false", client)
        self.assertIn("distanceSquared <= 6.25", client)
        self.assertIn("armedUsers.has(username)", client)
        self.assertIn("BOT_POSITIONED_FOR_NPC_CLICK", client)
        self.assertIn("mrtest verify-position", runner)
        self.assertIn("MRTEST_PLAYER_POSITION_VERIFIED", probe)
        self.assertIn("worldSpawn=", probe)
        self.assertIn("movementPackets=", probe)
        self.assertIn("recordMovementPacket", probe)
        self.assertIn("MRTEST_INVALID_MOVEMENT_PACKET", probe)
        self.assertIn("movementPackets=", probe)
        self.assertIn("CLIENT_SERVER_POSITION_SYNC", client)
        self.assertIn("CLIENT_POSITION_SYNC_WORLD_STATE", client)
        self.assertIn("BOT_NONFINITE_POSITION_STATE", client)
        self.assertIn("PHYSICS_NONFINITE_RESULT", client)
        self.assertIn("bot.physics.simulatePlayer", client)
        self.assertIn("installPhysicsObserver();", client)
        self.assertIn("CLIENT_PHYSICS_OBSERVER_INSTALLED", client)
        self.assertIn("CLIENT_SELF_VELOCITY_PACKET", client)
        self.assertIn("CLIENT_POSITION_SYNC_APPLIED", client)
        self.assertIn("CLIENT_POSITION_SYNC_APPLIED", runner)
        self.assertIn("CLIENT_SELF_VELOCITY_PACKET", runner)
        self.assertIn("PHYSICS_NONFINITE_RESULT", runner)
        self.assertIn("CLIENT_POSITION_SYNC_WORLD_STATE", runner)
        self.assertIn("packetKeys: Object.keys(packet)", client)
        self.assertIn("reason: JSON.stringify(lastServerPositionSync)", client)
        self.assertIn("MRTEST_INVALID_MOVEMENT_PACKET", runner)
        self.assertIn("CLIENT_SERVER_POSITION_SYNC", runner)
        self.assertIn("lastServerPositionSync", runner)
        self.assertIn("appliedPosition", runner)
        self.assertNotIn("player.teleport(", probe)
        self.assertIn("world.setSpawnLocation", probe)
        self.assertIn("getHighestBlockYAt", probe)
        self.assertIn("NPC_WAITING_FOR_GROUND", client)
        self.assertIn("GameRule.SPAWN_RADIUS, 0", probe)
        self.assertIn("enable-player-collisions: false", runner)
        self.assertIn("velocity.packet-decode-logging=true", runner)
        self.assertIn('"NPC_WALKING_PROGRESS"', runner)
        self.assertIn("!sameWorld || !inRange || !onGround || !collisionBelow", probe)
        self.assertIn("getCollisionShape().getBoundingBoxes()", probe)
        self.assertIn("MRTEST_PLAYER_POSITION_NOT_VERIFIED", probe)
        self.assertIn("clientOnGround", client)
        self.assertIn("verify_deadline = time.monotonic() + 20", runner)

    def test_network_disconnect_preserves_offline_snapshot_until_recovery(self):
        listener = (ROOT / "src/main/java/dev/maceroulette/listener/ConnectionListener.java").read_text(
            encoding="utf-8")
        runtime = (ROOT / "src/main/java/dev/maceroulette/game/MatchRuntime.java").read_text(encoding="utf-8")
        registry = (ROOT / "src/main/java/dev/maceroulette/game/NetworkBackendRegistry.java").read_text(
            encoding="utf-8")
        states = (ROOT / "src/main/java/dev/maceroulette/game/PlayerStateManager.java").read_text(
            encoding="utf-8")
        game = (ROOT / "src/main/java/dev/maceroulette/game/GameManager.java").read_text(encoding="utf-8")
        self.assertIn("plugin.game().handleQuit(event.getPlayer())", listener)
        self.assertIn("plugin.playerStates().restore(event.getPlayer())", listener)
        self.assertIn("handoffOfflineSnapshots", runtime)
        self.assertIn("forNetworkRecovery(pendingSnapshots)", registry)
        self.assertIn("target.save(record)", states)
        self.assertIn("store.deleteVerified(record)", states)
        self.assertIn("plugin.playerStates().capture(player)", game)
        self.assertIn("session.isEliminated(uuid)", game)
        self.assertIn("stage=PLAYER_QUIT_HANDLING", game)
        self.assertIn("stage=PLAYER_QUIT_HANDLED", game)
        registry_source = (ROOT / "src/main/java/dev/maceroulette/game/NetworkBackendRegistry.java").read_text(
            encoding="utf-8")
        tick = registry_source[registry_source.index("private void tick()"):
                               registry_source.index("private static void reconcileMemberships")]
        self.assertLess(tick.index("syncLifecycle(aggregate, entry)"),
                        tick.index("reconcileMemberships(aggregate, entry)"))
        self.assertIn("MatchLifecycle.CLOSING", tick)
        self.assertIn("entries.isEmpty() && !permanentShutdownFailure", registry_source)
        retirement = registry_source[registry_source.index("private void retireOnMain"):
                                     registry_source.index("private <T> T callMain")]
        self.assertLess(retirement.index("evacuateManagedWorldPlayers"), retirement.index("worlds.destroy"))
        self.assertIn("owned.world().getPlayers().isEmpty()", retirement)

    def test_backend_admission_has_branch_specific_diagnostics_and_queue_rollback(self):
        backend = (ROOT / "src/main/java/dev/maceroulette/game/NetworkBackendRegistry.java").read_text(
            encoding="utf-8")
        game = (ROOT / "src/main/java/dev/maceroulette/game/GameManager.java").read_text(
            encoding="utf-8")
        self.assertIn("CONFIRMED_MEMBERSHIP_MISSING", backend)
        self.assertIn("MATCH_GENERATION_MISMATCH", backend)
        self.assertIn("snapshotRollback=", backend)
        self.assertIn("joinNetworkDetailed(player)", backend)
        self.assertIn("ARENA_RECOVERY_NOT_READY", game)
        self.assertIn("MATCH_LOBBY_TELEPORT_FAILED", game)
        self.assertIn("QUEUE_INITIALIZATION_EXCEPTION", game)
        self.assertIn("queue.remove(uuid)", game)

    def test_duplicate_click_acceptance_verifies_effective_dedupe_not_exact_packet_count(self):
        runner = (INTEGRATION / "run.py").read_text(encoding="utf-8")
        self.assertIn("duplicate_clicks < 1", runner)
        self.assertIn("operations_by_player != Counter(expected_operations)", runner)
        self.assertIn("len(use_entity_packets) != click_count + duplicate_clicks", runner)
        self.assertIn('event.get("target") != int(entity_id)', runner)
        self.assertNotIn('event.get("target") != int(npc_id)', runner)

    def test_exactly_once_stages_restores_and_reentry_order_are_required(self):
        runner = (INTEGRATION / "run.py").read_text(encoding="utf-8")
        backend = (ROOT / "src/main/java/dev/maceroulette/game/PlayerStateManager.java").read_text(
            encoding="utf-8")
        for stage in ("frontend_entry", "proxy_reserve", "proxy_reservation_result",
                      "backend_reserve_received", "backend_reserve_result", "proxy_connect",
                      "proxy_arrival", "backend_arrival_received", "backend_arrival_result",
                      "backend_membership_commit", "proxy_admission_result"):
            self.assertIn(f'"{stage}"', runner)
        self.assertIn('"status": "PASS"', runner)
        self.assertIn('else "NOT_REACHED"', runner)
        self.assertIn("player-state-restore player=", backend)
        self.assertIn("MRTest01 re-entered before its first admission's player-state snapshot", runner)
        self.assertIn("re-entered before its first admission's player-state snapshot", runner)

    def test_cleanup_order_and_direct_leak_queries_are_asserted(self):
        runner = (INTEGRATION / "run.py").read_text(encoding="utf-8")
        probe = (INTEGRATION / "TestProbePlugin.java").read_text(encoding="utf-8")
        registry = (ROOT / "src/main/java/dev/maceroulette/game/NetworkBackendRegistry.java").read_text(
            encoding="utf-8")
        for stage in ("RUNTIME_SHUTDOWN", "WORLD_EVACUATION", "WORLD_DESTROY", "RETIRED"):
            self.assertIn(stage, runner)
        for state in ("allocatorMatches", "allocatorReservations", "allocatorMemberships",
                      "registryEntries", "loadedManagedWorlds", "managedWorldDirectories",
                      "ownerMarkers", "snapshotRecords", "partialSnapshotFiles"):
            self.assertIn(f'"{state}"', probe)
        self.assertIn("result=COMPLETE remainingPlayers=", registry)
        self.assertIn("stage=PLAYER_QUIT_HANDLED", runner)
        self.assertIn("componentsDistinct", probe)
        self.assertIn("clonesDistinct", probe)
        self.assertIn("fresh_player_entry_after_complete_cleanup", runner)
        self.assertIn('"\\n".join(hub_server.history[fresh_started:])', runner)
        self.assertIn('"prior_empty_state": empty_after_initial_matches', runner)
        self.assertNotIn('"prior_empty_state": empty_after_two', runner)
        self.assertIn("MRTEST_MATCH_AUDIENCE_", runner)
        self.assertIn('Component.text(args[2])', probe)
        self.assertIn('args[2].matches("MRTEST_MATCH_AUDIENCE_[0-9]+")', probe)
        self.assertNotIn('Component.text("MRTEST_MATCH_MARKER_" + args[2])', probe)

    def test_network_join_command_reuses_frontend_admission_and_preserves_role_separation(self):
        plugin = (ROOT / "src/main/java/dev/maceroulette/MaceRoulettePlugin.java").read_text(
            encoding="utf-8")
        command = (ROOT / "src/main/java/dev/maceroulette/command/NetworkJoinCommand.java").read_text(
            encoding="utf-8")
        frontend = (ROOT / "src/main/java/dev/maceroulette/network/NetworkFrontend.java").read_text(
            encoding="utf-8")
        permission = (ROOT / "src/main/resources/plugin.yml").read_text(encoding="utf-8")
        frontend_start = plugin.index('if (role.equals("frontend"))')
        standalone_start = plugin.index('if (!role.equals("standalone"))')
        frontend_role = plugin[frontend_start:standalone_start]
        backend_role = plugin[plugin.index('if (role.equals("backend"))'):frontend_start]
        standalone_role = plugin[standalone_start:]
        self.assertIn('registerCommand("maceroulette", new NetworkJoinCommand(this));', frontend_role)
        self.assertNotIn('registerCommand("maceroulette", new NetworkJoinCommand(this));', backend_role)
        self.assertNotIn('registerCommand("maceroulette", new NetworkJoinCommand(this));', standalone_role)
        self.assertIn('registerCommand("maceroulette", new MaceRouletteCommand(this));', standalone_role)
        self.assertIn('args[0].equalsIgnoreCase("join")', command)
        self.assertIn('frontend.requestEntry(player, NetworkFrontend.EntrySource.COMMAND)', command)
        self.assertIn('player.hasPermission("maceroulette.play")', frontend)
        self.assertIn('case "PLAYER_ALREADY_ATTACHED", "ALREADY_MEMBER"',
                      (ROOT / "src/main/java/dev/maceroulette/network/NetworkEntryFeedback.java").read_text(
                          encoding="utf-8"))
        feedback = (ROOT / "src/main/java/dev/maceroulette/network/NetworkEntryFeedback.java").read_text(
            encoding="utf-8")
        velocity = (ROOT / "velocity-plugin/src/main/java/dev/maceroulette/velocity/MaceRouletteVelocity.java").read_text(
            encoding="utf-8")
        self.assertIn('case "BACKEND_UNAVAILABLE", "BACKEND_SERVER_UNREGISTERED", "PROXY_CLOSED"', feedback)
        self.assertIn('case "NO_ELIGIBLE_MATCH", "NO_MATCH_AVAILABLE", "INSTANCE_LIMIT_REACHED"', feedback)
        self.assertIn('requestEntry(player, EntrySource.NPC)', frontend)
        self.assertIn('requestEntry(player, NetworkFrontend.EntrySource.COMMAND)', command)
        self.assertIn('stage = source == EntrySource.NPC ? "NPC_ENTRY" : "COMMAND_ENTRY"', frontend)
        self.assertIn("maceroulette.play:", permission)
        self.assertIn("default: true", permission[permission.index("maceroulette.play:"):])
        # The live harness's existing NPC interaction remains the acceptance path; this guard
        # ensures the command addition does not remove or replace NPC-driven admission.
        runner = (INTEGRATION / "run.py").read_text(encoding="utf-8")
        self.assertIn("citizens_npc_bound", runner)
        self.assertIn("citizens_click_transfer_arrival_admission_return", runner)
        self.assertIn("real_citizens_interaction", runner)

    def test_velocity_reports_unconfirmed_admission_before_cancel_and_lobby_return(self):
        velocity = (ROOT / "velocity-plugin/src/main/java/dev/maceroulette/velocity/MaceRouletteVelocity.java").read_text(
            encoding="utf-8")
        arrival_start = velocity.index("private void notifyBackendArrival(")
        arrival_end = velocity.index("    @Subscribe(async = true)", arrival_start)
        arrival = velocity[arrival_start:arrival_end]
        catch_start = arrival.index("} catch (IOException | RuntimeException failure)")
        failure_message = 'player.sendMessage(Component.text("Mace Roulette could not confirm your admission.'
        failure_path_start = arrival.index(failure_message, catch_start)
        failed_admission_path = arrival[failure_path_start:]

        self.assertIn("response.status().equals(\"ADMITTED\")", arrival)
        self.assertTrue(failed_admission_path.startswith(failure_message))
        self.assertLess(failed_admission_path.index("player.sendMessage("),
                        failed_admission_path.index("pending.remove("))
        self.assertLess(failed_admission_path.index("pending.remove("),
                        failed_admission_path.index("sendCancel(transfer)"))
        self.assertLess(failed_admission_path.index("sendCancel(transfer)"),
                        failed_admission_path.index("createConnectionRequest("))

        timeout_start = velocity.index("private void expireTransfers()")
        timeout_end = velocity.index("    private void sendCancel(", timeout_start)
        timeout = velocity[timeout_start:timeout_end]
        self.assertIn("Mace Roulette connection timed out. Please try again from the frontend.", timeout)
        self.assertIn("sendCancel(transfer)", timeout)
        self.assertIn("createConnectionRequest(server)", timeout)

    def test_acceptance_requires_real_click_before_admission_and_cleans_both_matches(self):
        runner = (INTEGRATION / "run.py").read_text(encoding="utf-8")
        probe = (INTEGRATION / "TestProbePlugin.java").read_text(encoding="utf-8")
        client = (INTEGRATION / "click_npc.js").read_text(encoding="utf-8")
        self.assertIn("NPC_ENTRY", runner)
        self.assertIn("BACKEND_ADMISSION", runner)
        self.assertIn("stage=RETIRED cleanup=COMPLETE", runner)
        self.assertIn('"activeMatches": 0', runner)
        self.assertIn('"allocatorReservations": 0', runner)
        self.assertIn('"allocatorMemberships": 0', runner)
        self.assertIn('"managedWorldDirectories": []', runner)
        self.assertIn('"snapshotRecords": 0', runner)
        self.assertIn("BOT_QUIT_REQUESTED_FOR_MATCH_COMPLETION", client)
        self.assertIn("match-cleanup", client)
        self.assertIn("match-retire", (ROOT / "src/main/java/dev/maceroulette/game/NetworkBackendRegistry.java").read_text(
            encoding="utf-8"))
        self.assertIn("runtimeActive", probe)


if __name__ == "__main__":
    unittest.main()
