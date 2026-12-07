"""The Essentia model files, pinned by SHA-256, and their download (D-005, D-045).

    python -m watify.analysis.models DIR            download what is missing or wrong, verify
    python -m watify.analysis.models --check DIR    verify only; exit 1 on any problem

The worker image runs it at build time into `/models` (`Dockerfile.worker`, which runs this
file on its own before the package is installed, so it imports only the standard library
and httpx2); CI's backend job runs it into a cached directory. Hashes were taken on
2026-12-03 from essentia.upf.edu (files dated 2023-05-16, docs/spikes/001-free-tier.md).
The weights are CC BY-NC-SA 4.0: non-commercial use only (D-005).
"""

import hashlib
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Final

import httpx2 as httpx

MODELS_URL: Final = "https://essentia.upf.edu/models/"
DOWNLOAD_TIMEOUT_SECONDS: Final = 120.0


@dataclass(frozen=True)
class ModelFile:
    path: str  # under MODELS_URL
    sha256: str
    size: int

    @property
    def name(self) -> str:
        return self.path.rsplit("/", 1)[-1]


DISCOGS_EFFNET: Final = ModelFile(
    "feature-extractors/discogs-effnet/discogs-effnet-bs64-1.pb",
    "3ed9af50d5367c0b9c795b294b00e7599e4943244f4cbd376869f3bfc87721b1",
    18_366_619,
)
GENRE_DISCOGS400: Final = ModelFile(
    "classification-heads/genre_discogs400/genre_discogs400-discogs-effnet-1.pb",
    "3885ba078a35249af94b8e5e4247689afac40deca4401a4bc888daf5a579c01c",
    2_057_977,
)
GENRE_DISCOGS400_LABELS: Final = ModelFile(
    "classification-heads/genre_discogs400/genre_discogs400-discogs-effnet-1.json",
    "2d367319d9b782ffa10f69abf0e805b3ac4e10899025e5bdbaceda3919b243e0",
    14_951,
)
TEMPOCNN: Final = ModelFile(
    "tempo/tempocnn/deepsquare-k16-3.pb",
    "0086829d55c252262f2f768ce5c94512bf1ed759cdeb01a863766ed071478798",
    4_833_690,
)
MODEL_FILES: Final = (DISCOGS_EFFNET, GENRE_DISCOGS400, GENRE_DISCOGS400_LABELS, TEMPOCNN)


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as file:
        while chunk := file.read(1 << 20):
            digest.update(chunk)
    return digest.hexdigest()


def problems(directory: Path) -> list[str]:
    """What is missing or does not match its pinned hash in `directory`; [] when all good."""
    found: list[str] = []
    for model in MODEL_FILES:
        path = directory / model.name
        if not path.is_file():
            found.append(f"{model.name}: missing")
        elif path.stat().st_size != model.size or sha256_of(path) != model.sha256:
            found.append(f"{model.name}: does not match its pinned SHA-256")
    return found


def download(model: ModelFile, directory: Path) -> Path:
    """Download one file through a temporary name; refuse it unless the hash matches."""
    target = directory / model.name
    partial = directory / f".{model.name}.part"
    digest = hashlib.sha256()
    with (
        httpx.stream(
            "GET",
            MODELS_URL + model.path,
            follow_redirects=True,
            timeout=DOWNLOAD_TIMEOUT_SECONDS,
        ) as response,
        partial.open("wb") as out,
    ):
        response.raise_for_status()
        for chunk in response.iter_bytes():
            digest.update(chunk)
            out.write(chunk)
    if digest.hexdigest() != model.sha256:
        partial.unlink()
        raise RuntimeError(f"{model.name}: SHA-256 {digest.hexdigest()} is not the pinned one")
    partial.replace(target)
    return target


def fetch(directory: Path) -> list[str]:
    """Make `directory` hold every model file; returns the names it downloaded."""
    directory.mkdir(parents=True, exist_ok=True)
    fetched: list[str] = []
    for model in MODEL_FILES:
        path = directory / model.name
        if path.is_file() and sha256_of(path) == model.sha256:
            continue
        download(model, directory)
        fetched.append(model.name)
    return fetched


def main(argv: list[str]) -> int:
    check = "--check" in argv
    paths = [arg for arg in argv if arg != "--check"]
    if len(paths) != 1:
        print(__doc__, file=sys.stderr)
        return 2
    directory = Path(paths[0])
    if not check:
        for name in fetch(directory):
            print(f"downloaded {name}")
    found = problems(directory)
    for problem in found:
        print(problem, file=sys.stderr)
    if not found:
        print(f"{len(MODEL_FILES)} model files verified in {directory}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
