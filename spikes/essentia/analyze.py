"""Throwaway: spike #3, assumption 1 (docs/spikes/001-free-tier.md). Delete after the write-up.

    python analyze.py synth OUT.wav      write a 4-minute 44.1 kHz stereo test track (124 BPM)
    python analyze.py measure TRACK      load the models, analyse TRACK, print one JSON line

`measure` runs what EssentiaAnalyzer will run (plan.md section 5) and reports CPU time
(user + system, all threads) and wall time per stage, plus peak memory of the process and
of the container's cgroup.
"""

import json
import sys
import time
import wave
from pathlib import Path

import numpy as np

MODELS = Path("/models")


def synth(out: str, seconds: int = 240, sr: int = 44100, bpm: int = 124) -> None:
    rng = np.random.default_rng(3)
    n = seconds * sr
    t = np.arange(n) / sr
    x = 0.05 * sum(np.sin(2 * np.pi * f * t) for f in (220.0, 277.18, 329.63))
    beat = round(60 / bpm * sr)
    kt = np.arange(int(0.12 * sr)) / sr
    kick = np.sin(2 * np.pi * (60 + 80 * np.exp(-kt * 30)) * kt) * np.exp(-kt * 25)
    ht = np.arange(int(0.03 * sr)) / sr
    hat = 0.3 * rng.standard_normal(ht.size) * np.exp(-ht * 150)
    for s in range(0, n - kick.size - beat, beat):
        x[s : s + kick.size] += kick
        h = s + beat // 2
        x[h : h + hat.size] += hat
    x += 0.01 * rng.standard_normal(n)
    pcm = (np.clip(x / np.abs(x).max() * 0.9, -1, 1) * 32767).astype("<i2")
    with wave.open(out, "wb") as w:
        w.setnchannels(2)
        w.setsampwidth(2)
        w.setframerate(sr)
        w.writeframes(np.column_stack([pcm, pcm]).tobytes())
    print(f"wrote {out}: {seconds} s, {sr} Hz stereo, {bpm} BPM")


def measure(track: str) -> None:
    import resource  # Linux only; synth also runs on Windows

    stages: dict[str, dict[str, float]] = {}
    result: dict[str, object] = {}

    def stage(name, fn):
        c0, w0 = time.process_time(), time.perf_counter()
        out = fn()
        stages[name] = {
            "cpu_s": round(time.process_time() - c0, 2),
            "wall_s": round(time.perf_counter() - w0, 2),
            "maxrss_mib": round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024),
        }
        return out

    es = stage("import", lambda: __import__("essentia.standard", fromlist=["standard"]))

    audio44 = stage("decode_44k", lambda: es.MonoLoader(filename=track, sampleRate=44100)())
    result["duration_s"] = round(audio44.size / 44100, 1)
    bpm, _, conf, _, _ = stage("rhythm_extractor_2013", lambda: es.RhythmExtractor2013(method="multifeature")(audio44))
    key, scale, _ = stage("key_extractor", lambda: es.KeyExtractor()(audio44))
    result |= {"bpm_rhythm2013": round(float(bpm), 1), "bpm_conf": round(float(conf), 2), "key": f"{key} {scale}"}
    audio44 = None  # free before the next decode

    audio16 = stage("decode_16k", lambda: es.MonoLoader(filename=track, sampleRate=16000, resampleQuality=4)())
    effnet = stage(
        "load_discogs_effnet",
        lambda: es.TensorflowPredictEffnetDiscogs(
            graphFilename=str(MODELS / "discogs-effnet-bs64-1.pb"), output="PartitionedCall:1"
        ),
    )
    emb = stage("run_discogs_effnet", lambda: effnet(audio16))
    head = stage(
        "load_genre_discogs400",
        lambda: es.TensorflowPredict2D(
            graphFilename=str(MODELS / "genre_discogs400-discogs-effnet-1.pb"),
            input="serving_default_model_Placeholder",
            output="PartitionedCall:0",
        ),
    )
    preds = stage("run_genre_discogs400", lambda: head(emb))
    classes = json.loads((MODELS / "genre_discogs400-discogs-effnet-1.json").read_text())["classes"]
    mean = np.asarray(preds).mean(axis=0)
    result |= {
        "embedding_shape": list(np.asarray(emb).shape),
        "top3_styles": [(classes[i], round(float(mean[i]), 3)) for i in np.argsort(mean)[::-1][:3]],
    }
    audio16 = None

    audio11 = stage("decode_11k", lambda: es.MonoLoader(filename=track, sampleRate=11025, resampleQuality=4)())
    tempocnn = stage("load_tempocnn", lambda: es.TempoCNN(graphFilename=str(MODELS / "deepsquare-k16-3.pb")))
    global_bpm, _, _ = stage("run_tempocnn", lambda: tempocnn(audio11))
    result["bpm_tempocnn"] = round(float(global_bpm), 1)

    ru = resource.getrusage(resource.RUSAGE_SELF)
    result["total_cpu_s"] = round(ru.ru_utime + ru.ru_stime, 2)
    result["peak_rss_mib"] = round(ru.ru_maxrss / 1024)
    peak = Path("/sys/fs/cgroup/memory.peak")
    result["cgroup_memory_peak_mib"] = round(int(peak.read_text()) / 2**20) if peak.exists() else None
    result["stages"] = stages
    print(json.dumps(result))


if __name__ == "__main__":
    {"synth": synth, "measure": measure}[sys.argv[1]](sys.argv[2])
