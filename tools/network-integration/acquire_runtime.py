#!/usr/bin/env python3
"""Acquire immutable official Paper/Velocity/Citizens runtime builds and emit a SHA-256 lock.

Runs on a trusted CI runner with internet access. No server runtime binary is committed or packaged.
"""
from __future__ import annotations
import argparse
import hashlib
import json
from pathlib import Path
from html.parser import HTMLParser
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
import zipfile

UA = "MaceRoulette-Network-Acceptance/1.0 (https://github.com/supersuperconsolinosteffo-tech/MINECRAFT)"
PAPER_VERSION, PAPER_BUILD = "1.21.4", 232
VELOCITY_VERSION, VELOCITY_BUILD = "4.3.1", 45
CITIZENS_BUILD, CITIZENS_VERSION = 3714, "2.0.37"
CITIZENS_SOURCE_COMMIT = "0349b1ecb10aa8fe91fa502e9e5ba110eb85ad08"
CITIZENS_JOB = "https://ci.citizensnpcs.co/view/Citizens/job/Citizens2/3714"
FILL_API = "https://fill.papermc.io/v3"

class AcquisitionError(RuntimeError):
    pass

def request(url: str, *, timeout: int = 45) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/json, */*"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as response:
            if response.status != 200:
                raise AcquisitionError(f"HTTP {response.status} from {url}")
            return response.read()
    except (urllib.error.URLError, TimeoutError) as error:
        raise AcquisitionError(f"official runtime source unavailable at {url}: {error}") from error

def json_from(url: str) -> dict:
    try:
        value = json.loads(request(url))
    except (json.JSONDecodeError, UnicodeDecodeError) as error:
        raise AcquisitionError(f"invalid JSON from {url}: {error}") from error
    if not isinstance(value, dict):
        raise AcquisitionError(f"expected JSON object from {url}")
    return value

def download(url: str, target: Path) -> str:
    data = request(url, timeout=180)
    if not data:
        raise AcquisitionError(f"empty server artifact from {url}")
    target.write_bytes(data)
    return hashlib.sha256(data).hexdigest()

def checksum(value: object, label: str) -> str:
    if not isinstance(value, str) or not re.fullmatch(r"[0-9a-fA-F]{64}", value):
        raise AcquisitionError(f"official metadata did not provide a SHA-256 for {label}")
    return value.lower()

def paper_velocity(output: Path, project: str, version: str, build: int, filename: str,
                   process_java: int) -> dict:
    base = f"{FILL_API}/projects/{project}/versions/{version}/builds/{build}"
    metadata = json_from(base)
    if str(metadata.get("id")) != str(build):
        raise AcquisitionError(f"{project} API returned build {metadata.get('id')}, expected {build}")
    returned_version = metadata.get("version")
    if returned_version is not None and str(returned_version) != version:
        raise AcquisitionError(f"{project} API returned version {returned_version}, expected {version}")
    downloads = metadata.get("downloads")
    server = downloads.get("server:default") if isinstance(downloads, dict) else None
    if not isinstance(server, dict):
        raise AcquisitionError(f"{project} build metadata lacks server:default download")
    url = server.get("url")
    if not isinstance(url, str) or not url.startswith("https://fill-data.papermc.io/"):
        raise AcquisitionError(f"{project} download URL is not the official PaperMC artifact host")
    expected = checksum(server.get("checksums", {}).get("sha256"), f"{project} {version} build {build}")
    path = output / filename
    actual = download(url, path)
    if actual != expected:
        path.unlink(missing_ok=True)
        raise AcquisitionError(f"{project} SHA-256 mismatch: API {expected}, download {actual}")
    if not zipfile.is_zipfile(path):
        raise AcquisitionError(f"downloaded {project} artifact is not a jar/zip")
    return {"version": f"{project.title()} {version} build {build}", "build": build,
            "source": base, "download_url": url, "sha256": actual,
            "upstream_sha256_verified": True, "process_java": process_java,
            "api_metadata": {key: metadata.get(key) for key in ("channel", "time", "commit") if key in metadata}}

class JenkinsPage(HTMLParser):
    def __init__(self):
        super().__init__()
        self.links: list[str] = []
        self.text: list[str] = []

    def handle_starttag(self, tag, attrs):
        if tag.lower() == "a":
            href = dict(attrs).get("href")
            if href: self.links.append(href)

    def handle_data(self, data):
        self.text.append(data)

def citizens(output: Path) -> dict:
    page_url = CITIZENS_JOB + "/"
    page = request(page_url).decode("utf-8", errors="replace")
    parsed = JenkinsPage()
    parsed.feed(page)
    page_text = " ".join(parsed.text)
    expected_name = f"Citizens-{CITIZENS_VERSION}-b{CITIZENS_BUILD}.jar"
    if "Success" not in page_text:
        raise AcquisitionError(f"official Citizens Jenkins build {CITIZENS_BUILD} is not marked successful")
    if expected_name not in page_text and not any(expected_name in href for href in parsed.links):
        raise AcquisitionError(f"official Citizens Jenkins page {page_url} does not show pinned artifact {expected_name}")
    if CITIZENS_SOURCE_COMMIT not in page:
        raise AcquisitionError("Citizens pinned Jenkins build page does not report the reviewed upstream source commit")
    candidates = [href for href in parsed.links if href.endswith(expected_name) and "artifact/" in href]
    if len(candidates) != 1:
        raise AcquisitionError(f"Citizens Jenkins page must link exactly one {expected_name}; found {candidates}")
    artifact_url = urllib.parse.urljoin(page_url, candidates[0])
    if not artifact_url.startswith(CITIZENS_JOB + "/artifact/") and not artifact_url.startswith(CITIZENS_JOB + "/"):
        raise AcquisitionError("Citizens artifact link escaped the pinned official Jenkins build")
    path = output / expected_name
    actual = download(artifact_url, path)
    if not zipfile.is_zipfile(path):
        raise AcquisitionError("official Citizens artifact is not a jar/zip")
    with zipfile.ZipFile(path) as archive:
        if "plugin.yml" not in archive.namelist():
            raise AcquisitionError("Citizens artifact has no root plugin.yml")
        plugin_yml = archive.read("plugin.yml").decode("utf-8", errors="strict")
    version_match = re.search(r"(?m)^version:\s*[\"']?([^\s\"']+)", plugin_yml)
    if not version_match or CITIZENS_VERSION not in version_match.group(1):
        raise AcquisitionError(f"Citizens artifact version metadata is not {CITIZENS_VERSION}: {version_match.group(1) if version_match else 'missing'}")
    return {"version": f"Citizens {CITIZENS_VERSION} build {CITIZENS_BUILD} (Paper 1.21.4 / v1_21_R3)",
            "build": CITIZENS_BUILD, "source": artifact_url,
            "upstream_source_commit": CITIZENS_SOURCE_COMMIT, "sha256": actual,
            "upstream_sha256_verified": False,
            "checksum_note": "No publisher SHA-256 was exposed by the pinned Jenkins build page; computed SHA-256 over the downloaded immutable artifact.",
            "process_java": 21, "license": "OSL-3.0; temporary CI test use only, not redistributed in the install bundle"}

def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    try:
        artifacts = {
            "paper": paper_velocity(output, "paper", PAPER_VERSION, PAPER_BUILD,
                                    f"paper-{PAPER_VERSION}-{PAPER_BUILD}.jar", 21),
            "velocity": paper_velocity(output, "velocity", VELOCITY_VERSION, VELOCITY_BUILD,
                                        f"velocity-{VELOCITY_VERSION}-{VELOCITY_BUILD}.jar", 25),
            "citizens": citizens(output),
        }
        lock = {"schema": 1, "created_by": "tools/network-integration/acquire_runtime.py",
                "java_matrix": {"paper": 21, "velocity": 25, "citizens_host": 21},
                "artifacts": artifacts}
        (output / "runtime-lock.json").write_text(json.dumps(lock, indent=2, sort_keys=True) + "\n", encoding="utf-8")
        print(json.dumps(lock, indent=2, sort_keys=True))
        for role, row in artifacts.items():
            print(f"::notice title=Runtime dependency SHA-256::{role} {row['version']} {row['sha256']} source={row['source']} upstream_sha256_verified={row['upstream_sha256_verified']}")
        return 0
    except Exception as error:
        print(f"RUNTIME ACQUISITION FAILED: {error.__class__.__name__}: {error}", file=sys.stderr)
        return 1

if __name__ == "__main__":
    raise SystemExit(main())
