param(
    [ValidateRange(5, 100)]
    [int]$Samples = 20,
    [ValidateSet('none', 'offers', 'courts')]
    [string]$CompareIndex = 'none'
)

$ErrorActionPreference = 'Stop'
$source = Join-Path $PSScriptRoot '../../backend/src/main/java/com/playslot/search/infrastructure/PostgresNearbyVenues.java'
$text = Get-Content -Raw -LiteralPath $source
$query = [regex]::Match($text, '(?s)String FIND = """\s*(.+?)\s*""";').Groups[1].Value
if (-not $query) { throw 'Could not extract the search SQL.' }

$defaults = @{
    lon = '77.59'; lat = '12.97'; sport = 'NULL'; courtType = 'NULL'
    anchor = "'2030-06-01 00:00:00+00'"; readAt = "'2030-06-01 00:00:00+00'"
    minPrice = 'NULL'; maxPrice = 'NULL'; radius = '5000'; amenities = "''"
    priceOrder = '0'; afterMissing = '-1'; afterPrice = '0'; afterDistance = '0'
    afterVenue = 'NULL'; limit = '21'
}
$workloads = [ordered]@{
    dense = @{}
    sparse = @{ lon = '78.49'; lat = '13.63'; radius = '2500' }
    combined = @{
        sport = "'8f50e8a6-b983-498c-b2b4-502534a08304'"; courtType = "'TURF'"
        amenities = "'LIGHTING,PARKING'"; minPrice = '20000'; maxPrice = '100000'
        priceOrder = '1'; radius = '10000'
    }
    wide = @{ radius = '50000' }
}
$phases = if ($CompareIndex -eq 'none') { @('current') } else { @('baseline', "$CompareIndex-index") }

'SELECT version(), public.PostGIS_Lib_Version();'
'SHOW shared_buffers;'
foreach ($phase in $phases) {
    if ($phase -ne 'baseline' -and $phase -ne 'current') {
        'BEGIN;'
        if ($CompareIndex -eq 'offers') {
            'CREATE INDEX benchmark_offers_covering_idx ON search.indicative_offers (court_id, sport_id, starts_at) INCLUDE (price_paise, fresh_until);'
            "SELECT pg_size_pretty(pg_relation_size('search.benchmark_offers_covering_idx')) AS candidate_size;"
        } else {
            "CREATE INDEX benchmark_active_courts_type_idx ON catalog.courts (venue_id, resource_type, id) WHERE status = 'ACTIVE';"
            "SELECT pg_size_pretty(pg_relation_size('catalog.benchmark_active_courts_type_idx')) AS candidate_size;"
        }
    }
    foreach ($name in $workloads.Keys) {
        $values = $defaults.Clone()
        foreach ($entry in $workloads[$name].GetEnumerator()) { $values[$entry.Key] = $entry.Value }
        $statement = [regex]::Replace($query, '(?<!:):([A-Za-z][A-Za-z0-9]*)', {
            param($match)
            $key = $match.Groups[1].Value
            if (-not $values.ContainsKey($key)) { throw "No benchmark value for $key" }
            return $values[$key]
        })
        "SELECT '$phase/$name/example';"
        "EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, FORMAT JSON) $statement;"
        for ($sample = 1; $sample -le $Samples; $sample++) {
            "SELECT '$phase/$name/$sample';"
            "EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, FORMAT JSON) $statement;"
        }
    }
    if ($phase -ne 'baseline' -and $phase -ne 'current') { 'ROLLBACK;' }
}
