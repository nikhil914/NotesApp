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
  [ComImport, Guid("2e941141-7f97-4756-ba1d-9decde894a3d"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
  interface IActivate {
    int ActivateApplication([MarshalAs(UnmanagedType.LPWStr)] string id, [MarshalAs(UnmanagedType.LPWStr)] string args, int options, out uint pid);
    int ActivateForFile([MarshalAs(UnmanagedType.LPWStr)] string id, IntPtr items, [MarshalAs(UnmanagedType.LPWStr)] string verb, out uint pid);
  }
  [ComImport, Guid("45BA127D-10A8-46EA-8AB7-56EA9078943C")] class Activator {}
  [DllImport("shell32.dll", CharSet = CharSet.Unicode, PreserveSig = false)] static extern void SHCreateItemFromParsingName(string p, IntPtr b, ref Guid i, out IntPtr o);
  [DllImport("shell32.dll", PreserveSig = false)] static extern void SHCreateShellItemArrayFromShellItem(IntPtr s, ref Guid i, out IntPtr o);
  public static string OpenFile(string id, string path) {
    var item = new Guid("43826d1e-e718-42ee-bc55-a1e261c37bfe"); var array = new Guid("b63ea76d-1f85-456f-a19c-48159efa858b");
    IntPtr s, a; uint pid; SHCreateItemFromParsingName(path, IntPtr.Zero, ref item, out s); SHCreateShellItemArrayFromShellItem(s, ref array, out a);
    int r = ((IActivate)new Activator()).ActivateForFile(id, a, "open", out pid); return "result " + r.ToString("x") + " pid " + pid;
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

$docs = "$HOME\Documents"; Copy-Item check\Trip.txt, check\Player.kt, check\moby.azw3 $docs
Log "file: $([W]::OpenFile($id, "$docs\Trip.txt"))"; Start-Sleep 5; Shot 03-file
Log "processes: $(@(Get-Process NoteRead).Count)"
Keys '^{END}'; Keys 'Saved from the package'; Keys '^s' 3
Log "saved: $((Get-Content "$docs\Trip.txt" -Tail 1))"
Click 29 82; Shot 04-menu; Keys '{ESC}'
Keys '^o' 4; Shot 05-dialog; Keys "$docs\Player.kt{ENTER}" 4; Shot 06-code
Keys '^o' 4; Keys "$docs\moby.azw3{ENTER}" 8; Shot 07-book
Close

$kit = 'C:\Program Files (x86)\Windows Kits\10\App Certification Kit\appcert.exe'
Log "kit: $(Test-Path $kit)"
if (Test-Path $kit) {
  & $kit reset | Out-Null
  $p = Start-Process $kit -ArgumentList "test -appxpackagepath `"$PWD\signed.msix`" -reportoutputpath `"$out\kit.xml`"" -PassThru -NoNewWindow -RedirectStandardOutput "$out\kit.txt"
  if (-not $p.WaitForExit(900000)) { $p.Kill(); Log 'kit timed out' }
  Shot 08-kit
}
Get-AppxPackage NoteRead | Remove-AppxPackage
Log "after uninstall: package $(@(Get-AppxPackage NoteRead).Count), private $(Test-Path $private)"
exit 0
