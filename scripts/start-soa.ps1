param(
    [string]$Jar,
    [switch]$BackendOnly
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'
if (!$Jar) {
    $Jar = (Get-ChildItem "$root\backend\target\badminton-booking-backend-*.jar" |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
}
$Jar = (Resolve-Path -LiteralPath $Jar).Path
$work = Join-Path $env:LOCALAPPDATA 'SmashCourt'
$logs = Join-Path $work 'soa'
New-Item -ItemType Directory -Path $logs -Force | Out-Null
if (!$env:DB_HOST) { $env:DB_HOST = '127.0.0.1' }
if (!$env:DB_PORT) { $env:DB_PORT = '5433' }
if (!$env:DB_USER) { $env:DB_USER = 'badminton' }
if (!$env:DB_NAME) { $env:DB_NAME = 'smashcourt_demo_soa' }
if (!$env:DB_PASSWORD) {
    $entry = Get-Content "$work\pgpass.conf" | Where-Object { $_.StartsWith('127.0.0.1:5433:*:badminton:') }
    if (!$entry -or $env:DB_HOST -ne '127.0.0.1' -or $env:DB_PORT -ne '5433') { throw 'Set DB_PASSWORD' }
    $env:DB_PASSWORD = $entry.Split(':',5)[4]
}
if ($env:DB_NAME -notmatch '^[a-zA-Z0-9_]+_soa$') { throw 'Use a separate database ending in _soa' }
$env:SPRING_DATASOURCE_URL = "jdbc:postgresql://$($env:DB_HOST):$($env:DB_PORT)/$($env:DB_NAME)"
$env:SPRING_DATASOURCE_USERNAME = $env:DB_USER
$env:SPRING_DATASOURCE_PASSWORD = $env:DB_PASSWORD
$env:SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE = '5'
$env:SOA_KEY = [guid]::NewGuid().ToString('N')
$env:SOA_COURT_URL = 'http://127.0.0.1:8181'
$env:SOA_PAYMENT_URL = 'http://127.0.0.1:8183'
$env:SERVER_ADDRESS = '127.0.0.1'
$env:PAYOS_ENABLED = 'false'
$env:AI_ENABLED = 'false'
$env:PAYMENT_MOCK_ENABLED = 'true'
$ports = [ordered]@{booking=8182; court=8181; payment=8183}
$busy = Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue | Where-Object { $_.LocalPort -in $ports.Values }
if ($busy) { throw "Port already in use: $($busy.LocalPort)" }
$started = @()
try {
    foreach ($role in $ports.Keys) {
        $env:SOA_ROLE = $role
        $env:SERVER_PORT = "$($ports[$role])"
        $env:SPRING_PROFILES_ACTIVE = "local,soa-$role"
        if ($role -eq 'booking') { $env:SPRING_PROFILES_ACTIVE += ',demo' }
        $process = Start-Process -WindowStyle Hidden -FilePath $java -WorkingDirectory $logs -ArgumentList @(
            '-Xms32m','-Xmx160m','-XX:+UseSerialGC','-XX:TieredStopAtLevel=1','-XX:ActiveProcessorCount=2',
            '-jar',('"' + $Jar + '"')) -RedirectStandardOutput "$logs\$role.log" -RedirectStandardError "$logs\$role.err" -PassThru
        $started += $process
        $ready = $false
        for ($i=0; $i -lt 100 -and !$process.HasExited; $i++) {
            Start-Sleep -Seconds 1
            try {
                $health = Invoke-RestMethod "http://127.0.0.1:$($ports[$role])/actuator/health" -TimeoutSec 3
                if ($health.status -eq 'UP') { $ready=$true; break }
            } catch { continue }
        }
        if (!$ready) { throw "Check $logs\$role.log" }
        Write-Output "$role $($ports[$role]) PID $($process.Id)"
    }
} catch {
    foreach ($process in $started) { if (!$process.HasExited) { $process.Kill() } }
    throw
}
if (!$BackendOnly) {
    $env:VITE_DEV_API_TARGET = 'http://127.0.0.1:8182'
    $env:VITE_SOA_DEMO = 'true'
    Set-Location "$root\frontend"
    npm.cmd run dev -- --host 127.0.0.1 --port 5180 --strictPort
}
