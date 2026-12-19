#!/usr/bin/env python3
"""Prepare C12 speech benchmark data: pinned models + first AISHELL-1 test clips.

Only used by .github/workflows/benchmark.yml. Model URLs and hashes are copied
from SpeechModelCatalog; clips come from the public Hugging Face dataset viewer
rows API for Serenalay/AISHELL-1 (test split, first 12 rows).
"""
import hashlib
import json
import pathlib
import urllib.parse
import urllib.request

ROOT = pathlib.Path("benchmark-data/speech-eval")
FILES = {
    "paraformer-zh-en-int8/encoder.int8.onnx": (
        "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-paraformer-bilingual-zh-en/resolve/8e40c43232a1c5c66c82111efc5820d3accca11b/encoder.int8.onnx",
        "81a70226a8934e6ed92aa1d4fc486b428b5398e2f2619ed4897b7294cab90e9a",
    ),
    "paraformer-zh-en-int8/decoder.int8.onnx": (
        "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-paraformer-bilingual-zh-en/resolve/8e40c43232a1c5c66c82111efc5820d3accca11b/decoder.int8.onnx",
        "f3cca9f77bb9d93c8fcbfb63ae617b6b1ee96818df3aa3b151c40658fe38594f",
    ),
    "paraformer-zh-en-int8/tokens.txt": (
        "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-paraformer-bilingual-zh-en/resolve/8e40c43232a1c5c66c82111efc5820d3accca11b/tokens.txt",
        "59aba8873a2ed1e122c25fee421e25f283b63290efbde85c1f01a853d83cb6e6",
    ),
    "sensevoice-multilingual-int8/model.int8.onnx": (
        "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07/model.int8.onnx",
        "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51",
    ),
    "sensevoice-multilingual-int8/tokens.txt": (
        "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07/tokens.txt",
        "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc",
    ),
}


def download(url: str, target: pathlib.Path, sha256: str | None = None) -> None:
    target.parent.mkdir(parents=True, exist_ok=True)
    print(f"download {url} -> {target}", flush=True)
    request = urllib.request.Request(url, headers={"User-Agent": "DustOra-benchmark/1.0"})
    digest = hashlib.sha256()
    with urllib.request.urlopen(request, timeout=300) as response, target.open("wb") as out:
        while True:
            chunk = response.read(1024 * 1024)
            if not chunk:
                break
            digest.update(chunk)
            out.write(chunk)
    if sha256 and digest.hexdigest() != sha256:
        raise SystemExit(f"sha256 mismatch for {target}: {digest.hexdigest()} != {sha256}")


def audio_url(row: dict) -> str:
    audio = row["audio"]
    if isinstance(audio, list):
        audio = audio[0]
    if isinstance(audio, dict):
        return audio["src"]
    raise SystemExit(f"unexpected audio field: {audio!r}")


def main() -> None:
    for relative, (url, sha256) in FILES.items():
        download(url, ROOT / relative, sha256)

    query = urllib.parse.urlencode(
        {
            "dataset": "Serenalay/AISHELL-1",
            "config": "default",
            "split": "test",
            "offset": 0,
            "length": 12,
        }
    )
    rows_url = f"https://datasets-server.huggingface.co/rows?{query}"
    request = urllib.request.Request(rows_url, headers={"User-Agent": "DustOra-benchmark/1.0"})
    with urllib.request.urlopen(request, timeout=120) as response:
        payload = json.load(response)
    rows = payload["rows"]
    if len(rows) < 8:
        raise SystemExit(f"AISHELL-1 rows too few: {len(rows)}")

    manifest = []
    for index, entry in enumerate(rows):
        row = entry["row"]
        name = f"clip-{index:02d}.wav"
        download(audio_url(row), ROOT / name)
        head = (ROOT / name).read_bytes()[:12]
        if head[:4] != b"RIFF" or head[8:12] != b"WAVE":
            raise SystemExit(f"not a WAV file: {name} head={head!r}")
        manifest.append({"file": name, "reference": row["text"].replace(" ", "")})
    (ROOT / "benchmark.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(manifest, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
