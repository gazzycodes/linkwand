# A plain window that counts what reaches it: clicks, moves, the wheel, keys. Used by rights.ps1, once with ordinary rights and once as administrator.
param($Name, [int]$X, [int]$Y, $Out)
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
$f = New-Object Windows.Forms.Form; $f.Text = $Name; $f.StartPosition = 'Manual'; $f.Left = $X; $f.Top = $Y; $f.Width = 360; $f.Height = 300; $f.KeyPreview = $true
$script:n = @{ down = 0; up = 0; move = 0; wheel = 0; key = 0 }; function Save { "$($n.down) $($n.up) $($n.move) $($n.wheel) $($n.key)" | Set-Content $Out }
$f.Add_MouseDown({ $script:n.down++; Save }); $f.Add_MouseUp({ $script:n.up++; Save }); $f.Add_MouseMove({ $script:n.move++; Save }); $f.Add_MouseWheel({ $script:n.wheel++; Save }); $f.Add_KeyDown({ $script:n.key++; Save }); Save
[void]$f.ShowDialog()
