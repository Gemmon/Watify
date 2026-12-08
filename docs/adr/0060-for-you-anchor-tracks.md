# D-060. For you also searches around the latest liked and completed tracks

- Status: proposed (awaiting the owner)
- Date: 2026-12-08
- Decided by: pending (amends D-058; the owner chose this option on 2026-12-08, the text awaits acceptance)
- Log: [decisions log](../decisions-log.md)

## Context

D-058 builds For you from the kNN of one taste vector, the weighted mean of the listener's liked, completed and skipped tracks, and makes CI fail unless For you beats a popularity baseline on hit-rate@10. Two CI runs of the same code gave For you 0.100 against 0.075, and then 0.120 against 0.125. With 200 synthetic listeners the run-to-run noise (about ±0.02) is as large as the gap, so the gate passed or failed by chance. The likely cause is in the method, not only the sample size. A listener with several distinct interests (the evaluation's listeners have three favourite neighbourhoods) gets a mean that sits between them, so its nearest neighbours belong to none of them.

## Decision

- **Anchor tracks.** For you also takes the listener's latest liked or completed tracks with an embedding of the active version (at most `ANCHOR_TRACKS` = 8, newest first, visible to the listener). For each one it adds the `ANCHOR_CANDIDATES` = 25 nearest neighbours, using the same filtered kNN as More like this (own, hidden, blocked, recently played and liked tracks are excluded inside the scan, and so are the anchors themselves). Their source is `similar`, the value Because you listened already uses, so the API does not change.
- **Relevance.** The similarity term of `blend` becomes the higher of the similarity to the taste vector and the similarity to the nearest anchor. The followed bonus, the popularity weight and the MMR re-ranking with the two-per-uploader cap stay as in D-058.
- **Evaluation.** `python -m watify.recs.evaluate` runs 500 synthetic listeners instead of 200 (noise about ±0.013). The gate stays strict: For you must beat the popularity baseline.

## Reason

A search per recent interest keeps the interests apart, and MMR then spreads the shelf across them. The taste vector still covers the long tail of older signals and still ranks the candidates of every other source. Up to 8 extra kNN queries cost a few milliseconds each on the HNSW index (More like this measures about 5 ms at 10,000 tracks). More listeners make the gate measure the method instead of chance, for about one more minute of CI on runs where the benchmarks run.

## Alternatives considered

- **Several taste vectors from clustering the listener's tracks:** closer to the cause, but it needs a schema change (a vector per cluster) and a clustering step in the refresh job.
- **Only more listeners:** if For you is truly no better than popularity, the gate would then fail every time; it measures the problem but does not fix it.
- **Report only, no gate:** removes the quality check D-058 accepted.

## Consequences

- For you makes up to 9 kNN queries per request instead of 1. The shelf's latency is reported by `tests/integration/test_recs_evaluate.py` in the job summary.
- Most For you items now carry the source `similar`, often together with `taste`.
- The evaluation takes about 2.5 times longer (about 90 s in CI).
