# Writes packaging/fdnt.classlist: the classes the window loads up to its first frame.
#
# It starts the app once, against an empty settings folder so no share or drive of this PC is
# touched, with -XX:DumpLoadedClassList added to the settings of the window's own launcher
# ("Filet Desktop.cfg"), waits for the first frame (its line in starts.txt), and closes it. The
# launcher's settings are put back and the empty folder is removed afterwards. -App takes a folder
# built by createDistributable as well as an install; an installed copy may stay open meanwhile.
param([string]$App = (Join-Path $env:LOCALAPPDATA 'Filet Desktop Network Tool'))
$ErrorActionPreference = 'Stop'
$name = 'Filet Desktop Network Tool'
$out = Join-Path $PSScriptRoot 'fdnt.classlist'
$list = Join-Path $env:TEMP 'fdnt-train.classlist'
$data = Join-Path $env:TEMP 'fdnt-train'
$exe = Join-Path $App "$name.exe"
$cfg = Join-Path $App 'app\Filet Desktop.cfg'
$was = Get-Content $cfg
$was | Where-Object { $_ -notmatch 'SharedArchiveFile' } |
    ForEach-Object { $_; if ($_ -like 'java-options=-Dskiko.library.path*') { "java-options=-XX:DumpLoadedClassList=$list" } } |
    Set-Content $cfg
Remove-Item $list, $data -Recurse -Force -ErrorAction SilentlyContinue
$starts = Join-Path $data "$name Data\starts.txt"
$psi = New-Object System.Diagnostics.ProcessStartInfo $exe
$psi.UseShellExecute = $false
$psi.EnvironmentVariables['LOCALAPPDATA'] = $data
$p = [Diagnostics.Process]::Start($psi)
try {
    $t = [Diagnostics.Stopwatch]::StartNew()
    while (-not (Test-Path $starts) -and $t.Elapsed.TotalSeconds -lt 60) { Start-Sleep -Milliseconds 200 }
    if (-not (Test-Path $starts)) { throw 'No first frame in 60 s.' }
    Start-Sleep -Seconds 3
} finally {
    & taskkill.exe /T /F /PID $p.Id 2>&1 | Out-Null
    Start-Sleep -Milliseconds 800
    Set-Content $cfg $was
    Remove-Item $data -Recurse -Force -ErrorAction SilentlyContinue
}
$head = @(
    '# The classes FDNT loads up to its first frame, for its class archive (CdsArchive).',
    '# Made by packaging/refresh-classlist.ps1 from a start of the installed app. A class missing here',
    '# still loads, from its jar; refresh it when the start-up code changes a lot.'
)
Set-Content $out ($head + (Get-Content $list)) -Encoding ascii
Remove-Item $list -Force
"fdnt.classlist: $((Get-Content $out).Count) lines"
