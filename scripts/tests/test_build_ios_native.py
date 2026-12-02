"""Unit tests for scripts/build_ios_native ORT archive download fallback and verification."""

from __future__ import annotations

import hashlib
import runpy
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

SCRIPTS_DIR = Path(__file__).resolve().parents[1]


def _load_module() -> dict:
    return runpy.run_path(
        str(SCRIPTS_DIR / "build_ios_native"),
        run_name="auralis_build_ios_native_test",
    )


class BuildIosNativeOrtDownloadTests(unittest.TestCase):
    def test_primary_and_mirror_urls_and_pinned_sha(self) -> None:
        ns = _load_module()
        self.assertEqual(
            ns["ORT_SHA256"],
            "f7100a992d2a8135168c8afd831e6a58b465349101982aa58b3e11d36e600b54",
        )
        self.assertEqual(
            ns["ORT_ARCHIVE_URLS"],
            (
                "https://download.onnxruntime.ai/pod-archive-onnxruntime-c-1.24.2.zip",
                "https://github.com/ArietidsZ/onnxruntime-swift-package-manager/releases/download/1.24.2/pod-archive-onnxruntime-c-1.24.2.zip",
            ),
        )

    def test_uses_primary_url_when_available(self) -> None:
        ns = _load_module()
        payload = b"primary-ort-archive"
        expected_sha = hashlib.sha256(payload).hexdigest()
        calls: list[list[str]] = []

        def fake_run(*args: object, **kwargs: object) -> str:
            cmd = [str(arg) for arg in args]
            calls.append(cmd)
            Path(cmd[cmd.index("--output") + 1]).write_bytes(payload)
            return ""

        with tempfile.TemporaryDirectory() as tmp:
            archive = Path(tmp) / "ios" / "pod-archive-onnxruntime-c-1.24.2.zip"
            download_ort_archive = ns["download_ort_archive"]
            with patch.dict(download_ort_archive.__globals__, {"run": fake_run, "ORT_SHA256": expected_sha}):
                download_ort_archive(archive)
            self.assertEqual(len(calls), 1)
            self.assertIn(ns["ORT_ARCHIVE_URLS"][0], calls[0])
            self.assertEqual(archive.read_bytes(), payload)

    def test_falls_back_to_mirror_on_curl_failure_and_never_uses_insecure(self) -> None:
        ns = _load_module()
        payload = b"verified-ort-archive"
        expected_sha = hashlib.sha256(payload).hexdigest()
        calls: list[list[str]] = []

        def fake_run(*args: object, **kwargs: object) -> str:
            cmd = [str(arg) for arg in args]
            calls.append(cmd)
            self.assertNotIn("-k", cmd)
            self.assertNotIn("--insecure", cmd)
            out_path = Path(cmd[cmd.index("--output") + 1])
            if len(calls) == 1:
                out_path.write_bytes(b"partial-corrupt")
                raise subprocess.CalledProcessError(60, cmd)
            out_path.write_bytes(payload)
            return ""

        with tempfile.TemporaryDirectory() as tmp:
            archive = Path(tmp) / "ios" / "pod-archive-onnxruntime-c-1.24.2.zip"
            download_ort_archive = ns["download_ort_archive"]
            with patch.dict(download_ort_archive.__globals__, {"run": fake_run, "ORT_SHA256": expected_sha}):
                download_ort_archive(archive)
            self.assertEqual(len(calls), 2)
            self.assertIn(ns["ORT_ARCHIVE_URLS"][0], calls[0])
            self.assertIn(ns["ORT_ARCHIVE_URLS"][1], calls[1])
            self.assertTrue(archive.is_file())
            self.assertEqual(archive.read_bytes(), payload)
            self.assertFalse(archive.with_suffix(".part").exists())

    def test_checksum_mismatch_rejects_and_removes_part(self) -> None:
        ns = _load_module()

        def fake_run(*args: object, **kwargs: object) -> str:
            cmd = [str(arg) for arg in args]
            Path(cmd[cmd.index("--output") + 1]).write_bytes(b"wrong-bytes")
            return ""

        with tempfile.TemporaryDirectory() as tmp:
            archive = Path(tmp) / "ios" / "pod-archive-onnxruntime-c-1.24.2.zip"
            download_ort_archive = ns["download_ort_archive"]
            with patch.dict(download_ort_archive.__globals__, {"run": fake_run}):
                with self.assertRaisesRegex(RuntimeError, "ORT checksum mismatch"):
                    download_ort_archive(archive)
            self.assertFalse(archive.exists())
            self.assertFalse(archive.with_suffix(".part").exists())

    def test_raises_when_all_urls_fail(self) -> None:
        ns = _load_module()

        def fake_run(*args: object, **kwargs: object) -> str:
            raise subprocess.CalledProcessError(22, [str(arg) for arg in args])

        with tempfile.TemporaryDirectory() as tmp:
            archive = Path(tmp) / "ios" / "pod-archive-onnxruntime-c-1.24.2.zip"
            download_ort_archive = ns["download_ort_archive"]
            with patch.dict(download_ort_archive.__globals__, {"run": fake_run}):
                with self.assertRaises(subprocess.CalledProcessError):
                    download_ort_archive(archive)
            self.assertFalse(archive.exists())
            self.assertFalse(archive.with_suffix(".part").exists())


if __name__ == "__main__":
    unittest.main()
