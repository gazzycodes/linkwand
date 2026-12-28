# Everybody's PC runs Sidekick with ordinary rights and some programs, like Task Manager, as administrator. Windows shields those from it.
# This machine runs everything as administrator, so here the app is started with ordinary rights.
$ErrorActionPreference = 'Continue'
function Say($ok, $what, $more = '') { if ($ok) { "  ok    $what  ($more)" } else { "  FAIL  $what  ($more)" } }
$d = "$env:PUBLIC\lab"; New-Item -ItemType Directory -Force $d | Out-Null; Copy-Item out/lab.exe "$d\lab.exe"; Copy-Item tools/window.ps1 "$d\window.ps1"
Add-Type @'
using System; using System.Runtime.InteropServices;
/// Starts a program with the rights an ordinary program has, the way it is on everybody's PC.
public class Low {
  [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)] struct SI { public int cb; public string a, b, c; public int x, y, w, h, cw, ch, fill, flags; public short show, r2; public IntPtr r3, i, o, e; }
  [StructLayout(LayoutKind.Sequential)] struct PI { public IntPtr p, t; public int pid, tid; } [StructLayout(LayoutKind.Sequential)] struct Label { public IntPtr sid; public uint attr; }
  [DllImport("advapi32.dll", SetLastError = true)] static extern bool SaferCreateLevel(uint scope, uint level, uint open, out IntPtr h, IntPtr r); [DllImport("advapi32.dll", SetLastError = true)] static extern bool SaferComputeTokenFromLevel(IntPtr l, IntPtr token, out IntPtr h, uint f, IntPtr r);
  [DllImport("advapi32.dll", SetLastError = true, CharSet = CharSet.Unicode)] static extern bool ConvertStringSidToSid(string s, out IntPtr sid); [DllImport("advapi32.dll")] static extern int GetLengthSid(IntPtr s); [DllImport("advapi32.dll", SetLastError = true)] static extern bool SetTokenInformation(IntPtr t, int k, ref Label l, int n);
  [DllImport("advapi32.dll", SetLastError = true, CharSet = CharSet.Unicode)] static extern bool CreateProcessAsUser(IntPtr t, string app, string cmd, IntPtr pa, IntPtr ta, bool inherit, uint f, IntPtr env, string dir, ref SI si, out PI pi);
  public static string Start(string cmd, string dir) { IntPtr l, t, sid; if (!SaferCreateLevel(2, 0x20000, 1, out l, IntPtr.Zero)) return "level " + Marshal.GetLastWin32Error(); if (!SaferComputeTokenFromLevel(l, IntPtr.Zero, out t, 0, IntPtr.Zero)) return "token " + Marshal.GetLastWin32Error();
    ConvertStringSidToSid("S-1-16-8192", out sid); var x = new Label { sid = sid, attr = 0x20 }; if (!SetTokenInformation(t, 25, ref x, Marshal.SizeOf(x) + GetLengthSid(sid))) return "label " + Marshal.GetLastWin32Error();
    var si = new SI(); si.cb = Marshal.SizeOf(si); si.b = "winsta0\\default"; PI pi; return CreateProcessAsUser(t, null, cmd, IntPtr.Zero, IntPtr.Zero, false, 0x08000000, IntPtr.Zero, dir, ref si, out pi) ? "started" : "start " + Marshal.GetLastWin32Error(); }
}
'@
icacls $d /grant '*S-1-1-0:(OI)(CI)F' | Out-Null
$env:SIDEKICK_DATA = "$d\data"; New-Item -ItemType Directory -Force "$d\data" | Out-Null
$cmd = '"' + $d + '\lab.exe" --portable --lab 47185'; $r = [Low]::Start($cmd, $d); "  NOTE  app: $r"; $env:SIDEKICK_DATA = $null
$cmd = 'powershell -NoProfile -ExecutionPolicy Bypass -File ' + $d + '\window.ps1 -Name Plain -X 60 -Y 80 -Out ' + $d + '\plain.txt'; $r = [Low]::Start($cmd, $d); "  NOTE  window: $r"
$args2 = '-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File ' + $d + '\window.ps1 -Name Shielded -X 520 -Y 80 -Out ' + $d + '\admin.txt'; $admin = Start-Process powershell $args2 -PassThru; Start-Sleep 9
function Lab($o) { try { Invoke-RestMethod -Method Post -Uri http://127.0.0.1:47185/fake -Body ($o | ConvertTo-Json -Compress -Depth 5) } catch { "$_" } }
function Raw($a) { [void](Lab @{ t = 'raw'; is = $a }); Start-Sleep -Milliseconds 120 }
function Put($x, $y) { [void](Lab @{ t = 'place'; x = $x; y = $y }); Start-Sleep -Milliseconds 200 }
function Now { Lab @{ t = 'front' } }
function Got($w) { $v = (Get-Content "$d\$w.txt") -split ' '; [pscustomobject]@{ down = [int]$v[0]; up = [int]$v[1]; move = [int]$v[2]; wheel = [int]$v[3]; key = [int]$v[4] } }
Add-Type 'using System; using System.Runtime.InteropServices; public class Win { [DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern IntPtr FindWindow(string c, string t); [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h); [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y); [DllImport("user32.dll")] public static extern void mouse_event(uint f, int x, int y, int d, IntPtr e); }'
function Front($name) { $h = [Win]::FindWindow($null, $name); [void][Win]::SetForegroundWindow($h); Start-Sleep -Milliseconds 400; if ((Now).title -ne $name) { $p = if ($name -eq 'Plain') { 200 } else { 660 }; [void][Win]::SetCursorPos($p, 95); [Win]::mouse_event(2, 0, 0, 0, [IntPtr]::Zero); [Win]::mouse_event(4, 0, 0, 0, [IntPtr]::Zero); Start-Sleep -Milliseconds 400 }; (Now).title }
$is = Now; Say ($is.at) 'the app runs with ordinary rights' ($is | ConvertTo-Json -Compress)
'What Windows itself lets through'
foreach ($front in 'Plain', 'Shielded') { foreach ($over in 'Plain', 'Shielded') {
  $is = Front $front; $x = if ($over -eq 'Plain') { 200 } else { 660 }; $w = if ($over -eq 'Plain') { 'plain' } else { 'admin' }; Put $x 240; $a = Now; Raw @('move', 40, 20); $b = Now; $moved = "$($a.at)" -ne "$($b.at)"; Put ($x + 9) 251; $c = Now; $placed = "$($c.at)" -eq "$($x + 9) 251"
  $g = Got $w; Raw @('wheel', -120); $h = Got $w; Raw @('button', 0, 1); Raw @('button', 0, 0); $i = Got $w; $after = (Now).title; [void](Front $front); $k0 = Got $(if ($front -eq 'Plain') { 'plain' } else { 'admin' }); Raw @('key', 65, 1); Raw @('key', 65, 0); $k = Got $(if ($front -eq 'Plain') { 'plain' } else { 'admin' })
  "  NOTE  in front: $is, pointer over: $over (app sees over=$($a.under_above) front=$($a.front_above)): moves $moved, can be placed $placed, wheel $($h.wheel -gt $g.wheel), click $($i.down -gt $h.down), afterwards in front $after, keys to the one in front $($k.key -gt $k0.key)"
} }
[void](Front 'Plain'); Put 200 240; Raw @('button', 0, 1); Put 660 240; Raw @('button', 0, 0); Start-Sleep -Milliseconds 300; $s = Now; "  NOTE  a button held while the pointer is placed over the shielded window, then let go there: Windows still thinks it is down: $($s.left_down)"; Put 200 240; Raw @('button', 0, 0); "  NOTE  and after letting go again outside: $((Now).left_down)"

'With the app''s own care'
function Care($a) { [void](Lab @{ t = 'raw'; is = $a; care = $true }); Start-Sleep -Milliseconds 25 }
function Cross($what, $y) { $seen = $false; $lock = $false; $name = ''; Put 420 $y; for ($k = 0; $k -lt 40; $k++) { Care @('move', 16, 0); if ($k % 4 -eq 0) { $n = Now; if ($n.over) { $seen = $true; $name = $n.over; if ($n.marked) { $lock = $true } } } }; $n = Now; Say ($n.at[0] -ge 1000) "${what}: the pointer moves across it and out" "$($n.at)"; Say ($seen -and $name) "${what}: the app knows whose window it is" $name; Say $lock "${what}: a small lock stands beside the pointer"; Start-Sleep -Milliseconds 300; Say (!(Now).marked) "${what}: and is gone outside" }
[void](Front 'Shielded'); Cross 'A shielded window in front' 240; [void](Front 'Plain'); Cross 'A shielded window behind' 240
Put 700 240; Care @('move', 2, 0); $g = Got 'admin'; $n0 = (Now).refused; Care @('button', 0, 1); Care @('button', 0, 0); Care @('wheel', 120); Start-Sleep -Milliseconds 300; $n = Now; $h = Got 'admin'; Say ($n.refused -gt $n0) 'a click there is counted as refused' "$n0 to $($n.refused)"; Say ($h.down -eq $g.down -and !$n.left_down) 'nothing got in, nothing is held' "$($h.down) $($n.left_down)"
[void](Front 'Plain'); Put 200 240; Care @('button', 0, 1); for ($k = 0; $k -lt 40; $k++) { Care @('move', 16, 0) }; $n = Now; Say (!$n.under_above) 'a drag stops at the edge of it' "$($n.at) $($n.under)"; Care @('button', 0, 0); Start-Sleep -Milliseconds 200; Say (!(Now).left_down) 'and letting go there lets go'
[void](Front 'Plain'); $g = Got 'plain'; Put 200 240; Care @('move', 1, 0); Care @('button', 0, 1); Care @('button', 0, 0); Care @('key', 66, 1); Care @('key', 66, 0); Start-Sleep -Milliseconds 300; $h = Got 'plain'; Say ($h.down -gt $g.down -and $h.key -gt $g.key) 'an ordinary window beside it gets clicks and keys as ever' "$($h.down - $g.down) $($h.key - $g.key)"
[void](Front 'Shielded'); Put 200 240; $g = Got 'plain'; Care @('move', 1, 0); Care @('button', 0, 1); Care @('button', 0, 0); Start-Sleep -Milliseconds 500; $n = Now; $h = Got 'plain'; Say ($n.title -eq 'Plain') 'with the shielded one in front, a click on another window brings that one to the front' "$($n.title), $($h.down - $g.down) clicks"
$tm = Start-Process taskmgr.exe -PassThru; Start-Sleep 6; $n = Now; "  NOTE  in front: $($n.front), shielded: $($n.front_above)"; $w = Lab @{ t = 'windows' }; $t = @($w) | Where-Object { $_.app -like '*Task*' -or $_.title -like '*Task Manager*' } | Select-Object -First 1; "  NOTE  its place: $($t | ConvertTo-Json -Compress)"
Add-Type 'using System; using System.Runtime.InteropServices; public class Pos { [DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr h, IntPtr a, int x, int y, int w, int t, uint f); [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int n); }'
$tm.Refresh(); if ($tm.MainWindowHandle -ne 0) { [void][Pos]::ShowWindow($tm.MainWindowHandle, 9); [void][Pos]::SetWindowPos($tm.MainWindowHandle, [IntPtr]::Zero, 500, 60, 440, 560, 0x40); Start-Sleep 1; Cross 'Task Manager' 300 } else { Say $false 'Task Manager has a window' }
Get-ChildItem shots -ErrorAction SilentlyContinue | Out-Null; [void](Lab @{ t = 'place'; x = 700; y = 300 }); Care @('move', 2, 0); Start-Sleep -Milliseconds 300; [void](Lab @{ t = 'screen'; path = "$PWD\shots\30-task-manager.png" }); Stop-Process -Id $tm.Id -Force -ErrorAction SilentlyContinue
Get-Process lab -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$d*" } | Stop-Process -Force; Stop-Process -Id $admin.Id -Force -ErrorAction SilentlyContinue; Get-CimInstance Win32_Process -Filter "Name='powershell.exe'" | Where-Object { $_.CommandLine -like '*window.ps1*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
