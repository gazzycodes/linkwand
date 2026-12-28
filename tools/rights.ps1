# Everybody's PC runs Sidekick with ordinary rights and some programs, like Task Manager, as administrator. Windows shields those from it.
# This machine runs everything as administrator, so here the app is started with ordinary rights.
$ErrorActionPreference = 'Continue'
function Say($ok, $what, $more = '') { if ($ok) { "  ok    $what  ($more)" } else { "  FAIL  $what  ($more)" } }
$d = "$env:PUBLIC\lab"; New-Item -ItemType Directory -Force $d | Out-Null; Copy-Item out/lab.exe "$d\lab.exe"; Copy-Item tools/window.ps1 "$d\window.ps1"
function Plain($cmd) { $f = "$d\go$(Get-Random).cmd"; Set-Content $f $cmd; runas /trustlevel:0x20000 $f 2>&1 | Out-Null }
Plain "set SIDEKICK_DATA=$d\data`r`nstart `"`" `"$d\lab.exe`" --portable --lab 47185"
Plain "start powershell -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File $d\window.ps1 -Name Plain -X 60 -Y 80 -Out $d\plain.txt"
$admin = Start-Process powershell "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File $d\window.ps1 -Name Shielded -X 520 -Y 80 -Out $d\admin.txt" -PassThru; Start-Sleep 9
function Lab($o) { try { Invoke-RestMethod -Method Post -Uri http://127.0.0.1:47185/fake -Body ($o | ConvertTo-Json -Compress -Depth 5) } catch { "$_" } }
function Raw($a) { [void](Lab @{ t = 'raw'; is = $a }); Start-Sleep -Milliseconds 120 }
function Put($x, $y) { [void](Lab @{ t = 'place'; x = $x; y = $y }); Start-Sleep -Milliseconds 200 }
function Now { Lab @{ t = 'front' } }
function Got($w) { $v = (Get-Content "$d\$w.txt") -split ' '; [pscustomobject]@{ down = [int]$v[0]; up = [int]$v[1]; move = [int]$v[2]; wheel = [int]$v[3]; key = [int]$v[4] } }
Add-Type 'using System; using System.Runtime.InteropServices; public class Win { [DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern IntPtr FindWindow(string c, string t); [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h); [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y); [DllImport("user32.dll")] public static extern void mouse_event(uint f, int x, int y, int d, IntPtr e); }'
function Front($name) { $h = [Win]::FindWindow($null, $name); [void][Win]::SetForegroundWindow($h); Start-Sleep -Milliseconds 400; if ((Now).title -ne $name) { $p = if ($name -eq 'Plain') { 200 } else { 660 }; [void][Win]::SetCursorPos($p, 95); [Win]::mouse_event(2, 0, 0, 0, [IntPtr]::Zero); [Win]::mouse_event(4, 0, 0, 0, [IntPtr]::Zero); Start-Sleep -Milliseconds 400 }; (Now).title }
'What Windows itself lets through'
foreach ($front in 'Plain', 'Shielded') { foreach ($over in 'Plain', 'Shielded') {
  $is = Front $front; $x = if ($over -eq 'Plain') { 200 } else { 660 }; $w = if ($over -eq 'Plain') { 'plain' } else { 'admin' }; Put $x 240; $a = Now; Raw @('move', 40, 20); $b = Now; $moved = "$($a.at)" -ne "$($b.at)"; Put ($x + 9) 251; $c = Now; $placed = "$($c.at)" -eq "$($x + 9) 251"
  $g = Got $w; Raw @('wheel', -120); $h = Got $w; Raw @('button', 0, 1); Raw @('button', 0, 0); $i = Got $w; $after = (Now).title; [void](Front $front); $k0 = Got $(if ($front -eq 'Plain') { 'plain' } else { 'admin' }); Raw @('key', 65, 1); Raw @('key', 65, 0); $k = Got $(if ($front -eq 'Plain') { 'plain' } else { 'admin' })
  "  NOTE  in front: $is, pointer over: $over (app sees over=$($a.under_above) front=$($a.front_above)): moves $moved, can be placed $placed, wheel $($h.wheel -gt $g.wheel), click $($i.down -gt $h.down), afterwards in front $after, keys to the one in front $($k.key -gt $k0.key)"
} }
[void](Front 'Plain'); Put 200 240; Raw @('button', 0, 1); Put 660 240; Raw @('button', 0, 0); Start-Sleep -Milliseconds 300; $s = Now; "  NOTE  a button held while the pointer is placed over the shielded window, then let go there: Windows still thinks it is down: $($s.left_down)"; Put 200 240; Raw @('button', 0, 0); "  NOTE  and after letting go again outside: $((Now).left_down)"
Get-Process lab -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$d*" } | Stop-Process -Force; Stop-Process -Id $admin.Id -Force -ErrorAction SilentlyContinue; Get-CimInstance Win32_Process -Filter "Name='powershell.exe'" | Where-Object { $_.CommandLine -like '*window.ps1*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
