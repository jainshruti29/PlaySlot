# PS-047 — Search performance baseline

## Workload

The benchmark ran the SQL extracted from the Java search adapter against a disposable PostgreSQL 17.5 / PostGIS 3.5.2 container in WSL2 on Windows x86-64 with 128 MB of PostgreSQL shared buffers. The deterministic fixture has 15,000 venues across two clusters, 12,000 approved and published venues, 45,000 courts, and 1,653,750 indicative offers. It includes unpublished venues, inactive courts, disabled court-sport links, incomplete amenity coverage, and stale offers.

Each workload requested the first 20 items plus one lookahead. One warmup preceded each group. The measurements are PostgreSQL execution times from `EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, FORMAT JSON)`, with one client and nearest-rank percentiles. They exclude planning, connection pooling, Java mapping, and network transfer. Cache state was uncontrolled between phases, and the append-only fixture was vacuumed before measurement. This is a local database baseline, with no production latency or concurrency claim.

| Workload | Radius | Filter and sort |
| --- | ---: | --- |
| Dense | 5 km | Distance order in the larger cluster |
| Sparse | 2.5 km | Distance order in the smaller cluster |
| Combined | 10 km | Tennis, turf, lighting and parking, 20,000–100,000 paise, lowest price first |
| Maximum radius | 50 km | Distance order in the larger cluster |

## Baseline and offer covering index

Twenty measured executions per workload and phase. Shared blocks are mean hits plus reads.

| Workload | Baseline p50 / p95, ms | Baseline blocks | Offer index p50 / p95, ms | Offer index blocks |
| --- | ---: | ---: | ---: | ---: |
| Dense | 205.30 / 257.32 | 43,797 | 171.57 / 192.85 | 43,436 |
| Sparse | 13.03 / 14.77 | 2,665 | 12.29 / 14.72 | 2,620 |
| Combined | 242.41 / 260.44 | 62,494 | 283.77 / 375.53 | 62,183 |
| Maximum radius | 1,637.58 / 1,772.05 | 304,214 | 1,185.69 / 1,318.13 | 301,994 |

The existing `venues_visible_location_idx` handled all four geography scans. The dense, sparse, combined and maximum-radius examples found 1,411, 84, 5,664 and 9,600 exact-radius venues respectively. The maximum-radius example probed the offer primary key 25,185 times while aggregating prices before the top-N sort. In the combined example, the existing court index retrieved courts by venue and then read the heap to check status and physical resource type, accounting for 33,984 shared block touches at that node.

The candidate offer index duplicated the primary key and added 122 MB. PostgreSQL used index-only scans with zero heap fetches on this vacuumed fixture. It improved the broad distance search but gave little change in total block accesses and a higher combined-filter p95 in this run. The schema retains the offer primary key. No Redis cache was added because these measurements are for individual queries and provide no evidence of repeat-request hit rates. The search also depends on current venue visibility, court eligibility, and offer freshness.

## Active court index

The second comparison used a fresh copy of the same fixture and 12 measured executions per workload and phase.

| Workload | Baseline p50 / p95, ms | Baseline blocks | Court index p50 / p95, ms | Court index blocks |
| --- | ---: | ---: | ---: | ---: |
| Dense | 201.16 / 220.42 | 43,798 | 176.95 / 217.28 | 43,798 |
| Sparse | 12.09 / 15.17 | 2,665 | 12.14 / 15.03 | 2,665 |
| Combined | 239.09 / 260.54 | 62,494 | 167.60 / 211.97 | 45,503 |
| Maximum radius | 1,608.46 / 1,781.54 | 304,139 | 1,577.13 / 1,653.64 | 304,139 |

Flyway V15 adds `courts_active_venue_type_idx` on `(venue_id, resource_type, id)` for active courts. The candidate used 2,408 kB on the fixture. For the combined request, PostgreSQL selected an index-only court scan with zero heap fetches. Court-related block touches fell from 33,984 to 16,993, total block touches fell by 27%, and p95 fell by 19%. The other workloads retained their original court access path, so their latency differences should be treated as run-to-run variation. V15 builds the index with ordinary transactional DDL, which allows reads and blocks writes to the courts table during the build. Account for that lock if applying to a populated database.

## Reproduction

Use PowerShell and a fresh disposable database with the repository's Flyway migrations applied. Set the normal PostgreSQL client connection variables for that database and keep credentials outside the repository.

```powershell
psql -X -v ON_ERROR_STOP=1 -f scripts/benchmarks/search-fixture.sql
& scripts/benchmarks/search-plans.ps1 -CompareIndex offers |
    psql -X -qAt -v ON_ERROR_STOP=1 |
    Set-Content search-plans.txt
& scripts/benchmarks/summarize-search-plans.ps1 -Path search-plans.txt
```

The script defaults to the current schema without temporary indexes. Use `-CompareIndex courts` for the active-court candidate on a schema without the equivalent production index. The comparison creates the candidate in a transaction and rolls it back. Keep the generated plan output outside tracked files.
