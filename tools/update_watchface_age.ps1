# Puts the current age into the Hauntspan watch face (the age is baked into the face; spec wear WR-4).
# Pulls the pumpkin and always-on images the phone last sent to the watch, rebuilds the face and
# installs it. Run when the age on the phone changes. The watch must be connected over wireless ADB.
#
#   .\tools\update_watchface_age.ps1 -Watch 192.168.1.5:44307
param(
    [Parameter(Mandatory = $true)][string]$Watch,
    [string]$Adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path $Adb)) {
    $sdk = ((Select-String "$root\local.properties" -Pattern '^sdk.dir=(.*)$').Matches.Groups[1].Value) -replace '\\:', ':' -replace '\\\\', '\'
    $Adb = Join-Path $sdk "platform-tools\adb.exe"
}
$res = "$root\watchface\src\main\res\drawable-nodpi"
foreach ($pair in @(@("pumpkin.png", "pumpkin_age.png"), @("ambient_age.png", "ambient_age.png"))) {
    cmd /c "`"$Adb`" -s $Watch exec-out run-as com.watchage.debug cat files/$($pair[0]) > `"$res\$($pair[1])`""
    if ((Get-Item "$res\$($pair[1])").Length -lt 1000) { throw "The watch has no $($pair[0]) yet: open Hauntspan on the phone first." }
}
python "$root\tools\make_face_flicker.py"     # the flicker dims only the age, so it follows its shape
& "$root\gradlew.bat" -p $root :watchface:assembleDebug --console=plain -q
& $Adb -s $Watch install -r "$root\watchface\build\outputs\apk\debug\watchface-debug.apk"
Write-Host "Watch face updated. If it does not change, pick another face and then Hauntspan again."
