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
Remove-Item "$env:USERPROFILE\.pdfbox.cache" -ErrorAction SilentlyContinue
"fonts $((Get-ChildItem C:\Windows\Fonts).Count)" | Tee-Object -Append "$out\info.txt"
Start-Process $exe.FullName -ArgumentList "`"$PWD\check\helvetica.pdf`""
foreach ($n in 1..12) { Start-Sleep 5; "$($n * 5) s: $((Get-Process NoteRead | Where-Object MainWindowTitle).MainWindowTitle), cache $(Test-Path "$env:USERPROFILE\.pdfbox.cache")" | Out-File -Append "$out\info.txt"; if ($n -in 2, 4, 8, 12) { Shot "p$n" } }
Start-Process $exe.FullName -ArgumentList "`"$PWD\check\moby.pdf`""; Start-Sleep 12; Shot q1
Get-Process NoteRead | Stop-Process
