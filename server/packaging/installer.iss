; Inno Setup script - builds localStorage-Setup-<version>.exe (Windows installer).
; Built by CI (.github/workflows/build-server.yml) after PyInstaller has produced the server\dist\localstorage folder.
; Local build:  iscc server\packaging\installer.iss

#define AppName "localStorage Server"
#define AppVersion "4.0.0-pre1"

[Setup]
AppId={{B6B1B4C1-7C0A-4E9B-9B52-2D2F0F5A1C31}
AppName={#AppName}
AppVersion={#AppVersion}
AppPublisher=localStorage
DefaultDirName={autopf}\localStorage
DefaultGroupName=localStorage
PrivilegesRequired=admin
OutputDir=..\dist
OutputBaseFilename=localStorage-Setup-{#AppVersion}
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
ArchitecturesInstallIn64BitMode=x64
ChangesEnvironment=yes
UninstallDisplayName={#AppName}

[Files]
Source: "..\dist\localstorage\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Tasks]
Name: "autostart"; Description: "Start automatically when Windows starts (recommended)"
Name: "firewall"; Description: "Allow access from my home network (Private networks only)"
Name: "addpath"; Description: "Add the ""localstorage"" command to PATH"; Flags: unchecked

[Icons]
Name: "{group}\Connect a phone (QR code)"; Filename: "powershell.exe"; Parameters: "-NoProfile -WindowStyle Hidden -Command ""Start-Process -FilePath '{app}\localstorage.exe' -ArgumentList 'setup','--gui' -Verb RunAs"""
Name: "{group}\localStorage status"; Filename: "{cmd}"; Parameters: "/k ""{app}\localstorage.exe"" status"
Name: "{group}\Start server"; Filename: "{app}\localstorage.exe"; Parameters: "start"
Name: "{group}\Stop server"; Filename: "{app}\localstorage.exe"; Parameters: "stop"

[Run]
; 1) first-time setup + pairing. The API key and PIN go to a file on the Desktop, shown once.
Filename: "{app}\localstorage.exe"; Parameters: "init --storage ""{code:GetStorage}"" {code:GetPinParam} {code:GetQuotaParam} --pair-page ""{userdesktop}\localStorage-pairing.html"""; Flags: runhidden waituntilterminated; StatusMsg: "Setting up localStorage..."
Filename: "{app}\localstorage.exe"; Parameters: "autostart enable --boot"; Flags: runhidden waituntilterminated; Tasks: autostart; StatusMsg: "Enabling start on boot..."
Filename: "{app}\localstorage.exe"; Parameters: "firewall enable"; Flags: runhidden waituntilterminated; Tasks: firewall; StatusMsg: "Opening the firewall for your home network..."
Filename: "{app}\localstorage.exe"; Parameters: "start"; Flags: runhidden waituntilterminated; StatusMsg: "Starting the server..."
Filename: "{userdesktop}\localStorage-pairing.html"; Description: "Show the QR code to connect my phone (delete the page afterwards)"; Flags: postinstall skipifsilent shellexec; Check: PairPageExists

[UninstallRun]
Filename: "{sys}\schtasks.exe"; Parameters: "/End /TN LocalStorageServer"; Flags: runhidden; RunOnceId: "EndTask"
Filename: "{sys}\taskkill.exe"; Parameters: "/F /T /IM localstorage.exe"; Flags: runhidden; RunOnceId: "KillServer"
Filename: "{app}\localstorage.exe"; Parameters: "stop"; Flags: runhidden; RunOnceId: "StopServer"
Filename: "{app}\localstorage.exe"; Parameters: "autostart disable"; Flags: runhidden; RunOnceId: "DisableAutostart"
Filename: "{app}\localstorage.exe"; Parameters: "firewall disable"; Flags: runhidden; RunOnceId: "DisableFirewall"

[Code]
var
  SetupPage: TInputQueryWizardPage;

procedure ShowDriveSpace;
var
  I: Integer;
  Root, Text: String;
  Free, Total: Int64;
  Info: TNewStaticText;
begin
  Text := 'Free space:';
  for I := Ord('C') to Ord('Z') do
  begin
    Root := Chr(I) + ':\';
    if DirExists(Root) and GetSpaceOnDisk64(Root, Free, Total) then
      Text := Text + '   ' + Chr(I) + ': ' + IntToStr(Free div 1073741824) + ' of ' + IntToStr(Total div 1073741824) + ' GB';
  end;
  Info := TNewStaticText.Create(SetupPage);
  Info.Parent := SetupPage.Surface;
  Info.AutoSize := False;
  Info.WordWrap := True;
  Info.Left := 0;
  Info.Top := SetupPage.Edits[2].Top + SetupPage.Edits[2].Height + ScaleY(8);
  Info.Width := SetupPage.SurfaceWidth;
  Info.Height := ScaleY(40);
  Info.Caption := Text;
end;

function PairPageExists: Boolean;
begin
  Result := FileExists(ExpandConstant('{userdesktop}\localStorage-pairing.html'));
end;

{ An older copy that is still running keeps its files locked. }
function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code: Integer;
begin
  Exec(ExpandConstant('{sys}\schtasks.exe'), '/End /TN LocalStorageServer', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Exec(ExpandConstant('{sys}\taskkill.exe'), '/F /T /IM localstorage.exe', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Result := '';
end;

procedure InitializeWizard;
begin
  SetupPage := CreateInputQueryPage(wpSelectTasks, 'Server setup', 'What should localStorage share?',
    'You can change all of this later with the "localstorage" command.');
  SetupPage.Add('Folder to share:', False);
  SetupPage.Add('Login PIN, 6 or more digits (leave empty to generate one):', False);
  SetupPage.Add('Storage limit in GB (leave empty for no limit):', False);
  SetupPage.Values[0] := ExpandConstant('{userdocs}\localStorage');
  ShowDriveSpace;
end;

function IsDigits(const S: String): Boolean;
var
  I: Integer;
begin
  Result := True;
  for I := 1 to Length(S) do
    if (S[I] < '0') or (S[I] > '9') then Result := False;
end;

function NextButtonClick(CurPageID: Integer): Boolean;
var
  Pin, Quota: String;
begin
  Result := True;
  if CurPageID = SetupPage.ID then
  begin
    Pin := Trim(SetupPage.Values[1]);
    Quota := Trim(SetupPage.Values[2]);
    if Trim(SetupPage.Values[0]) = '' then
    begin
      MsgBox('Please choose a folder to share.', mbError, MB_OK);
      Result := False;
    end
    else if (Pin <> '') and ((Length(Pin) < 6) or (not IsDigits(Pin))) then
    begin
      MsgBox('The PIN must be at least 6 digits.', mbError, MB_OK);
      Result := False;
    end
    else if (Quota <> '') and (not IsDigits(Quota)) then
    begin
      MsgBox('The storage limit must be a whole number of GB.', mbError, MB_OK);
      Result := False;
    end;
  end;
end;

function GetStorage(Param: String): String;
begin
  Result := Trim(SetupPage.Values[0]);
end;

function GetPinParam(Param: String): String;
begin
  if Trim(SetupPage.Values[1]) = '' then Result := '' else Result := '--pin "' + Trim(SetupPage.Values[1]) + '"';
end;

function GetQuotaParam(Param: String): String;
begin
  if Trim(SetupPage.Values[2]) = '' then Result := '' else Result := '--quota-gb ' + Trim(SetupPage.Values[2]);
end;

procedure CurStepChanged(CurStep: TSetupStep);
var
  Path: String;
begin
  if (CurStep = ssPostInstall) and WizardIsTaskSelected('addpath') then
  begin
    if RegQueryStringValue(HKLM, 'SYSTEM\CurrentControlSet\Control\Session Manager\Environment', 'Path', Path) then
      if Pos(Lowercase(ExpandConstant('{app}')), Lowercase(Path)) = 0 then
        RegWriteExpandStringValue(HKLM, 'SYSTEM\CurrentControlSet\Control\Session Manager\Environment', 'Path', Path + ';' + ExpandConstant('{app}'));
  end;
end;
