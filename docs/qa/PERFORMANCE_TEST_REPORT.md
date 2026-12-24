# Performance test report

**Task QA-050** · **NOT EXECUTED**. Scope and case PF-01 cover discovery, availability, quote and hold latency under controlled concurrent load.

Approval is required for the runner, duration, resource budget and staging target. Capture the exact fixture, request mix, clients, warm-up, host and topology, p50/p95/p99, throughput, error counts, JVM and database timings, and overlapping active claims. Run isolated repetitions before assessing mixed load. Proposed p95 thresholds are below 500 ms search, 300 ms availability and 500 ms hold creation. A historic passing run supplies comparison evidence only.

Executed 0. Passed 0. Failed 0. Blocked 0. Evidence and defects pending. Verdict pending. [Benchmark](../architecture/lld/load-performance.md) · [Prior execution](../TEST-EXECUTION-PS-100.md)

## PS-QA-052–054 independent campaign

`PerformanceBaselineIT` ran as part of the approved Failsafe verification. One test failed and full Maven exited 1. PostgreSQL connection refusal also occurred in the run. No usable new search or availability p95 measurements were captured. The 500 ms search and 300 ms availability gates remain open. Concurrent stress at 50 and 100 virtual users and endurance were deferred with 616–946 MiB available WSL memory. [Campaign evidence](PS-QA-CAMPAIGN.md)

### Standalone PS-QA-052 repeat

Application baseline 9d86215. Ran `mvn -o -B -ntp -Dmaven.repo.local=/work/repository -Pci-migrations -Dtest=NoSuchUnitTest -Dsurefire.failIfNoSpecifiedTests=false -Dmanagement.health.mail.enabled=false -Dit.test=PerformanceBaselineIT -Dplayslot.performance=true clean verify` with isolated PostGIS and the checked-in benchmark fixture. Maven exited 0. One Failsafe case passed. The test checks request outcomes and booking integrity. The release thresholds were evaluated separately.

| Workload | Clients | Requests | Requests/s | p95 ms | p99 ms | HTTP errors | Release result |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Search 5 km | 1 | 96 | 31.7 | 60.4 | 208.1 | 0 | Single-client comparison |
| Search 5 km | 8 | 96 | 42.2 | 811.3 | 1227.6 | 0 | Failed 500 ms gate |
| Search 50 km | 8 | 48 | 45.6 | 223.4 | 241.5 | 0 | Comparison |
| Availability, 3 courts | 8 | 96 | 40.3 | 278.2 | 414.5 | 0 | Comparison |
| Availability, 24 courts | 8 | 96 | 35.0 | 412.6 | 492.7 | 0 | Failed 300 ms gate |
| Quote, distinct courts | 8 | 88 | 54.4 | 223.1 | 291.1 | 0 | Comparison |
| Hold, distinct courts | 8 | 88 | 44.6 | 259.6 | 354.1 | 0 | Passed 500 ms gate |
| Hold, shared slot | 8 | 96 | 10.8 | 4188.9 | 4192.2 | 0 | 12 successes and 84 expected conflicts |

Shared-slot contention peaked at seven database lock waiters. The eight-client read workloads recorded zero connection-pool waiters. The eight-client search and 24-court availability misses remain a release blocker. The single run provides a baseline for comparison. PS-QA-053 and PS-QA-054 remain open.

### Remediation rerun

| Eight-client workload | Previous p95 | Remediation p95 | Gate | Result |
| --- | ---: | ---: | ---: | --- |
| 5 km search | 811.3 ms | 704.9 ms | 500 ms | Failed |
| 24-court availability | 412.6 ms | 4,877.7 ms | 300 ms | Failed |

The benchmark command exited 0 and recorded zero HTTP errors. The 24-court median was 93.5 ms, and the run recorded no connection-pool waiters for either workload. The large availability tail requires further isolation. The benchmark result does not establish the cause of the change in latency. [Execution report](TEST_EXECUTION_REPORT.md#backend-browser-and-performance-results)

Server p95 measured 663.5 ms for eight-client search and 4,001.8 ms for 24-court availability. The highest-total availability SQL query averaged 2.05 ms. The high end-to-end tail was evident inside the server timing but cannot be attributed to the slot query from this evidence.

### Follow-up after read-path changes

The isolated `PerformanceBaselineIT` invocation ran after the backend regression using the same application snapshot with the updated search and availability paths. Maven exited 1. The first single-client 5 km search warm-up expected HTTP 200 and obtained the harness transport-failure status of 0. It produced no workload p95 measurements. The last measured gate misses remain 704.9 ms for eight-client 5 km search and 4,877.7 ms for 24-court availability. The follow-up does not establish a change in latency.

### Standalone blocker retest

`mvn -o -B -ntp -Pci-migrations -Dit.test=PerformanceBaselineIT -Dplayslot.performance=true clean verify` ran against fresh disposable PostGIS, with unrelated unit tests excluded. Exit 0. One benchmark test passed with zero HTTP errors. At eight clients, 5 km search measured 4,882.3 ms p95 and 10.8 requests per second, failing the 500 ms gate. Availability for 24 courts measured 276.8 ms p95 and 65.6 requests per second, passing the 300 ms gate in this run. Hot-slot holds produced 12 successes and 84 expected conflicts. Search remains a release blocker.

The server-side p95 for concurrent search was 4,668.2 ms. The principal search SQL statement averaged 134.6 ms under concurrency and 2.86 ms in the single-client run. The server and database measurements establish contention or workload sensitivity, but do not isolate its cause.

### Revised 5 km probe retest

The standalone `mvn -o -B -ntp -Pci-migrations -Dit.test=PerformanceBaselineIT -Dplayslot.performance=true clean verify` run used fresh PostGIS and the existing eight-client workload. Unrelated unit tests were excluded and the fixture mail health check was disabled. Exit 0. One benchmark test passed with no HTTP errors.

| Eight-client workload | p95 | Gate | Requests/s | Result |
| --- | ---: | ---: | ---: | --- |
| 5 km search | 341.4 ms | 500 ms | 92.3 | Passed |
| Availability, 24 courts | 104.3 ms | 300 ms | 103.8 | Passed |

Each workload used 96 requests. The 5 km search p99 was 682.2 ms and 24-court availability p99 was 120.1 ms. Shared-slot hold p95 was 222.4 ms with 12 successes and 84 expected conflicts. The earlier benchmark segment timed out without p95 data. This is one passing local measurement. Previous variability remains part of the record.
