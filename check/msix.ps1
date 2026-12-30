$ErrorActionPreference = "Continue"; $PSDefaultParameterValues["*:Encoding"] = "utf8"
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
Add-Type @'
using System; using System.Runtime.InteropServices;
public static class W {
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint f, uint x, uint y, uint d, IntPtr e);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int c);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)] struct Info {
    public int size; public uint mask; public IntPtr window; public string verb, file, parameters, directory; public int show; public IntPtr app, list;
    public string type; public IntPtr key; public uint hotKey; public IntPtr icon, process;
  }
  [DllImport("shell32.dll", CharSet = CharSet.Unicode, SetLastError = true)] static extern bool ShellExecuteExW(ref Info i);
  public static string OpenFile(string type, string path) {
    var i = new Info { mask = 1, file = path, type = type, show = 1 }; i.size = Marshal.SizeOf(i);
    return ShellExecuteExW(ref i) + " " + Marshal.GetLastWin32Error();
  }
}
'@
[W]::SetProcessDPIAware() | Out-Null
$out = "$PWD\shots"; New-Item -ItemType Directory -Force $out | Out-Null
function Log($t) { "$(Get-Date -Format HH:mm:ss) $t" | Tee-Object -Append "$out\info.txt" }
function Shot($n) { $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $i = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  $g = [System.Drawing.Graphics]::FromImage($i); $g.CopyFromScreen(0, 0, 0, 0, $i.Size); $i.Save("$out\$n.png") }
function Keys($k, $s = 1) { [System.Windows.Forms.SendKeys]::SendWait($k); Start-Sleep $s }
function Click($x, $y, $s = 1) { [W]::SetCursorPos($x, $y) | Out-Null; Start-Sleep -Milliseconds 200; [W]::mouse_event(2, 0, 0, 0, 0); [W]::mouse_event(4, 0, 0, 0, 0); Start-Sleep $s }
function App { Get-Process NoteRead -ErrorAction SilentlyContinue | Where-Object MainWindowHandle -ne 0 | Select-Object -First 1 }
function Front { $p = App; [W]::ShowWindow($p.MainWindowHandle, 3) | Out-Null; [W]::SetForegroundWindow($p.MainWindowHandle) | Out-Null; Start-Sleep 2 }
function Close { (App).CloseMainWindow() | Out-Null; Start-Sleep 5; Log "still running after closing: $(@(Get-Process NoteRead -ErrorAction SilentlyContinue).Count)" }

$sdk = (Get-ChildItem 'C:\Program Files (x86)\Windows Kits\10\bin\10.*\x64\signtool.exe' | Sort-Object { [version]$_.Directory.Parent.Name } | Select-Object -Last 1).DirectoryName
$msix = (Get-ChildItem desktopApp\build\store\*.msix)[0]
Log "$($msix.Name) $($msix.Length) sdk $sdk"
Copy-Item $msix.FullName signed.msix
$cert = New-SelfSignedCertificate -Type Custom -Subject 'CN=NoteRead' -KeyUsage DigitalSignature -CertStoreLocation Cert:\CurrentUser\My -TextExtension @('2.5.29.37={text}1.3.6.1.5.5.7.3.3', '2.5.29.19={text}')
Export-Certificate -Cert $cert -FilePath t.cer | Out-Null
Import-Certificate t.cer -CertStoreLocation Cert:\LocalMachine\TrustedPeople | Out-Null
& "$sdk\signtool.exe" sign /fd SHA256 /sha1 $cert.Thumbprint signed.msix | Out-File -Append "$out\info.txt"
try { Set-DisplayResolution -Width 1920 -Height 1080 -Force } catch { Log "resolution: $_" }
Add-AppxPackage "$PWD\signed.msix" -ErrorVariable failed; if ($failed) { Log "install: $failed" }
$package = Get-AppxPackage NoteRead
Log "installed $($package.PackageFullName) $($package.Status)"
$id = "$($package.PackageFamilyName)!NoteRead"
$private = "$env:LOCALAPPDATA\Packages\$($package.PackageFamilyName)\LocalCache\Local"

Start-Process "shell:AppsFolder\$id"; Start-Sleep 12; Front
Keys 'Kept after closing' 3; Shot 01-first
Close
Log "private: $((Get-ChildItem -Recurse $private -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName.Replace($private, '') }) -join ', ')"
Log "real folder there: $(Test-Path "$env:LOCALAPPDATA\NoteRead Data")"
Start-Process "shell:AppsFolder\$id"; Start-Sleep 8; Front; Shot 02-again

$docs = "$HOME\Documents"; Copy-Item check\Trip.txt, check\Player.kt, check\moby.azw3 $docs; Set-Content "$docs\Second.txt" 'Opened while the app was closed'
$type = (Get-Item HKCU:\Software\Classes\.txt\OpenWithProgids).Property | Where-Object { $_ -like 'AppX*' -and (Get-ItemProperty "HKCU:\Software\Classes\$_\Application" -ErrorAction SilentlyContinue).AppUserModelID -eq $id }
Log "type $type"
Log "file: $([W]::OpenFile($type, "$docs\Trip.txt"))"; Start-Sleep 6; Log "processes: $(@(Get-Process NoteRead -ErrorAction SilentlyContinue).Count)"; Front; Shot 03-file
Keys '^{END}'; Keys 'Saved from the package'; Keys '^s' 3
Log "saved: $((Get-Content "$docs\Trip.txt" -Tail 1))"
Close
Log "file: $([W]::OpenFile($type, "$docs\Second.txt"))"; Start-Sleep 9; Front; Shot 04-closed
Click 29 82; Click 73 438 2; Shot 05-signin; Keys '{ENTER}' 8; Shot 05-signin2
$ids = @(Get-Process NoteRead).Id
Get-NetTCPConnection -State Listen | Where-Object { $ids -contains $_.OwningProcess } | ForEach-Object { Log "listening on $($_.LocalAddress):$($_.LocalPort)" }
Get-Process msedge, chrome, firefox -ErrorAction SilentlyContinue | Stop-Process -Force
Close
Get-Process NoteRead -ErrorAction SilentlyContinue | Stop-Process -Force
try { Set-DisplayResolution -Width 1440 -Height 900 -Force } catch {}
Start-Process "shell:AppsFolder\$id"; Start-Sleep 9; Front
Click 128 82; Click 142 324 2; Shot 06-voices; Keys '{ESC}'
Keys '^o' 4; Keys "$docs\Player.kt{ENTER}" 4; Shot 07-code
Keys '^h' 2; Shot 07-find; Keys '{ESC}'; Click 128 82; Click 142 428 2; Shot 07-split; Click 128 82; Click 142 428
Keys '^,' 2; Shot 07-settings; Keys '{ESC}'
Keys '^o' 4; Keys "$docs\moby.azw3{ENTER}" 8; Shot 08-book
Click 1395 41 2; Shot 08-a; Keys '{ESC}'; Click 1359 41 2; Shot 08-b; Keys '{ESC}'
Close

$kit = 'C:\Program Files (x86)\Windows Kits\10\App Certification Kit\appcert.exe'
Log "kit: $(Test-Path $kit)"
if ($env:KIT -and (Test-Path $kit)) {
  & $kit reset | Out-Null
  $p = Start-Process $kit -ArgumentList "test -appxpackagepath `"$PWD\signed.msix`" -reportoutputpath `"$out\kit.xml`"" -PassThru -NoNewWindow -RedirectStandardOutput "$out\kit.txt"
  if (-not $p.WaitForExit(900000)) { $p.Kill(); Log 'kit timed out' }
  Shot 09-kit
}
Get-AppxPackage NoteRead | Remove-AppxPackage
Log "after uninstall: package $(@(Get-AppxPackage NoteRead).Count), private $(Test-Path $private)"
exit 0
