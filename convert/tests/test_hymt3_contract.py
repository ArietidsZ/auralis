"""Native routing remains a draft-only contract independent of legacy STQ."""
import copy
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

import fetch_model
from manifest_contract import ContractError, hymt3_user_message, load_manifest_v2, validate_manifest_v2


class HyMt3ContractTests(unittest.TestCase):
    def setUp(self):
        self.manifests = Path(__file__).resolve().parents[2] / "shared/model-manifests"
        self.draft = load_manifest_v2(self.manifests / "mt-hymt3.json")

    def test_draft_and_legacy_are_distinct(self):
        self.assertEqual(self.draft["status"], "draft")
        self.assertEqual(self.draft["files"], [])
        self.assertEqual(self.draft["capabilities"]["languages"], [])
        self.assertEqual(len(self.draft["nativeInference"]["upstreamLanguages"]), 102)
        legacy = load_manifest_v2(self.manifests / "mt.json")
        self.assertEqual(legacy["source"]["transform"]["id"], "hymt-stq42-to43-v1")
        self.assertNotIn("nativeInference", legacy)
        with TemporaryDirectory() as work:
            root = Path(work)
            self.assertEqual(fetch_model.install(self.draft, root, None), 2)
            self.assertEqual(list(root.iterdir()), [])

    def test_full_name_user_only_prompt(self):
        self.assertEqual(hymt3_user_message(self.draft, "你好", "en"), {
            "role": "user", "content": "Translate the following text into English. Output only the translation:\n你好"
        })
        self.assertEqual(hymt3_user_message(self.draft, "你好", "yue", chinese_instruction=True)["content"],
                         "将以下文本翻译为粤语，只输出译文：\n你好")
        for text, lang in [("   ", "en"), ("你好", "English")]:
            with self.assertRaises(ContractError):
                hymt3_user_message(self.draft, text, lang)

    def test_invalid_routes_prompt_sampling_and_verification(self):
        changes = [
            lambda d: d["nativeInference"]["variants"].append(d["nativeInference"]["variants"][0]),
            lambda d: d["nativeInference"]["variants"][0].update(chip="qualcomm"),
            lambda d: d["nativeInference"]["variants"][0].update(artifactPaths=["mt/missing.safetensors"]),
            lambda d: d["nativeInference"]["prompt"].update(role="system"),
            lambda d: d["nativeInference"]["sampling"].update(topK="20"),
            lambda d: d["nativeInference"]["upstreamLanguages"]["en"].update(english="en"),
            lambda d: d["capabilities"]["verification"].update(languages="device-verified"),
            lambda d: d["runtime"].update(backend="gguf-llama-cpp"),
            lambda d: d.update(status="verified"),
        ]
        for mutate in changes:
            candidate = copy.deepcopy(self.draft)
            mutate(candidate)
            with self.assertRaises(ContractError):
                validate_manifest_v2(candidate)
