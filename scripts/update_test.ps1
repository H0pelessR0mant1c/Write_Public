# The update test that runs for every Windows build (proposed criterion for taking "beta" off):
#   1. silently install the previous release from the public Hugging Face repository (checked against its SHA256SUMS),
#   2. put a sample library where Write keeps its data,
#   3. silently install this build over it,
#   4. check the library is byte-for-byte intact, the new Write.exe is there, and only one Write is in Apps.
# Made-up sample files only; nothing personal. Fails the job if any check fails, so a build that would harm a library
# isn't published.
$ErrorActionPreference = 'Stop'
$repo = if ($env:HF_REPO) { $env:HF_REPO } else { 'H0pelessR0mant1c/write-releases' }
$version = (Select-String -Path desktopApp/build.gradle.kts -Pattern 'packageVersion = "(.+)"').Matches[0].Groups[1].Value
$new = Get-ChildItem desktopApp/build/installer/*-setup.exe | Select-Object -First 1
if (-not $new) { throw "no installer was built" }

# The newest released version before this one.
$tree = Invoke-RestMethod "https://huggingface.co/api/models/$repo/tree/main/windows"
$prev = $tree | Where-Object { $_.type -eq 'directory' } | ForEach-Object { Split-Path $_.path -Leaf } |
    Where-Object { [version]$_ -lt [version]$version } | Sort-Object { [version]$_ } | Select-Object -Last 1
if (-not $prev) { Write-Host "No earlier release to update from; skipping."; exit 0 }
Write-Host "Updating from $prev to $version"
$base = "https://huggingface.co/$repo/resolve/main/windows/$prev"
$old = Join-Path $env:RUNNER_TEMP "Write-$prev-setup.exe"
Invoke-WebRequest "$base/Write-$prev-setup.exe" -OutFile $old
$sums = (Invoke-WebRequest "$base/SHA256SUMS.txt").Content
$want = ($sums -split "`n" | Where-Object { $_ -match "Write-$prev-setup.exe" }) -replace '\s.*$', ''
$got = (Get-FileHash $old -Algorithm SHA256).Hash.ToLower()
if ($want.Trim() -ne $got) { throw "the previous installer doesn't match its published checksum" }

function Install($exe) {
    $p = Start-Process $exe -ArgumentList '/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART' -Wait -PassThru
    if ($p.ExitCode -ne 0) { throw "installer $exe exited with $($p.ExitCode)" }
}
Install $old

# A sample library where Write keeps it, with files of every kind of size.
$lib = Join-Path $env:LOCALAPPDATA 'Write Library'
New-Item -ItemType Directory -Force (Join-Path $lib 'library\blob\ab') | Out-Null
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
foreach ($f in @('library\keyring.wk', 'library\notes.wr', 'library\blob\ab\sample.wb', 'ui.json')) {
    $bytes = New-Object byte[] (Get-Random -Minimum 10 -Maximum 300000); $rng.GetBytes($bytes)
    [IO.File]::WriteAllBytes((Join-Path $lib $f), $bytes)
}
$before = Get-ChildItem $lib -Recurse -File | ForEach-Object { "$($_.FullName.Substring($lib.Length))=$((Get-FileHash $_.FullName).Hash)" } | Sort-Object

Install $new.FullName

$after = Get-ChildItem $lib -Recurse -File | ForEach-Object { "$($_.FullName.Substring($lib.Length))=$((Get-FileHash $_.FullName).Hash)" } | Sort-Object
if (Compare-Object $before $after) { Compare-Object $before $after | Format-Table | Out-String | Write-Host; throw "the library changed during the update" }
Write-Host "Library intact: $($after.Count) files"

$exe = Join-Path $env:LOCALAPPDATA 'Programs\Write\Write.exe'
if (-not (Test-Path $exe)) { $exe = Join-Path ${env:ProgramFiles} 'Write\Write.exe' }
if (-not (Test-Path $exe)) { throw "Write.exe isn't installed after the update" }

$apps = @('HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*', 'HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*',
    'HKLM:\Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\*') |
    ForEach-Object { Get-ItemProperty $_ -ErrorAction SilentlyContinue } | Where-Object { $_.DisplayName -eq 'Write' }
if (@($apps).Count -ne 1) { throw "expected one Write in Apps, found $(@($apps).Count)" }
if ($apps.DisplayVersion -and $apps.DisplayVersion -ne $version) { throw "Apps shows Write $($apps.DisplayVersion), expected $version" }
Write-Host "Update test passed: $prev -> $version, one Write in Apps, library untouched."
