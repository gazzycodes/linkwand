# The finished app on a real Windows with a pretend phone that films: from the phone's line to a video call in a browser.
$ErrorActionPreference = 'Continue'; $script:bad = 0
New-Item -ItemType Directory -Force shots | Out-Null
Start-Transcript shots/studio.txt | Out-Null
function Say($ok, $what, $more = '') { if ($ok) { "  ok    $what  ($more)" } else { $script:bad++; "  FAIL  $what  ($more)" } }
function Pc($body) { Invoke-RestMethod -Method Post -Uri http://127.0.0.1:47180/do -Body ($body | ConvertTo-Json -Depth 9 -Compress) }
function Lab($body) { Invoke-RestMethod -Method Post -Uri http://127.0.0.1:47180/fake -Body ($body | ConvertTo-Json -Depth 9 -Compress) }
function Until($seconds, $f) { $end = (Get-Date).AddSeconds($seconds); while ((Get-Date) -lt $end) { try { if (& $f) { return $true } } catch { }; Start-Sleep -Milliseconds 200 }; return $false }
function Picture($name) { $null = Lab @{ t = 'screen'; path = "$PWD\shots\$name.png" } }
function Js($code) { $null = Lab @{ t = 'js'; js = $code } }
Add-Type -ReferencedAssemblies System.Drawing, System.Core -TypeDefinition @'
using System.Collections.Generic; using System.Drawing;
/// Looks at a picture of the screen, inside of a frame in a colour that nothing else has.
public static class Eye {
  static bool Marked(Color c) { return c.R > 240 && c.G < 15 && c.B > 240; }
  static Rectangle Frame(Bitmap b) {
    int l = b.Width, t = b.Height, r = -1, d = -1;
    for (int y = 0; y < b.Height; y++) for (int x = 0; x < b.Width; x++) if (Marked(b.GetPixel(x, y))) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > d) d = y; }
    return r < 0 ? Rectangle.Empty : Rectangle.FromLTRB(l + (r - l) * 3 / 10, t + (d - t) * 3 / 10, l + (r - l) * 7 / 10, t + (d - t) * 7 / 10);
  }
  /// How many colours are in the middle of the frame. Something black or hidden has one or two.
  public static int Colours(string path) {
    using (var b = new Bitmap(path)) { var f = Frame(b); var all = new HashSet<int>();
      for (int y = f.Top; y < f.Bottom; y++) for (int x = f.Left; x < f.Right; x++) { var c = b.GetPixel(x, y); all.Add((c.R >> 4) << 8 | (c.G >> 4) << 4 | c.B >> 4); }
      return all.Count; }
  }
  public static bool Finds(string path) { using (var b = new Bitmap(path)) return Frame(b) != Rectangle.Empty; }
  /// How much of it is different in a second picture, in percent.
  public static double Changed(string one, string two) {
    using (var a = new Bitmap(one)) using (var b = new Bitmap(two)) { var f = Frame(a); int n = 0, all = 0;
      for (int y = f.Top; y < f.Bottom; y++) for (int x = f.Left; x < f.Right; x++) { var p = a.GetPixel(x, y); var q = b.GetPixel(x, y); all++; if (System.Math.Abs(p.R - q.R) + System.Math.Abs(p.G - q.G) + System.Math.Abs(p.B - q.B) > 12) n++; }
      return all == 0 ? 0 : 100.0 * n / all; }
  }
}
'@
# The ARM test machine covers its whole screen with Windows' own first questions. Then nobody can look, and it says so.
function Seen($file, $ok, $what, $more) { if ($env:PROCESSOR_ARCHITECTURE -eq 'ARM64' -and ![Eye]::Finds($file)) { "  not looked at: $what, because something of Windows covers this screen" } else { Say $ok $what $more } }
# Marks something on the page and takes a picture of the whole screen, just as a person sees it.
function Marked($which, $name) { Js "document.querySelectorAll('[data-eye]').forEach((x) => { x.style.outline = ''; delete x.dataset.eye; }); { const x = document.querySelector('$which'); x.scrollIntoView({ block: 'start' }); x.dataset.eye = 1; x.style.outline = '4px solid #ff00ff'; }"; Start-Sleep -Milliseconds 700; Picture $name; return "$PWD\shots\$name.png" }
"Windows $([Environment]::OSVersion.Version), $((Get-CimInstance Win32_OperatingSystem).Caption), $env:PROCESSOR_ARCHITECTURE, $env:NUMBER_OF_PROCESSORS processors"
"graphics: $((Get-CimInstance Win32_VideoController).Name -join ', ')"
foreach ($k in 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\webcam', 'HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\webcam', 'HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\webcam\NonPackaged') { New-Item -Force -Path $k | Out-Null; Set-ItemProperty $k Value Allow }

$env:LINKWAND_DATA = "$env:RUNNER_TEMP\studio"
$app = Start-Process out/lab.exe '--portable','--lab','47180' -PassThru
Say (Until 15 { (Pc @{ do = 'cam:state' }).book }) 'the app starts, with a webcam in it'
$s = Pc @{ do = 'cam:state' }
Say $s.show.built_in 'the camera part is inside the program' "older $($s.show.older), newer $($s.show.newer), can $($s.show.can_newer)"
$null = Pc @{ do = 'cam:show'; v = @{ way = 'older'; on = $true } }
$s = Pc @{ do = 'cam:state' }; Say ($s.show.older -and !$s.show.problem) 'one button adds it to the lists of programs' $s.show.problem

"- The Webcam page"
$null = Lab @{ t = 'show' }; Start-Sleep 5; $t = Get-Date
Say (Until 40 { $null = Lab @{ t = 'js'; js = "go('cam')" }; Start-Sleep -Milliseconds 300; (Pc @{ do = 'cam:state' }).card }) 'it draws' "$((Pc @{ do = 'cam:state' }).card), after $([math]::Round(((Get-Date) - $t).TotalSeconds, 1)) s"
Start-Sleep 8; Picture 'page-looks'
# With the first words gone the looks are high up, away from the corner where other programs ask things.
Js "document.querySelector('#metcam')?.click()"; Start-Sleep 1
$f = Marked '#screen' 'seen-large'; $n = [Eye]::Colours($f); Seen $f ($n -gt 20) 'the large picture can be seen in the window' "$n colours"
$f = Marked '#group .shot' 'seen-small'; $n = [Eye]::Colours($f); Seen $f ($n -gt 20) 'and so can a small one' "$n colours"
Js "document.querySelector('#camview').style.display = 'none'"; $f = Marked '#screen' 'seen-not'; $n = [Eye]::Colours($f); Seen $f ($n -lt 4) 'and this check notices when it is hidden' "$n colours"
Js "document.querySelector('#camview').style.display = ''"
foreach ($k in 'back', 'style', 'phone') { $null = Lab @{ t = 'js'; js = "document.querySelector('[data-kind=$k]').click()" }; Start-Sleep 3; Picture "page-$k" }
Say (!(Pc @{ do = 'cam:state' }).problem) 'without a problem' (Pc @{ do = 'cam:state' }).problem

"- A phone that films, and calls that look"
$sim = Start-Process out/sim/bin/sim.bat 'http://127.0.0.1:47180',"$env:RUNNER_TEMP\phone",'stream','tools/webcam/figure.h264','150','shots/sent.txt' -PassThru -NoNewWindow -RedirectStandardOutput shots/phone.txt
Say (Until 30 { (Pc @{ do = 'cam:state' }).flows }) 'its picture reaches the app' (Pc @{ do = 'cam:state' }).problem
# The window went to its first page when the phone was paired.
Js "go('cam')"; Start-Sleep 1; Js "document.querySelector('[data-kind=looks]').click()"; Start-Sleep 5; Picture 'page-live'
$one = Marked '#screen' 'live-1'; $n = [Eye]::Colours($one); Seen $one ($n -gt 20) 'the camera can be seen in the window' "$n colours"
Start-Sleep -Milliseconds 900; Picture 'live-2'; $n = [Eye]::Changed($one, "$PWD\shots\live-2.png"); Seen $one ($n -gt 1) 'and it moves' "$([math]::Round($n))% changed"
$f = Marked '#group .shot' 'live-3'; $n = [Eye]::Colours($f); Seen $f ($n -gt 20) 'and so can the looks' "$n colours"

# The slider that zooms, with the real pointer: pressed, held and pulled while the phone says something new every second.
function Read-Page($js) { Lab @{ t = 'read'; js = $js } }
function Place($x, $y) { $null = Lab @{ t = 'place'; x = [int]$x; y = [int]$y }; $null = Lab @{ t = 'raw'; is = @('move', 0, 0) } }
Js "window.at = null; addEventListener('pointermove', (e) => { at = [e.clientX, e.clientY, devicePixelRatio]; }); document.querySelector('[data-kind=phone]').click()"; Start-Sleep 2
Js "{ const z = window.pulled = document.querySelector('#zoom'); z.scrollIntoView({ block: 'center' }); }"; Start-Sleep -Milliseconds 500
$screen = @(Lab @{ t = 'monitors' } | ForEach-Object { $_ } | ForEach-Object { $_ })[0..3]; $spot = $null
foreach ($p in @(0.5, 0.5), @(0.5, 0.35), @(0.4, 0.6), @(0.6, 0.6)) { $x = [int]($screen[0] + $screen[2] * $p[0]); $y = [int]($screen[1] + $screen[3] * $p[1]); Place ($x - 5) $y; Start-Sleep -Milliseconds 150; Place $x $y; Start-Sleep -Milliseconds 400; $spot = Read-Page 'at'; if ($spot) { break } }
if ($env:PROCESSOR_ARCHITECTURE -eq 'ARM64' -and ![Eye]::Finds($one)) { '  not tried: pulling the slider with the pointer, because something of Windows covers this screen' }
elseif (!$spot) { Say $false 'the pointer reaches the page' "screen $screen, at $x $y" }
else {
  $r = Read-Page '(() => { const r = pulled.getBoundingClientRect(); return [r.x, r.y, r.width, r.height]; })()'
  function Along($part) { ($x + ($r[0] + 8 + ($r[2] - 16) * $part - $spot[0]) * $spot[2]), ($y + ($r[1] + $r[3] / 2 - $spot[1]) * $spot[2]) }
  $seen = @(); $heard = @{}; $a = Along 0; Place $a[0] $a[1]; $null = Lab @{ t = 'raw'; is = @('button', 0, 1) }
  foreach ($step in 1..24) { $a = Along ($step / 24 * 0.8); Place $a[0] $a[1]; Start-Sleep -Milliseconds 200; $n = Read-Page "[document.querySelector('#zoom') === pulled, +pulled.value, Cam.state.about?.delay]"; $seen += if ($n[0]) { $n[1] } else { 'gone' }; $heard["$($n[2])"] = 1 }
  Picture 'zoom-held'; $null = Lab @{ t = 'raw'; is = @('button', 0, 0) }; Start-Sleep -Milliseconds 1500
  $steady = $seen -notcontains 'gone'; if ($steady) { for ($k = 1; $k -lt $seen.Count; $k++) { if ($seen[$k] -lt $seen[$k - 1]) { $steady = $false } } }
  Say ($heard.Count -gt 2) 'the phone kept talking meanwhile' "$($heard.Keys -join ', ')"
  Say ($steady -and $seen[-1] -gt $seen[0] + 1.5) 'a held slider follows the pointer all the way' ($seen -join ' ')
  $after = Read-Page "+document.querySelector('#zoom').value"; $known = (Pc @{ do = 'cam:state' }).zoom.at
  Say ($steady -and [math]::Abs($after - $seen[-1]) -lt 0.05 -and [math]::Abs($known - $after) -lt 0.05) 'let go, it stays there, and the app knows' "$after, $known"
}
$null = Pc @{ do = 'cam:phone'; v = @{ zoom = 1 } }; Js "document.querySelector('[data-kind=looks]').click()"; Start-Sleep 2
$with = (Pc @{ do = 'cam:state' }).numbers; "        with the page open: $($with | ConvertTo-Json -Compress)"
$slow = (Pc @{ do = 'cam:state' }).slow; if ($slow) { $env:LEAST = '4'; "  (this machine has no graphics card, so fewer pictures are expected)" }
$null = Lab @{ t = 'js'; js = "go('home')" }; Start-Sleep 1
$browsers = [ordered]@{ Edge = "${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe"; Chrome = "$env:ProgramFiles\Google\Chrome\Application\chrome.exe"; Firefox = "$env:ProgramFiles\Mozilla Firefox\firefox.exe" }
foreach ($b in $browsers.Keys) {
  if (!(Test-Path $browsers[$b])) { "  $b isn't here"; continue }
  $c0 = $app.TotalProcessorTime.TotalSeconds; $t0 = Get-Date
  node tools/webcam/call.mjs "call-$b" $browsers[$b] shots/sent.txt | Out-Host; if ($LASTEXITCODE) { $script:bad++ }
  $app.Refresh(); "        the app used $([math]::Round(($app.TotalProcessorTime.TotalSeconds - $c0) / ((Get-Date) - $t0).TotalSeconds * 100))% of one processor; $((Pc @{ do = 'cam:state' }).numbers | ConvertTo-Json -Compress)"
}
$look = Pc @{ do = 'cam:look'; id = 'aurora' }
$call = Start-Process node 'tools/webcam/call.mjs','call-seen',"`"$($browsers.Edge)`"",'shots/sent.txt','--shown' -PassThru -NoNewWindow -RedirectStandardOutput shots/seen.txt
Start-Sleep 12; $w = (Pc @{ do = 'cam:state' }).watching; Say ($w.name -match 'Edge') 'the app says which program looks' ($w.name -join ', '); Picture 'call'
$call.WaitForExit(30000) | Out-Null; Get-Content shots/seen.txt
# What Meet shows of oneself is flipped by Meet. This reads what the camera itself hands out.
$null = Pc @{ do = 'cam:scene'; to = 'away' }; $words = (Get-ChildItem -Recurse -Filter away.png $env:LINKWAND_DATA | Select-Object -First 1).FullName
Say ([bool]$words) 'the away card has its words' $words
foreach ($b in 'Edge', 'Firefox') { if (Test-Path $browsers[$b]) { node tools/webcam/call.mjs "away-$b" $browsers[$b] shots/sent.txt --words $words | Out-Host; if ($LASTEXITCODE) { $script:bad++ } } }
$null = Pc @{ do = 'cam:scene'; to = 'face' }
$rests = Until 15 { (Pc @{ do = 'cam:state' }).resting }
Say $rests 'nobody looks any more, so the phone may rest' $(if (!$rests) { "still looking: $((Pc @{ do = 'cam:state' }).watching.name -join ', '); open: $((Get-Process msedge, chrome, firefox -ErrorAction SilentlyContinue | Group-Object Name | ForEach-Object { "$($_.Count) $($_.Name)" }) -join ', ')" })
$sim.WaitForExit(120000) | Out-Null; Get-Content shots/phone.txt | Select-String 'ok|FAIL|after|passed'; if (!(Select-String -Quiet ' 0 failed' shots/phone.txt)) { $script:bad++ }
Say (Until 10 { !(Pc @{ do = 'cam:state' }).live }) 'the phone has left'

"- Waiting costs nothing"
$app.Refresh(); $c0 = $app.TotalProcessorTime.TotalMilliseconds; Start-Sleep 15; $app.Refresh(); $c = ($app.TotalProcessorTime.TotalMilliseconds - $c0) / 150
Say ($c -lt 2) 'with nobody looking' ("{0:n2}% of one processor, {1:n0} MB, looking: {2}" -f $c, ($app.WorkingSet64 / 1MB), ((Pc @{ do = 'cam:state' }).watching.name -join ', '))
$null = Pc @{ do = 'cam:show'; v = @{ way = 'older'; on = $false } }
Say (!(Pc @{ do = 'cam:state' }).show.older) 'and it can be taken off the lists again'
Say (!$app.HasExited) 'still running after all that'
Stop-Process -Id $app.Id -Force
if (Test-Path "$env:LINKWAND_DATA\last-problem.txt") { Get-Content "$env:LINKWAND_DATA\last-problem.txt"; $script:bad++ }
"$script:bad problems"; Stop-Transcript | Out-Null
if ($script:bad) { exit 1 }
