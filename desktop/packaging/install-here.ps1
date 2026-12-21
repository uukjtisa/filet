# Installs a freshly built Filet Desktop Network Tool MSI over the copy installed on this machine.
# Run by the Gradle task installHere after packageMsi / packageExe; see desktop/build.gradle.kts.
#
#  - Per user only. A copy installed for all users (Program Files) needs an administrator to
#    change, so it is reported and left alone, and the build still succeeds.
#  - The open app is asked to quit through its door (SingleInstance: instance.door in its settings
#    folder), the way Turn off does, so its drives close and it says goodbye to the network; a copy
#    with no door (built before it) is closed through its window. It is opened again afterwards -
#    sharing again if it was sharing, which is read from whether it had a listening port.
#  - The class archives in the install (app\fdnt*.jsa) go, so a rebuild of the same commit makes its
#    own instead of mapping the last one's.
#  - The installed copy is removed first, then the new one installed. A rebuild keeps its version
#    number, and an MSI of an already installed version changes nothing.
#  - The tool was called Filet Desktop before; a copy still running under that name is closed and
#    reopened the same way, as the new one.
param([Parameter(Mandatory = $true)][string]$Msi)
$ErrorActionPreference = 'Stop'

$Upgrade = '{8E3C4C2A-6A5E-4D13-9B0F-7A2D1C4E5F60}'   # windows.upgradeUuid in build.gradle.kts
$Name = 'Filet Desktop Network Tool'                     # packageName in build.gradle.kts
$OldName = 'Filet Desktop'
$installer = New-Object -ComObject WindowsInstaller.Installer

function Installed {
    $list = $installer.RelatedProducts($Upgrade)
    for ($k = 0; $k -lt $list.Count; $k++) { $list.Item($k) }
}
function Info($code, $name) { try { $installer.ProductInfo($code, $name) } catch { '' } }

foreach ($p in @(Installed)) {
    if ((Info $p 'AssignmentType') -eq '1') {
        Write-Host "install-here: $Name is installed for all users ($p). Remove that copy once from Settings > Apps; it needs an administrator. Builds then install per user on their own. Nothing installed."
        exit 0
    }
}

function Knock([string]$Ask) {
    $door = Join-Path $env:LOCALAPPDATA "$Name Data\instance.door"
    if (-not (Test-Path -LiteralPath $door)) { return $false }
    $port, $token = (Get-Content -LiteralPath $door -Raw).Trim().Split(' ')
    try {
        $c = New-Object System.Net.Sockets.TcpClient
        $c.Connect('127.0.0.1', [int]$port)
        $s = $c.GetStream()
        $w = New-Object System.IO.StreamWriter($s); $w.Write("$Ask $token`n"); $w.Flush()
        $answer = (New-Object System.IO.StreamReader($s)).ReadLine()
        $c.Close()
        return $answer -eq 'ok'
    } catch { return $false }
}

$running = @(Get-Process -Name $Name, $OldName -ErrorAction SilentlyContinue)
$sharing = $false
foreach ($r in $running) {
    # The share's server listens on the network; the one-copy door listens on loopback only and says nothing.
    if (Get-NetTCPConnection -State Listen -OwningProcess $r.Id -ErrorAction SilentlyContinue | Where-Object { $_.LocalAddress -notin '127.0.0.1', '::1' }) { $sharing = $true }
}
$asked = if ($running.Count -gt 0) { Knock 'QUIT' } else { $false }
if (-not $asked) { foreach ($r in $running) { [void]$r.CloseMainWindow() } }
foreach ($r in $running) {
    # The window closes at once; the network goodbyes after it are capped at a few seconds.
    if (-not $r.WaitForExit(20000)) { Stop-Process -Id $r.Id -Force }
}

foreach ($p in @(Installed)) {
    $x = Start-Process msiexec.exe -ArgumentList "/x $p /qn /norestart" -Wait -PassThru
    if ($x.ExitCode -notin 0, 3010, 1605) { throw "install-here: removing $p failed with $($x.ExitCode)" }
}

$log = Join-Path $env:TEMP 'filet-desktop-network-tool-install-here.log'
$i = Start-Process msiexec.exe -ArgumentList "/i `"$Msi`" /qn /norestart /l*v `"$log`"" -Wait -PassThru
if ($i.ExitCode -notin 0, 3010) { throw "install-here: installing failed with $($i.ExitCode). Log: $log" }

$now = @(Installed) | Select-Object -First 1
$version = Info $now 'VersionString'
$dir = Info $now 'InstallLocation'
if (-not $dir) { $dir = Join-Path $env:LOCALAPPDATA $Name }
$exe = Join-Path $dir "$Name.exe"
Write-Host "install-here: $Name $version installed at $dir"
Get-ChildItem -LiteralPath (Join-Path $dir 'app') -Filter 'fdnt*.jsa*' -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue

if ($running.Count -gt 0 -and (Test-Path -LiteralPath $exe)) {
    if ($sharing) { Start-Process -FilePath $exe -ArgumentList '--share' } else { Start-Process -FilePath $exe }
    Write-Host ("install-here: reopened" + $(if ($sharing) { ', sharing again' } else { '' }))
}
