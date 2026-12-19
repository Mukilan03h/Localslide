"""Downloadable models. Every entry is pinned to one revision so results don't change later."""
import shutil
from . import MODELS

CB = ["ve.safetensors", "conds.pt", "*.json", "merges.txt", "s3gen_meanflow.safetensors"]
CATALOG = {
 "turbo": dict(kind="voice", label="Chatterbox Turbo (standard)", repo="ResembleAI/chatterbox-turbo",
    rev="749d1c1a46eb10492095d68fbcf55691ccf137cd", files=CB + ["t3_turbo_v1.safetensors"], licence="MIT"),
 "nano": dict(kind="voice", label="Chatterbox Nano (for slow or low-memory computers)", repo="ResembleAI/chatterbox-nano",
    rev="71ccd1d0081b430592cea481f4307e764e07bc64", files=CB + ["t3_nano_v1.safetensors"], licence="MIT"),
 "gemma": dict(kind="writer", label="Gemma 4 E2B (recommended: phone-class, most accurate)", repo="unsloth/gemma-4-E2B-it-GGUF",
    rev="0314792d7f1f7e229411f620751375812bb9faf2", files=["gemma-4-E2B-it-Q4_K_M.gguf"], licence="Apache-2.0"),
 "qwen": dict(kind="writer", label="Qwen3.5 2B (lighter, less accurate)", repo="unsloth/Qwen3.5-2B-GGUF",
    rev="f6d5376be1edb4d416d56da11e5397a961aca8ae", files=["Qwen3.5-2B-Q4_K_M.gguf"], licence="Apache-2.0"),
 "checker": dict(kind="required", label="Voice match checker", repo="csukuangfj/speaker-embedding-models", rev="7829dca2f727a909e19d85983779c16db91a8f98",
    files=["nemo_en_titanet_large.onnx"], licence="see model card"),
 "cleaner": dict(kind="required", label="Noise remover (DPDFNet-2, 48 kHz full band)", repo="Ceva-IP/DPDFNet", rev="dd6818d00f50c836fed43a6243ebe49116de5964",
    files=["onnx/dpdfnet2_48khz_hr.onnx"], licence="Apache-2.0"),
 "listener": dict(kind="required", label="Speech to text (Whisper base English)", repo="Systran/faster-whisper-base.en", rev="3d3d5dee26484f91867d81cb899cfcf72b96be6c",
    files=["*"], licence="MIT"),
}

def path(key): return MODELS / key
def installed(key): return (path(key) / ".complete").exists()
def names(kind): return [(v["label"], k) for k, v in CATALOG.items() if v["kind"] == kind]
def ready(kind): return [(v["label"], k) for k, v in CATALOG.items() if v["kind"] == kind and installed(k)]

def size_gb(key):
    """Download size, read live; None when offline."""
    import fnmatch
    from huggingface_hub import HfApi
    c = CATALOG[key]
    try:
        info = HfApi().model_info(c["repo"], revision=c["rev"], files_metadata=True, timeout=10)
        return sum(f.size or 0 for f in info.siblings if any(fnmatch.fnmatch(f.rfilename, p) for p in c["files"])) / 1e9
    except Exception:
        return None

def download(key):
    from huggingface_hub import snapshot_download
    c = CATALOG[key]
    need = size_gb(key)
    free = shutil.disk_usage(MODELS).free / 1e9
    if need and free < need + 1:
        raise RuntimeError(f"{c['label']} needs {need:.1f} GB but only {free:.1f} GB is free on this disk.")
    snapshot_download(c["repo"], revision=c["rev"], allow_patterns=c["files"], local_dir=path(key))
    (path(key) / ".complete").write_text(c["rev"] or "latest")

def remove(key): shutil.rmtree(path(key), ignore_errors=True)

def need(key):
    if not installed(key):
        raise RuntimeError(f"Download \"{CATALOG[key]['label']}\" on the Models tab first.")
    return path(key)
