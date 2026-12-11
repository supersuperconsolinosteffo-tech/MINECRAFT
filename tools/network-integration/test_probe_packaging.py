#!/usr/bin/env python3
"""Regression coverage for complete test-probe class/resource packaging."""
from __future__ import annotations
import importlib.util
from pathlib import Path
import tempfile
import unittest
import zipfile

SOURCE = Path(__file__).with_name("run.py")
SPEC = importlib.util.spec_from_file_location("network_integration_run", SOURCE)
assert SPEC and SPEC.loader
RUN = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(RUN)


class ProbePackagingTests(unittest.TestCase):
    def test_all_compiled_classes_and_plugin_resources_are_packaged(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            classes = root / "classes"
            package = classes / "dev/maceroulette/networktest"
            package.mkdir(parents=True)
            (package / "TestProbePlugin.class").write_bytes(b"main class fixture")
            (package / "TestPacketReceiveHandler.class").write_bytes(b"packet tap fixture")
            (package / "TestProbePlugin$1.class").write_bytes(b"generated inner class fixture")
            (classes / "io/netty/channel").mkdir(parents=True)
            (classes / "io/netty/channel/ChannelInboundHandlerAdapter.class").write_bytes(b"compile-only stub")
            jar = root / "probe.jar"

            RUN.package_probe_jar(classes, jar)

            with zipfile.ZipFile(jar) as archive:
                contents = set(archive.namelist())
            self.assertEqual(contents, {
                "dev/maceroulette/networktest/TestProbePlugin.class",
                "dev/maceroulette/networktest/TestPacketReceiveHandler.class",
                "dev/maceroulette/networktest/TestProbePlugin$1.class",
                "plugin.yml",
                "config.yml",
            })

    def test_missing_main_class_fails_closed(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            classes = root / "classes"
            classes.mkdir()
            with self.assertRaisesRegex(RUN.AcceptanceError, "required class"):
                RUN.package_probe_jar(classes, root / "probe.jar")


if __name__ == "__main__":
    unittest.main()
