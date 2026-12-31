# The phone's sound on a real Windows: from a pretend phone that sings into the finished app, and out of a real output.
# These machines have no sound card. A second person signed in over Remote Desktop has one, called Remote Audio.
$ErrorActionPreference = 'Continue'
$script:bad = 0
New-Item -ItemType Directory -Force shots, C:\sound | Out-Null
icacls C:\sound /grant 'Everyone:(OI)(CI)F' | Out-Null
Start-Transcript shots/sound.txt | Out-Null
function Say($ok, $what, $more = '') {
  if ($ok) { "  ok    $what  ($more)" } else { $script:bad++; "  FAIL  $what  ($more)" }
}
function Pc($body) {
  Invoke-RestMethod -Method Post -Uri http://127.0.0.1:47190/do -Body ($body | ConvertTo-Json -Depth 9 -Compress)
}
function Lab($body) {
  Invoke-RestMethod -Method Post -Uri http://127.0.0.1:47190/fake -Body ($body | ConvertTo-Json -Depth 9 -Compress)
}
function Until($seconds, $f) {
  $end = (Get-Date).AddSeconds($seconds)
  while ((Get-Date) -lt $end) { try { if (& $f) { return $true } } catch { }; Start-Sleep -Milliseconds 300 }
  return $false
}
function Mic { (Pc @{ do = 'cam:state' }).mic }

Copy-Item out/lab.exe C:\sound\lab.exe -Force
"`$env:LINKWAND_DATA = 'C:\sound\data'; Start-Process C:\sound\lab.exe '--portable','--lab','47190'; Set-Content C:\sound\in.txt here" |
  Set-Content C:\sound\in.ps1
$word = 'P!' + [guid]::NewGuid().ToString('N').Substring(0, 14) + 'x9'
New-LocalUser listener -Password (ConvertTo-SecureString $word -AsPlainText -Force) | Out-Null
Add-LocalGroupMember Administrators listener
Add-LocalGroupMember 'Remote Desktop Users' listener
$server = 'HKLM:\SYSTEM\CurrentControlSet\Control\Terminal Server'
Set-ItemProperty $server fDenyTSConnections 0
Set-ItemProperty "$server\WinStations\RDP-Tcp" UserAuthentication 0
Start-Service TermService
Set-Service audiosrv -StartupType Automatic
Start-Service audiosrv
New-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Run' sound -Value 'powershell -ExecutionPolicy Bypass -File C:\sound\in.ps1' -Force |
  Out-Null
$client = 'HKCU:\Software\Microsoft\Terminal Server Client'
New-Item -Force $client | Out-Null
Set-ItemProperty $client AuthenticationLevelOverride 0
cmdkey /generic:TERMSRV/127.0.0.2 /user:listener /pass:$word | Out-Null
$remote = Start-Process mstsc '/v:127.0.0.2','/w:1024','/h:700' -PassThru
if (!(Until 150 { Test-Path C:\sound\in.txt })) {
  "  not tried here: nobody can sign in over Remote Desktop on this machine"
  '0 problems'
  Stop-Transcript | Out-Null
  exit 0
}
Say (Until 40 { (Pc @{ do = 'cam:state' }).book }) 'the app runs where there is sound'
Say (Until 20 { $null = Pc @{ do = 'cam:outlets' }; (Mic).outlets.Count -gt 0 }) 'it finds the outputs' (((Mic).outlets | ForEach-Object { "$($_.name), cable: $($_.cable)" }) -join '; ')
$out = (Mic).outlets | Select-Object -First 1
Say (!(Mic).to) 'loudspeakers are never chosen by themselves'

$env:LINKWAND_SING = '1'
$sim = Start-Process out/sim/bin/sim.bat 'http://127.0.0.1:47190',"$env:RUNNER_TEMP\singer",'stream','tools/webcam/figure.h264','60','shots/sang.txt' -PassThru -NoNewWindow -RedirectStandardOutput shots/singer.txt
Say (Until 30 { (Pc @{ do = 'cam:state' }).live }) 'a phone is live'
Say (Until 10 { (Mic).problem }) 'without a cable the microphone stays off, and the window says why' (Mic).problem
Say (!(Mic).on) 'it is off'
$null = Pc @{ do = 'cam:set'; patch = @{ mic = $out.id } }
Say (Until 12 { (Mic).on }) 'with an output chosen it comes on' "$((Mic).problem)"
Start-Sleep 4
$h = Lab @{ t = 'overhear'; id = $out.id }
$told = $h | ConvertTo-Json -Compress
Say ($h.waves -gt 490 -and $h.waves -lt 510 -and $h.loud -gt 0.01) 'the tone comes out of Windows as it was sung' $told
Say ($h.gaps -eq 0 -and $h.rough -lt $h.loud * 0.12) 'without clicks or gaps' $told
$null = Pc @{ do = 'cam:mute' }
Start-Sleep 1
$h = Lab @{ t = 'overhear'; id = $out.id }
Say (!(Mic).on -and !$h.error -and $h.loud -lt 0.001) 'muted it is silent' ($h | ConvertTo-Json -Compress)
Stop-Process -Id $sim.Id -Force -ErrorAction SilentlyContinue
$null = Lab @{ t = 'screen'; path = "$PWD\shots\sound-page.png" }

# Now a voice, one that Windows itself reads out.
Add-Type -AssemblyName System.Speech
$form = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo 48000, ([System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen), ([System.Speech.AudioFormat.AudioChannel]::Mono)
$speak = New-Object System.Speech.Synthesis.SpeechSynthesizer
$speak.SetOutputToWaveFile('C:\sound\voice.wav', $form)
$speak.Speak('Good morning everybody. Can you hear me well? Today we look at the garden plans, the budget, and who brings the cake.')
$speak.Dispose()
$env:LINKWAND_SING = 'C:\sound\voice.wav'
Say (Until 70 { !(Pc @{ do = 'cam:state' }).live }) 'the first phone has left'
Start-Sleep 3
$sim = Start-Process out/sim/bin/sim.bat 'http://127.0.0.1:47190',"$env:RUNNER_TEMP\speaker",'stream','tools/webcam/figure.h264','40','shots/spoke.txt' -PassThru -NoNewWindow -RedirectStandardOutput shots/speaker.txt
Say (Until 40 { (Mic).on }) 'a phone speaks' "$((Mic).problem)"
Start-Sleep 3
$h = Lab @{ t = 'overhear'; id = $out.id; seconds = 6; like = 'C:\sound\voice.wav' }
Say ($h.alike.pieces -ge 40 -and $h.alike.least -gt 0.9) 'what it says comes out word for word' "$($h | ConvertTo-Json -Compress -Depth 9), jumps: $((Mic).jumps), dry: $((Mic).dry), quiet moments used: $((Mic).moments), output ran out: $((Mic).busy)"
Stop-Process -Id $sim.Id -Force -ErrorAction SilentlyContinue
if (Test-Path C:\sound\data\last-problem.txt) { Get-Content C:\sound\data\last-problem.txt; $script:bad++ }
Stop-Process -Id $remote.Id -Force
"$script:bad problems"
Stop-Transcript | Out-Null
if ($script:bad) { exit 1 }
