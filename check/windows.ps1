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
"font MB $([int]((Get-ChildItem C:\Windows\Fonts | Measure-Object Length -Sum).Sum / 1MB))" | Out-File -Append "$out\info.txt"
function Time($name) {
  $clock = [Diagnostics.Stopwatch]::StartNew(); $dumps = 0
  Start-Process $exe.FullName -ArgumentList "`"$PWD\check\helvetica.pdf`""
  while ($clock.Elapsed.TotalSeconds -lt 180) {
    Start-Sleep -Milliseconds 500
    $w = Get-Process NoteRead -ErrorAction SilentlyContinue | Where-Object MainWindowTitle
    if ($w -and $clock.Elapsed.TotalSeconds -gt 12) { break }
    if ($w -and $dumps -lt 4 -and $clock.Elapsed.TotalSeconds -gt 8 * ($dumps + 1)) { $dumps++; & "$env:JAVA_HOME\bin\jstack.exe" $w.Id *> "$out\stack-$name-$dumps.txt" }
  }
  "$name $([int]$clock.Elapsed.TotalSeconds) s: $($w.MainWindowTitle), cache $(Test-Path "$env:USERPROFILE\.pdfbox.cache")" | Out-File -Append "$out\info.txt"
  Shot $name
}
$data = "$env:LOCALAPPDATA\NoteRead Data"
Time first
Start-Process $exe.FullName -ArgumentList "`"$PWD\check\moby.pdf`""; Start-Sleep 12; Shot q1
Keys '{ESC}'; Keys '^+o' 3; Shot web1; Keys 'https://www.gutenberg.org/files/1342/1342-h/1342-h.htm' 1; Keys '{ENTER}' 20; Shot web2
Get-Process NoteRead | Stop-Process
