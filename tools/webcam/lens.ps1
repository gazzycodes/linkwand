# Puts the camera into a real Windows and looks at it through real programs. Pictures and the report land in "shots".
param([string]$Native = 'x86_64', [string]$Only = '')
$ErrorActionPreference = 'Continue'; $script:bad = 0
New-Item -ItemType Directory -Force shots | Out-Null
Start-Transcript shots/lens.txt | Out-Null
function Say($ok, $what, $more = '') { if ($ok) { "  ok    $what  ($more)" } else { $script:bad++; "  FAIL  $what  ($more)" } }
$t = "$PWD\pc\target"; $probe = "$t\$Native-pc-windows-msvc\release\examples\probe.exe"; $probe32 = "$t\i686-pc-windows-msvc\release\examples\probe.exe"
"Windows $([Environment]::OSVersion.Version), $((Get-CimInstance Win32_OperatingSystem).Caption), $Native"
$mine = "$env:LOCALAPPDATA\Sidekick\camera"; New-Item -ItemType Directory -Force $mine | Out-Null
Copy-Item "$t\x86_64-pc-windows-msvc\release\sidekick_lens.dll" "$mine\lens64.dll"; Copy-Item "$t\i686-pc-windows-msvc\release\sidekick_lens.dll" "$mine\lens32.dll"
& $probe can-source | Out-Host
# Test machines come with every camera switched off in Windows' privacy settings. People's own PCs don't.
foreach ($k in 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\webcam', 'HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\webcam', 'HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\webcam\NonPackaged') { "camera access here: $((Get-ItemProperty $k -ErrorAction SilentlyContinue).Value)  $k"; New-Item -Force -Path $k | Out-Null; Set-ItemProperty $k Value Allow }
Get-Service FrameServer, FrameServerMonitor, camsvc -ErrorAction SilentlyContinue | Format-Table Name, Status, StartType | Out-String

'- The older way, for this person only'
# On ARM the 64 bit list is read by ARM programs and by Intel ones, so each gets the library it can load.
if ($Native -eq 'x86_64') { & $probe add-show "$mine\lens64.dll" 64 } else { Copy-Item "$t\$Native-pc-windows-msvc\release\sidekick_lens.dll" "$mine\lensarm.dll"; & $probe add-show "$mine\lensarm.dll" 64 }
& $probe add-show "$mine\lens32.dll" 32
$list = & $probe list; $list; Say ($list -match 'DirectShow: Sidekick') 'it is in the list'
$list = & $probe32 list; Say ($list -match 'DirectShow: Sidekick') 'and in the list of 32 bit programs'
"without Sidekick running:"; $feed = Start-Process $probe 'feed','150' -PassThru -NoNewWindow -RedirectStandardOutput shots/feed1.txt; Start-Sleep 1
& $probe ds 5 2>&1 | Out-Host; Say (!$LASTEXITCODE) 'a 64 bit program sees the pictures'
& $probe32 ds 5 2>&1 | Out-Host; Say (!$LASTEXITCODE) 'a 32 bit program sees the pictures'
$browsers = @{ Chrome = "$env:ProgramFiles\Google\Chrome\Application\chrome.exe"; Edge = "${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe"; Firefox = "$env:ProgramFiles\Mozilla Firefox\firefox.exe" }
foreach ($b in $browsers.Keys) { if (Test-Path $browsers[$b]) { node tools/webcam/browser.mjs "$b-older" $browsers[$b] | Out-Host; if ($LASTEXITCODE) { $script:bad++ } } else { "  $b isn't here" } }
Get-Content shots/feed1.txt; if (!$feed.HasExited) { Stop-Process -Id $feed.Id }

'- The way of Windows 11'
$all = "$env:ProgramFiles\Sidekick Camera"; New-Item -ItemType Directory -Force $all | Out-Null; Copy-Item "$t\$Native-pc-windows-msvc\release\sidekick_lens.dll" "$all\lens.dll"
& $probe add-source "$all\lens.dll"; & $probe can-source | Out-Host
& $probe show-source 2>&1 | Out-Host; $shown = !$LASTEXITCODE; Say $shown 'Windows takes the camera'
if ($shown) {
  Start-Sleep 2; $list = & $probe list; $list; Say ($list -match 'Media Foundation: Sidekick') 'it is in the list'
  $feed = Start-Process $probe 'feed','200' -PassThru -NoNewWindow -RedirectStandardOutput shots/feed2.txt; Start-Sleep 1
  & $probe mf 90 2>&1 | Out-Host; Say (!$LASTEXITCODE) 'a program sees the pictures'
  & $probe remove-show 64; & $probe remove-show 32
  $list = & $probe list; Say ($list -match 'DirectShow: Sidekick') 'older programs see this one too' ($list -join '; ')
  & $probe32 ds 5 2>&1 | Out-Host; Say (!$LASTEXITCODE) 'and its pictures, in 32 bits'
  foreach ($b in $browsers.Keys) { if (Test-Path $browsers[$b]) { node tools/webcam/browser.mjs "$b-new" $browsers[$b] | Out-Host; if ($LASTEXITCODE) { $script:bad++ } } }
  if (Get-AppxPackage Microsoft.WindowsCamera) {
    Start-Process 'microsoft.windows.camera:'; Start-Sleep 12
    Add-Type -AssemblyName System.Windows.Forms,System.Drawing; $s = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
    $i = New-Object Drawing.Bitmap $s.Width,$s.Height; [Drawing.Graphics]::FromImage($i).CopyFromScreen(0,0,0,0,$i.Size); $i.Save("$PWD\shots\camera-app.png")
  } else { "  the Camera app isn't here" }
  Get-Content shots/feed2.txt; if (!$feed.HasExited) { Stop-Process -Id $feed.Id }
  & $probe hide-source; Start-Sleep 1; $list = & $probe list; Say (!($list -match 'Sidekick')) 'taken out again, nothing is left' ($list -join '; ')
}
& $probe remove-source; & $probe can-source | Out-Host
"$script:bad problems"; Stop-Transcript | Out-Null
if ($script:bad) { exit 1 }
