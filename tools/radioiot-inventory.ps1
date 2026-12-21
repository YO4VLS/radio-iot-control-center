param([string]$IpAddress, [string]$OutputPath = (Join-Path $PWD 'radioiot-host.tsv'))
$ErrorActionPreference = 'Stop'
# Explicit local snapshot. No server, network scan, remote commands or elevation.
function Cell([string]$s) {
    if ($null -eq $s) { return '' }
    return (($s -replace '[\x00-\x1f\x7f]', ' ') -replace '\s+', ' ').Trim().Substring(0,[Math]::Min(180,(($s -replace '[\x00-\x1f\x7f]', ' ') -replace '\s+', ' ').Trim().Length))
}
$adapters = @(Get-NetIPAddress -AddressFamily IPv4 | Where-Object {
    $_.IPAddress -match '^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.)' -and $_.AddressState -eq 'Preferred'
})
if (-not $IpAddress) {
    if ($adapters.Count -ne 1) {
        $adapters | Select-Object IPAddress,InterfaceAlias | Format-Table
        Write-Host 'Run again with -IpAddress <your LAN IPv4>.'
        exit 1
    }
    $IpAddress = $adapters[0].IPAddress
}
$selected = @($adapters | Where-Object IPAddress -eq $IpAddress)
if ($selected.Count -ne 1) { throw 'Choose an existing private local IPv4.' }
$nic = Get-NetAdapter -InterfaceIndex $selected[0].InterfaceIndex -ErrorAction SilentlyContinue
$mac = if($nic) {$nic.MacAddress} else {''}
$os = (Get-CimInstance Win32_OperatingSystem).Caption
$cs = Get-CimInstance Win32_ComputerSystem
$lines = [System.Collections.Generic.List[string]]::new()
$lines.Add('RADIOIOT-HOSTS/1')
$lines.Add((@('HOST',$IpAddress,(Cell $env:COMPUTERNAME),(Cell $os),(Cell $mac),(Cell "$($cs.Manufacturer) $($cs.Model)") ) -join "`t"))
# USB device description, generic VID/PID only. Never export instance IDs/serial numbers.
$devices = @(Get-PnpDevice -PresentOnly | Where-Object { $_.InstanceId -match '^USB\\VID_([0-9A-Fa-f]{4})&PID_([0-9A-Fa-f]{4})' })
foreach($d in $devices | Select-Object -First 60) {
    if($d.InstanceId -match '^USB\\VID_([0-9A-Fa-f]{4})&PID_([0-9A-Fa-f]{4})') {
        $vidpid = $Matches[1] + ':' + $Matches[2]
        $vendor = ''
        try {$vendor = (Get-PnpDeviceProperty -InstanceId $d.InstanceId -KeyName 'DEVPKEY_Device_Manufacturer' -ErrorAction Stop).Data} catch {}
        $lines.Add((@('USB',$IpAddress,(Cell $d.FriendlyName),(Cell $vidpid),(Cell $vendor)) -join "`t"))
    }
}
# Allow-listed amateur-radio/SDR programs, not arbitrary process list or command lines.
$known = '^(wires[-_ ]?x.*|WiresX.*|WSJT[-_ ]?X|JTDX|fldigi|flrig|rigctld|rotctld|SDRSharp|SDR\+\+|sdrpp|SDRConsole|SDR\s*Console|HDSDR|SDRuno|Direwolf|VARA.*|Winlink.*|MMDVMHost|svxlink|rtl_tcp|rtl_433|GridTracker|JS8Call|MMSSTV|SatDump|FreeDV.*|DigiPan|HamRadioDeluxe|HRD.*)$'
Get-Process | Where-Object ProcessName -match $known | Select-Object -ExpandProperty ProcessName -Unique | Select-Object -First 20 | ForEach-Object {
    $lines.Add((@('APP',$IpAddress,(Cell $_)) -join "`t"))
}
$lines | Set-Content -Encoding UTF8 -LiteralPath $OutputPath
Write-Host "Created $OutputPath. Import in Radio & IoT > Network Scanner > Import inventory. No network service was started."
