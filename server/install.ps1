<#
.SYNOPSIS
  localStorage server installer - Windows.

.DESCRIPTION
  Right-click > "Run with PowerShell", or from an admin PowerShell:
      powershell -ExecutionPolicy Bypass -File .\install.ps1
      powershell -ExecutionPolicy Bypass -File .\install.ps1 -StorageRoot D:\Photos -Hostname storage.example.com

  Safe to re-run to update (your data\ and .env are kept).
  1. Installs Python 3.10+ with winget if it is missing
  2. Copies the backend to the install dir and builds a virtualenv
  3. Writes .env (shared folder + port) and pairs the server (API key + login PIN)
  4. Registers a Windows service (NSSM) that starts on boot and restarts on failure
     (falls back to a Scheduled Task if NSSM cannot be downloaded)
  5. Opens the port on the Private network profile
  6. Optional: installs cloudflared and a service for a named Cloudflare Tunnel
#>
[CmdletBinding()]
param(
    [string]$InstallDir  = (Join-Path $env:ProgramData 'LocalStorage'),
    [string]$StorageRoot = '',
    [int]$Port           = 0,
    [string]$Pin         = '',
    [double]$QuotaGB     = -1,
    [switch]$Console,
    [string]$Hostname    = '',
    [string]$TunnelName  = 'storage-tunnel',
    [switch]$NoService
)

$ErrorActionPreference = 'Stop'
$ProgressPreference    = 'SilentlyContinue'   # makes Invoke-WebRequest much faster

function Say($m)  { Write-Host "==> $m" -ForegroundColor Cyan }
function Warn($m) { Write-Host "warning: $m" -ForegroundColor Yellow }
function Fail($m) { Write-Host "error: $m" -ForegroundColor Red; throw $m }

# ---- elevate ----------------------------------------------------------------------------------
$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Say 'Administrator rights are needed (service + firewall). Re-launching elevated...'
    $argList = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$PSCommandPath`"")
    foreach ($kv in $PSBoundParameters.GetEnumerator()) {
        if ($kv.Value -is [switch]) { if ($kv.Value.IsPresent) { $argList += "-$($kv.Key)" } }
        else { $argList += "-$($kv.Key)"; $argList += "`"$($kv.Value)`"" }
    }
    Start-Process -FilePath 'powershell.exe' -ArgumentList $argList -Verb RunAs -Wait
    exit
}

$Src = Join-Path $PSScriptRoot 'backend'
if (-not (Test-Path (Join-Path $Src 'main.py'))) { Fail 'backend\ folder not found next to install.ps1' }
if (-not $StorageRoot) { $StorageRoot = Join-Path $env:USERPROFILE 'localStorage' }

$BackendDir = Join-Path $InstallDir 'backend'
$VenvDir    = Join-Path $InstallDir 'venv'
$LogDir     = Join-Path $InstallDir 'logs'
$VenvPython = Join-Path $VenvDir 'Scripts\python.exe'

# ---- 1. Python --------------------------------------------------------------------------------
function Find-Python {
    foreach ($cand in @(@('py', '-3'), @('python'), @('python3'))) {
        $exe = Get-Command $cand[0] -ErrorAction SilentlyContinue
        if (-not $exe) { continue }
        $extra = @(); if ($cand.Count -gt 1) { $extra = $cand[1..($cand.Count - 1)] }
        try {
            $ver = & $exe.Source @extra -c "import sys; print('%d.%d' % sys.version_info[:2])" 2>$null
            if ($LASTEXITCODE -eq 0 -and [version]$ver -ge [version]'3.10') {
                return ,(@($exe.Source) + $extra)
            }
        } catch { }
    }
    return $null
}

$py = Find-Python
if (-not $py) {
    $winget = Get-Command winget -ErrorAction SilentlyContinue
    if (-not $winget) { Fail 'Python 3.10+ is required. Install it from https://www.python.org/downloads/ (tick "Add python.exe to PATH") and re-run.' }
    Say 'Installing Python 3.12 with winget...'
    & winget install --id Python.Python.3.12 -e --silent --accept-package-agreements --accept-source-agreements | Out-Null
    $env:Path = [Environment]::GetEnvironmentVariable('Path', 'Machine') + ';' + [Environment]::GetEnvironmentVariable('Path', 'User')
    $py = Find-Python
    if (-not $py) { Fail 'Python was installed but is not on PATH yet. Open a NEW admin PowerShell and re-run this script.' }
}
$pyExe = $py[0]; $pyArgs = @(); if ($py.Count -gt 1) { $pyArgs = $py[1..($py.Count - 1)] }
Say ("Using " + (& $pyExe @pyArgs --version))

# ---- 2. Files + virtualenv --------------------------------------------------------------------
Say "Installing backend to $InstallDir"
New-Item -ItemType Directory -Force -Path $BackendDir, $LogDir | Out-Null

# Stop a running copy first so files are not locked on update.
$existingSvc = Get-Service -Name 'LocalStorageServer' -ErrorAction SilentlyContinue
if ($existingSvc -and $existingSvc.Status -eq 'Running') { Stop-Service 'LocalStorageServer' -Force }
Stop-ScheduledTask -TaskName 'LocalStorageServer' -ErrorAction SilentlyContinue

Get-ChildItem -Path $Src -Force | Where-Object { $_.Name -notin @('data', 'venv', '.env', '__pycache__') } |
    ForEach-Object { Copy-Item -Path $_.FullName -Destination $BackendDir -Recurse -Force }

if (-not (Test-Path $VenvPython)) {
    & $pyExe @pyArgs -m venv $VenvDir
    if ($LASTEXITCODE -ne 0) { Fail 'could not create a virtualenv' }
}
Say 'Installing Python dependencies (first run takes a minute)...'
& $VenvPython -m pip install -q --upgrade pip
& $VenvPython -m pip install -q -r (Join-Path $BackendDir 'requirements.txt')
if ($LASTEXITCODE -ne 0) { Fail 'pip install failed' }

# ---- 3. Config + pairing ----------------------------------------------------------------------
$envFile = Join-Path $BackendDir '.env'
$storageGiven = $PSBoundParameters.ContainsKey('StorageRoot')
if (-not (Test-Path $envFile) -or $Port -ne 0 -or $storageGiven) {
    if ($Port -eq 0) { $Port = 8000 }
    $lines = @("STORAGE_ROOT=$StorageRoot", 'HOST=0.0.0.0', "PORT=$Port")
    [System.IO.File]::WriteAllLines($envFile, $lines)   # UTF-8 without BOM (python-dotenv-safe)
}
$envMap = @{}
Get-Content $envFile | ForEach-Object { if ($_ -match '^\s*([A-Z_]+)\s*=\s*(.*)$') { $envMap[$Matches[1]] = $Matches[2].Trim() } }
$Port        = [int]$envMap['PORT']
$StorageRoot = $envMap['STORAGE_ROOT']

New-Item -ItemType Directory -Force -Path $StorageRoot, (Join-Path $BackendDir 'data') | Out-Null

$ApiKey = $null
$credFile = Join-Path $BackendDir 'data\credentials.json'
$Cli = Join-Path $BackendDir 'localstorage_cli.py'
Set-Content -Path (Join-Path $InstallDir 'localstorage.cmd') -Encoding ASCII -Value "@`"$VenvPython`" `"$Cli`" %*"
$env:PORT = "$Port"

# First run: a setup page in the browser (drive space, limit, PIN, QR). -Console asks here instead.
if (-not (Test-Path $credFile) -and -not $env:CI) {
    if (-not $Console -and -not $Pin -and $QuotaGB -lt 0) {
        & $VenvPython $Cli setup --gui
        if ($LASTEXITCODE -ne 0) { Fail 'setup was not completed' }
        $GuiDone = $true
        Get-Content $envFile | ForEach-Object { if ($_ -match '^STORAGE_ROOT=(.*)$') { $StorageRoot = $Matches[1] } }
    } else {
        & $VenvPython $Cli disks
        if ($QuotaGB -lt 0) { $q = Read-Host 'Storage limit in GB (Enter = no limit)'; if ($q) { $QuotaGB = [double]$q } }
        if (-not $Pin) { $Pin = Read-Host 'PIN, 6 or more digits (Enter = random)' }
    }
}
if ($QuotaGB -ge 0) { & $VenvPython $Cli quota --set $QuotaGB | Out-Null }
if (Test-Path $credFile) {
    Say 'Already paired - keeping existing API key and PIN'
} else {
    if (-not $Pin) { $Pin = & $VenvPython -c "import secrets; print(f'{secrets.randbelow(10**6):06d}')" }
    if ($Pin -notmatch '^\d{6,}$') { Fail '-Pin must be 6 or more digits' }
    Say 'Pairing'
    Push-Location $BackendDir
    try { $ApiKey = (& $VenvPython -c "import sys, auth; print(auth.pair(sys.argv[1]))" $Pin | Select-Object -Last 1).Trim() }
    finally { Pop-Location }
    if (-not $ApiKey) { Fail 'pairing failed' }
}
# Only Administrators and SYSTEM may read the data folder (it holds the JWT signing secret).
& icacls (Join-Path $BackendDir 'data') /inheritance:r /grant:r '*S-1-5-32-544:(OI)(CI)F' '*S-1-5-18:(OI)(CI)F' | Out-Null

# ---- helpers: NSSM ----------------------------------------------------------------------------
function Get-Nssm {
    $known = @('C:\nssm\nssm.exe', (Join-Path $InstallDir 'nssm.exe'))
    foreach ($k in $known) { if (Test-Path $k) { return $k } }
    $cmd = Get-Command nssm -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    try {
        Say 'Downloading NSSM (service wrapper)...'
        $zip = Join-Path $env:TEMP 'nssm.zip'
        Invoke-WebRequest -Uri 'https://nssm.cc/release/nssm-2.24.zip' -OutFile $zip -UseBasicParsing
        $tmp = Join-Path $env:TEMP 'nssm-extract'
        if (Test-Path $tmp) { Remove-Item $tmp -Recurse -Force }
        Expand-Archive -Path $zip -DestinationPath $tmp -Force
        $arch = if ([Environment]::Is64BitOperatingSystem) { 'win64' } else { 'win32' }
        Copy-Item (Join-Path $tmp "nssm-2.24\$arch\nssm.exe") (Join-Path $InstallDir 'nssm.exe') -Force
        return (Join-Path $InstallDir 'nssm.exe')
    } catch {
        Warn "NSSM download failed ($($_.Exception.Message))."
        return $null
    }
}

function Install-NssmService($nssm, $name, $exe, $arguments, $workDir, $logPrefix) {
    # nssm writes to stderr for harmless things (e.g. 'service not found'); don't let that abort us.
    $prevEap = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
    try {
    & $nssm stop $name 2>$null | Out-Null
    & $nssm remove $name confirm 2>$null | Out-Null
    & $nssm install $name $exe $arguments | Out-Null
    & $nssm set $name AppDirectory $workDir | Out-Null
    & $nssm set $name Start SERVICE_AUTO_START | Out-Null
    & $nssm set $name AppStdout (Join-Path $LogDir "$logPrefix.log") | Out-Null
    & $nssm set $name AppStderr (Join-Path $LogDir "$logPrefix.err.log") | Out-Null
    & $nssm set $name AppRotateFiles 1 | Out-Null
    & $nssm set $name AppRotateBytes 5242880 | Out-Null
    & $nssm set $name AppExit Default Restart | Out-Null
    & $nssm set $name AppRestartDelay 3000 | Out-Null
    & $nssm start $name | Out-Null
    } finally { $ErrorActionPreference = $prevEap }
}

# ---- 4. Service -------------------------------------------------------------------------------
$uvicornArgs = "-m uvicorn main:app --host 0.0.0.0 --port $Port"
if ($NoService) {
    $run = Join-Path $InstallDir 'run.ps1'
    "Set-Location '$BackendDir'; & '$VenvPython' $uvicornArgs" | Set-Content -Path $run -Encoding UTF8
    Say "No service created. Start the server with: powershell -File `"$run`""
} else {
    $nssm = Get-Nssm
    if ($nssm) {
        Say 'Registering Windows service "LocalStorageServer"'
        Install-NssmService $nssm 'LocalStorageServer' $VenvPython $uvicornArgs $BackendDir 'server'
    } else {
        Say 'Registering a Scheduled Task instead (starts at boot, restarts on failure)'
        $action  = New-ScheduledTaskAction -Execute $VenvPython -Argument $uvicornArgs -WorkingDirectory $BackendDir
        $trigger = New-ScheduledTaskTrigger -AtStartup
        $settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable `
            -RestartCount 99 -RestartInterval (New-TimeSpan -Minutes 1) -ExecutionTimeLimit ([TimeSpan]::Zero)
        Register-ScheduledTask -TaskName 'LocalStorageServer' -Action $action -Trigger $trigger -Settings $settings `
            -User 'SYSTEM' -RunLevel Highest -Force | Out-Null
        Start-ScheduledTask -TaskName 'LocalStorageServer'
    }

    $healthy = $false
    for ($i = 0; $i -lt 30; $i++) {
        try { Invoke-RestMethod -Uri "http://127.0.0.1:$Port/health" -TimeoutSec 2 | Out-Null; $healthy = $true; break }
        catch { Start-Sleep -Seconds 1 }
    }
    if ($healthy) { Say "Server is up on port $Port" } else { Warn "server did not answer /health yet - see $LogDir\server.err.log" }

    Say "Opening port $Port to your Private (home) network in Windows Firewall"
    Get-NetFirewallRule -DisplayName 'LocalStorage Server' -ErrorAction SilentlyContinue | Remove-NetFirewallRule
    New-NetFirewallRule -DisplayName 'LocalStorage Server' -Direction Inbound -Protocol TCP -LocalPort $Port `
        -Action Allow -Profile Private | Out-Null
}

# ---- 5. Cloudflare Tunnel (optional) ----------------------------------------------------------
if ($Hostname) {
    Say "Setting up Cloudflare Tunnel for $Hostname"
    $cf = Join-Path $InstallDir 'cloudflared.exe'
    if (-not (Test-Path $cf)) {
        $existing = Get-Command cloudflared -ErrorAction SilentlyContinue
        if ($existing) { $cf = $existing.Source }
        else {
            $asset = if ([Environment]::Is64BitOperatingSystem) { 'cloudflared-windows-amd64.exe' } else { 'cloudflared-windows-386.exe' }
            Invoke-WebRequest -UseBasicParsing -OutFile $cf -Uri "https://github.com/cloudflare/cloudflared/releases/latest/download/$asset"
        }
    }
    $cfHome = Join-Path $env:USERPROFILE '.cloudflared'
    if (-not (Test-Path (Join-Path $cfHome 'cert.pem'))) {
        Write-Host "`nA browser window will open once: pick your domain and click Authorize.`n"
        & $cf tunnel login
        if ($LASTEXITCODE -ne 0) { Fail 'cloudflared login failed' }
    }
    $tid = $null
    $list = (& $cf tunnel list -o json 2>$null) | ConvertFrom-Json
    if ($list) { $found = $list | Where-Object { $_.name -eq $TunnelName } | Select-Object -First 1; if ($found) { $tid = $found.id } }
    if (-not $tid) {
        & $cf tunnel create $TunnelName | Out-Null
        $list = (& $cf tunnel list -o json) | ConvertFrom-Json
        $tid = ($list | Where-Object { $_.name -eq $TunnelName } | Select-Object -First 1).id
    }
    if (-not $tid) { Fail "could not determine the tunnel id for $TunnelName" }
    try { & $cf tunnel route dns --overwrite-dns $TunnelName $Hostname | Out-Null } catch { Warn 'DNS route failed (it may already exist)' }

    # SYSTEM cannot see the user profile, so copy what the service needs next to the install.
    $cfDir = Join-Path $InstallDir 'cloudflared'
    New-Item -ItemType Directory -Force -Path $cfDir | Out-Null
    Copy-Item (Join-Path $cfHome "$tid.json") $cfDir -Force
    $cfg = @(
        "tunnel: $tid",
        "credentials-file: $($cfDir -replace '\\','/')/$tid.json",
        'ingress:',
        "  - hostname: $Hostname",
        "    service: http://localhost:$Port",
        '  - service: http_status:404'
    )
    $cfgPath = Join-Path $cfDir 'config.yml'
    [System.IO.File]::WriteAllLines($cfgPath, $cfg)
    & icacls $cfDir /inheritance:r /grant:r '*S-1-5-32-544:(OI)(CI)F' '*S-1-5-18:(OI)(CI)F' | Out-Null

    if (-not $NoService) {
        $nssm = Get-Nssm
        if ($nssm) {
            Install-NssmService $nssm 'LocalStorageTunnel' $cf "--no-autoupdate --config `"$cfgPath`" tunnel run" $cfDir 'tunnel'
            Say "Tunnel running: https://$Hostname"
        } else {
            Warn "Could not register the tunnel service. Run it manually: `"$cf`" --config `"$cfgPath`" tunnel run"
        }
    } else {
        Say "Start the tunnel with: `"$cf`" --config `"$cfgPath`" tunnel run"
    }
}

# ---- Summary ----------------------------------------------------------------------------------
$lanIp = (Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
    Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' -and $_.PrefixOrigin -ne 'WellKnown' } |
    Select-Object -First 1).IPAddress
Write-Host ''
Write-Host '==============================================================' -ForegroundColor Green
Write-Host ' localStorage server installed' -ForegroundColor Green
Write-Host '==============================================================' -ForegroundColor Green
Write-Host " Shared folder : $StorageRoot"
Write-Host " Local URL     : http://${lanIp}:$Port"
if ($Hostname) { Write-Host " Internet URL  : https://$Hostname" }
if ($ApiKey) {
    Write-Host ''
    Write-Host ' Enter these in the app setup screen. They are shown ONCE:'
    Write-Host "   API key    : $ApiKey" -ForegroundColor Yellow
    Write-Host "   Login PIN  : $Pin" -ForegroundColor Yellow
    $env:LOCALSTORAGE_API_KEY = $ApiKey; $env:LOCALSTORAGE_PIN = $Pin
    & $VenvPython $Cli qr
    Remove-Item Env:LOCALSTORAGE_API_KEY, Env:LOCALSTORAGE_PIN
} elseif ($GuiDone) {
    Write-Host ' Set up in the browser. Scan the QR code shown there with the app.'
} else {
    Write-Host " Already paired. Connect another phone: $InstallDir\localstorage.cmd qr"
}
Write-Host ''
Write-Host " Manage: Get-Service LocalStorageServer | Restart-Service      logs: $LogDir"
Write-Host '==============================================================' -ForegroundColor Green
if ($Host.Name -eq 'ConsoleHost' -and -not $env:CI) { Read-Host 'Press Enter to close' | Out-Null }
