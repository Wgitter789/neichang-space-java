"""Install the pinned local Chinese embedding model with SHA-256 verification."""
import hashlib
import os
from pathlib import Path
from tempfile import NamedTemporaryFile
import urllib.request

FILES = {
    "tokenizer.json": "48cea5d44424912a6fd1ea647bf4fe50b55ab8b1e5879c3275f80e339e8fae26",
    "onnx/model_quantized.onnx": "15b717c382bcb518ba457b93ea6850ede7f4f1cd8937454aa06972366cd19bcc",
}


def install():
    directory = Path(os.getenv("LIBFLOW_BGE_DIR", Path(__file__).resolve().parent.parent / ".local" / "bge"))
    directory.mkdir(parents=True, exist_ok=True)
    for name, expected in FILES.items():
        path = directory / Path(name).name
        if path.is_file() and hashlib.sha256(path.read_bytes()).hexdigest() == expected:
            continue
        url = "https://huggingface.co/Xenova/bge-small-zh-v1.5/resolve/main/" + name
        with urllib.request.urlopen(url, timeout=120) as response:
            data = response.read()
        if hashlib.sha256(data).hexdigest() != expected:
            raise ValueError(f"Model checksum mismatch: {name}")
        with NamedTemporaryFile(dir=directory, delete=False) as tmp:
            tmp.write(data)
        Path(tmp.name).replace(path)


if __name__ == "__main__":
    install()
