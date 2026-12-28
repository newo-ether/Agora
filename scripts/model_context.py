#!/usr/bin/env python3
"""Build the offline chat context catalog. See development/model-context.md."""

import argparse
from collections import Counter, defaultdict
import hashlib
import json
from pathlib import Path
import re
from urllib.request import urlopen

SOURCES = {
    "models.json": "https://models.dev/api.json",
    "router.json": "https://openrouter.ai/api/v1/models",
    "llm.json": "https://raw.githubusercontent.com/BerriAI/litellm/main/model_prices_and_context_window.json",
    "models-license.txt": "https://raw.githubusercontent.com/anomalyco/models.dev/dev/LICENSE",
    "lite-license.txt": "https://raw.githubusercontent.com/BerriAI/litellm/main/LICENSE",
}
DEST = Path(__file__).resolve().parents[1] / "app/src/main/resources/agora/context"
# Prefer a publisher's own context length to a reseller's reduced window.
PUBLISHERS = {
    "alibaba": ("qwen", "qwq", "qvq"), "anthropic": ("claude",),
    "cohere": ("command",), "deepseek": ("deepseek",), "google": ("gemini", "gemma", "models/"),
    "meta": ("llama",), "minimax": ("minimax",), "mistral": ("mistral", "codestral", "devstral",
                                                          "magistral", "ministral", "pixtral", "voxtral"),
    "moonshotai": ("kimi", "moonshot"), "openai": ("gpt-", "o1", "o3", "o4", "chatgpt-"),
    "perplexity": ("sonar",), "xai": ("grok",), "xiaomi": ("mimo",),
    "zhipuai": ("glm",), "zai": ("glm",),
}
# These catalogs directly correspond to Agora providers. Preserve overrides where, for
# example, an OpenCode Go model and the publisher offer different context lengths.
ROUTES = {"openrouter", "opencode", "opencode-go", "groq", "alibaba", "google",
          "openai", "deepseek", "anthropic"}
ID = re.compile(r"[a-z0-9@][a-z0-9.:/_+~@-]{0,249}")
NOT_CHAT = re.compile(r"(?:^|[/._-])(?:whisper|embed(?:dings?)?|tts|rerank(?:er)?|moderation|"
                      r"transcribe|prompt-guard|image-generation|audio-transcription|granite-ttm|"
                      r"all-mini-lm|mini_lm|multi-qa-mpnet|(?:multilingual-)?e5-(?:large|small|base))(?:$|[/._-])")
RESERVED = {"auto", "default", "latest", "free", "custom", "chat", "model", "test", "router"}


# The last component of a router path may describe a routing policy rather than a model.
# Its qualified ID is still useful. Do not infer, for instance, a private model named "fast".
ROUTE_LABELS = {"balanced", "cheap", "community", "e2e", "efficient", "fast", "large",
                "model_router", "small", "standardcompute", "summarize", "switchyard", "zdr"}


def valid(key, size):
    return (isinstance(size, int) and 128 <= size <= 100_000_000 and ID.fullmatch(key)
            and not NOT_CHAT.search(key) and key.rsplit("/", 1)[-1] not in RESERVED)


def consensus(counts):
    # Ties go to the smaller reported limit. Sorting also makes the generation reproducible
    # across API responses in different orders.
    return max(counts, key=lambda n: (counts[n], -n))


def entries(models, router, llm):
    votes = defaultdict(Counter)
    owners = {}
    routes = {}
    for provider, spec in sorted(models.items()):
        for name, model in sorted(spec["models"].items()):
            modes = model.get("modalities", {})
            if any("text" not in modes.get(direction, ["text"]) for direction in ("input", "output")):
                continue
            key = name.lower()
            size = model.get("limit", {}).get("context")
            if not valid(key, size):
                continue
            votes[key][size] += 1
            if key.startswith(PUBLISHERS.get(provider, ())):
                owners[key] = size
            if provider in ROUTES:
                routes[provider, key] = size

    # OpenRouter is authoritative for the exact routed name, including its variant.
    for model in sorted(router["data"], key=lambda m: m["id"]):
        key = model["id"].lower()
        size = model.get("context_length")
        if "text" in model.get("architecture", {}).get("output_modalities", ["text"]) and valid(key, size):
            routes["openrouter", key] = size
            owners[key] = size
            vendor, _, slug = key.partition("/")
            if slug.startswith(PUBLISHERS.get(vendor, ())) and slug not in owners:
                owners[slug] = size

    # A few historical IDs only have max_input_tokens. Never treat an output cap or
    # the ambiguous max_tokens field as a context window.
    fallback = defaultdict(Counter)
    for name, model in sorted(llm.items()):
        if not isinstance(model, dict) or model.get("mode") not in ("chat", "responses"):
            continue
        key = name.lower()
        size = model.get("max_input_tokens")
        if valid(key, size):
            fallback[key][size] += 1

    result = {k: consensus(v) for k, v in fallback.items()}
    result.update({k: consensus(v) for k, v in votes.items()})
    for key, counts in fallback.items():
        # Old bare API IDs can outlive the publisher's /models entry and be reused
        # by resellers. Prefer the native LiteLLM entry to a single reseller.
        if "/" not in key and sum(votes.get(key, {}).values()) <= 1:
            result[key] = consensus(counts)
    result.update(owners)
    # Support bare IDs, e.g. when a custom endpoint strips the original vendor path.
    # Never replace an exact publisher match or conflate variants with a different name.
    tails = defaultdict(Counter)
    for key, size in result.items():
        tail = key.rsplit("/", 1)[-1]
        if "/" in key and tail not in ROUTE_LABELS and valid(tail, size):
            tails[tail][size] += 1
    for tail, counts in tails.items():
        result.setdefault(tail, consensus(counts))
    for (provider, key), size in routes.items():
        if result.get(key) != size:
            result[f"{provider}|{key}"] = size
    return result


def bucket(key):
    if "|" in key:
        return "providers"
    for group in ("azure/", "bedrock_converse/", "bedrock_mantle/", "google/",
                  "gpt-", "gemini-", "deepseek-", "anthropic/", "glm-"):
        if key.startswith(group):
            return group.rstrip("/-")
    return key[0] if "a" <= key[0] <= "z" else "other"


def generate(inputs):
    data = entries(*(json.loads(inputs[k]) for k in ("models.json", "router.json", "llm.json")))
    if len(data) < 1000 or not {"gpt-4o", "gemini-2.5-flash", "claude-sonnet-4-5"} <= data.keys():
        raise ValueError("incomplete snapshot")
    buckets = defaultdict(list)
    for key, size in sorted(data.items()):
        buckets[bucket(key)].append(f"{key}\t{size}\n")
    if any(len(values) > 800 for values in buckets.values()):
        raise ValueError("split the oversized group in both bucket() functions before regenerating")
    files = {name + ".tsv": "".join(values) for name, values in buckets.items()}
    for name in ("models-license.txt", "lite-license.txt"):
        files[name] = inputs[name].decode("utf-8").replace("\r\n", "\n").rstrip() + "\n"
    files["sources.txt"] = "".join(f"{hashlib.sha256(inputs[k]).hexdigest()}  {url}\n"
                                   for k, url in SOURCES.items())
    print(f"{len(data)} keys, {len(buckets)} groups. Largest: {Counter({k: len(v) for k, v in buckets.items()}).most_common(5)}")
    return files


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("cache", type=Path, help="local directory for the raw public snapshots")
    parser.add_argument("--download", action="store_true", help="refresh all cached public snapshots")
    parser.add_argument("--check", action="store_true", help="verify generated files without writing")
    args = parser.parse_args()
    if args.download:
        args.cache.mkdir(parents=True, exist_ok=True)
        for name, url in SOURCES.items():
            with urlopen(url, timeout=60) as response:
                content = response.read(50_000_001)
            if len(content) > 50_000_000:
                raise ValueError(f"unexpectedly large snapshot: {name}")
            (args.cache / name).write_bytes(content)
    files = generate({k: (args.cache / k).read_bytes() for k in SOURCES})
    stale = {p.name for p in DEST.glob("*.tsv")} - files.keys()
    if stale:
        raise SystemExit(f"Review obsolete groups: {sorted(stale)}")
    for name, content in sorted(files.items()):
        path = DEST / name
        if args.check:
            if path.read_text(encoding="utf-8") != content:
                raise SystemExit(f"out of date: {name}")
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(content.encode("utf-8"))


if __name__ == "__main__":
    main()
