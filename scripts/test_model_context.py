"""Offline checks for context catalog construction. No live provider calls."""

import unittest

from model_context import entries, valid


def provider(values):
    return {"models": {key: {"limit": {"context": n}} for key, n in values.items()}}


class ModelContextCatalogTest(unittest.TestCase):
    def test_publisher_route_and_explicit_variant_can_disagree(self):
        models = {
            "openai": provider({"gpt-demo": 125_000}),
            "opencode-go": provider({"gpt-demo": 65_536}),
            "other": provider({"gpt-demo": 65_536}),
        }
        router = {"data": [
            {"id": "openai/gpt-demo:free", "context_length": 16_384},
            {"id": "openai/gpt-demo", "context_length": 128_000},
        ]}
        rows = entries(models, router, {})
        self.assertEqual(125_000, rows["gpt-demo"])
        self.assertEqual(65_536, rows["opencode-go|gpt-demo"])
        self.assertEqual(128_000, rows["openai/gpt-demo"])
        self.assertEqual(16_384, rows["openai/gpt-demo:free"])
        self.assertEqual(rows, entries(models, {"data": list(reversed(router["data"]))}, {}))

    def test_old_chat_ids_consensus_and_unknowns(self):
        models = {
            "a": provider({"old": 99_000, "tied": 20_000, "rare": 50_000}),
            "b": provider({"tied": 19_999, "rare": 51_000}),
            "c": provider({"rare": 51_000, "router/fast": 16_000, "vendor/unique": 23_456}),
        }
        extra = {
            "old": {"mode": "chat", "max_input_tokens": 15_000},
            "legacy": {"mode": "responses", "max_input_tokens": 128_001},
            "ambiguous": {"mode": "chat", "max_tokens": 32_768},
            "out": {"mode": "chat", "max_output_tokens": 32_768},
            "audio": {"mode": "audio_speech", "max_input_tokens": 20_000},
        }
        rows = entries(models, {"data": []}, extra)
        self.assertEqual(15_000, rows["old"])
        self.assertEqual(128_001, rows["legacy"])
        self.assertEqual(19_999, rows["tied"])
        self.assertEqual(51_000, rows["rare"])
        self.assertEqual(23_456, rows["unique"])
        self.assertEqual(16_000, rows["router/fast"])
        self.assertTrue({"fast", "ambiguous", "out", "audio"}.isdisjoint(rows))

    def test_reject_unsafe_and_non_text_records(self):
        for key in ["", "custom", "../secret", "a|b", "a\nb", "x\t99", "tts-demo", "embed-v3"]:
            self.assertFalse(valid(key, 8_192), key)
        for size in (True, "8000", 10.1, -1, 100, 100_000_001, None):
            self.assertFalse(valid("chat-1", size), size)
        models = provider({"images": 5000})
        models["models"]["images"]["modalities"] = {"input": ["text"], "output": ["image"]}
        self.assertEqual({}, entries({"x": models}, {"data": []}, {}))


if __name__ == "__main__":
    unittest.main()
