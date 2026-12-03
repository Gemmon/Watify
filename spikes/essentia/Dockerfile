# syntax=docker/dockerfile:1
# Throwaway image for spike #3, assumption 1 (docs/spikes/001-free-tier.md). Delete after the write-up.
# Built by .github/workflows/spike-essentia.yml; not used by the worker image.
FROM python:3.14-slim

# _essentia.so links libatomic.so.1, which the wheel does not bundle and python:3.14-slim lacks
# (found by reading the wheel's ELF DT_NEEDED and the image's layers; the workflow also shows the import failing without it).
RUN apt-get update \
 && apt-get install -y --no-install-recommends libatomic1 \
 && rm -rf /var/lib/apt/lists/*

# Only release with CPython 3.14 wheels; Linux x86_64 only (manylinux_2_17), 278 MiB wheel, about 670 MiB installed.
RUN pip install --no-cache-dir --root-user-action=ignore essentia-tensorflow==2.1b6.dev1438

# Models pinned by SHA-256 (hashed 2026-12-03 from essentia.upf.edu; files dated 2023-05-16). Weights: CC BY-NC-SA 4.0 (D-005).
ADD --checksum=sha256:3ed9af50d5367c0b9c795b294b00e7599e4943244f4cbd376869f3bfc87721b1 \
    https://essentia.upf.edu/models/feature-extractors/discogs-effnet/discogs-effnet-bs64-1.pb /models/
ADD --checksum=sha256:3885ba078a35249af94b8e5e4247689afac40deca4401a4bc888daf5a579c01c \
    https://essentia.upf.edu/models/classification-heads/genre_discogs400/genre_discogs400-discogs-effnet-1.pb /models/
ADD --checksum=sha256:2d367319d9b782ffa10f69abf0e805b3ac4e10899025e5bdbaceda3919b243e0 \
    https://essentia.upf.edu/models/classification-heads/genre_discogs400/genre_discogs400-discogs-effnet-1.json /models/
ADD --checksum=sha256:0086829d55c252262f2f768ce5c94512bf1ed759cdeb01a863766ed071478798 \
    https://essentia.upf.edu/models/tempo/tempocnn/deepsquare-k16-3.pb /models/

COPY analyze.py /spike/analyze.py
ENV TF_CPP_MIN_LOG_LEVEL=2 PYTHONUNBUFFERED=1
