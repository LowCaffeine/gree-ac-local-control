# ============================================================
#  AC Control - local controller for Gree-compatible ACs
#  Serves a control page to phones on your Wi-Fi and relays
#  commands to the ACs over UDP. No cloud, no Gree account.
# ============================================================

$Port      = 8080                      # web page port
$StaticIPs = @()                       # ACs to always try, e.g. @('192.168.x.y') (optional)
$GenKey    = 'a3K8Bx%2r8Y7#xDh'        # Gree's public default key
$NamesFile = Join-Path $PSScriptRoot 'ac-names.json'

$ErrorActionPreference = 'Stop'
$ACs   = @{}   # mac -> object with mac, ip, key
$Names = @{}   # mac -> friendly name

# ---------- crypto ----------
function Get-Aes([string]$key) {
  $a = [Security.Cryptography.Aes]::Create()
  $a.Mode    = [Security.Cryptography.CipherMode]::ECB
  $a.Padding = [Security.Cryptography.PaddingMode]::PKCS7
  $a.Key     = [Text.Encoding]::ASCII.GetBytes($key)
  return $a
}
function Enc([string]$key, [string]$text) {
  $a = Get-Aes $key
  $b = [Text.Encoding]::UTF8.GetBytes($text)
  [Convert]::ToBase64String($a.CreateEncryptor().TransformFinalBlock($b, 0, $b.Length))
}
function Dec([string]$key, [string]$b64) {
  $a = Get-Aes $key
  $b = [Convert]::FromBase64String($b64)
  [Text.Encoding]::UTF8.GetString($a.CreateDecryptor().TransformFinalBlock($b, 0, $b.Length))
}

# ---------- UDP ----------
function Invoke-Udp([string]$ip, [string]$json, [int]$timeout = 2500) {
  $u = New-Object Net.Sockets.UdpClient
  try {
    $u.Client.ReceiveTimeout = $timeout
    $d = [Text.Encoding]::ASCII.GetBytes($json)
    [void]$u.Send($d, $d.Length, $ip, 7000)
    $ep = New-Object Net.IPEndPoint([Net.IPAddress]::Any, 0)
    return ([Text.Encoding]::ASCII.GetString($u.Receive([ref]$ep)) | ConvertFrom-Json)
  } finally { $u.Close() }
}

function Get-BroadcastTargets {
  $t = @('255.255.255.255')
  foreach ($a in [Net.Dns]::GetHostAddresses([Net.Dns]::GetHostName())) {
    if ($a.AddressFamily -eq 'InterNetwork') {
      $p = $a.ToString().Split('.')
      $t += "$($p[0]).$($p[1]).$($p[2]).255"
    }
  }
  return ($t + $StaticIPs | Select-Object -Unique)
}

function Find-ACs {
  $found = @{}
  $u = New-Object Net.Sockets.UdpClient
  try {
    $u.EnableBroadcast = $true
    $u.Client.ReceiveTimeout = 400
    $d = [Text.Encoding]::ASCII.GetBytes('{"t":"scan"}')
    foreach ($target in Get-BroadcastTargets) {
      try { [void]$u.Send($d, $d.Length, $target, 7000) } catch {}
    }
    $end = (Get-Date).AddSeconds(3)
    while ((Get-Date) -lt $end) {
      try {
        $ep  = New-Object Net.IPEndPoint([Net.IPAddress]::Any, 0)
        $raw = [Text.Encoding]::ASCII.GetString($u.Receive([ref]$ep))
        $o   = $raw | ConvertFrom-Json
        $inf = Dec $GenKey $o.pack | ConvertFrom-Json
        if ($inf.mac) { $found[[string]$inf.mac] = $ep.Address.ToString() }
      } catch {}
    }
  } finally { $u.Close() }
  return $found
}

function Connect-AC([string]$ip, [string]$mac) {
  $p = Enc $GenKey ('{"mac":"' + $mac + '","t":"bind","uid":0}')
  $r = Invoke-Udp $ip ('{"cid":"app","i":1,"pack":"' + $p + '","t":"pack","tcid":"' + $mac + '","uid":0}')
  return (Dec $GenKey $r.pack | ConvertFrom-Json).key
}

function Update-ACs {
  Write-Host 'Searching for ACs...'
  $found = Find-ACs
  foreach ($mac in $found.Keys) {
    $ip = $found[$mac]
    try {
      $key = Connect-AC $ip $mac
      $script:ACs[$mac] = [pscustomobject]@{ mac = $mac; ip = $ip; key = $key }
      Write-Host "  Linked $mac at $ip"
    } catch { Write-Host "  Found $mac at $ip but could not link: $($_.Exception.Message)" }
  }
  if ($script:ACs.Count -eq 0) { Write-Host '  No ACs found yet.' }
}

function Send-Pack($ac, [string]$inner) {
  $p = Enc $ac.key $inner
  $r = Invoke-Udp $ac.ip ('{"cid":"app","i":0,"pack":"' + $p + '","t":"pack","tcid":"' + $ac.mac + '","uid":0}')
  return (Dec $ac.key $r.pack | ConvertFrom-Json)
}

$Cols = @('Pow', 'Mod', 'SetTem', 'WdSpd', 'TemSen', 'Lig')
function Get-ACStatus($ac) {
  $cj = ($Cols | ForEach-Object { '"' + $_ + '"' }) -join ','
  $r = Send-Pack $ac ('{"cols":[' + $cj + '],"mac":"' + $ac.mac + '","t":"status"}')
  $s = [ordered]@{}
  for ($i = 0; $i -lt $r.cols.Count; $i++) { $s[[string]$r.cols[$i]] = $r.dat[$i] }
  return $s
}

function Set-ACValue($ac, [string]$opt, [int]$val) {
  switch ($opt) {
    'Pow'    { if ($val -lt 0 -or $val -gt 1)  { throw 'Bad value' }; $o = '["Pow"]';          $v = "[$val]" }
    'Mod'    { if ($val -lt 0 -or $val -gt 4)  { throw 'Bad value' }; $o = '["Mod"]';          $v = "[$val]" }
    'SetTem' { if ($val -lt 16 -or $val -gt 30) { throw 'Bad value' }; $o = '["TemUn","SetTem"]'; $v = "[0,$val]" }
    'WdSpd'  { if ($val -lt 0 -or $val -gt 5)  { throw 'Bad value' }; $o = '["WdSpd"]';        $v = "[$val]" }
    'Lig'    { if ($val -lt 0 -or $val -gt 1)  { throw 'Bad value' }; $o = '["Lig"]';          $v = "[$val]" }
    default  { throw 'Unknown setting' }
  }
  [void](Send-Pack $ac ('{"opt":' + $o + ',"p":' + $v + ',"t":"cmd"}'))
}

# ---------- names ----------
function Load-Names {
  if (Test-Path $NamesFile) {
    $j = Get-Content $NamesFile -Raw | ConvertFrom-Json
    foreach ($p in $j.PSObject.Properties) { $script:Names[$p.Name] = [string]$p.Value }
  }
}
function Save-Names { $script:Names | ConvertTo-Json | Set-Content $NamesFile -Encoding UTF8 }

# ---------- API ----------
function Get-List {
  $list = @()
  foreach ($mac in ($ACs.Keys | Sort-Object)) {
    $ac = $ACs[$mac]
    $name = if ($Names.ContainsKey($mac)) { $Names[$mac] } else { 'AC ' + $mac.Substring($mac.Length - 4) }
    $item = [ordered]@{ mac = $mac; name = $name; ip = $ac.ip; online = $false; status = $null }
    try { $item.status = Get-ACStatus $ac; $item.online = $true } catch {}
    $list += [pscustomobject]$item
  }
  return (ConvertTo-Json -InputObject @($list) -Depth 5 -Compress)
}

function Parse-Query([string]$q) {
  $h = @{}
  if ($q) {
    foreach ($pair in $q.Split('&')) {
      $kv = $pair.Split('=', 2)
      if ($kv.Count -eq 2) { $h[$kv[0]] = [Uri]::UnescapeDataString($kv[1].Replace('+', ' ')) }
    }
  }
  return $h
}

function Get-AC([string]$mac) {
  if (-not $ACs.ContainsKey($mac)) { throw 'Unknown AC' }
  return $ACs[$mac]
}

$Html = Get-Content (Join-Path $PSScriptRoot 'ac-page.html') -Raw -Encoding UTF8

function Handle-Request([string]$path) {
  $parts = $path.Split('?', 2)
  $route = $parts[0]
  $q = Parse-Query ($(if ($parts.Count -gt 1) { $parts[1] } else { '' }))
  switch ($route) {
    '/'            { return @('text/html', $Html) }
    '/api/list'    { return @('application/json', (Get-List)) }
    '/api/set'     { Set-ACValue (Get-AC $q['mac']) $q['opt'] ([int]$q['val']); return @('application/json', '{"ok":true}') }
    '/api/rename'  { [void](Get-AC $q['mac']); $script:Names[$q['mac']] = $q['name'].Trim(); Save-Names; return @('application/json', '{"ok":true}') }
    '/api/rescan'  { Update-ACs; return @('application/json', (Get-List)) }
    default        { throw 'Not found' }
  }
}

# ---------- start ----------
Load-Names
Update-ACs

$listener = New-Object Net.Sockets.TcpListener([Net.IPAddress]::Any, $Port)
$listener.Start()
Write-Host ''
Write-Host 'AC Control is running. Open one of these on any phone on your Wi-Fi:'
foreach ($a in [Net.Dns]::GetHostAddresses([Net.Dns]::GetHostName())) {
  if ($a.AddressFamily -eq 'InterNetwork') { Write-Host "  http://$($a):$Port" }
}
Write-Host 'Keep this window open. Press Ctrl+C to stop.'

while ($true) {
  $client = $listener.AcceptTcpClient()
  try {
    $client.ReceiveTimeout = 5000
    $stream = $client.GetStream()
    $reader = New-Object IO.StreamReader($stream, [Text.Encoding]::ASCII, $false, 4096, $true)
    $line = $reader.ReadLine()
    while ($true) { $h = $reader.ReadLine(); if ($h -eq $null -or $h -eq '') { break } }
    $path = '/'
    if ($line -match '^\w+\s+(\S+)') { $path = $Matches[1] }

    $code = '200 OK'
    try { $res = Handle-Request $path; $type = $res[0]; $body = $res[1] }
    catch {
      $code = '500 Error'; $type = 'application/json'
      $body = (@{ error = $_.Exception.Message } | ConvertTo-Json -Compress)
    }
    $bytes = [Text.Encoding]::UTF8.GetBytes([string]$body)
    $hdr = "HTTP/1.1 $code`r`nContent-Type: $type; charset=utf-8`r`nContent-Length: $($bytes.Length)`r`nCache-Control: no-store`r`nConnection: close`r`n`r`n"
    $hb = [Text.Encoding]::ASCII.GetBytes($hdr)
    $stream.Write($hb, 0, $hb.Length)
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Flush()
  } catch {} finally { $client.Close() }
}
