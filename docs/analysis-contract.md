# Analysis contract v1

Java owns authentication, consent, ownership, immutable input snapshots, jobs, Kafka and persistence. Python only computes an authenticated bounded request. Existing account/import/source behavior is retained. All datetimes are UTC ISO 8601. A selected period is [from, to); omitted bounds select all available posts. At most 1000 posts and 2,000,000 text characters per analysis; exceeding either rejects the request without silently sampling.

## Internal Python API

POST /analyze, application/json, X-Analytics-Token matching ANALYTICS_TOKEN (at least 32 characters). GET /health remains public inside the private service. Never log the body or token. Return 401 for a wrong token, 503 for unconfigured authentication, 413 above 5 MiB, 422 invalid payload. No external API or model download at runtime.

Request:
```json
{"schemaVersion":1,"jobId":"uuid","source":{"name":"My profile","platform":"archive","datasetKind":"synthetic","partial":false},"period":{"from":null,"to":null},"parameters":{"maxClusters":5,"seed":42},"posts":[{"id":"p1","publishedAt":"2026-01-01T10:00:00Z","text":"Example text","hashtags":[],"likes":2,"replies":null,"reposts":0}]}
```
platform is archive/bluesky/mastodon; datasetKind is personal/synthetic; maxClusters integer 2..8; seed fixed 42 in Java. Posts: 1..1000, unique nonempty IDs, dates in requested period, text <=50000 characters, hashtags null or <=100 strings, counters null or integers 0..9007199254740991, boolean counters invalid. Empty text and unavailable counters are allowed. Dates must include a timezone. Reject extra unexpected fields. Input with fewer than five posts still yields descriptive statistics and explicit insufficient-data warnings.

Response (all keys required; finite JSON numbers only):
```json
{"schemaVersion":1,"algorithmVersion":"1.0","jobId":"uuid","sample":{"count":1,"textCount":1,"metricsAvailable":{"likes":1,"replies":0,"reposts":1},"from":"2026-01-01T10:00:00Z","to":"2026-01-01T10:00:00Z","synthetic":true,"partial":false},"overview":{"averageTextLength":12.0,"medianTextLength":12.0,"postsPerDay":1.0,"metrics":{"likes":{"total":"2","available":1,"mean":2.0},"replies":{"total":"0","available":0,"mean":null},"reposts":{"total":"0","available":1,"mean":0.0}}},"activity":[{"date":"2026-01-01","count":1,"likes":"2","replies":null,"reposts":"0"}],"correlations":[],"clusters":{"status":"insufficient_data","silhouette":null,"selectedK":null,"items":[]},"warnings":["Недостаточно наблюдений для оценки взаимосвязей."]}
```

Correlations: feature textLength/hourUtc/hashtagCount versus metric likes/replies/reposts. Each record: {feature,metric,n,rho,pValue,qValue,significant}. Pairwise complete observations, minimum n=5, constant features skipped. Hashtags null means unknown and must be excluded from hashtagCount comparisons. Spearman rho; deterministic two-sided permutation p-value for small samples, asymptotic only above 500; Benjamini-Hochberg adjustment across all valid pairs, significant iff qValue <=0.05. State that association is not causation. Synthetic examples are for technical testing, not scientific conclusions. Age of posts and incomplete sampling are limitations.

Clustering: nonempty texts, Unicode-aware TF-IDF supporting Russian and English without network resources; fixed seed, KMeans n_init explicitly set, compare k=2..min(maxClusters,n-1,number of distinct text vectors), select maximum valid silhouette. If fewer than 5 usable texts, empty vocabulary, identical vectors, or no valid partition, return insufficient_data. Available response: status available, selectedK, silhouette, items [{index,size,terms:string[],averageLikes:number|null}]. Terms are descriptive, no personality inference. Explain text transformations, fixed seed, metric and missing values in warnings/method notes; no invented metrics.

## Public Java API

All resource requests require Bearer JWT. Owners only; resources owned by somebody else return 404. Creating a job requires current DATA_ANALYSIS consent. Job snapshot records the exact consent updatedAt, so revocation followed by regrant cannot resurrect queued work. Check again on claim and commit. User/source deletion invalidates outstanding work; results never recreate deleted data.

- POST /api/analyses {sourceId,from:null|ISO,to:null|ISO,maxClusters:2..8} -> 202 Job
- GET /api/analyses?page=0&size=20 -> {items:Job[],page,size,total}, size <=100, newest first; list omits large result (result:null).
- GET /api/analyses/{id} -> Job including saved result for COMPLETED.
- POST /api/analyses/{id}/cancel -> Job (idempotent for CANCELLED, conflict for finished).
- GET /api/analyses/{id}/export?format=json|csv -> downloadable owner-only completed report. Frontend can use authorized JSON request for JSON and construct an escaped CSV from result if needed; server still supplies both export formats. CSV prevents spreadsheet formula execution.
- DELETE /api/me with JSON {password} -> 204, invalid password 400, invalidates sessions and cascades user data; write minimal audit before removal (actor becomes null).

Job fields: {id,sourceId,sourceName,platform,datasetKind,partial,status,createdAt,startedAt:null|ISO,finishedAt:null|ISO,attempts:number,from:null|ISO,to:null|ISO,maxClusters:number,error:null|string,result:null|Response}. Status QUEUED/RUNNING/COMPLETED/FAILED/CANCELLED. Snapshot source metadata is retained in job. Up to 3 compute attempts with bounded delayed retry; outbox publication failures remain retryable without losing committed jobs. Atomic claim and a lease/version distinguish stale attempts; completed/cancelled deliveries are no-ops. Recovery of interrupted RUNNING jobs and outbox after restart is mandatory. Kafka contains only UUIDs, never raw texts. Store one result per job.

## Interface direction

Release21 adds `coverage: "PARTIAL" | "UNKNOWN"` to the outer Job JSON (including JSON export).
`partial=true` yields PARTIAL; false yields UNKNOWN, never evidence of a complete source history.
CSV exports retain the original boolean and add the explicit coverage code and limitation.
Older clients can ignore this additive field. The stored result, compute schema v1, archive v1,
database schema and partial-provenance validation are unchanged. Older server responses without
coverage are rendered conservatively from their partial flag. Daily counters are accumulated
reactions grouped by publication date UTC, not reactions newly received during that day.
The requested period remains lower-inclusive / upper-exclusive in history and exports.

Preserve the approved light research design A, coral accent and real Russian copy. The workspace includes Overview, Sources/publications, Analyses/history/report, Consents, Profile, admin audit. Use one primary next step matching actual consent and available data, useful empty/loading/error states, keyboard focus, mobile navigation, responsive charts with text alternatives. No external font/CDN dependency or fake analytics. Results show provenance, sample limits, synthetic/partial/unknown labels, missing metrics and methodology. Preserve simple SVG/CSS charts, semantic HTML and focused React components.

## Verification

Python deterministic numerical tests, missing/zero/constant/short/multilingual edge cases, API validation and auth. Java real PostgreSQL + Kafka + Python happy path, duplicate delivery, retry/failure, revocation/regrant, ownership, cancellation/deletion and restart recovery. Frontend typecheck/build plus repeatable Playwright desktop/mobile workflows and axe accessibility. External provider network checks are reported separately from deterministic tests. No secrets in committed files.

Precision amendment: activity[].likes/replies/reposts are exact decimal strings or null, just like overview totals. Counts remain integers. This prevents JS rounding of daily sums above 2^53. The browser formats these strings using BigInt. Whole Python responses are limited to 8 MiB by Java; normalized terms may expand under Unicode NFKC, so no arbitrary shorter token cap is imposed. Very long terms are abbreviated only on screen; exports retain them.
