; Inno Setup script for the Endpoint Studio installer (a branded wizard: welcome banner, install folder, desktop icon, start when done).
;
; It is a thin wrapper around the install folder the jpack Maven plugin builds (target/jpack/image/windows-x64: EndpointStudio.exe =
; the jpack stub, jpack.json, runtime/, app/). Updating Endpoint Studio, the Java runtime and the stub itself
; is done by the stub from then on, so this installer never has to run again. The release workflow calls it with:
;   /DAppVersion=...     the version shown in the installer and in Apps & features, such as 0.1.0
;   /DFileVersion=...    the same as digits only (1.2.3), for the file properties
;   /DImageDir=...       the jpack install folder to package
;   /DOutputDir=...      where to write the setup exe
;   /DIconFile=...       Endpoint Studio's .ico
; The file is always called EndpointStudio-Setup.exe, so releases/latest/download/EndpointStudio-Setup.exe never changes.

#ifndef AppVersion
  #define AppVersion "0.0.0"
#endif
#ifndef FileVersion
  #define FileVersion "0.0.0"
#endif
#ifndef ImageDir
  #define ImageDir "..\..\target\jpack\image\windows-x64"
#endif
#ifndef OutputDir
  #define OutputDir "..\..\target\installer"
#endif
#ifndef IconFile
  #define IconFile "..\..\src\main\resources\icon.ico"
#endif

[Setup]
; Never change AppId: it is how a newer installer finds an installed Endpoint Studio and upgrades it in place.
AppId={{70381629-3A2A-4B12-A1E8-40352AE0D8A3}
AppName=Endpoint Studio
AppVersion={#AppVersion}
AppVerName=Endpoint Studio {#AppVersion}
AppPublisher=Endpoint Studio
AppPublisherURL=https://github.com/B077AS/endpoint-studio
AppSupportURL=https://github.com/B077AS/endpoint-studio/issues
AppUpdatesURL=https://github.com/B077AS/endpoint-studio/releases
VersionInfoVersion={#FileVersion}
VersionInfoDescription=Endpoint Studio installer
; For this user only: no administrator prompt, Endpoint Studio lands in %LOCALAPPDATA%\Programs\Endpoint Studio, and the folder stays
; writable for the stub's updates.
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
DefaultDirName={autopf}\Endpoint Studio
DefaultGroupName=Endpoint Studio
; A first install may pick the folder; an upgrade silently reuses the one Endpoint Studio is already in.
DisableDirPage=auto
DisableProgramGroupPage=yes
DisableWelcomePage=no
WizardStyle=modern
WizardImageFile=wizard-large.bmp,wizard-large-150.bmp,wizard-large-200.bmp
WizardSmallImageFile=wizard-small.bmp,wizard-small-150.bmp,wizard-small-200.bmp
SetupIconFile={#IconFile}
UninstallDisplayIcon={app}\EndpointStudio.exe
UninstallDisplayName=Endpoint Studio
OutputDir={#OutputDir}
OutputBaseFilename=EndpointStudio-Setup
Compression=lzma2
SolidCompression=yes
; Endpoint Studio may be running when a newer one is installed: close it, install, offer to start it again.
CloseApplications=yes
RestartApplications=no

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"

[InstallDelete]
; Running the installer over an install that has updated itself starts from a clean slate: these folders are replaced as a whole,
; and a half-downloaded update or the folder a swap set aside must not outlive the files they belong to. Your data is untouched.
Type: filesandordirs; Name: "{app}\runtime"
Type: filesandordirs; Name: "{app}\app"
; (older installs shipped a launcher folder: clear it away)
Type: filesandordirs; Name: "{app}\launcher"
Type: filesandordirs; Name: "{app}\update"
Type: filesandordirs; Name: "{app}\old"

[Files]
Source: "{#ImageDir}\*"; DestDir: "{app}"; Flags: recursesubdirs createallsubdirs ignoreversion

[Icons]
Name: "{group}\Endpoint Studio"; Filename: "{app}\EndpointStudio.exe"
Name: "{autodesktop}\Endpoint Studio"; Filename: "{app}\EndpointStudio.exe"; Tasks: desktopicon

[UninstallDelete]
; Updates add and replace files the installer never saw (a new runtime, the update and old folders, a stub that was renamed aside):
; remove the whole install folder, not just what Setup copied.
; Uninstalling removes the program, not your work: collections, environments, history and settings live in
; %LOCALAPPDATA%\io.github.b077as.endpointstudio and are left alone, and secret values stay in Windows Credential Manager.
Type: filesandordirs; Name: "{app}"

[Run]
Filename: "{app}\EndpointStudio.exe"; Description: "{cm:LaunchProgram,Endpoint Studio}"; Flags: nowait postinstall skipifsilent
