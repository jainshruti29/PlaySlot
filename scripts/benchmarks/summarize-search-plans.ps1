param(
    [Parameter(Mandatory)]
    [string]$Path
)

$ErrorActionPreference = 'Stop'
$raw = Get-Content -Raw -LiteralPath $Path
$pattern = '(?ms)^(?<phase>[\w-]+)/(?<workload>\w+)/(?<sample>\d+|example)\r?\n(?<json>\[.*?^\])'
$records = foreach ($match in [regex]::Matches($raw, $pattern)) {
    [pscustomobject]@{
        Phase = $match.Groups['phase'].Value
        Workload = $match.Groups['workload'].Value
        Sample = $match.Groups['sample'].Value
        Explain = ($match.Groups['json'].Value | ConvertFrom-Json)
    }
}
if (-not $records) { throw 'No labeled PostgreSQL plans found.' }

$records | Where-Object Sample -ne 'example' | Group-Object Phase, Workload | ForEach-Object {
    $plans = $_.Group
    $times = @($plans | ForEach-Object { $_.Explain.'Execution Time' } | Sort-Object)
    [pscustomobject]@{
        Phase = $plans[0].Phase
        Workload = $plans[0].Workload
        Samples = $times.Count
        P50Ms = $times[[Math]::Ceiling($times.Count * 0.50) - 1]
        P95Ms = $times[[Math]::Ceiling($times.Count * 0.95) - 1]
        SharedBlocks = [Math]::Round(($plans | ForEach-Object {
            $_.Explain.Plan.'Shared Hit Blocks' + $_.Explain.Plan.'Shared Read Blocks'
        } | Measure-Object -Average).Average)
    }
}
