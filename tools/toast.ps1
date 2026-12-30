# Uses a Windows notification the way a person does, through what Windows shows on the screen: types into it, presses its buttons, puts it away.
# usage: toast.ps1 loud | see | type <words> | press <button> | aside | center | clear <words in it> | away
param($do, $what = '')
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes, System.Windows.Forms
$A = [System.Windows.Automation.AutomationElement]; $any = [System.Windows.Automation.Condition]::TrueCondition; $all = [System.Windows.Automation.TreeScope]::Descendants
Add-Type @'
using System; using System.Runtime.InteropServices;
public static class K { [DllImport("user32.dll")] public static extern void keybd_event(byte k, byte s, uint f, UIntPtr x);
  public static void Win(byte k) { keybd_event(0x5B,0,0,UIntPtr.Zero); keybd_event(k,0,0,UIntPtr.Zero); keybd_event(k,0,2,UIntPtr.Zero); keybd_event(0x5B,0,2,UIntPtr.Zero); } }
'@
function Tops { @($A::RootElement.FindAll([System.Windows.Automation.TreeScope]::Children, $any) | Where-Object { $_.Current.ClassName -eq 'Windows.UI.Core.CoreWindow' -or $_.Current.ClassName -eq 'ControlCenterWindow' -or $_.Current.Name -match 'otification' }) }
function Parts($ms = 6000) { $end = (Get-Date).AddMilliseconds($ms); do { $l = @(Tops | ForEach-Object { $_.FindAll($all, $any) } | Where-Object { $_ -and $_.Current.ControlType }); if ($l.Count -gt 3) { return $l }; Start-Sleep -Milliseconds 150 } while ((Get-Date) -lt $end); return $l }
function Say($l) { $l | ForEach-Object { "$($_.Current.ControlType.ProgrammaticName.Replace('ControlType.','')) | $($_.Current.Name) | $($_.Current.AutomationId) | $($_.Current.ClassName)" } | Select-Object -Unique -First 80 }
function Press($e) { try { $e.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern).Invoke() } catch { $r = $e.Current.BoundingRectangle; [System.Windows.Forms.Cursor]::Position = New-Object Drawing.Point ([int]($r.X + $r.Width / 2)), ([int]($r.Y + $r.Height / 2)); "no press: $_" } }
switch ($do) {
  # Test machines start with Do not disturb on. Its button is the first thing in the notification center.
  'loud' { [K]::Win(0x4E); Start-Sleep 3; $b = Parts | Where-Object { $_.Current.Name -match 'disturb' -and $_.Current.ControlType.ProgrammaticName -match 'Button' } | Select-Object -First 1; Say (Parts); if ($b) { try { $b.GetCurrentPattern([System.Windows.Automation.TogglePattern]::Pattern).Toggle() } catch { Press $b } } else { 'no button, so by key'; [System.Windows.Forms.SendKeys]::SendWait(' ') }; Start-Sleep 1; Say (Parts) }
  'see' { Say (Parts) }
  'type' { $e = Parts | Where-Object { $_.Current.ControlType.ProgrammaticName -eq 'ControlType.Edit' } | Select-Object -First 1; if (!$e) { 'NO BOX'; Say (Parts 500); exit 1 }; try { $e.SetFocus() } catch { }; $e.GetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern).SetValue($what); 'typed' }
  'press' { $e = Parts | Where-Object { $_.Current.ControlType.ProgrammaticName -eq 'ControlType.Button' -and $_.Current.Name -eq $what } | Select-Object -First 1; if (!$e) { "NO BUTTON $what"; Say (Parts 500); exit 1 }; Press $e; 'pressed' }
  'aside' { $e = Parts | Where-Object { $_.Current.AutomationId -match 'Dismiss|Close' -or $_.Current.Name -match '^(Move this notification|Dismiss|Close)' } | Select-Object -First 1; if (!$e) { 'NO CLOSE'; Say (Parts 500); exit 1 }; "pressing $($e.Current.Name) | $($e.Current.AutomationId)"; Press $e }
  'center' { [K]::Win(0x4E); Start-Sleep 2; Say (Parts) }
  'clear' { $l = Parts; $e = $l | Where-Object { $_.Current.Name -like "*$what*" -and $_.Current.ControlType.ProgrammaticName -eq 'ControlType.ListItem' } | Select-Object -First 1; if (!$e) { 'NOT THERE'; Say $l; exit 1 }; try { $e.SetFocus() } catch { }; $b = $e.FindAll($all, $any) | Where-Object { $_.Current.Name -match 'Clear|Dismiss|Close' } | Select-Object -First 1; if ($b) { "pressing $($b.Current.Name)"; Press $b } else { Say $e.FindAll($all, $any); [System.Windows.Forms.SendKeys]::SendWait('{DELETE}'); 'pressed Delete' } }
  'away' { [System.Windows.Forms.SendKeys]::SendWait('{ESC}') }
}
