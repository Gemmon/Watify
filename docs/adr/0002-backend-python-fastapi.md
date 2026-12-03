# D-002. Backend: Python + FastAPI

- Status: accepted
- Date: 2026-11-22
- Decided by: user (research agreed: results/stack-researcher.md section 1)
- Log: [decisions log](../decisions-log.md)

## Context

The team knows Python and Java/Kotlin. Audio analysis (BPM, genre, embeddings) runs on Python libraries.

## Decision

Backend: Python + FastAPI.

## Reason

Team knows Python; the audio-analysis ecosystem (librosa, Essentia, CLAP) is Python, so API and workers share one language, models and libraries; FastAPI generates OpenAPI used to type the web and mobile clients.

## Alternatives considered

- NestJS/TypeScript
- Spring Boot/Kotlin (team also knows Kotlin)
- ASP.NET Core
- Go

## Consequences

- The API and the analysis worker live in one Python project with two Docker images (a slim API image, a worker image with ffmpeg and ML models).
- Auth is built in the app (FastAPI has no built-in auth), see D-010 and D-022.

## Sources

- [results/stack-researcher.md](../../results/stack-researcher.md)
