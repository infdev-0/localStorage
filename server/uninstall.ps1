<#
  Removes the localStorage services and firewall rule. Your shared storage folder is NEVER touched.
    powershell -ExecutionPolicy Bypass -File .\uninstall.ps1          # keep install dir (credentials, config)
    powershell -ExecutionPolicy Bypass -File .\uninstall.ps1 -Purge   # also delete it (this un-pairs the app)
#>
[CmdletBinding()]
param([string]$InstallDir = (Join-Path $env:ProgramData 'LocalStorage'), [switch]$Purge)
$ErrorActionPreference = 'Continue'

$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    $a = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$PSCommandPath`"", '-InstallDir', "`"$InstallDir`"")
    if ($Purge) { $a += '-Purge' }
    Start-Process powershell.exe -ArgumentList $a -Verb RunAs -Wait
    exit
}

$nssm = @('C:\nssm\nssm.exe', (Join-Path $InstallDir 'nssm.exe')) | Where-Object { Test-Path $_ } | Select-Object -First 1
foreach ($name in @('LocalStorageTunnel', 'LocalStorageServer')) {
    if ($nssm -and (Get-Service -Name $name -ErrorAction SilentlyContinue)) {
        & $nssm stop $name | Out-Null
        & $nssm remove $name confirm | Out-Null
        Write-Host "removed service $name"
    }
}
Stop-ScheduledTask -TaskName 'LocalStorageServer' -ErrorAction SilentlyContinue
Unregister-ScheduledTask -TaskName 'LocalStorageServer' -Confirm:$false -ErrorAction SilentlyContinue
Get-NetFirewallRule -DisplayName 'LocalStorage Server' -ErrorAction SilentlyContinue | Remove-NetFirewallRule

if ($Purge) { Remove-Item -Recurse -Force $InstallDir; Write-Host "deleted $InstallDir" }
else { Write-Host "kept $InstallDir (use -Purge to delete)" }
Write-Host 'Shared storage folder was not modified.'
