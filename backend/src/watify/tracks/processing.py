"""Processing an uploaded track: the hook #10 fills in, and the state changes around it.

`POST /tracks/{id}/complete` enqueues the job `tracks.process_track` (`watify.tracks.jobs`),
which calls `process_track` here:

1. `uploaded` (or `failed`, on an admin retry) → `processing`, committed; a job that runs
   again on a track already `processing` (a retry, a dead worker) just goes on, and one
   on a track past processing returns at once, so the job is idempotent.
2. `TrackProcessor.process(track)` does the work, with no database transaction open.
   #10 implements it (ffprobe, loudnorm, AAC, peaks, cover) and returns it from
   `make_processor`; #11 adds analysis (the active `Analyzer`, `watify.analysis`) and
   #12 the duplicate check behind the same call.
3. The outcome is written in one transaction: `Ready` → its file rows, its
   `track_analysis` row and embedding row (upserted, so a retry overwrites), then `ready`
   (or `held_for_review` when it carries a hold); `Rejected` → every object deleted and
   `rejected`. An exception is retried by the queue; on the last attempt the track
   becomes `failed`.

`make_processor` returns the ffmpeg transcoder (#10) with the active analyzer (#11). With
no processor (None) the job leaves the track `uploaded`; the periodic
`tracks.requeue_uploaded` job enqueues such tracks again.
"""

import json
from collections.abc import Sequence
from dataclasses import dataclass, field
from datetime import timedelta
from typing import Final, Literal, Protocol
from uuid import UUID

import structlog
from sqlalchemy import bindparam, text
from sqlalchemy.dialects.postgresql import ARRAY
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker
from sqlalchemy.types import Integer

from watify.analysis.base import AnalysisResult
from watify.domain.tracks import PROCESSED, RejectReason, TrackStatus
from watify.settings import Settings
from watify.storage import Storage, cover_upload_key, original_key
from watify.tracks.service import change_status, reject_and_delete

logger = structlog.stdlib.get_logger("watify.tracks")

# Originals are deleted this long after processing succeeds (D-016), by the periodic
# `tracks.delete_expired_originals` job.
KEEP_ORIGINAL_FOR: Final = timedelta(days=7)
FAILED_REASON: Final = "processing_error"


@dataclass(frozen=True)
class TrackToProcess:
    track_id: UUID
    owner_id: UUID
    original_key: str
    # `cover_upload_key`, whether or not a cover was uploaded: HEAD it to find out.
    cover_upload_key: str


@dataclass(frozen=True)
class StoredFile:
    """An object the processor wrote, recorded as a `track_files` row."""

    kind: Literal["stream", "peaks", "cover"]
    storage_key: str
    variant: str | None = None  # cover size, "512" or "256"
    size_bytes: int | None = None
    sha256: str | None = None


@dataclass(frozen=True)
class AnalysisRecord:
    """An analyzer's result with the analyzer that produced it (D-005: every row says which)."""

    analyzer: str
    model_id: str
    model_version: str
    result: AnalysisResult


@dataclass(frozen=True)
class Ready:
    """Processing succeeded. With `hold_reason` the track waits for a moderator (#12)."""

    duration_ms: int
    files: Sequence[StoredFile] = field(default_factory=tuple[StoredFile, ...])
    original_sha256: str | None = None
    original_fingerprint: Sequence[int] | None = None
    hold_reason: str | None = None
    matched_track_id: UUID | None = None
    analysis: AnalysisRecord | None = None


@dataclass(frozen=True)
class Rejected:
    """Not audio, too long or otherwise unusable: every object is deleted."""

    reason: RejectReason


type Outcome = Ready | Rejected


class TrackProcessor(Protocol):
    async def process(self, track: TrackToProcess) -> Outcome:
        """Turn the original into the stored files; raise to have the job retried."""
        ...


def make_processor(settings: Settings, storage: Storage) -> TrackProcessor | None:
    """The processor the worker uses: the ffmpeg transcoder (#10) with the active analyzer (#11)."""
    # Imported here: the transcoder module imports this one for its result types.
    from watify.analysis.registry import make_analyzer
    from watify.tracks.transcode import Transcoder

    return Transcoder(storage, make_analyzer(settings))


async def process_track(
    sessions: async_sessionmaker[AsyncSession],
    storage: Storage,
    processor: TrackProcessor | None,
    track_id: UUID,
    *,
    last_attempt: bool,
) -> TrackStatus | None:
    """Run the processing of one track; returns its status afterwards (None if deleted)."""
    async with sessions() as session:
        row = (
            await session.execute(
                text("SELECT owner_id, status FROM tracks WHERE id = :id FOR UPDATE"),
                {"id": track_id},
            )
        ).first()
        if row is None:
            return None
        status = TrackStatus(row.status)
        if status in PROCESSED or status is TrackStatus.DRAFT:
            return status
        if processor is None:
            logger.warning("no track processor yet (#10); the track waits", track_id=str(track_id))
            return status
        if status is not TrackStatus.PROCESSING:
            await change_status(session, track_id, status, TrackStatus.PROCESSING)
        await session.commit()
        owner_id: UUID = row.owner_id

    key = str(track_id)
    job = TrackToProcess(track_id, owner_id, original_key(key), cover_upload_key(key))
    try:
        outcome = await processor.process(job)
    except Exception:
        if last_attempt:
            async with sessions() as session:
                await change_status(
                    session,
                    track_id,
                    TrackStatus.PROCESSING,
                    TrackStatus.FAILED,
                    reason=FAILED_REASON,
                )
                await session.commit()
        raise

    async with sessions() as session:
        await session.execute(
            text("SELECT 1 FROM tracks WHERE id = :id FOR UPDATE"), {"id": track_id}
        )
        if isinstance(outcome, Rejected):
            await reject_and_delete(
                session, storage, track_id, TrackStatus.PROCESSING, outcome.reason
            )
            target = TrackStatus.REJECTED
        else:
            target = await _record_ready(session, track_id, outcome)
        await session.commit()
    return target


_ORIGINAL_DONE = text(
    "UPDATE track_files SET sha256 = coalesce(:sha256, sha256), "
    "fingerprint = coalesce(:fingerprint, fingerprint), "
    "delete_after = now() + :keep WHERE track_id = :id AND kind = 'original'"
).bindparams(bindparam("fingerprint", type_=ARRAY(Integer)))

_UPSERT_FILE = text(
    "INSERT INTO track_files (track_id, kind, variant, storage_key, size_bytes, sha256) "
    "VALUES (:id, :kind, :variant, :key, :size, :sha256) "
    "ON CONFLICT ON CONSTRAINT track_files_track_id_kind_variant_key DO UPDATE SET "
    "storage_key = excluded.storage_key, size_bytes = excluded.size_bytes, "
    "sha256 = excluded.sha256, object_deleted_at = NULL"
)


_UPSERT_ANALYSIS = text(
    "INSERT INTO track_analysis (track_id, analyzer, model_id, model_version, bpm, "
    "bpm_confidence, octave_flag, key, scale, loudness_lufs, genres, top_genre, top_style, "
    "analysis_ms) VALUES (:id, :analyzer, :model_id, :model_version, :bpm, :bpm_confidence, "
    ":octave_flag, :key, :scale, :loudness, CAST(:genres AS jsonb), :top_genre, :top_style, "
    ":analysis_ms) ON CONFLICT (track_id, analyzer, model_version) DO UPDATE SET "
    "model_id = excluded.model_id, bpm = excluded.bpm, "
    "bpm_confidence = excluded.bpm_confidence, octave_flag = excluded.octave_flag, "
    "key = excluded.key, scale = excluded.scale, loudness_lufs = excluded.loudness_lufs, "
    "genres = excluded.genres, top_genre = excluded.top_genre, "
    "top_style = excluded.top_style, analysis_ms = excluded.analysis_ms, created_at = now()"
)

# One embedding table per model family (D-014), chosen by the analyzer's `model_id`.
EMBEDDING_UPSERTS: Final = {
    "discogs-effnet-bs64-1": text(
        "INSERT INTO track_embeddings_discogs_effnet (track_id, model_version, embedding) "
        "VALUES (:id, :model_version, CAST(:embedding AS halfvec)) "
        "ON CONFLICT (track_id) DO UPDATE SET model_version = excluded.model_version, "
        "embedding = excluded.embedding, created_at = now()"
    ),
}


def vector_literal(values: Sequence[float]) -> str:
    """pgvector's text form, `[0.1,0.2,...]`."""
    return "[" + ",".join(repr(float(v)) for v in values) + "]"


async def record_analysis(session: AsyncSession, track_id: UUID, record: AnalysisRecord) -> None:
    result = record.result
    genres = [{"genre": s.genre, "style": s.style, "score": s.score} for s in result.styles]
    await session.execute(
        _UPSERT_ANALYSIS,
        {
            "id": track_id,
            "analyzer": record.analyzer,
            "model_id": record.model_id,
            "model_version": record.model_version,
            "bpm": result.bpm,
            "bpm_confidence": result.bpm_confidence,
            "octave_flag": result.octave_flag,
            "key": result.key,
            "scale": result.scale,
            "loudness": result.loudness_lufs,
            "genres": json.dumps(genres),
            "top_genre": result.top_genre,
            "top_style": result.top_style,
            "analysis_ms": result.analysis_ms,
        },
    )
    if result.embedding is None:
        return
    upsert = EMBEDDING_UPSERTS.get(record.model_id)
    if upsert is None:
        raise ValueError(f"no embedding table for model {record.model_id!r}")
    await session.execute(
        upsert,
        {
            "id": track_id,
            "model_version": record.model_version,
            "embedding": vector_literal(result.embedding),
        },
    )


async def _record_ready(session: AsyncSession, track_id: UUID, ready: Ready) -> TrackStatus:
    fingerprint = list(ready.original_fingerprint) if ready.original_fingerprint else None
    await session.execute(
        _ORIGINAL_DONE,
        {
            "id": track_id,
            "sha256": ready.original_sha256,
            "fingerprint": fingerprint,
            "keep": KEEP_ORIGINAL_FOR,
        },
    )
    for stored in ready.files:
        await session.execute(
            _UPSERT_FILE,
            {
                "id": track_id,
                "kind": stored.kind,
                "variant": stored.variant,
                "key": stored.storage_key,
                "size": stored.size_bytes,
                "sha256": stored.sha256,
            },
        )
    await session.execute(
        text(
            "UPDATE tracks SET duration_ms = :duration, matched_track_id = :matched WHERE id = :id"
        ),
        {"id": track_id, "duration": ready.duration_ms, "matched": ready.matched_track_id},
    )
    if ready.analysis is not None:
        await record_analysis(session, track_id, ready.analysis)
    target = TrackStatus.HELD_FOR_REVIEW if ready.hold_reason else TrackStatus.READY
    await change_status(session, track_id, TrackStatus.PROCESSING, target, reason=ready.hold_reason)
    return target
