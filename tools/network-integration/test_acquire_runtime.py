#!/usr/bin/env python3
"""Unit tests for strict runtime lock acquisition; live acceptance remains a separate real-server gate."""
from __future__ import annotations
import hashlib
import io
from pathlib import Path
import tempfile
import unittest
import zipfile
from unittest.mock import patch

import acquire_runtime as acquire

class RuntimeAcquisitionTests(unittest.TestCase):
    def test_paper_velocity_build_requires_exact_official_sha_and_build(self):
        archive_buffer = io.BytesIO()
        with zipfile.ZipFile(archive_buffer, "w") as archive:
            archive.writestr("META-INF/MANIFEST.MF", "fixture\n")
        jar_bytes = archive_buffer.getvalue()
        expected = hashlib.sha256(jar_bytes).hexdigest()
        metadata = {
            "id": 232,
            "downloads": {"server:default": {
                "url": "https://fill-data.papermc.io/v1/objects/paper.jar",
                "checksums": {"sha256": expected},
            }},
        }
        with tempfile.TemporaryDirectory() as tmp:
            output = Path(tmp)
            def fake_download(url, target):
                self.assertEqual(url, "https://fill-data.papermc.io/v1/objects/paper.jar")
                target.write_bytes(jar_bytes)
                return expected
            with patch.object(acquire, "json_from", return_value=metadata), patch.object(acquire, "download", side_effect=fake_download):
                row = acquire.paper_velocity(output, "paper", "1.21.4", 232, "paper.jar", 21)
            self.assertEqual(row["sha256"], expected)
            self.assertTrue(row["upstream_sha256_verified"])
            self.assertEqual(row["process_java"], 21)

    def test_paper_velocity_mismatched_official_digest_fails(self):
        metadata = {"id": 232, "downloads": {"server:default": {
            "url": "https://fill-data.papermc.io/v1/objects/paper.jar",
            "checksums": {"sha256": "0" * 64},
        }}}
        with tempfile.TemporaryDirectory() as tmp:
            def fake_download(url, target):
                target.write_bytes(b"tampered")
                return hashlib.sha256(b"tampered").hexdigest()
            with patch.object(acquire, "json_from", return_value=metadata), patch.object(acquire, "download", side_effect=fake_download):
                with self.assertRaises(acquire.AcquisitionError):
                    acquire.paper_velocity(Path(tmp), "paper", "1.21.4", 232, "paper.jar", 21)
            self.assertFalse((Path(tmp) / "paper.jar").exists())

    def test_citizens_uses_exact_upstream_build_link_and_computes_checksum(self):
        name = "Citizens-2.0.37-b3714.jar"
        page = f'''<html><body>Success Revision: {acquire.CITIZENS_SOURCE_COMMIT}
          <a href="artifact/target/{name}">{name}</a></body></html>'''.encode()
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / name
            with zipfile.ZipFile(jar, "w") as archive:
                archive.writestr("plugin.yml", "name: Citizens\nversion: 2.0.37-SNAPSHOT\n")
            jar_bytes = jar.read_bytes()
            expected = hashlib.sha256(jar_bytes).hexdigest()
            def fake_download(url, target):
                self.assertEqual(url, f"{acquire.CITIZENS_JOB}/artifact/target/{name}")
                target.write_bytes(jar_bytes)
                return expected
            with patch.object(acquire, "request", return_value=page), patch.object(acquire, "download", side_effect=fake_download):
                row = acquire.citizens(Path(tmp))
            self.assertEqual(row["build"], 3714)
            self.assertEqual(row["sha256"], expected)
            self.assertFalse(row["upstream_sha256_verified"])
            self.assertEqual(row["upstream_source_commit"], acquire.CITIZENS_SOURCE_COMMIT)

    def test_citizens_rejects_unpinned_jenkins_page(self):
        with patch.object(acquire, "request", return_value=b"<html>no matching build or source</html>"):
            with self.assertRaises(acquire.AcquisitionError):
                acquire.citizens(Path("/tmp"))

if __name__ == "__main__":
    unittest.main(verbosity=2)
