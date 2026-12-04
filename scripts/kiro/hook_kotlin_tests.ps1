# Kiro hook (.kiro/hooks/on-save.json): after Kiro saves a Kotlin file, run that module's unit tests.
# Kiro passes the event as JSON on STDIN. Exit 0 = tests passed (stdout goes to the agent);
# exit 1 = tests failed (stderr goes to the agent). Every run is logged to build/kiro-hooks/hook.log.
$ErrorActionPreference = "Continue"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$logDir = Join-Path $root "build\kiro-hooks"
New-Item -ItemType Directory -Force $logDir | Out-Null
$log = Join-Path $logDir "hook.log"

$raw = [Console]::In.ReadToEnd()
$path = ""
if ($raw -match '"([^"]+\.kt)"') { $path = $Matches[1] -replace '\\\\', '\' }

# The module whose tests cover the saved file. A Kotlin file outside a module runs nothing.
$rel = $path.Replace('/', '\')
$module = $null
if ($rel -match '(^|\\)app\\src\\') { $module = ":app" }
elseif ($rel -match '(^|\\)wear\\src\\') { $module = ":wear" }

$stamp = Get-Date -Format "yyyy-MM-dd HH:mm:ss"
Add-Content $log "$stamp event received, file='$path', module='$module'"
if (-not $module) {
    Add-Content $log "$stamp no Kotlin module matched, nothing to run"
    Write-Output "Kiro hook: $path is not in a Kotlin module with unit tests; nothing to run."
    exit 0
}

$out = & (Join-Path $root "gradlew.bat") -p $root "$($module):testDebugUnitTest" --console=plain -q 2>&1 | Out-String
$code = $LASTEXITCODE
Add-Content $log "$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') $module testDebugUnitTest exit $code"
if ($code -eq 0) {
    Write-Output "Kiro hook: $module unit tests passed after saving $path."
    exit 0
}
[Console]::Error.WriteLine("Kiro hook: $module unit tests FAILED after saving $path.`n" + ($out -split "`n" | Select-Object -Last 40 | Out-String))
exit 1
