# Performance test report

**Task QA-050** · **NOT EXECUTED**. Scope and case PF-01 cover discovery, availability, quote and hold latency under controlled concurrent load.

Approval is required for the runner, duration, resource budget and staging target. Capture the exact fixture, request mix, clients, warm-up, host and topology, p50/p95/p99, throughput, error counts, JVM and database timings, and overlapping active claims. Run isolated repetitions before assessing mixed load. Proposed p95 thresholds are below 500 ms search, 300 ms availability and 500 ms hold creation. A historic passing run supplies comparison evidence only.

Executed 0. Passed 0. Failed 0. Blocked 0. Evidence and defects pending. Verdict pending. [Benchmark](../architecture/lld/load-performance.md) · [Prior execution](../TEST-EXECUTION-PS-100.md)

## PS-QA-052–054 independent campaign

`PerformanceBaselineIT` ran as part of the approved Failsafe verification. One test failed and full Maven exited 1. PostgreSQL connection refusal also occurred in the run. No usable new search or availability p95 measurements were captured. The 500 ms search and 300 ms availability gates remain open. Concurrent stress at 50 and 100 virtual users and endurance were deferred with 616–946 MiB available WSL memory. [Campaign evidence](PS-QA-CAMPAIGN.md)
