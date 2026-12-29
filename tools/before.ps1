# LinkWand was called Sidekick before. Somebody who has that one, with a phone and settings of their own, opens LinkWand: everything has to come along, and nothing may be lost when it fails.
$ErrorActionPreference = 'Continue'; $t = "$env:RUNNER_TEMP\before"; New-Item -ItemType Directory -Force $t | Out-Null
function Say($ok, $what, $more = '') { if ($ok) { "  ok    $what  ($more)" } else { "  FAIL  $what  ($more)" } }
$run = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run'; $old = "$env:LOCALAPPDATA\Sidekick"; $new = "$env:LOCALAPPDATA\LinkWand"; $menu = "$env:APPDATA\Microsoft\Windows"
$oldexe = "$env:LOCALAPPDATA\Programs\Sidekick\Sidekick.exe"; $newexe = "$env:LOCALAPPDATA\Programs\LinkWand\LinkWand.exe"
function Named($p) { @(Get-Process $p -ErrorAction SilentlyContinue) }
function Wait($what, $s = 25) { for ($i = 0; $i -lt $s * 4; $i++) { if (& $what) { return $true }; Start-Sleep -Milliseconds 250 }; $false }
'Coming from the version called Sidekick'
# The last one with that name, as people have it.
curl.exe -sfL -o "$t\Sidekick.exe" $env:LAST_SIDEKICK; Say ((Get-Item "$t\Sidekick.exe" -ErrorAction SilentlyContinue).VersionInfo.ProductName -eq 'Sidekick') 'the old one is there' (Get-Item "$t\Sidekick.exe").VersionInfo.ProductVersion
# Keys only this Windows user can open, a phone, and choices of their own.
$env:LINKWAND_DATA = "$t\seed"; $p = Start-Process out/lab.exe '--portable','--lab','47188' -PassThru; Start-Sleep 5; Stop-Process -Id $p.Id -Force; $env:LINKWAND_DATA = $null
$j = Get-Content "$t\seed\linkwand.json" -Raw | ConvertFrom-Json; $j.phones = @(@{ id = 'ab' * 32; name = 'My phone'; model = 'Test'; find = [Convert]::ToBase64String([byte[]](1..32)).Replace('+','-').Replace('/','_').TrimEnd('='); last = $null; since = 1 }); $j.settings.theme = 'aurora'; $j.settings.start = $true
New-Item -ItemType Directory -Force "$old\studio\pictures" | Out-Null; [IO.File]::WriteAllText("$old\sidekick.json", ($j | ConvertTo-Json -Depth 9)); 'mine' | Set-Content "$old\studio\pictures\mine.txt"
Start-Process "$t\Sidekick.exe"; Say (Wait { (Named Sidekick).Count -eq 1 -and (Named Sidekick)[0].Path -eq $oldexe -and (Get-ItemProperty $run).Sidekick }) 'it runs, and starts with Windows'; Start-Sleep 4
$had = Get-Content "$old\sidekick.json" -Raw | ConvertFrom-Json; Say ($had.cert -eq $j.cert -and $had.phones.Count -eq 1) 'it knows its phone'
Copy-Item out/LinkWand.exe "$t\LinkWand.exe"
# First a move that can't work: something lies where the settings should go.
Remove-Item -Recurse -Force $new -ErrorAction SilentlyContinue; 'in the way' | Set-Content $new; Start-Process "$t\LinkWand.exe"
Say (Wait { (Named LinkWand) | Where-Object { $_.MainWindowTitle -eq 'LinkWand' } }) 'when it cannot take over, it says so'
Say (Wait { (Named Sidekick).Count -eq 1 }) 'and the old one runs again'; $h = Get-Content "$old\sidekick.json" -Raw | ConvertFrom-Json; Say ($h.cert -eq $j.cert -and $h.phones.Count -eq 1 -and (Get-ItemProperty $run).Sidekick) 'with all it knew'
Stop-Process -Name LinkWand -Force -ErrorAction SilentlyContinue; Start-Sleep 1; Remove-Item -Force $new
# Now for real.
Start-Process "$t\LinkWand.exe"
Say (Wait { (Named LinkWand).Count -eq 1 -and (Named LinkWand)[0].Path -eq $newexe -and (Test-Path "$new\linkwand.json") }) 'LinkWand runs'
$k = Get-Content "$new\linkwand.json" -Raw | ConvertFrom-Json; Say ($k.cert -eq $j.cert -and $k.key -eq $j.key) 'with the same keys, so no phone has to be paired again'; Say ($k.phones.Count -eq 1 -and $k.phones[0].name -eq 'My phone' -and $k.settings.theme -eq 'aurora') 'the phone came along, and the look it showed, though a new one starts green'; Say (Test-Path "$new\studio\pictures\mine.txt") "and the webcam's own pictures"
Say (Wait { !(Named Sidekick) -and !(Test-Path $oldexe) -and !(Test-Path $old) }) 'then the old one is gone' ((Get-ChildItem -Recurse $old -ErrorAction SilentlyContinue).FullName -join ', ')
Say (!(Get-ItemProperty $run).Sidekick -and (Get-ItemProperty $run).LinkWand -like '*--quiet') 'only LinkWand starts with Windows'
Say (!(Test-Path "$menu\Start Menu\Programs\Sidekick.lnk") -and !(Test-Path "$menu\SendTo\My phone (Sidekick).lnk") -and !(Test-Path 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\Sidekick')) 'no trace in the menus or the list of programs'
$cams = @(Get-ChildItem 'HKCU:\Software\Classes\CLSID\{860BB310-5D01-11D0-BD3B-00A0C911CE86}\Instance' -ErrorAction SilentlyContinue | ForEach-Object { $_.GetValue('FriendlyName') }); Say ($cams -contains 'LinkWand Webcam' -and $cams -notcontains 'Sidekick Webcam') 'the webcam has its new name and is there once' ($cams -join ', ')
$id = (Named LinkWand)[0].Id; Start-Process $newexe; Start-Sleep 3; Say ((Named LinkWand).Count -eq 1 -and (Named LinkWand)[0].Id -eq $id) 'opening it again shows the same one'
Start-Process $newexe '--uninstall','--quiet'; Say (Wait { !(Named LinkWand) -and !(Test-Path $newexe) }) 'and it can be removed'
# Settings that can't be read: nothing of them can come along, so nothing of the old one may be thrown away either.
New-Item -ItemType Directory -Force "$old\studio\pictures", (Split-Path $oldexe) | Out-Null; 'not settings' | Set-Content "$old\sidekick.json"; 'mine' | Set-Content "$old\studio\pictures\mine.txt"; Copy-Item "$t\Sidekick.exe" $oldexe
Start-Process "$t\LinkWand.exe"; Say (Wait { (Named LinkWand).Count -eq 1 -and (Named LinkWand)[0].Path -eq $newexe -and (Test-Path "$new\linkwand.json") }) 'with a damaged old one LinkWand starts afresh'; Start-Sleep 12
Say ((Test-Path "$old\studio\pictures\mine.txt") -and (Get-Content "$old\sidekick.json") -eq 'not settings' -and (Test-Path $oldexe)) 'and leaves everything of the old one where it is' ((Get-ChildItem -Recurse $old -ErrorAction SilentlyContinue).Name -join ', ')
Start-Process $newexe '--uninstall','--quiet'; $null = Wait { !(Named LinkWand) -and !(Test-Path $newexe) }; Remove-Item -Recurse -Force $old, (Split-Path $oldexe) -ErrorAction SilentlyContinue
