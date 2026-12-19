#!/usr/bin/env python3
"""VoxLock 目标说话人隔离原型（电脑端验证用，不进安装包）。

对应 docs/voxlock-speaker-isolation.md 的定版路线：offline 无参考样本，
自动选前 15 秒最响的 3 秒当目标说话人（拿手机、离手机最近、声音最大的人），
从头隔离。online 无样本首 3 秒原样透传会泄漏，故不用。

用法：
  pip install sherpa-onnx   # 需 >= 2.0.1，1.13.x 没有 VoxLock
  # 模型（约 74 MiB）：上游单文件或 sherpa-onnx 官方包二选一
  #   https://github.com/arbazsiddiqui/voxlock/releases/tag/sherpa-onnx-models-v2
  #     voxlock_enroll.onnx / voxlock_chunk_int8.onnx
  #   https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models/sherpa-onnx-voxlock-int8.tar.bz2
  #     enroll.onnx / chunk_int8.onnx（含中英测试 wav）
  python3 tools/voxlock_prototype.py --enroll enroll.onnx --chunk chunk_int8.onnx \
      --input mixed.wav --output isolated.wav
  python3 tools/voxlock_prototype.py --self-test   # 只测纯逻辑，不需要模型

输入 wav 要求 16 kHz 单声道 16 位 PCM（和听写链路一致）；不足 3 秒时
官方 offline 原样返回，本脚本会明确警告，不假装隔离过。
"""

import argparse
import math
import struct
import sys
import time
import wave

SAMPLE_RATE = 16000
REFERENCE_SECONDS = 3
REFERENCE_SEARCH_SECONDS = 15


def loudest_window_start(samples, sample_rate=SAMPLE_RATE,
                         window_seconds=REFERENCE_SECONDS,
                         search_seconds=REFERENCE_SEARCH_SECONDS):
    """前 search_seconds 内能量最大的 window_seconds 窗口起点（样本下标）。

    镜像官方 offline 无样本的参考选取口径，只用于诊断打印：
    看自动选中的 3 秒落在哪，判断选中的是不是拿手机的人。
    音频不足一个窗口时返回 None。
    """
    window = int(window_seconds * sample_rate)
    if len(samples) < window:
        return None
    limit = min(len(samples), int(search_seconds * sample_rate))
    # 逐秒粗扫再细化到 0.1 秒，避免对长音频做全量滑窗。
    def energy(start):
        return sum(s * s for s in samples[start:start + window])
    best_start, best_energy = 0, -1.0
    step = sample_rate // 10
    start = 0
    while start + window <= limit:
        e = energy(start)
        if e > best_energy:
            best_start, best_energy = start, e
        start += step
    return best_start


def read_wav(path):
    with wave.open(path, "rb") as w:
        if w.getframerate() != SAMPLE_RATE or w.getnchannels() != 1 or w.getsampwidth() != 2:
            raise ValueError(
                f"{path}: 需要 16 kHz 单声道 16 位 PCM，实际 "
                f"{w.getframerate()} Hz / {w.getnchannels()} 声道 / {w.getsampwidth() * 8} 位")
        frames = w.readframes(w.getnframes())
    ints = struct.unpack(f"<{len(frames) // 2}h", frames)
    return [i / 32768.0 for i in ints]


def write_wav(path, samples):
    ints = [max(-32768, min(32767, int(round(s * 32767)))) for s in samples]
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SAMPLE_RATE)
        w.writeframes(struct.pack(f"<{len(ints)}h", *ints))


def isolate(enroll_model, chunk_model, samples, voice_sample=""):
    """跑一次 offline VoxLock；返回 (隔离后样本, 耗时秒)。失败抛异常，调用方回退原音频。"""
    try:
        import sherpa_onnx
    except ImportError as e:
        raise RuntimeError("没装 sherpa-onnx：pip install sherpa-onnx（需 >= 2.0.1）") from e
    if not hasattr(sherpa_onnx, "OfflineSpeechDenoiserVoxLockModelConfig"):
        raise RuntimeError("当前 sherpa-onnx 太旧，没有 VoxLock（2.0.1 起才有），请升级")
    config = sherpa_onnx.OfflineSpeechDenoiserConfig(
        model=sherpa_onnx.OfflineSpeechDenoiserModelConfig(
            voxlock=sherpa_onnx.OfflineSpeechDenoiserVoxLockModelConfig(
                enroll_model=enroll_model,
                chunk_model=chunk_model,
                voice_sample=voice_sample,
            ),
            num_threads=1,
            debug=False,
            provider="cpu",
        )
    )
    if hasattr(config, "validate") and not config.validate():
        raise RuntimeError(f"配置校验不过：{config}")
    denoiser = sherpa_onnx.OfflineSpeechDenoiser(config)
    started = time.perf_counter()
    denoised = denoiser.run(samples, SAMPLE_RATE)
    elapsed = time.perf_counter() - started
    return list(denoised.samples), elapsed


def self_test():
    # 静音 + 第 5 秒起 3 秒大声 + 其余小声：最响窗口应落在 5 秒附近。
    samples = [0.01] * (SAMPLE_RATE * 20)
    for i in range(SAMPLE_RATE * 5, SAMPLE_RATE * 8):
        samples[i] = 0.5 * math.sin(i / 10.0)
    start = loudest_window_start(samples)
    assert start is not None and abs(start - SAMPLE_RATE * 5) <= SAMPLE_RATE // 10, start
    # 不足 3 秒：没有参考窗口。
    assert loudest_window_start([0.1] * SAMPLE_RATE) is None
    # 搜索范围只到前 15 秒：第 16 秒的大声不能被选中。
    late = [0.01] * (SAMPLE_RATE * 20)
    for i in range(SAMPLE_RATE * 16, SAMPLE_RATE * 19):
        late[i] = 0.9
    start = loudest_window_start(late)
    assert start is not None and start + SAMPLE_RATE * 3 <= SAMPLE_RATE * 15, start
    print("self-test OK")


def main(argv=None):
    parser = argparse.ArgumentParser(description="VoxLock offline 目标说话人隔离原型")
    parser.add_argument("--enroll", help="enroll 模型路径（enroll.onnx / voxlock_enroll.onnx）")
    parser.add_argument("--chunk", help="chunk 模型路径（chunk_int8.onnx / voxlock_chunk_int8.onnx）")
    parser.add_argument("--input", help="输入 wav（16 kHz 单声道 16 位）")
    parser.add_argument("--output", help="输出 wav")
    parser.add_argument("--voice-sample", default="",
                        help="可选参考声 wav（至少 3 秒）；默认不用，自动选最响 3 秒")
    parser.add_argument("--self-test", action="store_true", help="只测纯逻辑")
    args = parser.parse_args(argv)

    if args.self_test:
        self_test()
        return 0
    if not (args.enroll and args.chunk and args.input and args.output):
        parser.error("--enroll/--chunk/--input/--output 都要给（或用 --self-test）")

    samples = read_wav(args.input)
    seconds = len(samples) / SAMPLE_RATE
    print(f"输入 {seconds:.2f} 秒")
    if seconds < REFERENCE_SECONDS and not args.voice_sample:
        print("警告：不足 3 秒且无参考样本，官方 offline 会原样返回，隔离不生效", file=sys.stderr)
    start = loudest_window_start(samples)
    if start is not None and not args.voice_sample:
        print(f"自动参考预计落在 {start / SAMPLE_RATE:.1f}–{start / SAMPLE_RATE + 3:.1f} 秒"
              "（前 15 秒最响 3 秒）；听一下这段是不是拿手机的人")
    isolated, elapsed = isolate(args.enroll, args.chunk, samples, args.voice_sample)
    write_wav(args.output, isolated)
    print(f"隔离耗时 {elapsed:.2f} 秒，RTF {elapsed / max(seconds, 0.01):.2f}，已写 {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
