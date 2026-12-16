# D-074. The worker looks for uploads that have arrived

- Status: accepted
- Date: 2026-12-16
- Decided by: main agent's recommendation, for review
- Log: [decisions log](../decisions-log.md)

## Context

D-070 says the server finishes an upload by itself once all bytes have arrived. Object storage does not tell our code that a PUT ended, and in production neither the API nor the worker runs all the time (D-015, D-047). U5 asks for a `ready` track within 5 minutes of the last byte.

## Decision

- **A delayed job per draft.** Creating a draft enqueues `tracks.finish_upload` for 60 seconds later and wakes the worker. For a draft whose form is still open, the PATCH that clears `details_pending` does this instead (D-075). The job looks for the file with a HEAD. If it is not there, the job plans the next look 120 seconds later. An idle worker already stays up while a job is due within 10 minutes, so on Fly the worker runs from the start of an upload to its end.
- **When it stops looking.** When the file is there, when the track is no longer a draft, or 30 minutes after the upload link expired (a PUT that started in time may still be running). With the 15-minute link that is 45 minutes, enough for 200 MiB at 0.62 Mbit/s.
- **What slips through.** The six-hourly `tracks.delete_stale_drafts` first finishes every draft whose file has arrived, then deletes old drafts. If finishing fails, nothing is deleted.
- **One way to end an upload.** `complete` and the worker both call `watify.tracks.service.finish_if_arrived` with the track's row locked. It does the checks, the rejection, the status change and the processing job, so racing callers make one job.
- **Covers.** A draft remembers that a cover link was handed out (`cover_expected`). The worker then waits for the cover until 2 minutes after the audio arrived or the owner last touched the draft. `complete` does not wait.
- **Who.** The worker finishes only what `complete` would accept: an active owner with the current terms and no upload ban. Otherwise the draft stays and is deleted after 24 hours.
- **Priority.** The look runs before waiting processing jobs, so a batch of uploads does not delay it.

## Reason

- The worker is the only part that can be kept awake by a job in the queue. Looking costs one HEAD.
- An upload that is completed by its client costs about what it cost before. The machine starts some seconds earlier and is already warm when the file arrives.
- An upload abandoned half-way keeps the worker up for about 50 minutes: about $0.008 on Fly ($6.70 for a month) and about 0.2 of Neon's 100 free compute-hours a month (at 0.25 CU). Several of them at once share that time.

## Alternatives considered

- **A frequent sweep from outside.** GitHub's shortest schedule is 5 minutes, it often runs late, and 8,640 runs a month cost more than the 2,000 free minutes.
- **A check in the API.** Nothing calls the API after the page is closed, and the API machine stops when idle.
- **Storage events (R2 to a Cloudflare queue).** No waiting at all, but specific to one provider (D-006) and absent from SeaweedFS.
- **One shared sweep job that repeats itself.** Fewer rows, but a draft committed while the sweep is running can be missed.
- **Looking until the draft is 24 hours old.** Would keep the worker up for a day per abandoned upload.

## Consequences

- The promise holds when the last byte arrives within 45 minutes of getting the link, the wake reaches the worker and the queue is short. Finishing takes at most about 2 minutes, processing about 15 seconds more. The worker runs one job at a time, so the last track of a large batch can take longer than 5 minutes to be `ready`.
- Otherwise the upload is finished by the next periodic run, within 6 hours.
- A cover that arrives more than 2 minutes after the audio can be too late: the track then has no cover.
- Each draft adds at least one job row; finished jobs are deleted after a week.
- Migration 0011 adds `tracks.upload_expires_at` and `tracks.cover_expected`.

## Sources

- D-015, D-017, D-035, D-037, D-047, D-070
- [Issue split](../plan/uploads-split.md), U5
- [GitHub schedule events](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#schedule)
