# Uses the finished Windows app on a real Windows desktop: first with a simulated phone, then the way a person installs and removes it.
$ErrorActionPreference = 'Continue'; $bad = 0
New-Item -ItemType Directory -Force shots | Out-Null
function Say($ok, $what, $more = '') { if ($ok) { "  ok    $what  ($more)" } else { $script:bad++; "  FAIL  $what  ($more)" } }
Start-Transcript shots/report.txt | Out-Null
"Windows $([Environment]::OSVersion.Version)"
# A short run keeps to what the commit's own words say: "only: ...". The word rights means the part about programs run as administrator.
if ($env:GITHUB_REF_NAME -like 'try-windows-links*') { $m = (git log -1 --format=%B) -match '^only: '; if ($m) { $env:ONLY = "$m".Substring(6) } }
if ($env:ONLY -eq 'rights') { $env:FACTS = '1'; & tools/rights.ps1 | Tee-Object -Variable said | Out-Host; $bad = @($said | Where-Object { $_ -like '  FAIL*' }).Count; "$bad problems"; Stop-Transcript | Out-Null; if ($bad) { exit 1 }; exit 0 }
$env:SIDEKICK_DATA = "$env:RUNNER_TEMP\lab"
$p = Start-Process out/lab.exe '--portable','--lab','47180' -PassThru
Start-Sleep 3
Say (!$p.HasExited) 'the app starts'
$env:JAVA_OPTS = "-Dshots=$PWD\shots"
& phone/sim/build/install/sim/bin/sim.bat http://127.0.0.1:47180 "$env:RUNNER_TEMP\phone" windows | Out-Host
if ($LASTEXITCODE) { $bad++ }
Say (!$p.HasExited) 'still running after all that'
if ($env:ONLY) { "ONLY A PART WAS TESTED: $env:ONLY"; "$bad problems"; Stop-Process -Id $p.Id -Force; Stop-Transcript | Out-Null; if ($bad) { exit 1 }; exit 0 }
Stop-Process -Id $p.Id -Force; Start-Sleep 1
$p = Start-Process out/lab.exe '--portable','--lab','47180' -PassThru; Start-Sleep 4; $s = Invoke-RestMethod -Method Post -Uri http://127.0.0.1:47180/do -Body '{"do":"state"}'
Say ($s.settings.clip_in -eq $false -and $s.settings.clip_out -eq $true) 'the clipboard is as it was left after a new start' "$($s.settings.clip_in) $($s.settings.clip_out)"
Stop-Process -Id $p.Id -Force
if (Test-Path "$env:SIDEKICK_DATA\last-problem.txt") { Get-Content "$env:SIDEKICK_DATA\last-problem.txt"; $bad++ }
$env:SIDEKICK_DATA = $null

& tools/rights.ps1 | Tee-Object -Variable said | Out-Host; $bad += @($said | Where-Object { $_ -like '  FAIL*' }).Count

'Installing like a person would'
$dl = "$env:RUNNER_TEMP\dl"; New-Item -ItemType Directory -Force $dl | Out-Null; Copy-Item out/Sidekick.exe $dl
Start-Process "$dl\Sidekick.exe"; Start-Sleep 8
$home2 = "$env:LOCALAPPDATA\Programs\Sidekick\Sidekick.exe"
Say (Test-Path $home2) 'it moved to its own folder'
$r = Get-Process Sidekick -ErrorAction SilentlyContinue; Say ($r.Count -eq 1 -and $r[0].Path -eq $home2) 'one copy runs, from there' ($r.Path -join ', ')
Say (Test-Path "$env:APPDATA\Microsoft\Windows\Start Menu\Programs\Sidekick.lnk") 'Start menu'
Say (Test-Path "$env:APPDATA\Microsoft\Windows\SendTo\My phone (Sidekick).lnk") 'Send to'
Say ((Get-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run').Sidekick -like '*--quiet') 'starts with Windows'
function Cameras { @(Get-ChildItem 'HKCU:\Software\Classes\CLSID\{860BB310-5D01-11D0-BD3B-00A0C911CE86}\Instance', 'HKCU:\Software\Classes\Wow6432Node\CLSID\{860BB310-5D01-11D0-BD3B-00A0C911CE86}\Instance' -ErrorAction SilentlyContinue | Where-Object { $_.GetValue('FriendlyName') -like 'Sidekick*' }).Count }
Say ((Cameras) -eq 2) 'the webcam is on the camera lists, for 64 and 32 bit programs' (Cameras)
Add-Type -AssemblyName System.Windows.Forms,System.Drawing
$b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $i = New-Object Drawing.Bitmap $b.Width,$b.Height; [Drawing.Graphics]::FromImage($i).CopyFromScreen(0,0,0,0,$i.Size); $i.Save("$PWD\shots\8-installed.png")
Start-Process $home2; Start-Sleep 2; Say ((Get-Process Sidekick).Count -eq 1) 'opening it again shows the same one'
Start-Process $home2 '--send',"$dl\Sidekick.exe"; Start-Sleep 2; Say ((Get-Process Sidekick).Count -eq 1) '"Send to" talks to the one that runs'
$id = (Get-Process Sidekick).Id
$listen = Get-NetTCPConnection -OwningProcess $id -State Listen -ErrorAction SilentlyContinue; Say (!$listen) 'it opens no port' ($listen.LocalPort -join ', ')
$rule = Get-NetFirewallApplicationFilter -ErrorAction SilentlyContinue | Where-Object { $_.Program -like '*Sidekick*' }; Say (!$rule) 'no firewall question'
Stop-Process -Name Sidekick; Start-Sleep 1; Start-Process $home2 '--quiet'; Start-Sleep 6; $q = Get-Process Sidekick
$c0 = $q.TotalProcessorTime.TotalMilliseconds; Start-Sleep 30; $q.Refresh(); $c = ($q.TotalProcessorTime.TotalMilliseconds - $c0) / 300
$kids = Get-CimInstance Win32_Process -Filter "ParentProcessId=$($q.Id)"
Say ($c -lt 1.5) 'waiting quietly costs' ("{0:n2}% of one core, {1:n0} MB, {2} helper processes" -f $c, ($q.WorkingSet64 / 1MB), @($kids).Count)
'Updating over itself'; Start-Process "$dl\Sidekick.exe"; Start-Sleep 7; $r = Get-Process Sidekick; Say (@($r).Count -eq 1 -and $r.Id -ne $q.Id) 'the new copy took over'
'Removing it'; Start-Process $home2 '--uninstall','--quiet'; Start-Sleep 8
Say (!(Test-Path $home2)) 'program gone'; Say (!(Test-Path "$env:APPDATA\Microsoft\Windows\Start Menu\Programs\Sidekick.lnk")) 'Start menu clean'; Say (!(Test-Path "$env:LOCALAPPDATA\Sidekick\sidekick.json")) 'settings gone'; Say (!(Get-Process Sidekick -ErrorAction SilentlyContinue)) 'nothing left running'; Say ((Cameras) -eq 0) 'no camera left on the lists' (Cameras)
"$bad problems"; Stop-Transcript | Out-Null
if ($bad) { exit 1 }
