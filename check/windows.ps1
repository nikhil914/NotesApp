Add-Type -AssemblyName System.Windows.Forms, System.Drawing
$out = "$PWD\shots"; New-Item -ItemType Directory -Force $out | Out-Null
function Shot($n) { $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $i = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  $g = [System.Drawing.Graphics]::FromImage($i); $g.CopyFromScreen(0, 0, 0, 0, $i.Size); $i.Save("$out\$n.png") }
function Keys($k, $s = 2) { [System.Windows.Forms.SendKeys]::SendWait($k); Start-Sleep $s }
$msi = (Get-ChildItem desktopApp\build\compose\binaries\main\msi\*.msi)[0]
"$($msi.Name) $($msi.Length)" | Tee-Object "$out\info.txt"
$p = Start-Process msiexec -ArgumentList "/i `"$($msi.FullName)`" /qn /l*v `"$out\install.log`"" -Wait -PassThru
"install exit $($p.ExitCode)" | Tee-Object -Append "$out\info.txt"
$exe = Get-ChildItem "$env:LOCALAPPDATA\NoteRead\NoteRead.exe", "$env:LOCALAPPDATA\Programs\NoteRead\NoteRead.exe", "$env:ProgramFiles\NoteRead\NoteRead.exe" -ErrorAction SilentlyContinue | Select-Object -First 1
"exe $($exe.FullName)" | Tee-Object -Append "$out\info.txt"
Get-ChildItem "$env:APPDATA\Microsoft\Windows\Start Menu\Programs" -Recurse -Filter *.lnk | Select-Object -Expand FullName | Out-File -Append "$out\info.txt"
cmd /c "reg query HKCU\Software\Classes /s /f NoteRead 2>nul" | Out-File -Append "$out\info.txt"
cmd /c "reg query HKCU\Software\Classes\.txt /s 2>nul" | Out-File -Append "$out\info.txt"
Set-Content "$env:TEMP\first note.txt" "First note`r`nBuy milk and bread. Call the bank."
Set-Content "$env:TEMP\second.txt" "Second note"
Start-Process $exe.FullName -ArgumentList "`"$env:TEMP\first note.txt`""
Start-Sleep 20; Shot w1
Start-Process $exe.FullName -ArgumentList "`"$env:TEMP\second.txt`""; Start-Sleep 6; Shot w2
"processes $((Get-Process NoteRead).Count)" | Tee-Object -Append "$out\info.txt"
$w = Get-Process NoteRead | Where-Object MainWindowTitle | Select-Object -First 1; "title $($w.MainWindowTitle)" | Tee-Object -Append "$out\info.txt"
(New-Object -ComObject WScript.Shell).AppActivate($w.Id) | Out-Null; Start-Sleep 1
Keys "^{END}"; Keys " and more"; Keys "^s" 3; Shot w3
"saved: $(Get-Content "$env:TEMP\second.txt" -Raw)" | Tee-Object -Append "$out\info.txt"
Keys "^o" 4; Shot w4; Keys "{ESC}"
Keys "{F9}" 15; Shot w5
Get-CimInstance Win32_SoundDevice | Select-Object -Expand Name | Out-File -Append "$out\info.txt"
$w.CloseMainWindow() | Out-Null; Start-Sleep 6
"left running $(@(Get-Process NoteRead -ErrorAction SilentlyContinue).Count)" | Tee-Object -Append "$out\info.txt"
Start-Process $exe.FullName; Start-Sleep 12; Shot w6
Get-Process NoteRead | Stop-Process
Get-ChildItem "$env:LOCALAPPDATA\NoteRead Data" | Out-File -Append "$out\info.txt"
$p = Start-Process msiexec -ArgumentList "/x `"$($msi.FullName)`" /qn" -Wait -PassThru
"uninstall exit $($p.ExitCode), exe left $(Test-Path $exe.FullName), notes left $(Test-Path "$env:LOCALAPPDATA\NoteRead Data\*")" | Tee-Object -Append "$out\info.txt"
