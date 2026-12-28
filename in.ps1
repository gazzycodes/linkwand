Start-Sleep 5; $a = "session $((Get-Process -Id $PID).SessionId), $env:SESSIONNAME, $env:USERNAME`n"
for ($i = 0; $i -lt 10; $i++) { $a += "$i endpoints: $((Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\MMDevices\Audio\Render\*' -ErrorAction SilentlyContinue | ForEach-Object { "$($_.PSChildName) $($_.DeviceState)" }) -join '; ') / $((Get-PnpDevice -Class AudioEndpoint -ErrorAction SilentlyContinue | ForEach-Object { "$($_.FriendlyName) $($_.Status)" }) -join '; ')`n"; Set-Content C:\probe\out.txt $a; Start-Sleep 3 }
Set-Content C:\probe\done.txt done
