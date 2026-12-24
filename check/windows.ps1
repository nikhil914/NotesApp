Add-Type -AssemblyName System.Windows.Forms, System.Drawing
$out = "$PWD\shots"; New-Item -ItemType Directory -Force $out | Out-Null
function Shot($n) { $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $i = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  $g = [System.Drawing.Graphics]::FromImage($i); $g.CopyFromScreen(0, 0, 0, 0, $i.Size); $i.Save("$out\$n.png") }
function Keys($k, $s = 2) { [System.Windows.Forms.SendKeys]::SendWait($k); Start-Sleep $s }
$msi = (Get-ChildItem desktopApp\build\compose\binaries\main\msi\*.msi)[0]
"$($msi.Name) $($msi.Length)" | Tee-Object "$out\info.txt"
Invoke-WebRequest https://github.com/nikhil914/NotesApp/releases/download/v1.0.0/noteread-v1.0.0.msi -OutFile old.msi
$exe = "$env:LOCALAPPDATA\NoteRead\NoteRead.exe"
function Installed { Get-ItemProperty HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*, HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\* -ErrorAction SilentlyContinue | Where-Object DisplayName -like 'NoteRead*' | ForEach-Object { "$($_.DisplayName) $($_.DisplayVersion)" } }
function Install($f) { $p = Start-Process msiexec -ArgumentList "/i `"$f`" /qn" -Wait -PassThru; "install $f exit $($p.ExitCode): $((Installed) -join ', ')" | Out-File -Append "$out\info.txt" }
Install "$PWD\old.msi"
Start-Process $exe; Start-Sleep 10; $w = New-Object -ComObject WScript.Shell; $w.AppActivate('NoteRead'); Keys 'Text kept from the old version' 4; Shot u1
Get-Process NoteRead | ForEach-Object { $_.CloseMainWindow() }; Start-Sleep 5
Install $msi.FullName
Start-Process $exe; Start-Sleep 10; Shot u2; Keys '%'; Get-Process NoteRead | Stop-Process
