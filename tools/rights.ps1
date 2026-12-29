# Everybody's PC runs LinkWand with ordinary rights and some programs, like Task Manager, as administrator. Windows shields those from it.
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
$env:LINKWAND_DATA = "$d\data"; New-Item -ItemType Directory -Force "$d\data" | Out-Null
$cmd = '"' + $d + '\lab.exe" --portable --lab 47185'; $r = [Low]::Start($cmd, $d); "  NOTE  app: $r"; $env:LINKWAND_DATA = $null
$cmd = 'powershell -NoProfile -ExecutionPolicy Bypass -File ' + $d + '\window.ps1 -Name Plain -X 60 -Y 80 -Out ' + $d + '\plain.txt'; $r = [Low]::Start($cmd, $d); "  NOTE  window: $r"
$args2 = '-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File ' + $d + '\window.ps1 -Name Shielded -X 520 -Y 80 -Out ' + $d + '\admin.txt'; $admin = Start-Process powershell $args2 -PassThru; Start-Sleep 9
function Lab($o) { try { Invoke-RestMethod -Method Post -Uri http://127.0.0.1:47185/fake -Body ($o | ConvertTo-Json -Compress -Depth 5) } catch { "$_" } }
function Raw($a) { [void](Lab @{ t = 'raw'; is = $a }); Start-Sleep -Milliseconds 120 }
function Now { Lab @{ t = 'sees' } }
function Got($w) { $v = (Get-Content "$d\$w.txt") -split ' '; [pscustomobject]@{ down = [int]$v[0]; up = [int]$v[1]; move = [int]$v[2]; wheel = [int]$v[3]; key = [int]$v[4] } }
Add-Type 'using System; using System.Runtime.InteropServices; public class Win { [DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern IntPtr FindWindow(string c, string t); [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h); [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y); [DllImport("user32.dll")] public static extern void mouse_event(uint f, int x, int y, int d, IntPtr e); }'
$is = Now; Say ($is.at) 'the app runs with ordinary rights' ($is | ConvertTo-Json -Compress)
Add-Type 'using System; using System.Runtime.InteropServices; public class Pos { [DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr h, IntPtr a, int x, int y, int w, int t, uint f); [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int n); [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow(); [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h); [DllImport("user32.dll")] public static extern bool IsIconic(IntPtr h); [DllImport("user32.dll")] public static extern IntPtr GetAncestor(IntPtr h, uint f); [DllImport("user32.dll")] public static extern IntPtr WindowFromPoint(long p); }'
# The desktop itself runs with ordinary rights on everybody's PC. Here it runs as administrator, so Windows shields it too and the lock rightly stays on
# beside every window. It is started again with ordinary rights, or stays away for this part where that isn't possible.
Set-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Winlogon' AutoRestartShell 0 -ErrorAction SilentlyContinue; Stop-Process -Name explorer -Force -ErrorAction SilentlyContinue; Start-Sleep 2; $r = [Low]::Start("$env:WINDIR\explorer.exe", $env:WINDIR); Start-Sleep 8; "  NOTE  the desktop: $r, running: $(@(Get-Process explorer -ErrorAction SilentlyContinue).Count)"
foreach ($p in Get-Process | Where-Object { $_.MainWindowHandle -ne 0 -and $_.MainWindowTitle -notin 'Plain', 'Shielded' }) { "  NOTE  put away: $($p.ProcessName), $($p.MainWindowTitle)"; [void][Pos]::ShowWindow($p.MainWindowHandle, 6) }
function Sight($n) { [void](Lab @{ t = 'screen'; path = "$PWD\shots\$n.png" }) }
function Point($x, $y) { [void][Win]::SetCursorPos($x, $y); Start-Sleep -Milliseconds 120 }
$hand = @{ Plain = [Win]::FindWindow([NullString]::Value, 'Plain'); Shielded = [Win]::FindWindow([NullString]::Value, 'Shielded') }; $at = @{ Plain = @(200, 240); Shielded = @(660, 240) }
function First($name) { $h = $hand[$name]; for ($k = 0; $k -lt 4 -and [Pos]::GetForegroundWindow() -ne $h; $k++) { $x = $at[$name][0] - 60; $y = if ($name -eq 'Tasks') { 75 } else { 95 }; Point $x $y; [Win]::mouse_event(2, 0, 0, 0, [IntPtr]::Zero); [Win]::mouse_event(4, 0, 0, 0, [IntPtr]::Zero); Start-Sleep -Milliseconds 500 }; [Pos]::GetForegroundWindow() -eq $h }
Add-Type -AssemblyName System.Windows.Forms
Point 500 700; $n = Now; "  NOTE  the taskbar: $($n.under), shielded from the app: $($n.under_above)"; Point 450 600; $n = Now; "  NOTE  the desktop: $($n.under), shielded from the app: $($n.under_above)"
'What Windows itself lets through'
Sight '31-windows'; 
foreach ($pair in @('Plain', 'Plain'), @('Plain', 'Shielded'), @('Shielded', 'Plain'), @('Shielded', 'Shielded')) { $f = First $pair[0]; $o = $pair[1]; $w = if ($o -eq 'Plain') { 'plain' } else { 'admin' }; $kw = if ($pair[0] -eq 'Plain') { 'plain' } else { 'admin' }; Point $at[$o][0] $at[$o][1]; $g = Got $w; $k = Got $kw; Raw @('key', 65, 1); Raw @('key', 65, 0); Raw @('wheel', -120); Raw @('button', 0, 1); Raw @('button', 0, 0); Start-Sleep -Milliseconds 300; $h = Got $w; $k2 = Got $kw; "  NOTE  $($pair[0]) in front ($f), pointer over ${o}: wheel $($h.wheel - $g.wheel), clicks $($h.down - $g.down), keys to the one in front $($k2.key - $k.key), afterwards in front: $((Now).title)" }

'With the app''s own care'
function Care($a) { [void](Lab @{ t = 'raw'; is = $a; care = $true }); Start-Sleep -Milliseconds 25 }
function Cross($what, $y, $who) { $seen = $false; $lock = $false; $name = ''; Point 420 $y; for ($k = 0; $k -lt 40; $k++) { Care @('move', 16, 0); if ($k % 4 -eq 0) { $n = Now; if ($n.over) { $seen = $true; $name = $n.over; if ($n.marked) { $lock = $true } } } }; $n = Now; Say ($n.at[0] -ge 1000) "${what}: the pointer moves across it and out" "$($n.at)"; Say ($seen -and $name) "${what}: the app knows whose window it is" $name; Say $lock "${what}: a small lock stands beside the pointer"; Start-Sleep -Milliseconds 400; Say (!(Now).marked) "${what}: and is gone outside"; Say ([Pos]::IsWindowVisible($hand[$who]) -and ![Pos]::IsIconic($hand[$who])) "${what}: the protected window is still where it was" }
[void](First 'Shielded'); Cross 'A shielded window in front' 240 'Shielded'; [void](First 'Plain'); Cross 'A shielded window behind' 240 'Shielded'
Point 700 240; Care @('move', 2, 0); $g = Got 'admin'; $n0 = (Now).refused; Care @('button', 0, 1); Care @('button', 0, 0); Care @('wheel', 120); Start-Sleep -Milliseconds 300; $n = Now; $h = Got 'admin'; Say ($n.refused -gt $n0) 'a click there is counted as refused' "$n0 to $($n.refused)"; Say ($h.down -eq $g.down -and $h.wheel -eq $g.wheel -and !$n.left_down) 'nothing got in, nothing is held' "$($h.down - $g.down) $($n.left_down)"
[void](First 'Plain'); Point 200 240; Care @('button', 0, 1); for ($k = 0; $k -lt 40; $k++) { Care @('move', 16, 0) }; $n = Now; Say (!$n.under_above) 'a drag stops at the edge of it' "$($n.at) $($n.under)"; Care @('button', 0, 0); Start-Sleep -Milliseconds 200; Say (!(Now).left_down) 'and letting go there lets go'
[void](First 'Plain'); $g = Got 'plain'; Point 200 240; Care @('move', 1, 0); Care @('button', 0, 1); Care @('button', 0, 0); Care @('key', 66, 1); Care @('key', 66, 0); Start-Sleep -Milliseconds 300; $h = Got 'plain'; Say ($h.down -gt $g.down -and $h.key -gt $g.key) 'an ordinary window beside it gets clicks and keys as ever' "$($h.down - $g.down) $($h.key - $g.key)"
foreach ($s in 'Shielded', 'Tasks') {
  if ($s -eq 'Tasks') { $tm = Start-Process taskmgr.exe -PassThru; Start-Sleep 7; $hand.Tasks = [Win]::FindWindow('TaskManagerWindow', [NullString]::Value); if ($hand.Tasks -eq [IntPtr]::Zero) { $tm.Refresh(); $hand.Tasks = $tm.MainWindowHandle }; $at.Tasks = @(700, 500); [void][Pos]::ShowWindow($hand.Tasks, 9); [void][Pos]::SetWindowPos($hand.Tasks, [IntPtr]::Zero, 480, 60, 500, 620, 0x40); Start-Sleep 1; [void](First 'Tasks'); Cross 'Task Manager' 300 'Tasks' }
  $f = First $s; $n0 = (Now).refused; $g = Got 'admin'; Care @('key', 66, 1); Care @('key', 66, 0); $n = Now; Say ($f -and $n.refused -gt $n0 -and $n.front_above) "${s} in front: a key is refused, and it stays in front" "$n0 to $($n.refused), $($n.title)"
  $f = First $s; $g = Got 'plain'; Point 200 240; Care @('move', 1, 0); $t = Now; Care @('button', 0, 1); Care @('button', 0, 0); Start-Sleep -Milliseconds 500; $n = Now; $h = Got 'plain'; Say ($f -and $n.title -eq 'Plain' -and $h.down -gt $g.down) "${s} in front: the first click on another window gets there" "after the first movement in front: $($t.title), after the click: $($n.title), $($h.down - $g.down) clicks"
  Care @('key', 66, 1); Care @('key', 66, 0); Start-Sleep -Milliseconds 300; $k = Got 'plain'; Say ($k.key -gt $h.key) "and keys go there" "$($k.key - $h.key)"; $f = First $s; Point 660 300; Care @('move', 2, 0); Start-Sleep -Milliseconds 400; Sight "34-$s"
}
Stop-Process -Name Taskmgr -Force -ErrorAction SilentlyContinue
Get-Process lab -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$d*" } | Stop-Process -Force; Stop-Process -Id $admin.Id -Force -ErrorAction SilentlyContinue; Get-CimInstance Win32_Process -Filter "Name='powershell.exe'" | Where-Object { $_.CommandLine -like '*window.ps1*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
Stop-Process -Name explorer -Force -ErrorAction SilentlyContinue; Set-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Winlogon' AutoRestartShell 1 -ErrorAction SilentlyContinue; Start-Process explorer.exe; Start-Sleep 5
