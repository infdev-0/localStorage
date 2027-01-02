<#
  Cleanly removes older localStorage server installs on Windows, before (or after) installing 4.0.
    powershell -ExecutionPolicy Bypass -File .\cleanup-old.ps1 -WhatIf          # only show what would happen
    powershell -ExecutionPolicy Bypass -File .\cleanup-old.ps1                  # remove services, tasks, firewall rules
    powershell -ExecutionPolicy Bypass -File .\cleanup-old.ps1 -RemoveTunnel    # also the CloudflaredTunnel service
  Your shared storage folder, settings and credentials are never deleted; leftover folders are listed at the end.
  Run it BEFORE installing the new version: it also removes an installed localStorage Server program.
#>
[CmdletBinding(SupportsShouldProcess)]
param([switch]$RemoveTunnel)
$ErrorActionPreference = 'Continue'

$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host 'Open PowerShell as Administrator and run this again.' -ForegroundColor Yellow
    exit 1
}

$services = @('StorageServer', 'LocalStorageServer')
if ($RemoveTunnel) { $services += @('LocalStorageTunnel', 'CloudflaredTunnel') }
foreach ($name in $services) {
    if ((Get-Service -Name $name -ErrorAction SilentlyContinue) -and $PSCmdlet.ShouldProcess($name, 'stop and delete service')) {
        sc.exe stop $name | Out-Null
        Start-Sleep -Seconds 2
        sc.exe delete $name | Out-Null
        Write-Host "removed service $name"
    }
}

if ((Get-ScheduledTask -TaskName 'LocalStorageServer' -ErrorAction SilentlyContinue) -and $PSCmdlet.ShouldProcess('LocalStorageServer', 'delete scheduled task')) {
    Stop-ScheduledTask -TaskName 'LocalStorageServer' -ErrorAction SilentlyContinue
    Unregister-ScheduledTask -TaskName 'LocalStorageServer' -Confirm:$false
    Write-Host 'removed scheduled task'
}

# Installed program (Setup.exe builds up to 3.x)
$key = 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\{B6B1B4C1-7C0A-4E9B-9B52-2D2F0F5A1C31}_is1'
$entry = Get-ItemProperty $key -ErrorAction SilentlyContinue
if ($entry -and $PSCmdlet.ShouldProcess($entry.DisplayName, 'uninstall')) {
    Start-Process -FilePath $entry.UninstallString.Trim('"') -ArgumentList '/VERYSILENT', '/NORESTART' -Wait
    Write-Host 'uninstalled the old program'
}

foreach ($rule in @('LocalStorage Server', 'Storage Server')) {
    $found = Get-NetFirewallRule -DisplayName $rule -ErrorAction SilentlyContinue
    if ($found -and $PSCmdlet.ShouldProcess($rule, 'remove firewall rule')) { $found | Remove-NetFirewallRule }
}

Write-Host ''
$port = Get-NetTCPConnection -LocalPort 8000 -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
if ($port) {
    $p = Get-Process -Id $port.OwningProcess -ErrorAction SilentlyContinue
    Write-Host "Port 8000 is still used by $($p.ProcessName) (pid $($port.OwningProcess)). Stop it before starting 4.0." -ForegroundColor Yellow
}
Write-Host 'Left in place (delete by hand once 4.0 works and you no longer need them):'
@("$env:ProgramData\localStorage", "$env:USERPROFILE\backend", 'C:\nssm') | Where-Object { Test-Path $_ } | ForEach-Object { Write-Host "  $_" }
