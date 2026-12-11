#!/usr/bin/env python3
"""Regression tests for exact nested network-role configuration edits."""
from __future__ import annotations
import importlib.util
from pathlib import Path
import unittest

SOURCE = Path(__file__).with_name("run.py")
SPEC = importlib.util.spec_from_file_location("network_integration_run_config", SOURCE)
assert SPEC and SPEC.loader
RUN = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(RUN)


class ConfigEditingTests(unittest.TestCase):
    def test_frontend_control_port_edit_does_not_change_backend_port(self):
        source = (
            "network:\n"
            "  backend:\n"
            "    velocity-port: 25589\n"
            "  frontend:\n"
            "    velocity-port: 25589\n"
            "    timeout-ms: 8000\n"
        )
        rendered = RUN.set_yaml_section(source, "frontend", "velocity-port", "34567", "frontend Velocity port")
        rendered = RUN.set_yaml_section(rendered, "frontend", "timeout-ms", "28000", "frontend control timeout")
        self.assertIn("  backend:\n    velocity-port: 25589\n", rendered)
        self.assertIn("  frontend:\n    velocity-port: 34567\n    timeout-ms: 28000\n", rendered)

    def test_staged_match_start_is_explicit_and_fail_closed(self):
        source = "match:\n  auto-start: true\n  start-countdown-seconds: 30\n"
        rendered = RUN.set_yaml(source, r"(?m)^  auto-start: (?:true|false)$",
                                "  auto-start: false", "explicitly staged concurrent matches")
        self.assertIn("  auto-start: false", rendered)
        self.assertIn("  start-countdown-seconds: 30", rendered)

    def test_missing_section_child_fails_closed(self):
        with self.assertRaisesRegex(RUN.AcceptanceError, "frontend\\.velocity-port"):
            RUN.set_yaml_section("network:\n  backend:\n    velocity-port: 25589\n  frontend:\n    identity: hub-paper\n",
                                 "frontend", "velocity-port", "34567", "frontend Velocity port")


if __name__ == "__main__":
    unittest.main()
