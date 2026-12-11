#!/usr/bin/env python3
"""Run real Paper/Velocity/Citizens/Mineflayer acceptance in a disposable local cluster.

No production endpoints are accepted or contacted. All server directories, generated credentials,
ports, players, worlds, logs, and evidence live below a fresh temporary directory.
"""
from __future__ import annotations
import argparse
from collections import Counter
import hashlib
import json
import os
from pathlib import Path
import queue
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time
import uuid
import zipfile

ROOT = Path(__file__).resolve().parents[2]
INTEGRATION = Path(__file__).resolve().parent
PAPER_API_LINE = "1.21.4"
PAPER_BUILD = 232
VELOCITY_API_LINE = "4.3.1"
VELOCITY_BUILD = 45
CITIZENS_BUILD = 3714
MINEFLAYER_PIN = "4.39.0"
ACCEPTANCE_ASSERTIONS = {
    "real_citizens_interaction": "citizens_interaction_each_player",
    "duplicate_click_deduplication_and_exactly_once_routing": "correlated_npc_to_admission",
    "network_join_command_admission": "network_join_command_after_cleanup",
    "two_attack_matches_and_runtime_world_clone_isolation": "two_concurrent_matches_and_world_isolation",
    "match_ui_audience_isolation": "match_ui_audience_isolation",
    "fresh_player_can_enter_after_previous_matches_are_fully_cleaned": "fresh_player_entry_after_complete_cleanup",
    "disconnect_elimination_and_match_completion": "both_match_lifecycles_completed_cleanup_and_returned",
    "per_admission_state_restore_and_fresh_reentry": "both_match_lifecycles_completed_cleanup_and_returned",
    "survivors_return_to_hub": "both_match_lifecycles_completed_cleanup_and_returned",
    "ordered_evacuation_destruction_and_retirement": "both_match_lifecycles_completed_cleanup_and_returned",
    "empty_allocator_reservation_membership_world_snapshot_state": "registry_reservation_membership_world_snapshot_state_empty",
    "clean_disposable_server_shutdown": "clean_shutdown",
}

class AcceptanceError(RuntimeError):
    pass

def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()

def assertion_statuses(evidence: dict) -> dict[str, dict[str, str]]:
    stages = evidence.get("stages", {})
    return {name: {"status": "PASS" if stages.get(stage, {}).get("passed") is True else "NOT_REACHED",
                   "evidence_stage": stage}
            for name, stage in ACCEPTANCE_ASSERTIONS.items()}

def request_stage_lines(request_id: str, player_id: str, hub_history: list[str],
                        velocity_history: list[str], backend_history: list[str]) -> dict[str, list[str]]:
    return {
        "frontend_entry": [line for line in hub_history
                           if f"request={request_id} stage=" in line
                           and re.search(r"\bstage=(?:NPC_ENTRY|COMMAND_ENTRY)\b", line)
                           and f"player={player_id} " in line],
        "proxy_reserve": [line for line in velocity_history
                          if f"request={request_id} stage=BACKEND_RESERVE player={player_id} " in line],
        "proxy_reservation_result": [line for line in velocity_history
                                      if f"request={request_id} stage=BACKEND_RESERVATION player={player_id} " in line],
        "backend_reserve_received": [line for line in backend_history
                                     if f"request={request_id} stage=CONTROL_RECEIVED type=RESERVE_REQUEST player={player_id} " in line],
        "backend_reserve_result": [line for line in backend_history
                                   if f"request={request_id} type=RESERVE_REQUEST player={player_id} peer=velocity-main " in line],
        "proxy_connect": [line for line in velocity_history
                          if f"request={request_id} stage=CONNECTION_RESULT player={player_id} " in line],
        "proxy_arrival": [line for line in velocity_history
                          if f"request={request_id} stage=BACKEND_ARRIVAL player={player_id} " in line],
        "backend_arrival_received": [line for line in backend_history
                                     if f"request={request_id} stage=CONTROL_RECEIVED type=ARRIVAL_REQUEST player={player_id} " in line],
        "backend_arrival_result": [line for line in backend_history
                                   if f"request={request_id} type=ARRIVAL_REQUEST player={player_id} peer=velocity-main " in line],
        "backend_membership_commit": [line for line in backend_history
                                       if f"request={request_id} stage=BACKEND_MATCH_MEMBERSHIP_CONFIRMED player={player_id} " in line],
        "proxy_admission_result": [line for line in velocity_history
                                    if f"request={request_id} stage=BACKEND_ADMISSION player={player_id} " in line],
    }

def free_port() -> int:
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return int(sock.getsockname()[1])

def require_file(path: str, label: str) -> Path:
    file = Path(path).expanduser().resolve(strict=True)
    if not file.is_file() or file.is_symlink(): raise AcceptanceError(f"{label} must be a real file: {file}")
    return file

def require_executable(path: str, label: str) -> Path:
    resolved = shutil.which(path) if os.sep not in path else path
    if not resolved: raise AcceptanceError(f"{label} executable was not found: {path}")
    executable = Path(resolved).expanduser().resolve(strict=True)
    if not executable.is_file() or not os.access(executable, os.X_OK):
        raise AcceptanceError(f"{label} must be an executable file: {executable}")
    return executable

def verify_lock(lock_path: Path, artifacts: dict[str, Path]) -> dict:
    lock = json.loads(lock_path.read_text(encoding="utf-8"))
    if lock.get("schema") != 1 or set(lock.get("artifacts", {})) != set(artifacts):
        raise AcceptanceError("runtime lock must contain schema 1 and exact paper/velocity/citizens artifact records")
    resolved = {}
    for role, path in artifacts.items():
        if not zipfile.is_zipfile(path): raise AcceptanceError(f"{role} input is not a JAR/ZIP archive")
        row = lock["artifacts"][role]
        expected = row.get("sha256", "")
        version = row.get("version", "")
        if not re.fullmatch(r"[0-9a-f]{64}", expected) or not isinstance(version, str) or not version.strip():
            raise AcceptanceError(f"runtime lock needs an exact version and lowercase SHA-256 for {role}")
        actual = sha256(path)
        if actual != expected: raise AcceptanceError(f"{role} SHA-256 differs from runtime lock")
        source = row.get("source", "")
        process_java = row.get("process_java")
        if not isinstance(source, str) or not source.startswith("https://"):
            raise AcceptanceError(f"runtime lock must record the official HTTPS source for {role}")
        if not isinstance(process_java, int):
            raise AcceptanceError(f"runtime lock must record the required Java runtime for {role}")
        resolved[role] = {"version": version, "build": row.get("build"), "source": source,
                          "path_name": path.name, "sha256": actual,
                          "upstream_sha256_verified": row.get("upstream_sha256_verified"),
                          "process_java": process_java}
    if (resolved["paper"]["build"] != PAPER_BUILD or PAPER_API_LINE not in resolved["paper"]["version"]
            or resolved["paper"]["process_java"] != 21 or "fill.papermc.io/v3/projects/paper/versions/1.21.4/builds/232" not in resolved["paper"]["source"]):
        raise AcceptanceError("Paper runtime lock must be the official 1.21.4 build 232 artifact for Java 21")
    if (resolved["velocity"]["build"] != VELOCITY_BUILD or VELOCITY_API_LINE not in resolved["velocity"]["version"]
            or resolved["velocity"]["process_java"] != 25 or "fill.papermc.io/v3/projects/velocity/versions/4.3.1/builds/45" not in resolved["velocity"]["source"]):
        raise AcceptanceError("Velocity runtime lock must be the official 4.3.1 build 45 artifact for Java 25")
    if (resolved["citizens"]["build"] != CITIZENS_BUILD or "2.0.37" not in resolved["citizens"]["version"]
            or resolved["citizens"]["process_java"] != 21 or "ci.citizensnpcs.co/view/Citizens/job/Citizens2/3714/artifact/" not in resolved["citizens"]["source"]):
        raise AcceptanceError("Citizens runtime lock must be official Jenkins build 3714 / 2.0.37 hosted by Java 21 Paper")
    with zipfile.ZipFile(artifacts["citizens"]) as archive:
        if "plugin.yml" not in archive.namelist(): raise AcceptanceError("Citizens jar has no root plugin.yml")
        citizens_yml = archive.read("plugin.yml").decode("utf-8", errors="strict")
    version_match = re.search(r'''(?m)^version:\s*["']?([^\s"']+)''', citizens_yml)
    if not version_match or "2.0.37" not in version_match.group(1):
        raise AcceptanceError("Citizens jar metadata does not identify the pinned 2.0.37 version line")
    if MINEFLAYER_PIN not in json.loads((INTEGRATION / "package-lock.json").read_text()).get("packages", {}).get("", {}).get("dependencies", {}).get("mineflayer", ""):
        raise AcceptanceError("Mineflayer dependency lock is not pinned to the tested version")
    matrix = lock.get("java_matrix", {})
    if matrix != {"paper": 21, "velocity": 25, "citizens_host": 21}:
        raise AcceptanceError("runtime lock Java matrix must be Paper/Citizens 21 and Velocity 25")
    return {"schema": 1, "artifacts": resolved, "paper_api_line": PAPER_API_LINE,
            "velocity_api_line": VELOCITY_API_LINE, "mineflayer": MINEFLAYER_PIN,
            "java_matrix": matrix}

class Server:
    def __init__(self, name: str, command: list[str], cwd: Path, env: dict[str, str], log_path: Path):
        self.name, self.command, self.cwd, self.env, self.log_path = name, command, cwd, env, log_path
        self.lines: queue.Queue[str] = queue.Queue()
        self.history: list[str] = []
        self.process: subprocess.Popen | None = None
        self.reader: threading.Thread | None = None

    def start(self) -> None:
        log = self.log_path.open("w", encoding="utf-8")
        self.process = subprocess.Popen(self.command, cwd=self.cwd, env=self.env, stdin=subprocess.PIPE,
                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1, start_new_session=True)
        log.close()
        def pump() -> None:
            assert self.process and self.process.stdout
            with self.log_path.open("a", encoding="utf-8") as output:
                for line in self.process.stdout:
                    output.write(line); output.flush()
                    self.lines.put(line.rstrip("\n"))
                    self.history.append(line.rstrip("\n"))
        self.reader = threading.Thread(target=pump, name=f"logs-{self.name}", daemon=True)
        self.reader.start()

    def send(self, command: str) -> None:
        if not self.process or not self.process.stdin: raise AcceptanceError(f"{self.name} is not running")
        self.process.stdin.write(command + "\n"); self.process.stdin.flush()

    def wait_for(self, pattern: str, timeout: float, description: str | None = None) -> str:
        compiled = re.compile(pattern)
        # A marker may have been emitted between process startup and the caller reaching this
        # wait; preserve and search complete history before blocking on the live queue.
        for line in self.history:
            if compiled.search(line): return line
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            if self.process and self.process.poll() is not None:
                tail = "\n".join(self.history[-30:])
                raise AcceptanceError(f"{self.name} exited with {self.process.returncode} while waiting for {description or pattern}; log tail:\n{tail}")
            try: line = self.lines.get(timeout=min(0.25, max(0.01, end - time.monotonic())))
            except queue.Empty: continue
            if compiled.search(line): return line
        tail = "\n".join(self.history[-30:])
        raise AcceptanceError(f"timeout waiting for {self.name}: {description or pattern}\n{tail}")

    def matches(self, pattern: str) -> list[str]:
        compiled = re.compile(pattern)
        return [line for line in self.history if compiled.search(line)]

    def stop(self) -> None:
        if not self.process or self.process.poll() is not None: return
        try:
            if self.process.stdin:
                command = "shutdown" if self.name == "velocity" else "stop"
                self.process.stdin.write(command + "\n"); self.process.stdin.flush()
            self.process.wait(timeout=35)
        except Exception:
            self.process.terminate()
            try: self.process.wait(timeout=5)
            except subprocess.TimeoutExpired: self.process.kill(); self.process.wait(timeout=5)

def set_yaml(text: str, pattern: str, replacement: str, label: str) -> str:
    result, count = re.subn(pattern, replacement, text, count=1, flags=re.M)
    if count != 1: raise AcceptanceError(f"could not configure {label} in packaged Paper config")
    return result

def set_yaml_section(text: str, section: str, key: str, value: str, label: str) -> str:
    """Update a child key only inside the named two-space YAML section."""
    lines = text.splitlines(keepends=True)
    section_pattern = re.compile(rf"^  {re.escape(section)}:\s*(?:#.*)?(?:\r?\n)?$")
    section_indexes = [index for index, line in enumerate(lines) if section_pattern.match(line)]
    if len(section_indexes) != 1:
        raise AcceptanceError(f"could not uniquely locate {label} section {section}")
    start = section_indexes[0] + 1
    end = len(lines)
    for index in range(start, len(lines)):
        line = lines[index]
        if line.strip() and not line.lstrip().startswith("#"):
            indent = len(line) - len(line.lstrip(" "))
            if indent <= 2:
                end = index
                break
    child_pattern = re.compile(rf"^    {re.escape(key)}:[ \t]*.*$")
    children = [index for index in range(start, end) if child_pattern.match(lines[index].rstrip("\r\n"))]
    if len(children) != 1:
        raise AcceptanceError(f"could not uniquely locate {label} key {section}.{key}")
    index = children[0]
    newline = "\r\n" if lines[index].endswith("\r\n") else "\n"
    lines[index] = f"    {key}: {value}{newline}"
    return "".join(lines)


def set_property(text: str, key: str, value: str) -> str:
    result, count = re.subn(rf"(?m)^{re.escape(key)}=.*$", f"{key}={value}", text, count=1)
    if count != 1: raise AcceptanceError(f"missing Velocity property {key}")
    return result

def paper_properties(port: int) -> str:
    return (f"server-ip=127.0.0.1\nserver-port={port}\nlevel-name=world\n"
            "online-mode=false\nmax-players=32\nspawn-protection=0\nview-distance=4\n"
            "simulation-distance=4\nnetwork-compression-threshold=256\nenable-rcon=false\n")

def prepare_paper(root: Path, role: str, port: int, paper_jar: Path, plugin_jar: Path,
                  citizens_jar: Path | None, config: Path, probe_jar: Path) -> None:
    (root / "plugins").mkdir(parents=True)
    shutil.copy2(paper_jar, root / "paper.jar")
    shutil.copy2(plugin_jar, root / "plugins" / plugin_jar.name)
    shutil.copy2(probe_jar, root / "plugins" / "MaceRouletteNetworkTestProbe.jar")
    if citizens_jar: shutil.copy2(citizens_jar, root / "plugins" / citizens_jar.name)
    (root / "server.properties").write_text(paper_properties(port), encoding="utf-8")
    (root / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    if role == "frontend":
        paper_config = root / "config"
        paper_config.mkdir(exist_ok=True)
        (paper_config / "paper-global.yml").write_text(
            "collisions:\n  enable-player-collisions: false\n", encoding="utf-8")
    (root / "plugins" / "MaceRoulette").mkdir()
    shutil.copy2(config, root / "plugins" / "MaceRoulette" / "config.yml")
    (root / "plugins" / "MaceRouletteNetworkTestProbe").mkdir()
    shutil.copy2(INTEGRATION / "config.yml", root / "plugins" / "MaceRouletteNetworkTestProbe" / "config.yml")

def package_probe_jar(classes: Path, probe: Path) -> None:
    """Package every javac output plus plugin resources; never silently omit generated classes."""
    class_files = sorted(classes.rglob("*.class"))
    required_classes = {
        "dev/maceroulette/networktest/TestProbePlugin.class",
        "dev/maceroulette/networktest/TestPacketReceiveHandler.class",
    }
    compiled_classes = {path.relative_to(classes).as_posix(): path for path in class_files}
    relative_classes = {name: path for name, path in compiled_classes.items()
                        if not name.startswith("io/netty/channel/")}
    missing_classes = sorted(required_classes - set(relative_classes))
    if missing_classes:
        raise AcceptanceError(f"probe compilation did not produce required classes: {missing_classes}")
    resources = {"plugin.yml": INTEGRATION / "plugin.yml",
                 "config.yml": INTEGRATION / "config.yml"}
    missing_resources = [name for name, path in resources.items() if not path.is_file()]
    if missing_resources:
        raise AcceptanceError(f"probe resources are missing: {missing_resources}")
    with zipfile.ZipFile(probe, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, path in relative_classes.items():
            archive.write(path, name)
        for name, path in resources.items():
            archive.write(path, name)
    with zipfile.ZipFile(probe) as archive:
        packaged = set(archive.namelist())
    required = set(relative_classes) | set(resources)
    missing = sorted(required - packaged)
    if missing:
        raise AcceptanceError(f"probe jar is missing compiled classes or resources: {missing}")
    if any(name.startswith("io/netty/channel/") for name in packaged):
        raise AcceptanceError("compile-only Netty signature stubs must never be packaged")

def build_probe(work: Path, java21: str) -> Path:
    classes = work / "probe-classes"
    classes.mkdir()
    classpath = str(ROOT / "libs" / "*")
    sources = [INTEGRATION / "TestProbePlugin.java", INTEGRATION / "TestPacketReceiveHandler.java"]
    sourcepath = os.pathsep.join((str(INTEGRATION), str(INTEGRATION / "compile-stubs")))
    javac = Path(java21).with_name("javac")
    if not javac.is_file(): raise AcceptanceError(f"matching javac is missing beside Java 21: {javac}")
    result = subprocess.run([str(javac), "-encoding", "UTF-8", "-sourcepath", sourcepath,
                             "-cp", classpath, "-d", str(classes), *(str(source) for source in sources)],
                            text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, check=False)
    if result.returncode: raise AcceptanceError("probe compilation failed:\n" + result.stdout[-6000:])
    probe = work / "MaceRouletteNetworkTestProbe.jar"
    package_probe_jar(classes, probe)
    return probe

def create_velocity_config(directory: Path, port: int, hub_port: int, backend_port: int) -> None:
    (directory / "velocity.toml").write_text(f'''config-version = "2.7"
bind = "127.0.0.1:{port}"
motd = "Mace Roulette Isolated Acceptance"
show-max-players = 32
online-mode = false
player-info-forwarding-mode = "none"
announce-forge = false
kick-existing-players = false
ping-passthrough = "DISABLED"
[servers]
hub = "127.0.0.1:{hub_port}"
mace-backend = "127.0.0.1:{backend_port}"
try = ["hub"]
[forced-hosts]
[advanced]
compression-threshold = 256
compression-level = -1
login-ratelimit = 3000
connection-timeout = 5000
read-timeout = 30000
''', encoding="utf-8")

def setup_velocity(root: Path, velocity_jar: Path, velocity_plugin: Path, port: int,
                   hub_port: int, backend_port: int, control_velocity_port: int,
                   control_backend_port: int) -> None:
    (root / "plugins").mkdir(parents=True)
    shutil.copy2(velocity_jar, root / "velocity.jar")
    shutil.copy2(velocity_plugin, root / "plugins" / velocity_plugin.name)
    create_velocity_config(root, port, hub_port, backend_port)
    settings = (ROOT / "velocity-plugin/src/main/resources/config.properties").read_text(encoding="utf-8")
    for key, value in (("bind", "127.0.0.1"), ("port", str(control_velocity_port)),
                       ("control-peers", "hub-paper,mace-backend"), ("backend-host", "127.0.0.1"),
                       ("backend-port", str(control_backend_port)),  ("backend-identity", "mace-backend"),
                       ("backend-server", "mace-backend"), ("frontend-servers", "hub"),
                       ("lobby-server", "hub"), ("secret-env", "MACE_NETWORK_SECRET"), ("timeout-ms", "28000")):
        settings = set_property(settings, key, value)
    plugin_data = root / "plugins" / "maceroulette-velocity"
    plugin_data.mkdir()
    (plugin_data / "config.properties").write_text(settings, encoding="utf-8")

def load_artifacts(args: argparse.Namespace) -> tuple[dict[str, Path], dict[str, Path], Path, Path, Path]:
    external = {key: require_file(getattr(args, key), key) for key in ("paper", "velocity", "citizens")}
    plugin = {key: require_file(getattr(args, key), key) for key in
              ("frontend_plugin", "backend_plugin", "velocity_plugin")}
    runtime = verify_lock(require_file(args.runtime_lock, "runtime lock"), external)
    return external, plugin, runtime, require_executable(args.java21, "Java 21"), require_executable(args.java25, "Java 25")

def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    for option in ("paper", "velocity", "citizens", "frontend-plugin", "backend-plugin", "velocity-plugin", "runtime-lock"):
        parser.add_argument("--" + option, required=True)
    parser.add_argument("--java21", default=os.environ.get("JAVA21", "java"))
    parser.add_argument("--java25", default=os.environ.get("JAVA25", "java"))
    parser.add_argument("--artifact-dir", type=Path,
                        help="copy sanitized evidence and server/client logs here (never copies secret configs/worlds)")
    parser.add_argument("--keep-workdir", action="store_true")
    args = parser.parse_args()
    args.frontend_plugin = getattr(args, "frontend_plugin")
    args.backend_plugin = getattr(args, "backend_plugin")
    args.velocity_plugin = getattr(args, "velocity_plugin")
    source_commit = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    workflow_commit = os.environ.get("GITHUB_SHA")
    try:
        if workflow_commit and workflow_commit != source_commit:
            raise AcceptanceError(f"workflow source SHA {workflow_commit} differs from checkout HEAD {source_commit}")
        external, plugins, versions, java21, java25 = load_artifacts(args)
        # Verify the runtime binaries before creating any process or network listener.
        for executable, major in ((java21, 21), (java25, 25)):
            result = subprocess.run([str(executable), "-version"], text=True, stdout=subprocess.PIPE,
                                    stderr=subprocess.STDOUT, check=False)
            match = re.search(r'version "(?:1\.)?(\d+)', result.stdout)
            if result.returncode or not match or int(match.group(1)) != major:
                raise AcceptanceError(f"{executable} must be Java {major}; got {result.stdout.strip()}")
        temp = Path(tempfile.mkdtemp(prefix="mr-network-acceptance-"))
        if not args.keep_workdir:
            # Persist only sanitized evidence to the repository after the run; disposable server state is removed.
            cleanup = True
        else:
            cleanup = False
        evidence = {"schema": 1, "source_commit": source_commit,
                    "started_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
                    "verdict": "RUNNING", "versions": versions,
                    "plugin_artifacts": {name: {"file": path.name, "sha256": sha256(path)}
                                         for name, path in plugins.items()},
                    "stages": {}, "limitations": []}
        servers: list[Server] = []
        client_processes: list[subprocess.Popen] = []
        client_log_paths: list[Path] = []
        client_trace_dir = temp / "client-traces"
        client_trace_dir.mkdir()
        client_diagnostic_snapshots: dict[str, list[str]] = {}
        npm_prefix = temp / "node"
        try:
            npm = shutil.which("npm")
            node = shutil.which("node")
            if not npm or not node: raise AcceptanceError("Node.js and npm are required for real Mineflayer clients")
            npm_prefix.mkdir()
            shutil.copy2(INTEGRATION / "package.json", npm_prefix / "package.json")
            shutil.copy2(INTEGRATION / "package-lock.json", npm_prefix / "package-lock.json")
            npm_result = subprocess.run([npm, "ci", "--prefix", str(npm_prefix), "--ignore-scripts", "--no-audit", "--no-fund"],
                                        text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, check=False)
            if npm_result.returncode: raise AcceptanceError("npm ci failed:\n" + npm_result.stdout[-6000:])
            probe = build_probe(temp, str(java21))
            ports = {name: free_port() for name in ("velocity", "hub", "backend", "control_velocity", "control_backend")}
            while len(set(ports.values())) != len(ports): ports = {name: free_port() for name in ports}
            secret = os.urandom(32).hex()
            env = {**os.environ, "MACE_NETWORK_SECRET": secret}
            hub = temp / "hub"; backend = temp / "backend"; velocity = temp / "velocity"
            hub_config = ROOT / "dist/config-frontend.yml"
            backend_config = ROOT / "dist/config-backend.yml"
            if not hub_config.is_file() or not backend_config.is_file():
                raise AcceptanceError("build role artifacts first; dist/config-frontend.yml and config-backend.yml are missing")
            hub_text = hub_config.read_text(encoding="utf-8")
            hub_text = set_yaml(hub_text, r"^  role: .+$", "  role: frontend", "Hub frontend role")
            hub_text = set_yaml_section(hub_text, "frontend", "velocity-port",
                                        str(ports["control_velocity"]), "frontend Velocity port")
            hub_text = set_yaml_section(hub_text, "frontend", "timeout-ms", "28000",
                                        "frontend control timeout")
            backend_text = backend_config.read_text(encoding="utf-8")
            backend_text = set_yaml(backend_text, r"^  role: .+$", "  role: backend", "backend role")
            backend_text = set_yaml(backend_text, r"(?m)^    port: [0-9]+$", f"    port: {ports['control_backend']}", "backend control port")
            backend_text = set_yaml(backend_text, r"(?m)^    peers: \[\]$", "    peers:\n      - velocity-main", "backend peer")
            backend_text = set_yaml(backend_text, r"(?m)^    velocity-port: [0-9]+$", f"    velocity-port: {ports['control_velocity']}", "backend Velocity port")
            # Keep both queues open while staggered real clients perform NPC transfers; otherwise
            # the first four admissions can start a match before the later clients arrive.
            backend_text = set_yaml(backend_text, r"(?m)^  start-countdown-seconds: [0-9]+$",
                                    "  start-countdown-seconds: 90", "concurrent admission window")
            backend_text = set_yaml(backend_text, r"(?m)^  auto-start: (?:true|false)$",
                                    "  auto-start: false", "explicitly staged concurrent matches")
            backend_text = set_yaml(backend_text, r"(?m)^  attack-seconds: [0-9.]+$",
                                    "  attack-seconds: 180.0", "extended integration gameplay window")
            hub.parent.mkdir(parents=True, exist_ok=True); backend.parent.mkdir(parents=True, exist_ok=True)
            hcfg = temp / "config-frontend.yml"; hcfg.write_text(hub_text, encoding="utf-8")
            bcfg = temp / "config-backend.yml"; bcfg.write_text(backend_text, encoding="utf-8")
            shutil.copy2(hcfg, temp / "hub.yml"); shutil.copy2(bcfg, temp / "backend.yml")
            prepare_paper(hub, "frontend", ports["hub"], external["paper"], plugins["frontend_plugin"],
                          external["citizens"], hcfg, probe)
            prepare_paper(backend, "backend", ports["backend"], external["paper"], plugins["backend_plugin"],
                          None, bcfg, probe)
            (backend / "plugins" / "MaceRouletteNetworkTestProbe" / "config.yml").write_text("role: backend\n", encoding="utf-8")
            setup_velocity(velocity, external["velocity"], plugins["velocity_plugin"], ports["velocity"],
                           ports["hub"], ports["backend"], ports["control_velocity"], ports["control_backend"])

            java21_path = str(java21)
            java25_path = str(java25)
            for label, server_root, java_path, jar, logfile in (
                ("hub", hub, java21_path, "paper.jar", "hub.log"),
                ("backend", backend, java21_path, "paper.jar", "backend.log"),
                ("velocity", velocity, java25_path, "velocity.jar", "velocity.log")):
                command = [java_path, "-Xms512M", "-Xmx1536M"]
                if label == "velocity": command.append("-Dvelocity.packet-decode-logging=true")
                command.extend(["-jar", jar])
                if label != "velocity": command.append("--nogui")
                server = Server(label, command, server_root, env, temp / logfile)
                server.start(); servers.append(server)
                if label == "velocity":
                    server.wait_for(r"Booting up Velocity 4\.3\.1", 180, "Velocity startup")
                else:
                    server.wait_for(r"Done \(.*\)! For help, type \"help\"", 180, f"{label} startup")
                    server.send("version")
                    server.wait_for(r"Paper version 1\.21\.4-232", 20, f"{label} exact Paper build")
                if label != "velocity":
                    server.wait_for(r"MRTEST_PROBE_READY role=", 30, f"{label} test probe enabled")
                if label == "hub":
                    server.wait_for(r"\[Citizens\] Enabling Citizens v2\.0\.37.*3714", 30, "pinned Citizens plugin enabled")
                    server.wait_for(r"Citizens frontend ready as hub-paper; binding UNBOUND", 30, "frontend role and Citizens API registration")
                if label == "backend":
                    server.wait_for(r"Network backend ready as mace-backend;", 30, "backend admission listener enabled")
                if label == "velocity":
                    server.wait_for(r"Mace Roulette Velocity bridge ready as velocity-main", 30, "Velocity bridge plugin enabled")
                evidence["stages"][f"{label}_startup"] = {"passed": True, "log": logfile,
                    "probe_enabled": label != "velocity"}

            hub_server, backend_server = servers[0], servers[1]
            node = shutil.which("node")
            script = str(INTEGRATION / "click_npc.js")
            def start_clients(first: int, count: int, roundtrip: bool) -> tuple[subprocess.Popen, Path]:
                logfile = temp / f"mineflayer-{first}-{count}.jsonl"
                client_log_paths.append(logfile)
                proc = subprocess.Popen([node, script, "127.0.0.1", str(ports["velocity"]), str(first), str(count),
                                         "MRNetEntry", str(roundtrip).lower()], cwd=INTEGRATION,
                                        env={**env, "NODE_PATH": str(npm_prefix / "node_modules"),
                                             "MACE_TRACE_DIR": str(client_trace_dir)}, stdin=subprocess.PIPE,
                                        stdout=logfile.open("w", encoding="utf-8"), stderr=subprocess.STDOUT, text=True)
                client_processes.append(proc)
                return proc, logfile
            client_one, client_one_log = start_clients(1, 1, True)
            wait_file_pattern(client_one_log, r'"event":"BOT_SPAWNED"', 30, "real test player spawn")
            first_spawn = next(json.loads(line) for line in client_one_log.read_text(encoding="utf-8").splitlines()
                               if '"event":"BOT_SPAWNED"' in line)
            first_player_uuid = first_spawn.get("uuid")
            if not first_player_uuid:
                raise AcceptanceError("Mineflayer spawn event did not expose the player's authenticated test UUID")
            loaded_line = hub_server.wait_for(
                rf"MRTEST_CLIENT_LOADED player={re.escape(first_player_uuid)} timeout=false",
                15, "Paper observed the protocol player-loaded acknowledgement without timeout")
            evidence["stages"]["client_loaded_protocol_handshake"] = {
                "passed": True, "player": first_player_uuid, "timeout": False, "log": loaded_line}
            tap_line = hub_server.wait_for(r"MRTEST_PACKET_TAP_READY player=[0-9a-f-]{36} .*position=before",
                                           30, "server-side decoded packet tap before Paper dispatch")
            evidence["stages"]["server_use_entity_packet_tap"] = {
                "passed": True, "position": "before Paper packet_handler", "log": tap_line}
            hub_server.send("mrtest npc MRNetEntry")
            npc_line = hub_server.wait_for(r"MRTEST_NPC_CREATED id=\d+ .*spawned=true", 30, "real Citizens NPC spawn")
            npc = re.search(r"MRTEST_NPC_CREATED id=(\d+) uuid=([0-9a-f-]+) entityId=(\d+)", npc_line)
            if not npc: raise AcceptanceError("NPC probe did not emit its registry ID, UUID, and server entity ID")
            npc_id, npc_uuid, entity_id = npc.group(1), npc.group(2), int(npc.group(3))
            hub_server.send(f"mrnetwork npc bind {npc_id}")
            hub_server.wait_for(rf"Bound Citizens NPC ID {npc_id} with verified UUID", 20, "persisted Citizens ID/UUID binding")
            hub_server.send("mrnetwork npc status")
            status_line = hub_server.wait_for(
                rf"Mace Roulette NPC: VALID Citizens NPC id={npc_id} uuid={re.escape(npc_uuid)}",
                20, "validated Citizens ID/UUID binding status")
            evidence["stages"]["citizens_npc_bound"] = {
                "passed": True, "npc_id": int(npc_id), "npc_uuid": npc_uuid, "status": status_line}
            wait_file_pattern(client_one_log, r'"event":"NPC_CLICKED"', 30,
                              "Mineflayer sent a real NPC interaction packet")
            received_packet = hub_server.wait_for(
                rf"MRTEST_USE_ENTITY_RECEIVED player=[0-9a-f-]{{36}} entityId={entity_id} attack=false "
                r"actionType=InteractionAction hand=MAIN_HAND sneaking=false",
                15, "Paper Netty pipeline received the decoded main-hand interact packet before dispatch")
            evidence["stages"]["server_received_valid_use_entity"] = {
                "passed": True, "player": re.search(r"player=([0-9a-f-]{36})", received_packet).group(1),
                "entity_id": entity_id, "action": "interact", "hand": "main", "sneaking": False,
                "log": received_packet}
            hub_server.wait_for(r"MRTEST_PLAYER_INTERACT_ENTITY player=[0-9a-f-]{36} entityId=\d+ entityType=",
                                15, "Paper received player-to-NPC entity interaction")
            hub_server.wait_for(rf"MRTEST_CITIZENS_RIGHT_CLICK npcId={npc_id} .*clicker=",
                                30, "server-observed Citizens NPC right-click event")
            frontend_request_line = hub_server.wait_for(
                r"\[network-op\] request=[0-9a-f-]{36} stage=NPC_ENTRY player=[0-9a-f-]{36} .*peer=velocity-main",
                20, "frontend emitted one correlated admission request")
            request_match = re.search(r"request=([0-9a-f-]{36})", frontend_request_line)
            if not request_match:
                raise AcceptanceError("frontend NPC entry log lacked a correlated request UUID")
            first_request_id = request_match.group(1)
            provision_ready_line = backend_server.wait_for(
                r"match-provision id=1 stage=READY", 30,
                "backend completed and durably marked the first isolated match before reservation")
            reservation_line = backend_server.wait_for(
                rf"request={first_request_id} type=RESERVE_REQUEST player={re.escape(first_player_uuid)} "
                r"peer=velocity-main result=(?:RESERVED_NEW|RESERVED_EXISTING|PLAYER_ALREADY_RESERVED)",
                30, "backend durably reserved the correlated frontend admission")
            evidence["stages"]["provision_before_durable_reservation"] = {
                "passed": True, "request_id": first_request_id, "match_id": 1,
                "provision_log": provision_ready_line, "reservation_log": reservation_line}
            wait_file_pattern(client_one_log, r'"event":"BOT_ACCEPTED"', 240, "NPC click, admission, lobby return and re-entry")
            evidence["stages"]["citizens_click_transfer_arrival_admission_return"] = {
                "passed": True, "round_trip_client": "MRTest01", "evidence_file": client_one_log.name}
            client_rest, client_rest_log = start_clients(2, 11, False)
            positioned_players = {}
            expected_names = [f"MRTest{index:02d}" for index in range(2, 13)]
            position_deadline = time.monotonic() + 90
            while len(positioned_players) < len(expected_names) and time.monotonic() < position_deadline:
                for username in expected_names:
                    if username in positioned_players:
                        continue
                    trace_path = client_trace_dir / f"{username}.jsonl"
                    if not trace_path.is_file():
                        continue
                    try:
                        client_events = [json.loads(line) for line in trace_path.read_text(
                            encoding="utf-8", errors="replace").splitlines() if line]
                    except json.JSONDecodeError:
                        continue
                    player_uuid = next((event.get("uuid") for event in client_events
                                        if event.get("event") == "BOT_SPAWNED" and event.get("uuid")), None)
                    if not player_uuid:
                        continue
                    client_position_line = wait_client_file_event(
                        client_rest_log, client_rest,
                        rf'"event":"BOT_POSITIONED_FOR_NPC_CLICK","username":"{username}"',
                        60, f"real Mineflayer walking reached Citizens NPC range for {username}")
                    verify_pattern = (rf"MRTEST_PLAYER_POSITION_(?:VERIFIED|NOT_VERIFIED) "
                                      rf"player={re.escape(player_uuid)} username={username} npcId={npc_id}")
                    verify_deadline = time.monotonic() + 20
                    positioned_line = ""
                    while time.monotonic() < verify_deadline:
                        history_cursor = len(hub_server.history)
                        hub_server.send(f"mrtest verify-position {npc_id} {username}")
                        result_line = wait_server_history_after(
                            hub_server, history_cursor, verify_pattern, 5,
                            f"read-only grounded position probe for {username}")
                        if "MRTEST_PLAYER_POSITION_VERIFIED " in result_line:
                            positioned_line = result_line
                            break
                        time.sleep(0.25)
                    if not positioned_line:
                        raise AcceptanceError(f"real client {username} did not reach a server-verified grounded position "
                                              f"within the Citizens interaction range; last probe={result_line}")
                    distance = float(re.search(r"distanceSquared=([0-9.]+)", positioned_line).group(1))
                    if distance > 6.25:
                        raise AcceptanceError(f"real client {username} is outside interaction range: {positioned_line}")
                    if not client_rest.stdin:
                        raise AcceptanceError("Mineflayer command pipe closed before clients were armed")
                    client_rest.stdin.write(f"ARM {username}\n")
                    client_rest.stdin.flush()
                    positioned_players[username] = {"uuid": player_uuid, "client_walk": client_position_line,
                                                    "server_verify": positioned_line, "armed_for_click": True}
                if client_rest.poll() is not None and len(positioned_players) < len(expected_names):
                    raise AcceptanceError(f"Mineflayer clients exited before all test players were positioned: "
                                          f"positioned={sorted(positioned_players)}")
                if len(positioned_players) < len(expected_names):
                    time.sleep(0.1)
            if len(positioned_players) != len(expected_names):
                raise AcceptanceError(f"timed out positioning each real client near the Citizens NPC: "
                                      f"positioned={sorted(positioned_players)}")
            evidence["stages"]["players_positioned_for_genuine_npc_clicks"] = {
                "passed": True, "npc_id": int(npc_id), "players": positioned_players,
                "positioning_method": "real Mineflayer walking controls; no server-side player teleport"}
            wait_client_file_event(client_rest_log, client_rest,
                                   r'"event":"ALL_BOTS_ACCEPTED"',
                                   300, "eleven real Mineflayer NPC transfers")
            client_events = []
            for log_path in (client_one_log, client_rest_log):
                client_events.extend(json.loads(line) for line in log_path.read_text(
                    encoding="utf-8").splitlines() if line.strip())
            bot_uuids = {event["username"]: event.get("uuid") for event in client_events
                         if event.get("event") == "BOT_SPAWNED"}
            expected_usernames = {f"MRTest{index:02d}" for index in range(1, 13)}
            if set(bot_uuids) != expected_usernames or any(not bot_uuids[name] for name in expected_usernames):
                raise AcceptanceError(f"not all twelve real Mineflayer clients spawned with UUIDs: {bot_uuids}")
            for username in sorted(expected_usernames - {"MRTest01"}):
                user_events = [event for event in client_events if event.get("username") == username]
                positioned_at = next((index for index, event in enumerate(user_events)
                                      if event.get("event") == "BOT_POSITIONED_FOR_NPC_CLICK"), None)
                armed_at = next((index for index, event in enumerate(user_events)
                                 if event.get("event") == "BOT_ARMED_FOR_NPC_CLICK"), None)
                clicked_at = next((index for index, event in enumerate(user_events)
                                   if event.get("event") == "NPC_CLICKED"), None)
                if positioned_at is None or armed_at is None or clicked_at is None or not positioned_at < armed_at < clicked_at:
                    raise AcceptanceError(f"{username} did not walk, verify, arm and then click in order: {user_events}")
            staged_correlation = str(uuid.uuid4())
            backend_server.send(f"mrtest report {staged_correlation}")
            staged_line = backend_server.wait_for(
                rf"MRTEST_REPORT correlation={staged_correlation} data=", 30,
                "all admitted players held in two staged backend matches")
            staged_matches = json.loads(staged_line.split(" data=", 1)[1]).get("matches", [])
            staged_counts = sorted(len(match.get("members", [])) for match in staged_matches)
            if (len(staged_matches) != 2 or staged_counts != [4, 8]
                    or any(match.get("gameState") != "WAITING" for match in staged_matches)):
                raise AcceptanceError(f"expected two waiting staged matches with 4+8 real admissions; got {staged_matches}")
            for match in staged_matches:
                match_id = match["id"]
                backend_server.send(f"mrtest force-start {match_id}")
                backend_server.wait_for(
                    rf"MRTEST_MATCH_FORCE_START match={match_id} result=true state=",
                    15, f"explicit test-controlled start of match {match_id}")

            report_deadline = time.monotonic() + 150
            report_data = {}
            report_line = ""
            matches = []
            while time.monotonic() < report_deadline:
                correlation = str(uuid.uuid4())
                backend_server.send(f"mrtest report {correlation}")
                report_line = backend_server.wait_for(rf"MRTEST_REPORT correlation={correlation} data=", 30,
                                               "runtime match and gameplay report")
                report_data = json.loads(report_line.split(" data=", 1)[1])
                matches = report_data.get("matches", [])
                counts = sorted(len(match.get("members", [])) for match in matches)
                worlds = [match.get("world") for match in matches]
                if (len(matches) == 2 and counts == [4, 8] and len(set(worlds)) == 2
                        and all(match.get("runtimeActive") is True for match in matches)
                        and all(match.get("gameState") == "ATTACK" and match.get("weaponDelivered") is True
                                and match.get("assassin") in match.get("members", []) for match in matches)):
                    break
                time.sleep(1)
            counts = sorted(len(match.get("members", [])) for match in matches)
            worlds = [match.get("world") for match in matches]
            if (len(matches) != 2 or counts != [4, 8] or len(set(worlds)) != 2
                    or any(match.get("runtimeActive") is not True or match.get("gameState") != "ATTACK"
                           or match.get("weaponDelivered") is not True
                           or match.get("assassin") not in match.get("members", []) for match in matches)):
                raise AcceptanceError(f"expected two active matches in ATTACK with delivered weapons and 4+8 real players; got {matches}")
            ids = sorted(match["id"] for match in matches)
            all_members = [player_uuid for match in matches for player_uuid in match.get("members", [])]
            expected_member_uuids = set(bot_uuids.values())
            if (len(all_members) != len(set(all_members)) or set(all_members) != expected_member_uuids
                    or len(expected_member_uuids) != 12):
                raise AcceptanceError(f"concurrent match membership leaked, duplicated, or omitted clients: "
                                      f"matchMembers={all_members}, expected={expected_member_uuids}")
            username_by_uuid = {player_uuid: username for username, player_uuid in bot_uuids.items()}
            survivors_by_match = {}
            for match in matches:
                roster = [username_by_uuid[player_uuid] for player_uuid in match.get("members", [])
                          if player_uuid in username_by_uuid]
                if len(roster) != len(match.get("members", [])):
                    raise AcceptanceError(f"backend match {match['id']} contains an unknown Mineflayer UUID")
                survivor = "MRTest01" if "MRTest01" in roster else sorted(roster)[0]
                survivors_by_match[match["id"]] = {
                    "username": survivor, "uuid": bot_uuids[survivor],
                    "generation": match["generation"], "members": sorted(roster)}
            backend_server.send(f"mrtest isolation {ids[0]} {ids[1]}")
            isolation_line = backend_server.wait_for(
                r"MRTEST_ISOLATION .*distinctWorlds=true markerPresent=true blockIsolated=true "
                r"distinctTickTasks=true componentsDistinct=true clonesDistinct=true cloneCounts=[1-9]\d*,[1-9]\d*",
                30, "same-process world, lifecycle task, runtime collaborator, and clone isolation")
            evidence["stages"]["two_concurrent_matches_and_world_isolation"] = {
                "passed": True, "match_ids": ids, "member_counts": counts, "worlds": worlds,
                "runtime_active": [match.get("runtimeActive") for match in matches],
                "game_states": [match.get("gameState") for match in matches],
                "assassins": [match.get("assassin") for match in matches],
                "weapon_delivery_verified": [match.get("weaponDelivered") for match in matches],
                "backend_process": "single process", "isolation_log": isolation_line}
            audience_tags = {match["id"]: f"MRTEST_MATCH_AUDIENCE_{match['id']}" for match in matches}
            expected_audience = {}
            for match in matches:
                tag = audience_tags[match["id"]]
                backend_server.send(f"mrtest mark {match['id']} {tag}")
                backend_server.wait_for(
                    rf"MRTEST_MARKER_SENT match={match['id']} marker={tag}", 15,
                    f"send test audience marker from match {match['id']}")
                for player_uuid in match["members"]:
                    username = username_by_uuid.get(player_uuid)
                    if not username:
                        raise AcceptanceError(f"unknown UUID in match {match['id']} audience: {player_uuid}")
                    trace_path = client_trace_dir / f"{username}.jsonl"
                    wait_file_pattern(trace_path,
                        rf'"event":"CHAT_MESSAGE".*"message":"{re.escape(tag)}"', 20,
                        f"observe isolated UI audience marker for {username}")
                    expected_audience[player_uuid] = tag
            time.sleep(0.5)
            audience_delivery = {}
            for player_uuid, expected_tag in expected_audience.items():
                username = username_by_uuid[player_uuid]
                trace_path = client_trace_dir / f"{username}.jsonl"
                events = [json.loads(line) for line in trace_path.read_text(
                    encoding="utf-8", errors="replace").splitlines() if line]
                observed_tags = [event.get("message") for event in events
                                 if event.get("event") == "CHAT_MESSAGE"
                                 and str(event.get("message", "")).startswith("MRTEST_MATCH_AUDIENCE_")]
                if observed_tags != [expected_tag]:
                    raise AcceptanceError(f"UI audience crossed matches or duplicated output for {username}: "
                                          f"expected={[expected_tag]}, observed={observed_tags}")
                audience_delivery[username] = observed_tags
            evidence["stages"]["match_ui_audience_isolation"] = {
                "passed": True, "deliveries": audience_delivery,
                "expected_match_tags": audience_tags}

            frontend_entries = re.findall(
                r"\[network-op\] request=([0-9a-f-]{36}) stage=NPC_ENTRY player=([0-9a-f-]{36})",
                "\n".join(hub_server.history))
            velocity_text = "\n".join(servers[2].history)
            backend_text_log = "\n".join(servers[1].history)
            completed = []
            request_ids = [request_id for request_id, _ in frontend_entries]
            if len(request_ids) != len(set(request_ids)):
                raise AcceptanceError(f"frontend emitted duplicate admission request IDs: {request_ids}")
            for request_id, player_id in frontend_entries:
                request_lines = request_stage_lines(request_id, player_id, hub_server.history,
                                                    servers[2].history, servers[1].history)
                non_single = {stage: len(lines) for stage, lines in request_lines.items() if len(lines) != 1}
                if non_single:
                    raise AcceptanceError(f"request {request_id} did not traverse every admission stage exactly once: "
                                          f"counts={non_single}; lines={request_lines}")
                proxy_reservation = request_lines["proxy_reservation_result"][0]
                backend_reservation = request_lines["backend_reserve_result"][0]
                expected_result = r"result=(?:RESERVED_NEW|RESERVED_EXISTING)\b"
                if (not re.search(expected_result, proxy_reservation)
                        or not re.search(expected_result, backend_reservation)
                        or "result=CONNECTED" not in request_lines["proxy_connect"][0]
                        or "result=ADMITTED" not in request_lines["backend_arrival_result"][0]
                        or "result=ADMITTED" not in request_lines["proxy_admission_result"][0]
                        or f"MRTEST_PLAYER_JOIN role=backend uuid={player_id}" not in backend_text_log):
                    raise AcceptanceError(f"request {request_id} has a non-successful or uncorrelated admission trace: "
                                          f"{request_lines}")
                reservation_identity = re.search(r"\bmatch=(\d+) generation=(\d+)\b", proxy_reservation)
                if not reservation_identity:
                    raise AcceptanceError(f"request {request_id} reservation lacks match/generation identity: {proxy_reservation}")
                completed.append({"request_id": request_id, "player_id": player_id,
                                  "match_id": int(reservation_identity.group(1)),
                                  "generation": int(reservation_identity.group(2)),
                                  "exactly_once_stage_counts": {stage: len(lines)
                                                                for stage, lines in request_lines.items()}})
            if len(completed) != 13:
                raise AcceptanceError(f"expected all 13 correlated frontend→proxy→backend admissions, got {len(completed)}")
            client_events = []
            for log_path in (client_one_log, client_rest_log):
                client_events.extend(json.loads(line) for line in log_path.read_text(encoding="utf-8").splitlines() if line.strip())
            click_count = sum(event.get("event") == "NPC_CLICKED" for event in client_events)
            duplicate_clicks = sum(event.get("event") == "NPC_DUPLICATE_CLICK_SENT" for event in client_events)
            player_loaded_packets = [event for event in client_events
                                     if event.get("event") == "CLIENT_PLAYER_LOADED_SENT"]
            use_entity_packets = [event for event in client_events
                                  if event.get("event") == "USE_ENTITY_PACKET_WRITE"]
            invalid_packets = [event for event in use_entity_packets
                               if event.get("target") != int(entity_id) or event.get("action") != 0
                               or event.get("hand") != 0 or event.get("sneaking") is not False
                               or any(event.get(axis) is not None for axis in ("x", "y", "z"))]
            bot_uuids = {event["username"]: event.get("uuid") for event in client_events
                         if event.get("event") == "BOT_SPAWNED"}
            expected_player_uuids = {bot_uuids.get(f"MRTest{index:02d}") for index in range(1, 13)}
            expected_player_uuids.discard(None)
            server_use_entity = set(re.findall(
                r"MRTEST_USE_ENTITY_RECEIVED player=([0-9a-f-]{36}) entityId=" + str(entity_id),
                "\n".join(hub_server.history)))
            paper_entity_dispatch = set(re.findall(
                r"MRTEST_PLAYER_INTERACT_ENTITY player=([0-9a-f-]{36}) entityId=" + str(entity_id),
                "\n".join(hub_server.history)))
            citizens_clicks = re.findall(
                r"MRTEST_CITIZENS_RIGHT_CLICK npcId=(\d+) npcUuid=([0-9a-f-]{36}) "
                r"clicker=([0-9a-f-]{36})", "\n".join(hub_server.history))
            citizens_players = {player for clicked_id, clicked_uuid, player in citizens_clicks
                                if int(clicked_id) == int(npc_id) and clicked_uuid == npc_uuid}
            missing_paper = sorted(expected_player_uuids - server_use_entity)
            missing_dispatch = sorted(expected_player_uuids - paper_entity_dispatch)
            missing_citizens = sorted(expected_player_uuids - citizens_players)
            if missing_paper or missing_dispatch or missing_citizens:
                raise AcceptanceError("real NPC interaction path diverged by player UUID: "
                                      f"missingPaperPackets={missing_paper}, "
                                      f"missingPaperEntityDispatch={missing_dispatch}, "
                                      f"missingCitizensEvents={missing_citizens}")
            evidence["stages"]["citizens_interaction_each_player"] = {
                "passed": True, "npc_id": int(npc_id), "npc_uuid": npc_uuid,
                "players": {f"MRTest{index:02d}": bot_uuids[f"MRTest{index:02d}"]
                            for index in range(1, 13)},
                "paper_packet_players": sorted(server_use_entity),
                "paper_entity_dispatch_players": sorted(paper_entity_dispatch),
                "citizens_event_players": sorted(citizens_players)}
            operations_by_player = Counter(player_id for _, player_id in frontend_entries)
            expected_operations = {bot_uuids.get(f"MRTest{index:02d}"): (2 if index == 1 else 1)
                                   for index in range(1, 13)}
            if (click_count != 13 or duplicate_clicks < 1 or None in expected_operations
                    or operations_by_player != Counter(expected_operations)):
                raise AcceptanceError(f"duplicate-click dedupe failed: clicks={click_count}, duplicatePackets={duplicate_clicks}, "
                                      f"expectedOperations={expected_operations}, observed={operations_by_player}")
            if len(player_loaded_packets) < 12:
                raise AcceptanceError(f"expected player-loaded protocol acknowledgements for all 12 clients, got {len(player_loaded_packets)}")
            if len(use_entity_packets) != click_count + duplicate_clicks or invalid_packets:
                raise AcceptanceError("Mineflayer emitted malformed or unexpected use_entity payloads: "
                                      f"writes={len(use_entity_packets)}, clicks={click_count}, "
                                      f"duplicates={duplicate_clicks}, invalid={invalid_packets[:4]}")
            evidence["stages"]["client_loaded_handshakes"] = {
                "passed": True, "acknowledgements": len(player_loaded_packets),
                "players_spawned": len(bot_uuids)}
            evidence["stages"]["mineflayer_use_entity_protocol"] = {
                "passed": True, "writes": len(use_entity_packets), "target_entity_id": int(npc_id),
                "action": "interact", "hand": "main", "sneaking": False,
                "unexpected_hit_position": False,
                "payloads": use_entity_packets[:4]}
            evidence["stages"]["correlated_npc_to_admission"] = {
                "passed": True, "correlated_test_entries": completed[:4],
                "total_completed_click_requests": len(completed), "actual_npc_clicks": click_count,
                "duplicate_click_packets_sent": duplicate_clicks,
                "operations_per_player": dict(operations_by_player)}
            evidence["stages"]["all_online_clients"] = {"passed": True, "client_count": 12,
                "unique_backend_members": sum(counts)}
            evidence["stages"]["per_player_correlated_traces"] = {
                "passed": True, "files": sorted(path.name for path in client_trace_dir.glob("MRTest*.jsonl")),
                "players": 12, "request_admissions": len(completed)}

            # Finish both real matches through the normal PlayerQuit -> elimination -> winner ->
            # GameManager cleanup -> backend world retirement path. Only actual Mineflayer clients
            # are closed; no Bukkit event or admission callback is invoked by the probe.
            survivors = {details["username"] for details in survivors_by_match.values()}
            leaving_players = sorted(expected_usernames - survivors)
            velocity_return_cursor = len(servers[2].history)
            for username in leaving_players:
                process = client_one if username == "MRTest01" else client_rest
                if not process.stdin:
                    raise AcceptanceError(f"Mineflayer input closed before lifecycle quit for {username}")
                process.stdin.write(f"QUIT {username}\n")
                process.stdin.flush()
            disconnect_eliminations = {}
            for username in leaving_players:
                log_path = client_one_log if username == "MRTest01" else client_rest_log
                wait_file_pattern(log_path,
                    rf'"event":"BOT_QUIT_REQUESTED_FOR_MATCH_COMPLETION","username":"{username}"',
                    20, f"request real client disconnect for {username}")
                player_uuid = bot_uuids[username]
                backend_server.wait_for(
                    rf"MRTEST_PLAYER_QUIT role=backend uuid={re.escape(player_uuid)}",
                    30, f"observe server-side disconnect for {username}")
                disconnect_eliminations[username] = backend_server.wait_for(
                    rf"stage=PLAYER_QUIT_HANDLED player={re.escape(player_uuid)} result=ELIMINATED ",
                    30, f"verify real PlayerQuitEvent eliminated living match participant {username}")
            cleanup_lines = {}
            for match in matches:
                match_id = int(match["id"])
                generation = int(match["generation"])
                try:
                    retired_line = backend_server.wait_for(
                        rf"match-retire id={match_id} generation={generation} "
                        r"stage=RETIRED cleanup=COMPLETE",
                        90, f"complete runtime and world cleanup for match {match_id}")
                    lifecycle_stages = {
                        "runtime_shutdown": rf"match-retire id={match_id} generation={generation} stage=RUNTIME_SHUTDOWN result=COMPLETE",
                        "world_evacuation": rf"match-retire id={match_id} generation={generation} stage=WORLD_EVACUATION result=COMPLETE remainingPlayers=0",
                        "world_destroy": rf"match-retire id={match_id} generation={generation} stage=WORLD_DESTROY cleanup=COMPLETE",
                        "retired": rf"match-retire id={match_id} generation={generation} stage=RETIRED cleanup=COMPLETE",
                    }
                    observed = {}
                    for stage, pattern in lifecycle_stages.items():
                        observed[stage] = [line for line in backend_server.history if re.search(pattern, line)]
                    multiplicity = {stage: len(lines) for stage, lines in observed.items() if len(lines) != 1}
                    if multiplicity:
                        raise AcceptanceError(f"match {match_id} cleanup stages were missing or repeated: {multiplicity}")
                    order = [backend_server.history.index(observed[stage][0]) for stage in lifecycle_stages]
                    if order != sorted(order):
                        raise AcceptanceError(f"match {match_id} cleanup did not order shutdown → evacuation → destroy → retire: {observed}")
                    cleanup_lines[match_id] = {stage: lines[0] for stage, lines in observed.items()}
                except AcceptanceError as failure:
                    correlation = str(uuid.uuid4())
                    backend_server.send(f"mrtest report {correlation}")
                    state_line = backend_server.wait_for(
                        rf"MRTEST_REPORT correlation={correlation} data=", 15,
                        f"capture backend state after match {match_id} cleanup timeout")
                    raise AcceptanceError(f"{failure}; backendState={state_line}") from failure
            expected_restores = Counter((entry["player_id"], entry["match_id"], entry["generation"])
                                        for entry in completed)
            actual_restores = Counter()
            restore_events = {}
            for line in backend_server.history:
                restore = re.search(r"player-state-restore player=([0-9a-f-]{36}) match=match-(\d+) "
                                    r"generation=(\d+) result=VERIFIED", line)
                if restore:
                    key = (restore.group(1), int(restore.group(2)), int(restore.group(3)))
                    actual_restores[key] += 1
                    restore_events.setdefault(key, []).append(line)
            if actual_restores != expected_restores:
                raise AcceptanceError(f"verified state restores did not exactly match all correlated admissions: "
                                      f"expected={expected_restores}, observed={actual_restores}")
            restore_for_request = {}
            for entry in completed:
                key = (entry["player_id"], entry["match_id"], entry["generation"])
                commit_line = next(line for line in backend_server.history
                                   if f"request={entry['request_id']} stage=BACKEND_MATCH_MEMBERSHIP_CONFIRMED "
                                   f"player={entry['player_id']} " in line)
                pending_restore_lines = restore_events[key]
                commit_index = backend_server.history.index(commit_line)
                restore_line = next((line for line in pending_restore_lines
                                     if backend_server.history.index(line) > commit_index), None)
                if restore_line is None:
                    raise AcceptanceError(f"admission {entry['request_id']} has no subsequent verified state restore")
                pending_restore_lines.remove(restore_line)
                restore_for_request[entry["request_id"]] = restore_line
                retired = cleanup_lines.get(entry["match_id"], {}).get("retired")
                if retired and backend_server.history.index(restore_line) > backend_server.history.index(retired):
                    raise AcceptanceError(f"player state for request {entry['request_id']} restored after match retirement")
            first_player_entries = [entry for entry in completed if entry["player_id"] == bot_uuids.get("MRTest01")]
            if len(first_player_entries) != 2:
                raise AcceptanceError(f"expected two distinct correlated admissions for MRTest01's fresh re-entry, got {first_player_entries}")
            reentry_reservation = next(line for line in backend_server.history
                                       if f"request={first_player_entries[1]['request_id']} "
                                       "stage=CONTROL_RECEIVED type=RESERVE_REQUEST " in line)
            if backend_server.history.index(restore_for_request[first_player_entries[0]["request_id"]]) \
                    >= backend_server.history.index(reentry_reservation):
                raise AcceptanceError("MRTest01 re-entered before its first admission's player-state snapshot was verified restored")
            restored_states = {f"{player}:{match_id}:{generation}": count
                               for (player, match_id, generation), count in sorted(expected_restores.items())}
            survivors_returned = {}
            for match_id, survivor in sorted(survivors_by_match.items()):
                player_uuid = survivor["uuid"]
                velocity_return = wait_server_history_after(
                    servers[2], velocity_return_cursor,
                    rf"stage=POST_CONNECT_EVENT player={re.escape(player_uuid)} server=hub pending=false",
                    60, f"Velocity returns match {match_id} survivor {survivor['username']} to the Hub")
                trace_path = client_trace_dir / f"{survivor['username']}.jsonl"
                client_return = wait_file_pattern(
                    trace_path,
                    r'"event":"CLIENT_HUB_JOIN_OBSERVED".*"source":"match-cleanup"',
                    60, f"real client observes match-cleanup Hub return for {survivor['username']}")
                trace_events = [json.loads(line) for line in trace_path.read_text(
                    encoding="utf-8", errors="replace").splitlines() if line]
                if any(event.get("event") in {"BOT_KICKED", "BOT_FAILED"} for event in trace_events):
                    raise AcceptanceError(f"surviving client {survivor['username']} was unexpectedly kicked or failed")
                survivors_returned[match_id] = {"username": survivor["username"], "uuid": player_uuid,
                    "velocity_return": velocity_return, "client_return": client_return}
            correlation = str(uuid.uuid4())
            backend_server.send(f"mrtest report {correlation}")
            final_report_line = backend_server.wait_for(
                rf"MRTEST_REPORT correlation={correlation} data=", 30,
                "verify backend registry has no active match entries after cleanup")
            final_report = json.loads(final_report_line.split(" data=", 1)[1])
            required_empty_state = {
                "activeMatches": 0,
                "matches": [],
                "allocatorMatches": [],
                "allocatorReservations": 0,
                "allocatorMemberships": 0,
                "registryEntries": 0,
                "loadedManagedWorlds": [],
                "managedWorldDirectories": [],
                "ownerMarkers": 0,
                "snapshotRecords": 0,
                "partialSnapshotFiles": 0,
            }
            leaked_state = {key: final_report.get(key) for key, expected in required_empty_state.items()
                            if final_report.get(key) != expected}
            if leaked_state:
                raise AcceptanceError(f"backend retained registry, membership, reservation, world, marker, or snapshot state: "
                                      f"unexpected={leaked_state}; report={final_report}")
            empty_after_initial_matches = final_report
            fresh_started = len(hub_server.history)
            fresh_clients, fresh_clients_log = start_clients(13, 4, False)
            fresh_usernames = ("MRTest13", "MRTest14", "MRTest15", "MRTest16")
            fresh_command_user = "MRTest16"
            fresh_npc_usernames = tuple(username for username in fresh_usernames
                                        if username != fresh_command_user)
            fresh_uuids = {}
            for username in fresh_usernames:
                wait_file_pattern(fresh_clients_log,
                    rf'"event":"BOT_SPAWNED","username":"{username}"', 30,
                    f"spawn fresh post-cleanup client {username}")
                trace_path = client_trace_dir / f"{username}.jsonl"
                trace_events = [json.loads(line) for line in trace_path.read_text(
                    encoding="utf-8", errors="replace").splitlines() if line]
                player_uuid = next((event.get("uuid") for event in trace_events
                                    if event.get("event") == "BOT_SPAWNED" and event.get("uuid")), None)
                if not player_uuid:
                    raise AcceptanceError(f"fresh post-cleanup client {username} has no authenticated UUID")
                fresh_uuids[username] = player_uuid
                if username == fresh_command_user:
                    if not fresh_clients.stdin:
                        raise AcceptanceError("fresh Mineflayer command stream closed before /mr join")
                    fresh_clients.stdin.write(f"JOIN {username}\n")
                    fresh_clients.stdin.flush()
                    wait_file_pattern(fresh_clients_log,
                        rf'"event":"BOT_COMMAND_JOIN_SENT","username":"{username}".*"command":"/mr join"',
                        15, "send the real player's /mr join command on the network frontend")
                    wait_file_pattern(fresh_clients_log,
                        rf'"event":"BOT_ACCEPTED","username":"{username}"', 180,
                        "admit a fresh player through /mr join")
                    continue
                wait_file_pattern(fresh_clients_log,
                    rf'"event":"BOT_POSITIONED_FOR_NPC_CLICK","username":"{username}"', 90,
                    f"walk fresh client {username} into actual NPC range")
                probe_cursor = len(hub_server.history)
                hub_server.send(f"mrtest verify-position {npc_id} {username}")
                verified_position = wait_server_history_after(
                    hub_server, probe_cursor,
                    rf"MRTEST_PLAYER_POSITION_VERIFIED player={re.escape(player_uuid)} username={username} "
                    rf"npcId={npc_id} .*inRange=true onGround=true collisionBelow=true",
                    20, f"verify fresh client {username} position on the server")
                verified_distance = float(re.search(r"distanceSquared=([0-9.]+)", verified_position).group(1))
                if verified_distance > 6.25:
                    raise AcceptanceError(f"fresh client {username} is outside genuine NPC click range: {verified_position}")
                if not fresh_clients.stdin:
                    raise AcceptanceError("fresh Mineflayer client command stream closed before arm")
                fresh_clients.stdin.write(f"ARM {username}\n")
                fresh_clients.stdin.flush()
                wait_file_pattern(fresh_clients_log,
                    rf'"event":"BOT_ARMED_FOR_NPC_CLICK","username":"{username}"', 15,
                    f"arm fresh real NPC interaction for {username}")
                wait_file_pattern(fresh_clients_log,
                    rf'"event":"BOT_ACCEPTED","username":"{username}"', 180,
                    f"admit fresh post-cleanup player {username} through the Citizens NPC")
            fresh_frontend_entries = re.findall(
                r"\[network-op\] request=([0-9a-f-]{36}) stage=(NPC_ENTRY|COMMAND_ENTRY) player=([0-9a-f-]{36})",
                "\n".join(hub_server.history[fresh_started:]))
            fresh_entry_sources = Counter(entry_source for _, entry_source, _ in fresh_frontend_entries)
            if (len(fresh_frontend_entries) != 4
                    or len({request_id for request_id, _, _ in fresh_frontend_entries}) != 4
                    or {player for _, _, player in fresh_frontend_entries} != set(fresh_uuids.values())
                    or fresh_entry_sources != Counter({"NPC_ENTRY": 3, "COMMAND_ENTRY": 1})):
                raise AcceptanceError("fresh post-cleanup NPC/command entries were missing, duplicated, or used the wrong path: "
                                      f"entries={fresh_frontend_entries}; sources={fresh_entry_sources}")
            fresh_hub_log = "\n".join(hub_server.history[fresh_started:])
            fresh_npc_uuids = {fresh_uuids[username] for username in fresh_npc_usernames}
            fresh_packet_players = set(re.findall(
                rf"MRTEST_USE_ENTITY_RECEIVED player=([0-9a-f-]{{36}}) entityId={entity_id} attack=false",
                fresh_hub_log))
            fresh_dispatch_players = set(re.findall(
                rf"MRTEST_PLAYER_INTERACT_ENTITY player=([0-9a-f-]{{36}}) entityId={entity_id}",
                fresh_hub_log))
            fresh_citizens_players = {clicker for clicked_id, clicked_uuid, clicker in re.findall(
                r"MRTEST_CITIZENS_RIGHT_CLICK npcId=(\d+) npcUuid=([0-9a-f-]{36}) clicker=([0-9a-f-]{36})",
                fresh_hub_log) if int(clicked_id) == int(npc_id) and clicked_uuid == npc_uuid}
            if (fresh_packet_players != fresh_npc_uuids
                    or fresh_dispatch_players != fresh_npc_uuids
                    or fresh_citizens_players != fresh_npc_uuids):
                raise AcceptanceError("fresh re-entry clients did not traverse actual use-entity, Paper, and Citizens events: "
                                      f"packet={fresh_packet_players} paper={fresh_dispatch_players} "
                                      f"citizens={fresh_citizens_players} expected={fresh_npc_uuids}")
            fresh_completed = []
            for request_id, entry_source, player_id in fresh_frontend_entries:
                lines = request_stage_lines(request_id, player_id, hub_server.history,
                                            servers[2].history, servers[1].history)
                multiplicity = {stage: len(observed) for stage, observed in lines.items() if len(observed) != 1}
                if multiplicity:
                    raise AcceptanceError(f"fresh admission {request_id} did not execute exactly once at every stage: {multiplicity}")
                reservation = lines["proxy_reservation_result"][0]
                if (not re.search(r"result=(?:RESERVED_NEW|RESERVED_EXISTING)\b", reservation)
                        or "result=CONNECTED" not in lines["proxy_connect"][0]
                        or "result=ADMITTED" not in lines["backend_arrival_result"][0]
                        or "result=ADMITTED" not in lines["proxy_admission_result"][0]):
                    raise AcceptanceError(f"fresh admission {request_id} had an unsuccessful correlated route: {lines}")
                identity = re.search(r"\bmatch=(\d+) generation=(\d+)\b", reservation)
                if not identity:
                    raise AcceptanceError(f"fresh admission {request_id} lacked reservation identity: {reservation}")
                fresh_completed.append({"request_id": request_id, "player_id": player_id,
                                        "entry_source": entry_source, "match_id": int(identity.group(1)),
                                        "generation": int(identity.group(2)), "lines": lines})
            fresh_duplicate_events = [json.loads(line) for line in fresh_clients_log.read_text(
                encoding="utf-8", errors="replace").splitlines() if line]
            command_player_uuid = fresh_uuids[fresh_command_user]
            command_suppressions = [line for line in hub_server.history[fresh_started:]
                                    if f"stage=ENTRY_REQUEST_SUPPRESSED player={command_player_uuid} " in line
                                    and "source=COMMAND" in line]
            if (sum(event.get("event") == "NPC_CLICKED" for event in fresh_duplicate_events) != 3
                    or sum(event.get("event") == "NPC_DUPLICATE_CLICK_SENT" for event in fresh_duplicate_events) != 1
                    or sum(event.get("event") == "BOT_COMMAND_JOIN_SENT" for event in fresh_duplicate_events) != 1
                    or sum(event.get("event") == "BOT_COMMAND_JOIN_DUPLICATE_SENT" for event in fresh_duplicate_events) != 1
                    or len(command_suppressions) != 1):
                raise AcceptanceError("fresh test did not observe NPC regression and exactly one accepted /mr join request "
                                      "with its duplicate suppressed")
            command_admissions = [entry for entry in fresh_completed
                                  if entry["entry_source"] == "COMMAND_ENTRY"]
            if len(command_admissions) != 1 or command_admissions[0]["player_id"] != command_player_uuid:
                raise AcceptanceError(f"fresh /mr join did not produce exactly one correlated admission: {command_admissions}")
            evidence["stages"]["network_join_command_after_cleanup"] = {
                "passed": True, "request_id": command_admissions[0]["request_id"],
                "player_id": command_player_uuid, "entry_source": "COMMAND_ENTRY",
                "backend_stages": command_admissions[0]["lines"],
                "duplicate_command_suppression": command_suppressions[0]}
            fresh_report_id = str(uuid.uuid4())
            backend_server.send(f"mrtest report {fresh_report_id}")
            fresh_report_line = backend_server.wait_for(
                rf"MRTEST_REPORT correlation={fresh_report_id} data=", 30,
                "query allocator state after fresh post-cleanup admissions")
            fresh_report = json.loads(fresh_report_line.split(" data=", 1)[1])
            fresh_matches = fresh_report.get("matches", [])
            if (fresh_report.get("activeMatches") != 1 or len(fresh_matches) != 1
                    or sorted(len(match.get("members", [])) for match in fresh_matches) != [4]
                    or set(fresh_matches[0].get("members", [])) != set(fresh_uuids.values())
                    or fresh_matches[0].get("gameState") not in {"WAITING", "COUNTDOWN"}):
                raise AcceptanceError(f"fresh post-cleanup players did not create one new isolated WAITING match: {fresh_report}")
            fresh_match = fresh_matches[0]
            backend_server.send(f"mrtest force-start {fresh_match['id']}")
            backend_server.wait_for(
                rf"MRTEST_MATCH_FORCE_START match={fresh_match['id']} result=true state=", 15,
                "start the fresh post-cleanup match through its real game lifecycle")
            fresh_attack = None
            fresh_deadline = time.monotonic() + 120
            while time.monotonic() < fresh_deadline:
                correlation = str(uuid.uuid4())
                backend_server.send(f"mrtest report {correlation}")
                candidate = backend_server.wait_for(rf"MRTEST_REPORT correlation={correlation} data=", 20,
                                                    "query fresh post-cleanup match lifecycle")
                candidate_data = json.loads(candidate.split(" data=", 1)[1])
                rows = candidate_data.get("matches", [])
                if (len(rows) == 1 and rows[0].get("gameState") == "ATTACK"
                        and rows[0].get("weaponDelivered") is True
                        and set(rows[0].get("members", [])) == set(fresh_uuids.values())):
                    fresh_attack = rows[0]
                    break
                time.sleep(0.5)
            if not fresh_attack:
                raise AcceptanceError(f"fresh post-cleanup match failed to reach ATTACK with both clients: {candidate_data}")
            for username in fresh_usernames:
                if not fresh_clients.stdin:
                    raise AcceptanceError("fresh Mineflayer command stream closed before lifecycle completion")
                fresh_clients.stdin.write(f"QUIT {username}\n")
                fresh_clients.stdin.flush()
            fresh_eliminations = {}
            for username, player_id in fresh_uuids.items():
                wait_file_pattern(fresh_clients_log,
                    rf'"event":"BOT_QUIT_REQUESTED_FOR_MATCH_COMPLETION","username":"{username}"', 20,
                    f"disconnect fresh player {username} to finish the new match")
                fresh_eliminations[username] = backend_server.wait_for(
                    rf"stage=PLAYER_QUIT_HANDLED player={re.escape(player_id)} result=ELIMINATED ", 30,
                    f"verify fresh client's real disconnect elimination for {username}")
            fresh_match_id = int(fresh_attack["id"])
            fresh_generation = int(fresh_attack["generation"])
            fresh_retired = backend_server.wait_for(
                rf"match-retire id={fresh_match_id} generation={fresh_generation} stage=RETIRED cleanup=COMPLETE",
                90, "complete fresh post-cleanup match runtime and world cleanup")
            fresh_cleanup_patterns = (
                rf"match-retire id={fresh_match_id} generation={fresh_generation} stage=RUNTIME_SHUTDOWN result=COMPLETE",
                rf"match-retire id={fresh_match_id} generation={fresh_generation} stage=WORLD_EVACUATION result=COMPLETE remainingPlayers=0",
                rf"match-retire id={fresh_match_id} generation={fresh_generation} stage=WORLD_DESTROY cleanup=COMPLETE",
                rf"match-retire id={fresh_match_id} generation={fresh_generation} stage=RETIRED cleanup=COMPLETE")
            fresh_cleanup_lines = [[line for line in backend_server.history if re.search(pattern, line)]
                                   for pattern in fresh_cleanup_patterns]
            cleanup_indexes = [backend_server.history.index(lines[0]) for lines in fresh_cleanup_lines if lines]
            if any(len(lines) != 1 for lines in fresh_cleanup_lines) or cleanup_indexes != sorted(cleanup_indexes):
                raise AcceptanceError(f"fresh match cleanup did not prove shutdown, evacuation, destruction, retirement: "
                                      f"{fresh_cleanup_lines}")
            fresh_restores = {}
            for entry in fresh_completed:
                restore_pattern = (rf"player-state-restore player={re.escape(entry['player_id'])} "
                                   rf"match=match-{entry['match_id']} generation={entry['generation']} result=VERIFIED")
                restore_lines = [line for line in backend_server.history if re.search(restore_pattern, line)]
                if len(restore_lines) != 1:
                    raise AcceptanceError(f"fresh admission {entry['request_id']} did not get exactly one verified state restore: {restore_lines}")
                commit = entry["lines"]["backend_membership_commit"][0]
                if backend_server.history.index(restore_lines[0]) <= backend_server.history.index(commit):
                    raise AcceptanceError(f"fresh player state was restored before admission commit: {entry['request_id']}")
                fresh_restores[entry["player_id"]] = restore_lines[0]
            correlation = str(uuid.uuid4())
            backend_server.send(f"mrtest report {correlation}")
            final_report_line = backend_server.wait_for(
                rf"MRTEST_REPORT correlation={correlation} data=", 30,
                "directly query all registry, reservation, membership, world, marker, and snapshot state after fresh re-entry cleanup")
            final_report = json.loads(final_report_line.split(" data=", 1)[1])
            leaked_state = {key: final_report.get(key) for key, expected in required_empty_state.items()
                            if final_report.get(key) != expected}
            if leaked_state:
                raise AcceptanceError(f"fresh post-cleanup lifecycle leaked registry or world state: "
                                      f"unexpected={leaked_state}; report={final_report}")
            evidence["stages"]["fresh_player_entry_after_complete_cleanup"] = {
                "passed": True, "prior_empty_state": empty_after_initial_matches,
                "new_players": fresh_uuids, "correlated_admissions": fresh_completed,
                "new_match_attack": fresh_attack, "disconnect_eliminations": fresh_eliminations,
                "verified_state_restores": fresh_restores,
                "cleanup_order": [lines[0] for lines in fresh_cleanup_lines],
                "final_empty_state": final_report}
            evidence["stages"]["registry_reservation_membership_world_snapshot_state_empty"] = {
                "passed": True, "backend_state_query": final_report}
            evidence["stages"]["both_match_lifecycles_completed_cleanup_and_returned"] = {
                "passed": True, "matches": [
                    {"id": int(match["id"]), "generation": int(match["generation"]),
                     "starting_members": len(match["members"]), "game_state_before_completion": match["gameState"],
                     "survivor": survivors_by_match[match["id"]]["username"],
                     "cleanup": cleanup_lines[int(match["id"])]}
                    for match in matches],
                "survivors_returned_to_hub": survivors_returned,
                "disconnect_eliminations": disconnect_eliminations,
                "verified_player_state_restores": restored_states,
                "final_backend_report": final_report_line,
                "empty_registry_invariant": "MatchAllocator.retireClosed removes a match only after cleanup COMPLETE, zero reservations, and every membership is DEPARTED."}
            evidence["limitations"].extend([
                "This harness does not yet exercise spectator Play Again, process restart recovery, stale-ticket fault injection, or crash-time world/player-state reconciliation.",
                "The runtime lock must be built from the exact staging jars and checked-in deployment stack; a successful smoke run is not a release or production deployment."])
        finally:
            for proc in client_processes:
                try:
                    if proc.stdin: proc.stdin.write("STOP\n"); proc.stdin.flush()
                except (BrokenPipeError, OSError): pass
            for proc in client_processes:
                try: proc.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    proc.terminate()
                    try: proc.wait(timeout=5)
                    except subprocess.TimeoutExpired: proc.kill(); proc.wait(timeout=5)
            for server in reversed(servers): server.stop()
            for server in servers:
                if server.reader: server.reader.join(timeout=2)
            for log_path in client_log_paths:
                if log_path.is_file():
                    client_diagnostic_snapshots[log_path.name] = log_path.read_text(
                        encoding="utf-8", errors="replace").splitlines()[-30:]
            for trace_path in sorted(client_trace_dir.glob("MRTest*.jsonl")):
                client_diagnostic_snapshots[trace_path.name] = trace_path.read_text(
                    encoding="utf-8", errors="replace").splitlines()[-50:]
            evidence["finished_utc"] = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
            evidence["processes"] = {server.name: {"returncode": server.process.returncode if server.process else None,
                                                     "log": server.log_path.name} for server in servers}
            clean_shutdown = bool(servers) and all(server.process and server.process.returncode == 0 for server in servers)
            evidence["stages"]["clean_shutdown"] = {"passed": clean_shutdown,
                "process_returncodes": {server.name: server.process.returncode if server.process else None
                                         for server in servers}}
            evidence["assertions"] = assertion_statuses(evidence)
            not_passed = {name: result for name, result in evidence["assertions"].items()
                          if result["status"] != "PASS"}
            exception_active = sys.exc_info()[0] is not None
            evidence["verdict"] = "PASS" if clean_shutdown and not not_passed and not exception_active else "FAIL"
            if not_passed and clean_shutdown and not exception_active:
                raise AcceptanceError(f"acceptance evidence has assertions not marked PASS: {not_passed}")
            if not clean_shutdown:
                evidence["limitations"].append("At least one server process did not exit cleanly after the isolated test.")
            evidence_path = temp / "evidence.json"
            evidence_path.write_text(json.dumps(evidence, indent=2, sort_keys=True) + "\n", encoding="utf-8")
            if args.artifact_dir:
                artifact_dir = args.artifact_dir.resolve()
                artifact_dir.mkdir(parents=True, exist_ok=True)
                shutil.copy2(evidence_path, artifact_dir / "evidence.json")
                for log_path in [*(server.log_path for server in servers),
                                 *(temp.glob("mineflayer-*.jsonl")),
                                 *(client_trace_dir.glob("MRTest*.jsonl"))]:
                    if log_path.is_file(): shutil.copy2(log_path, artifact_dir / log_path.name)
            if args.keep_workdir:
                print(f"Retained isolated acceptance run: {temp}")
                print(f"Evidence: {evidence_path}")
            else:
                if not args.artifact_dir:
                    target = INTEGRATION / "output" / "evidence.json"
                    target.parent.mkdir(parents=True, exist_ok=True)
                    shutil.copy2(evidence_path, target)
                    print(f"Redacted evidence: {target}")
                shutil.rmtree(temp, ignore_errors=True)
        if not evidence["stages"].get("clean_shutdown", {}).get("passed"):
            raise AcceptanceError("one or more isolated server processes did not shut down cleanly")
        print(json.dumps(evidence, indent=2))
        print("PASS: observed real Citizens NPC → Velocity → backend admission, Lobby return, and 4+8 concurrent isolated matches.")
        return 0
    except Exception as failure:
        current_evidence = locals().get("evidence", {})
        diagnostic = {"passed": False, "verdict": "FAIL", "source_commit": source_commit,
                      "failed_check": {"status": "FAIL", "reason": str(failure)},
                      "assertions": assertion_statuses(current_evidence),
                      "error_type": failure.__class__.__name__, "error": str(failure)}
        client_diagnostics = locals().get("client_diagnostic_snapshots", {})
        if client_diagnostics:
            diagnostic["client_diagnostics"] = client_diagnostics
        key_events = re.compile(r"MRTEST_|network-op|match-provision|Citizens frontend ready|Citizens interaction rejected|"
                                r"ADMISSION|reservation|transfer|Player .* (?:joined the game|lost connection|left the game)", re.I)
        fallback_errors = re.compile(r"ERROR|WARN|exception|Exception", re.I)
        process_diagnostics = {}
        secret_value = locals().get("secret")
        for process in locals().get("servers", []):
            matching = [line for line in process.history if key_events.search(line)]
            if not matching: matching = [line for line in process.history if fallback_errors.search(line)]
            lines = matching[-40:] if matching else process.history[-20:]
            if secret_value:
                lines = [line.replace(secret_value, "[REDACTED]") for line in lines]
            error_indexes = [index for index, line in enumerate(process.history)
                             if re.search(r"\b(?:ERROR|Exception|Caused by:|failed|rejected|disconnect)\b", line, re.I)]
            error_lines = [process.history[index] for index in error_indexes]
            context_indexes = sorted({context_index for index in error_indexes[-4:]
                                      for context_index in range(max(0, index - 3),
                                                                 min(len(process.history), index + 5))})
            error_context = [process.history[index] for index in context_indexes]
            admission_failures = [line for line in process.history if re.search(
                r"stage=BACKEND_ADMISSION_REJECTED|GAMEPLAY_QUEUE_FAILED|PLAYER_STATE_CAPTURE_FAILED", line)]
            process_diagnostics[process.name] = {"captured_lines": len(process.history),
                                                   "relevant": lines, "errors": error_lines[-20:],
                                                   "error_context": error_context[-40:],
                                                   "admission_failures": admission_failures[-20:]}
        diagnostic["server_diagnostics"] = process_diagnostics
        correlated_players = {}
        trace_snapshots = {Path(name).stem: lines for name, lines in client_diagnostics.items()
                           if Path(name).match("MRTest*.jsonl")}
        trace_dir = locals().get("client_trace_dir")
        if not trace_snapshots and trace_dir and trace_dir.is_dir():
            trace_snapshots = {path.stem: path.read_text(encoding="utf-8", errors="replace").splitlines()
                              for path in trace_dir.glob("MRTest*.jsonl")}
        if trace_snapshots:
            all_server_lines = [line for process in locals().get("servers", [])
                                for line in process.history]
            for username, trace_lines in sorted(trace_snapshots.items()):
                try:
                    client_events = [json.loads(line) for line in trace_lines if line]
                except json.JSONDecodeError:
                    continue
                player_uuid = next((event.get("uuid") for event in client_events
                                    if event.get("event") == "BOT_SPAWNED" and event.get("uuid")), None)
                relevant = [event for event in client_events if event.get("event") in {
                    "BOT_CONNECTED_TO_PROXY", "BOT_SPAWNED", "CLIENT_PLAYER_LOADED_SENT",
                    "CLIENT_SERVER_JOIN_OBSERVED", "NPC_ENTITY_TRACKED", "NPC_OUT_OF_REACH",
                    "USE_ENTITY_PACKET_WRITE", "NPC_CLICKED", "NPC_DUPLICATE_CLICK_SENT", "MATCH_ADMITTED_MESSAGE",
                    "LOBBY_RETURN_REQUESTED", "CLIENT_HUB_JOIN_OBSERVED", "RETURNED_TO_HUB",
                    "NPC_WALKING_STARTED", "NPC_WALKING_FORWARD", "NPC_WALKING_PROGRESS",
                    "NPC_WAITING_FOR_GROUND", "NPC_POSITION_LOST", "BOT_POSITIONED_FOR_NPC_CLICK",
                    "BOT_ARMED_FOR_NPC_CLICK", "BOT_ACCEPTED", "BOT_KICKED", "BOT_FAILED",
                    "BOT_NONFINITE_POSITION_STATE", "PHYSICS_NONFINITE_RESULT",
                    "CLIENT_PHYSICS_OBSERVER_INSTALLED", "CLIENT_SERVER_POSITION_SYNC",
                    "CLIENT_POSITION_SYNC_WORLD_STATE", "CLIENT_POSITION_SYNC_APPLIED",
                    "CLIENT_SELF_VELOCITY_PACKET",
                    "BOT_ERROR", "BOT_CONNECTION_ENDED"}]
                server_lines = [line for line in all_server_lines if player_uuid and player_uuid in line
                                and re.search(r"stage=|MRTEST_USE_ENTITY|MRTEST_PLAYER_INTERACT|"
                                              r"MRTEST_CITIZENS_RIGHT_CLICK|MRTEST_PLAYER_(?:JOIN|LOGIN|KICK|QUIT)|"
                                              r"MRTEST_INVALID_MOVEMENT_PACKET|MATCH_MEMBER", line)]
                if secret_value:
                    server_lines = [line.replace(secret_value, "[REDACTED]") for line in server_lines]
                correlated_players[username] = {"uuid": player_uuid, "client_stages": relevant[-24:],
                                                 "server_stages": server_lines[-24:]}
        diagnostic["correlated_player_traces"] = correlated_players
        player_summaries = []
        for username, trace in sorted(correlated_players.items()):
            events = trace["client_stages"][-12:]
            client_stages = ",".join(event.get("event", "") for event in events)
            failures = [str(event.get("reason") or event.get("message") or "")[:220]
                        for event in events if event.get("event") in {"BOT_FAILED", "BOT_KICKED", "BOT_ERROR"}]
            player_summaries.append({"username": username, "uuid": trace["uuid"],
                                     "client_events": client_stages, "failures": failures,
                                     "server_stages": trace["server_stages"][-4:]})
        if player_summaries:
            print("ACCEPTANCE PER-PLAYER SUMMARIES: " + json.dumps(player_summaries, separators=(",", ":"))[:10000],
                  file=sys.stderr)
        if process_diagnostics:
            excerpts = "\n".join(f"[{name}] {line}" for name, info in process_diagnostics.items()
                                 for line in info["relevant"][-12:])
            error_excerpts = "\n".join(f"[{name}] {line}" for name, info in process_diagnostics.items()
                                       for line in info["error_context"][-16:])
            print("ACCEPTANCE SERVER DIAGNOSTICS:\n" + excerpts[-2200:], file=sys.stderr)
            if error_excerpts:
                print("ACCEPTANCE ERROR CONTEXT:\n" + error_excerpts[-4000:], file=sys.stderr)
        if client_diagnostics:
            client_flow = []
            for name, lines in client_diagnostics.items():
                for line in lines:
                    if '"event":"CHAT_MESSAGE"' not in line or re.search(
                            r"mace roulette|match|connect|request|network|entry", line, re.I):
                        client_flow.append(f"[{name}] {line}")
            print("ACCEPTANCE CLIENT DIAGNOSTICS:\n" + "\n".join(client_flow[-14:])[-1400:], file=sys.stderr)
        server_flow = []
        for process in locals().get("servers", []):
            flow_pattern = re.compile(r"\[network-op\].*stage=(?:CITIZENS_CLICK_ACCEPTED|NPC_ENTRY|CONTROL_RECEIVED|"
                                      r"CONTROL_COMPLETED|BACKEND_RESERVE|BACKEND_RESERVATION|BACKEND_ARRIVAL|"
                                      r"BACKEND_ARRIVAL_VALIDATED|BACKEND_ADMISSION|BACKEND_MATCH_MEMBERSHIP_CONFIRMED|"
                                      r"BACKEND_ADMISSION_REJECTED|TRANSFER_REQUESTED|POST_CONNECT_EVENT|"
                                      r"CONNECTION_RESULT|PROXY_RESULT)|match-provision.*stage=READY|"
                                      r"Verified backend arrival|Could not connect to the Mace Roulette backend|"
                                      r"Backend rejected verified-connection admission|"
                                      r"Admission confirmation failed|Player .* disconnected", re.I)
            relevant = [line for line in process.history if flow_pattern.search(line)]
            server_flow.extend(f"[{process.name}] {line[:300]}" for line in relevant[-6:])
        if server_flow:
            print("ACCEPTANCE CORRELATED SERVER FLOW:\n" + "\n".join(server_flow[-12:])[-2600:], file=sys.stderr)
        artifact_dir = getattr(args, "artifact_dir", None)
        if artifact_dir:
            try:
                artifact_dir = artifact_dir.resolve()
                artifact_dir.mkdir(parents=True, exist_ok=True)
                (artifact_dir / "failure.json").write_text(json.dumps(diagnostic, indent=2) + "\n",
                                                            encoding="utf-8")
            except OSError as evidence_error:
                print(f"Could not save acceptance failure evidence: {evidence_error}", file=sys.stderr)
        server_tail = "\n".join(server_flow[-6:])
        if server_tail:
            print("ACCEPTANCE FAILURE SERVER TAIL:\n" + server_tail[-1800:], file=sys.stderr)
        concise_trace = {}
        for username, trace in sorted(correlated_players.items()):
            client_tail = [{key: event.get(key) for key in
                            ("at", "event", "uuid", "entityId", "npcUuid", "npcId", "click", "matchId",
                             "reason", "message", "mode", "distanceSquared", "clientOnGround", "onGround",
                             "sameWorld", "playerPosition", "targetPosition", "yaw", "x", "y", "z",
                             "pitch", "flags", "teleportId", "appliedPosition", "appliedVelocity",
                             "appliedYaw", "appliedPitch", "packetFlags", "previousPosition",
                             "position", "velocity", "lastServerPositionSync", "physicsTicks",
                             "lastFinitePhysicsState", "before", "after", "blocks", "physics")
                            if event.get(key) is not None} for event in trace["client_stages"][-5:]]
            concise_trace[username] = {"uuid": trace["uuid"], "client": client_tail,
                                       "server": [line[:180] for line in trace["server_stages"][-2:]]}
        failure_text = f"ACCEPTANCE FAILED: {failure.__class__.__name__}: {failure}"
        if concise_trace:
            failure_text += " | correlated per-player traces=" + json.dumps(concise_trace, separators=(",", ":"))
        print(failure_text[:12000], file=sys.stderr)
        return 1

def wait_file_pattern(path: Path, pattern: str, timeout: float, label: str) -> str:
    compiled = re.compile(pattern)
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if path.is_file():
            text = path.read_text(encoding="utf-8", errors="replace")
            match = compiled.search(text)
            if match: return match.group(0)
        time.sleep(0.25)
    tail = path.read_text(encoding="utf-8", errors="replace")[-5000:] if path.exists() else ""
    raise AcceptanceError(f"timeout waiting for {label}\n{tail}")


def wait_client_file_event(path: Path, process: subprocess.Popen, pattern: str,
                           timeout: float, label: str) -> str:
    compiled = re.compile(pattern)
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if path.is_file():
            text = path.read_text(encoding="utf-8", errors="replace")
            match = compiled.search(text)
            if match:
                return match.group(0)
        if process.poll() is not None:
            tail = path.read_text(encoding="utf-8", errors="replace")[-5000:] if path.exists() else ""
            raise AcceptanceError(f"Mineflayer process exited ({process.returncode}) before {label}\n{tail}")
        time.sleep(0.25)
    tail = path.read_text(encoding="utf-8", errors="replace")[-5000:] if path.exists() else ""
    raise AcceptanceError(f"timeout waiting for {label}\n{tail}")


def wait_server_history_after(server: Server, cursor: int, pattern: str,
                              timeout: float, label: str) -> str:
    compiled = re.compile(pattern)
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        for line in server.history[cursor:]:
            if compiled.search(line):
                return line
        if server.process and server.process.poll() is not None:
            raise AcceptanceError(f"{server.name} exited while waiting for {label}")
        try:
            server.lines.get(timeout=min(0.25, max(0.01, deadline - time.monotonic())))
        except queue.Empty:
            pass
    tail = "\n".join(server.history[cursor:][-30:])
    raise AcceptanceError(f"timeout waiting for {server.name}: {label}\n{tail}")

if __name__ == "__main__":
    raise SystemExit(main())
