"""The transcoder and the stream endpoint against Postgres, S3 and ffmpeg (#10).

A music-like fixture WAV goes through upload, `complete` and the real processor: the stream is
AAC-LC near 160 kbps, 48 kHz stereo at -14 ± 1 LUFS, the peaks JSON has 1,000 values,
the cover becomes WebP 512 and 256, and `GET /tracks/{id}/stream` hands out a presigned
URL that answers Range requests, to the owner and, once published and public, to anyone.
Also: rejections by ffprobe, the requeue of stuck uploads and the deletion of originals.
"""

import asyncio
import io
import json
import shutil
import subprocess
from collections.abc import Coroutine, Iterator
from pathlib import Path
from typing import Any
from uuid import UUID

import httpx2 as httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from PIL import Image
from sqlalchemy import Engine, text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from tests.conftest import BACKEND_OPTIONS, bearer, create_user, make_client, make_settings
from tests.conftest import s3_settings as s3
from tests.database import needs_database
from tests.fixtures.generate import MP3_COPY, generate
from watify.analysis.registry import make_analyzer
from watify.api import create_app
from watify.domain.tracks import AnalysisStatus, TrackStatus
from watify.settings import Settings
from watify.storage import Storage, cover_key, cover_upload_key, original_key, track_prefix
from watify.tracks import transcode
from watify.tracks.analyze import OriginalAnalyser, analyze_track
from watify.tracks.jobs import delete_expired_originals, requeue_uploaded
from watify.tracks.processing import make_processor, process_track

pytestmark = [
    needs_database,
    pytest.mark.skipif(
        shutil.which("ffmpeg") is None or shutil.which("ffprobe") is None,
        reason="needs ffmpeg and ffprobe on PATH",
    ),
]

PROBLEMS = "https://watify.app/problems/"
# Passes the upload's signature check, but ffmpeg finds no audio in it.
NOT_REALLY_MP3 = b"ID3\x04\x00\x00\x00\x00\x00\x00" + b"\xff\xfb\x90\x64" + bytes(2000)


def run[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return asyncio.run(coroutine, **BACKEND_OPTIONS)


@pytest.fixture(scope="module")
def fixtures(tmp_path_factory: pytest.TempPathFactory) -> dict[str, Path]:
    return generate(tmp_path_factory.mktemp("audio"))


@pytest.fixture
def settings(migrated_database_url: str) -> Settings:
    return make_settings(database_url=migrated_database_url, **s3())


@pytest.fixture
def app(settings: Settings) -> FastAPI:
    app = create_app(settings)
    storage: Storage = app.state.storage
    storage.ensure_bucket()
    return app


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with make_client(app) as test_client:
        yield test_client


def report(request: pytest.FixtureRequest, line: str) -> None:
    """Print a measurement in the test log, past pytest's output capture."""
    reporter = request.config.pluginmanager.get_plugin("terminalreporter")
    if reporter is not None:
        reporter.write_line(line)


def png(width: int = 800, height: int = 600) -> bytes:
    buffer = io.BytesIO()
    Image.new("RGB", (width, height), (200, 40, 90)).save(buffer, "PNG")
    return buffer.getvalue()


def upload(
    client: TestClient,
    headers: dict[str, str],
    content: bytes,
    content_type: str,
    cover: bytes | None = None,
) -> str:
    body: dict[str, Any] = {"title": "Clicks", "content_type": content_type}
    if cover is not None:
        body["cover_content_type"] = "image/png"
    response = client.post("/tracks", json=body, headers=headers)
    assert response.status_code == 201, response.text
    draft = response.json()
    target = draft["upload"]
    assert httpx.put(target["url"], content=content, headers=target["headers"]).status_code == 200
    if cover is not None:
        target = draft["cover_upload"]
        put = httpx.put(target["url"], content=cover, headers=target["headers"])
        assert put.status_code == 200
    track_id: str = draft["track"]["id"]
    completed = client.post(f"/tracks/{track_id}/complete", headers=headers)
    assert completed.status_code == 200, completed.text
    return track_id


async def process(settings: Settings, storage: Storage, track_id: str) -> TrackStatus | None:
    engine = create_async_engine(settings.database_url.get_secret_value())
    try:
        sessions = async_sessionmaker[AsyncSession](engine, expire_on_commit=False)
        return await process_track(
            sessions, storage, make_processor(settings, storage), UUID(track_id), last_attempt=False
        )
    finally:
        await engine.dispose()


async def analyse(settings: Settings, storage: Storage, track_id: str) -> AnalysisStatus | None:
    engine = create_async_engine(settings.database_url.get_secret_value())
    try:
        sessions = async_sessionmaker[AsyncSession](engine, expire_on_commit=False)
        return await analyze_track(
            sessions,
            OriginalAnalyser(storage, make_analyzer(settings)),
            UUID(track_id),
            model_version=settings.active_analyzer_version,
            last_attempt=False,
        )
    finally:
        await engine.dispose()


def file_rows(db: Engine, track_id: str) -> dict[tuple[str, str | None], Any]:
    with db.connect() as connection:
        rows = connection.execute(
            text(
                "SELECT kind, variant, storage_key, size_bytes, sha256, delete_after, bit_rate "
                "FROM track_files WHERE track_id = :id"
            ),
            {"id": track_id},
        ).all()
    return {(row.kind, row.variant): row for row in rows}


def test_a_wav_becomes_a_normalised_aac_stream_with_peaks_and_covers(
    app: FastAPI,
    client: TestClient,
    db: Engine,
    settings: Settings,
    fixtures: dict[str, Path],
    tmp_path: Path,
    request: pytest.FixtureRequest,
) -> None:
    storage: Storage = app.state.storage
    owner_id = create_user(db)
    owner = bearer(app, owner_id)
    other = bearer(app, create_user(db))
    wav = fixtures["music_120bpm.wav"].read_bytes()
    track_id = upload(client, owner, wav, "audio/wav", cover=png())

    # Before processing there is nothing to play.
    early = client.get(f"/tracks/{track_id}/stream", headers=owner)
    assert early.status_code == 409
    assert early.json()["type"] == PROBLEMS + "stream-not-ready"

    assert run(process(settings, storage, track_id)) is TrackStatus.READY
    rows = file_rows(db, track_id)
    assert set(rows) == {
        ("original", None),
        ("stream", None),
        ("peaks", None),
        ("cover", "512"),
        ("cover", "256"),
    }
    # The analysis job still needs the original: its clock starts when the analysis ends.
    assert rows[("original", None)].delete_after is None
    assert rows[("stream", None)].bit_rate == 160_000
    assert storage.head(cover_upload_key(track_id)) is None
    with db.connect() as connection:
        duration_ms = connection.execute(
            text("SELECT duration_ms FROM tracks WHERE id = :id"), {"id": track_id}
        ).scalar_one()
    assert abs(duration_ms - 30_000) <= 100

    # Ready before any analysis (D-051): the owner can play it already.
    assert client.get(f"/tracks/{track_id}", headers=owner).json()["analysis_status"] == "pending"
    assert client.get(f"/tracks/{track_id}/stream", headers=owner).status_code == 200

    # The analysis job runs the active analyzer (Essentia, #11) on the original: one row
    # naming it, the original's loudness from pass 1, and a 1280-d embedding.
    assert run(analyse(settings, storage, track_id)) is AnalysisStatus.DONE
    assert file_rows(db, track_id)[("original", None)].delete_after is not None
    with db.connect() as connection:
        analysis = connection.execute(
            text(
                "SELECT analyzer, model_id, model_version, bpm, octave_flag, loudness_lufs, "
                "top_genre, jsonb_array_length(genres) AS styles, analysis_ms, "
                "(SELECT vector_dims(embedding) FROM track_embeddings_discogs_effnet e "
                "WHERE e.track_id = a.track_id) AS dims FROM track_analysis a "
                "WHERE track_id = :id"
            ),
            {"id": track_id},
        ).one()
    report(request, f"analysis: {tuple(analysis)}")
    assert (analysis.analyzer, analysis.model_id, analysis.model_version) == (
        "essentia",
        "discogs-effnet-bs64-1",
        settings.active_analyzer_version,
    )
    assert analysis.bpm is not None and analysis.top_genre is not None
    assert analysis.styles == 3 and analysis.dims == 1280 and analysis.analysis_ms > 0
    assert analysis.loudness_lufs is not None and -40 < analysis.loudness_lufs < 0

    # The stream, as the owner gets it: JSON with a presigned URL that answers Range.
    answer = client.get(f"/tracks/{track_id}/stream", headers=owner)
    assert answer.status_code == 200, answer.text
    stream = answer.json()
    assert set(stream) == {"url", "expires_at"}
    whole = httpx.get(stream["url"])
    assert whole.status_code == 200
    assert len(whole.content) == rows[("stream", None)].size_bytes
    part = httpx.get(stream["url"], headers={"Range": "bytes=100-299"})
    assert part.status_code == 206
    assert part.content == whole.content[100:300]
    assert part.headers["content-range"].startswith("bytes 100-299/")

    path = tmp_path / "stream.m4a"
    path.write_bytes(whole.content)
    probed = transcode.probe(path)
    loudness = transcode.measure(path).loudness
    report(
        request,
        f"stream: codec={probed.codec} profile={probed.profile} rate={probed.sample_rate} "
        f"channels={probed.channels} bit_rate={probed.bit_rate} "
        f"integrated={loudness.integrated:.2f} LUFS true_peak={loudness.true_peak:.2f} dBTP",
    )
    assert probed.codec == "aac" and probed.profile == "LC"
    assert probed.sample_rate == 48000 and probed.channels == 2
    assert probed.bit_rate is not None and 140_000 <= probed.bit_rate <= 180_000
    assert abs(loudness.integrated - transcode.TARGET_LUFS) <= 1.0
    # faststart: the moov box comes before the media data.
    assert whole.content.find(b"moov") < whole.content.find(b"mdat")

    track = client.get(f"/tracks/{track_id}", headers=owner).json()
    peaks: list[float] = httpx.get(track["media"]["peaks_url"]).json()
    assert len(peaks) == 1000
    assert all(0.0 <= value <= 1.0 for value in peaks)
    assert max(peaks) > 0.3 and max(peaks) - min(peaks) > 0.05  # it swells on every beat
    cover = httpx.get(track["media"]["cover_512_url"])
    with Image.open(io.BytesIO(cover.content)) as image:
        assert (image.format, image.size) == ("WEBP", (512, 512))
    assert storage.head(cover_key(track_id, 256)) is not None

    # Not published yet: only the owner may play it.
    assert client.get(f"/tracks/{track_id}/stream").status_code == 404
    assert client.get(f"/tracks/{track_id}/stream", headers=other).status_code == 404
    assert client.post(f"/tracks/{track_id}/publish", headers=owner).status_code == 200
    assert client.get(f"/tracks/{track_id}/stream").status_code == 200
    assert client.get(f"/tracks/{track_id}/stream", headers=other).status_code == 200
    # A private track plays for its owner only.
    with db.begin() as connection:
        connection.execute(
            text("UPDATE tracks SET visibility = 'private' WHERE id = :id"), {"id": track_id}
        )
    assert client.get(f"/tracks/{track_id}/stream").status_code == 404
    assert client.get(f"/tracks/{track_id}/stream", headers=other).status_code == 404
    assert client.get(f"/tracks/{track_id}/stream", headers=owner).status_code == 200

    # The daily sweep also deletes expired originals; the original row stays without a key.
    with db.begin() as connection:
        connection.execute(
            text(
                "UPDATE track_files SET delete_after = now() - interval '1 minute' "
                "WHERE track_id = :id AND kind = 'original'"
            ),
            {"id": track_id},
        )
    assert run(expired_originals(settings, storage)) >= 1
    assert storage.head(original_key(track_id)) is None
    original = file_rows(db, track_id)[("original", None)]
    assert original.storage_key is None
    assert run(expired_originals(settings, storage)) == 0
    storage.delete_prefix(track_prefix(track_id))


async def expired_originals(settings: Settings, storage: Storage) -> int:
    engine = create_async_engine(settings.database_url.get_secret_value())
    try:
        async with async_sessionmaker[AsyncSession](engine)() as session:
            return await delete_expired_originals(session, storage)
    finally:
        await engine.dispose()


@pytest.mark.parametrize(
    ("codec", "source_rate", "content_type", "target_rate"),
    [
        ("libmp3lame", "96k", "audio/mpeg", 128_000),
        ("libmp3lame", "128k", "audio/mpeg", 128_000),
        ("libmp3lame", "192k", "audio/mpeg", 160_000),
        ("flac", None, "audio/flac", 160_000),
    ],
)
def test_real_upload_uses_the_bitrate_for_its_source(
    codec: str,
    source_rate: str | None,
    content_type: str,
    target_rate: int,
    app: FastAPI,
    client: TestClient,
    db: Engine,
    settings: Settings,
    fixtures: dict[str, Path],
    tmp_path: Path,
) -> None:
    storage: Storage = app.state.storage
    source = tmp_path / ("source.flac" if codec == "flac" else "source.mp3")
    command = [
        transcode.tool("ffmpeg"),
        "-loglevel",
        "error",
        "-nostdin",
        "-i",
        str(fixtures["music_120bpm.wav"]),
        "-ar",
        "44100",
        "-c:a",
        codec,
    ]
    if source_rate is not None:
        command.extend(["-b:a", source_rate])
    subprocess.run([*command, str(source)], check=True)
    owner = bearer(app, create_user(db))
    track_id = upload(client, owner, source.read_bytes(), content_type)

    try:
        assert run(process(settings, storage, track_id)) is TrackStatus.READY
        stream = file_rows(db, track_id)[("stream", None)]
        assert stream.bit_rate == target_rate
        downloaded = tmp_path / "stream.m4a"
        assert storage.download_file(stream.storage_key, downloaded)
        probed = transcode.probe(downloaded)
        assert probed.codec == "aac" and probed.profile == "LC"
        assert probed.bit_rate is not None and abs(probed.bit_rate - target_rate) <= 15_000
    finally:
        storage.delete_prefix(track_prefix(track_id))


@pytest.mark.parametrize("name", ["music_120bpm.wav", "noise.wav", "sine_440hz.wav"])
@pytest.mark.parametrize("bit_rate", [128_000, 160_000])
def test_fixtures_reach_the_loudness_target(
    name: str,
    bit_rate: int,
    fixtures: dict[str, Path],
    tmp_path: Path,
    request: pytest.FixtureRequest,
) -> None:
    source = fixtures[name]
    target = tmp_path / "stream.m4a"
    measured = transcode.measure(source).loudness
    transcode.encode_stream(source, target, measured, bit_rate)
    loudness = transcode.measure(target).loudness
    probed = transcode.probe(target)
    report(
        request,
        f"{name}: input={measured.integrated:.2f} LUFS -> {loudness.integrated:.2f} LUFS, "
        f"true_peak={loudness.true_peak:.2f} dBTP, bit_rate={probed.bit_rate}",
    )
    assert abs(loudness.integrated - transcode.TARGET_LUFS) <= 1.0
    assert probed.codec == "aac" and probed.sample_rate == 48000 and probed.channels == 2


@pytest.mark.parametrize("name", ["click_120bpm.wav", MP3_COPY])
def test_spiky_tracks_stop_at_the_true_peak_ceiling(
    name: str, fixtures: dict[str, Path], tmp_path: Path, request: pytest.FixtureRequest
) -> None:
    """Clicks need far more gain than the limiter lets through: -14 is not reached (D-072)."""
    source = fixtures[name]
    target = tmp_path / "stream.m4a"
    measured = transcode.measure(source).loudness
    transcode.encode_stream(source, target, measured)
    loudness = transcode.measure(target).loudness
    report(
        request,
        f"{name}: input={measured.integrated:.2f} LUFS -> {loudness.integrated:.2f} LUFS, "
        f"true_peak={loudness.true_peak:.2f} dBTP",
    )
    assert loudness.true_peak <= -0.5
    assert measured.integrated < loudness.integrated <= transcode.TARGET_LUFS + 1.0


def test_the_mp3_fixture_is_a_reencoded_copy(fixtures: dict[str, Path]) -> None:
    probed = transcode.probe(fixtures[MP3_COPY])
    assert probed.codec == "mp3"
    assert probed.duration_ms is not None and abs(probed.duration_ms - 30_000) <= 100


@pytest.mark.parametrize(
    ("name", "reason"), [("not-audio", "not_audio"), ("long_20min.wav", "too_long")]
)
def test_ffprobe_rejects_what_cannot_be_streamed(
    name: str,
    reason: str,
    app: FastAPI,
    client: TestClient,
    db: Engine,
    settings: Settings,
    fixtures: dict[str, Path],
) -> None:
    storage: Storage = app.state.storage
    owner = bearer(app, create_user(db))
    if name == "not-audio":
        content, content_type = NOT_REALLY_MP3, "audio/mpeg"
    else:
        content, content_type = fixtures[name].read_bytes(), "audio/wav"
    track_id = upload(client, owner, content, content_type)
    assert run(process(settings, storage, track_id)) is TrackStatus.REJECTED
    with db.connect() as connection:
        status, why = connection.execute(
            text("SELECT status, status_reason FROM tracks WHERE id = :id"), {"id": track_id}
        ).one()
    assert (status, why) == ("rejected", reason)
    assert storage.head(original_key(track_id)) is None


def test_tracks_stuck_in_uploaded_get_a_new_job(
    app: FastAPI, client: TestClient, db: Engine, settings: Settings
) -> None:
    owner = bearer(app, create_user(db))
    track_id = upload(client, owner, NOT_REALLY_MP3, "audio/mpeg")
    # As if its job ran before any processor existed: succeeded, the track still uploaded.
    with db.begin() as connection:
        connection.execute(
            text(
                "UPDATE procrastinate_jobs SET status = 'succeeded' "
                "WHERE task_name = 'tracks.process_track' AND args->>'track_id' = :id"
            ),
            {"id": track_id},
        )
        connection.execute(
            text("UPDATE tracks SET updated_at = now() - interval '1 hour' WHERE id = :id"),
            {"id": track_id},
        )

    async def requeue() -> int:
        engine = create_async_engine(settings.database_url.get_secret_value())
        try:
            async with async_sessionmaker[AsyncSession](engine)() as session:
                return await requeue_uploaded(session)
        finally:
            await engine.dispose()

    assert run(requeue()) >= 1

    def jobs() -> list[str]:
        with db.connect() as connection:
            return sorted(
                connection.execute(
                    text(
                        "SELECT status::text FROM procrastinate_jobs "
                        "WHERE task_name = 'tracks.process_track' AND args->>'track_id' = :id"
                    ),
                    {"id": track_id},
                ).scalars()
            )

    assert jobs() == ["succeeded", "todo"]
    # A waiting job is enough: nothing more is added.
    run(requeue())
    assert jobs() == ["succeeded", "todo"]
    storage: Storage = app.state.storage
    storage.delete_prefix(track_prefix(track_id))


def test_peaks_json_has_a_thousand_bins(tmp_path: Path, fixtures: dict[str, Path]) -> None:
    peaks = transcode.reduce_peaks(transcode.measure(fixtures["sine_440hz.wav"]).blocks)
    assert len(peaks) == 1000
    assert json.loads(json.dumps(peaks)) == peaks
