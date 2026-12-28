# The finished app on a real Windows with a pretend phone that films: from the phone's line to a video call in a browser.
$ErrorActionPreference = 'Continue'; $script:bad = 0
New-Item -ItemType Directory -Force shots | Out-Null
Start-Transcript shots/studio.txt | Out-Null
function Say($ok, $what, $more = '') { if ($ok) { "  ok    $what  ($more)" } else { $script:bad++; "  FAIL  $what  ($more)" } }
function Pc($body) { Invoke-RestMethod -Method Post -Uri http://127.0.0.1:47180/do -Body ($body | ConvertTo-Json -Depth 9 -Compress) }
function Lab($body) { Invoke-RestMethod -Method Post -Uri http://127.0.0.1:47180/fake -Body ($body | ConvertTo-Json -Depth 9 -Compress) }
function Until($seconds, $f) { $end = (Get-Date).AddSeconds($seconds); while ((Get-Date) -lt $end) { try { if (& $f) { return $true } } catch { }; Start-Sleep -Milliseconds 200 }; return $false }
function Picture($name) { $null = Lab @{ t = 'screen'; path = "$PWD\shots\$name.png" } }
"Windows $([Environment]::OSVersion.Version), $((Get-CimInstance Win32_OperatingSystem).Caption), $env:PROCESSOR_ARCHITECTURE, $env:NUMBER_OF_PROCESSORS processors"
"graphics: $((Get-CimInstance Win32_VideoController).Name -join ', ')"
foreach ($k in 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\webcam', 'HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\webcam', 'HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\webcam\NonPackaged') { New-Item -Force -Path $k | Out-Null; Set-ItemProperty $k Value Allow }

$env:SIDEKICK_DATA = "$env:RUNNER_TEMP\studio"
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
foreach ($k in 'back', 'style', 'phone') { $null = Lab @{ t = 'js'; js = "document.querySelector('[data-kind=$k]').click()" }; Start-Sleep 3; Picture "page-$k" }
Say (!(Pc @{ do = 'cam:state' }).problem) 'without a problem' (Pc @{ do = 'cam:state' }).problem

"- A phone that films, and calls that look"
$sim = Start-Process out/sim/bin/sim.bat 'http://127.0.0.1:47180',"$env:RUNNER_TEMP\phone",'stream','tools/webcam/figure.h264','100','shots/sent.txt' -PassThru -NoNewWindow -RedirectStandardOutput shots/phone.txt
Say (Until 30 { (Pc @{ do = 'cam:state' }).flows }) 'its picture reaches the app' (Pc @{ do = 'cam:state' }).problem
Start-Sleep 5; Picture 'page-live'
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
Say (Until 15 { (Pc @{ do = 'cam:state' }).resting }) 'nobody looks any more, so the phone may rest'
$sim.WaitForExit(90000) | Out-Null; Get-Content shots/phone.txt | Select-String 'ok|FAIL|after|passed'; if (!(Select-String -Quiet ' 0 failed' shots/phone.txt)) { $script:bad++ }
Say (Until 10 { !(Pc @{ do = 'cam:state' }).live }) 'the phone has left'

"- Waiting costs nothing"
$app.Refresh(); $c0 = $app.TotalProcessorTime.TotalMilliseconds; Start-Sleep 15; $app.Refresh(); $c = ($app.TotalProcessorTime.TotalMilliseconds - $c0) / 150
Say ($c -lt 2) 'with nobody looking' ("{0:n2}% of one processor, {1:n0} MB" -f $c, ($app.WorkingSet64 / 1MB))
$null = Pc @{ do = 'cam:show'; v = @{ way = 'older'; on = $false } }
Say (!(Pc @{ do = 'cam:state' }).show.older) 'and it can be taken off the lists again'
Say (!$app.HasExited) 'still running after all that'
Stop-Process -Id $app.Id -Force
if (Test-Path "$env:SIDEKICK_DATA\last-problem.txt") { Get-Content "$env:SIDEKICK_DATA\last-problem.txt"; $script:bad++ }
"$script:bad problems"; Stop-Transcript | Out-Null
if ($script:bad) { exit 1 }
