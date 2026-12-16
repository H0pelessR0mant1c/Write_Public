; Write's Windows installer (Inno Setup 6). Built by CI:
;   ISCC /DAppVersion=1.5.3 /DAppDir=<createDistributable output>\Write Write.iss
; It installs for the current user only (no administrator prompt), recognises an earlier Write and offers to update it,
; removes the MSI-based installs of 1.5.3 and earlier, and never touches the library (%LOCALAPPDATA%\Write Library).
; SPDX-License-Identifier: GPL-3.0-or-later

#ifndef AppVersion
  #error AppVersion must be given: ISCC /DAppVersion=x.y.z
#endif
#ifndef AppDir
  #error AppDir must be given: the folder holding Write.exe
#endif

[Setup]
AppId={{5B7C7F1E-2D3A-4C59-9E61-7A0E5C1D2B44}
AppName=Write
AppVersion={#AppVersion}
AppVerName=Write {#AppVersion} (beta)
AppPublisher=Write contributors
AppPublisherURL=https://github.com/H0pelessR0mant1c/Write
VersionInfoVersion={#AppVersion}
VersionInfoDescription=Write setup
DefaultDirName={autopf}\Write
PrivilegesRequired=lowest
DisableDirPage=yes
DisableProgramGroupPage=yes
DisableWelcomePage=no
DisableReadyMemo=yes
WizardStyle=modern
WizardSizePercent=100
WizardImageFile=wizard-240.bmp,wizard-300.bmp,wizard-360.bmp,wizard-480.bmp
WizardSmallImageFile=wizard-small-58.bmp,wizard-small-73.bmp,wizard-small-87.bmp,wizard-small-116.bmp
SetupIconFile=..\write.ico
UninstallDisplayIcon={app}\Write.exe
UninstallDisplayName=Write
OutputDir=..\build\installer
OutputBaseFilename=Write-{#AppVersion}-setup
Compression=lzma2/max
SolidCompression=yes
ArchitecturesAllowed=x64
ArchitecturesInstallIn64BitMode=x64
CloseApplications=yes
RestartApplications=no

[Languages]
Name: "en"; MessagesFile: "compiler:Default.isl"

[Messages]
SetupWindowTitle=Write setup
ButtonNext=Next
ButtonInstall=Install
ButtonFinish=Done
ClickFinish=
FinishedLabelNoIcons=
SelectTasksDesc=
SelectTasksLabel2=

[Tasks]
Name: "desktopicon"; Description: "Add Write to the desktop"; Flags: unchecked

[InstallDelete]
; Program files of the version being replaced, so nothing stale is left behind. The library isn't here.
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Files]
Source: "{#AppDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
; The app ID lets Windows show Write's scheduled reminders (toasts) with Write closed.
Name: "{autoprograms}\Write"; Filename: "{app}\Write.exe"; AppUserModelID: "Write.Notes"
Name: "{autodesktop}\Write"; Filename: "{app}\Write.exe"; Tasks: desktopicon

[Registry]
; write: links, used only by Write's own reminders (open a note, mark a reminder done). Current user only.
Root: HKCU; Subkey: "Software\Classes\write"; ValueType: string; ValueName: ""; ValueData: "URL:Write"; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\write"; ValueType: string; ValueName: "URL Protocol"; ValueData: ""
Root: HKCU; Subkey: "Software\Classes\write\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\Write.exe"" ""%1"""

[Run]
Filename: "{app}\Write.exe"; Description: "Open Write"; Flags: nowait postinstall skipifsilent

[Code]
const
  { The MSI installers of 1.5.3 and earlier (jpackage) shared this upgrade code. }
  MsiUpgradeCode = '{6F1C0A52-3B7E-4D0E-9A52-8A3A3E0B9C11}';
  InnoKey = 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{5B7C7F1E-2D3A-4C59-9E61-7A0E5C1D2B44}_is1';
  UninstallRoot = 'Software\Microsoft\Windows\CurrentVersion\Uninstall\';
  { Write's colours (TColor is $BBGGRR). }
  Bg = $000000;
  Fg = $F2F2F2;
  Muted = $A3A3A3;
  { A blank line between paragraphs. (Kept as a constant: a script line may not start with '#'.) }
  Gap = #13#10#13#10;

var
  PreviousVersion: String;
  OldMsiProduct: String;
  { An earlier Write is installed, whether or not its version could be read. }
  OldFound: Boolean;
  { Where an older library was set aside because a newer one was already in the library folder, or ''. }
  SetAside: String;

function MsiEnumRelatedProducts(UpgradeCode: String; Reserved: Cardinal; Index: Cardinal; ProductBuf: String): Cardinal;
  external 'MsiEnumRelatedProductsW@msi.dll stdcall';

{ The product code of an MSI-installed Write, or ''. }
function FindOldMsi(): String;
var
  Buf: String;
begin
  Result := '';
  Buf := StringOfChar(' ', 39);
  try
    if MsiEnumRelatedProducts(MsiUpgradeCode, 0, 0, Buf) = 0 then
      Result := Copy(Buf, 1, 38);
  except
    Result := '';
  end;
end;

function InitializeSetup(): Boolean;
var
  V: String;
begin
  PreviousVersion := '';
  SetAside := '';
  OldFound := False;
  if RegQueryStringValue(HKCU, InnoKey, 'DisplayVersion', V) then begin PreviousVersion := V; OldFound := True; end;
  OldMsiProduct := FindOldMsi();
  if OldMsiProduct <> '' then begin
    OldFound := True;
    if (PreviousVersion = '') and RegQueryStringValue(HKCU, UninstallRoot + OldMsiProduct, 'DisplayVersion', V) then
      PreviousVersion := V;
  end;
  Result := True;
end;

function Updating(): Boolean;
begin
  Result := OldFound;
end;

{ "Write 1.5.3 is installed." or, when the version can't be read, "An earlier version of Write is installed." }
function InstalledSentence(): String;
begin
  if PreviousVersion <> '' then Result := 'Write ' + PreviousVersion + ' is installed.'
  else Result := 'An earlier version of Write is installed.';
end;

function Reinstalling(): Boolean;
begin
  Result := PreviousVersion = '{#AppVersion}';
end;

{ True while Write is open (any copy, old or new). }
function WriteRunning(): Boolean;
var
  Code: Integer;
begin
  Result := Exec(ExpandConstant('{cmd}'), '/C tasklist /FI "IMAGENAME eq Write.exe" /NH | find /I "Write.exe" >NUL',
    '', SW_HIDE, ewWaitUntilTerminated, Code) and (Code = 0);
end;

procedure StyleLabel(L: TNewStaticText; Color: Integer; Size: Integer; Bold: Boolean);
begin
  L.Font.Color := Color;
  if Size > 0 then L.Font.Size := Size;
  if Bold then L.Font.Style := [fsBold] else L.Font.Style := [];
end;

procedure InitializeWizard();
var
  Version: String;
begin
  Version := '{#AppVersion}';
  { Black pages, light text, no bevels: Write's look. }
  WizardForm.Color := Bg;
  WizardForm.MainPanel.Color := Bg;
  WizardForm.InnerPage.Color := Bg;
  WizardForm.WelcomePage.Color := Bg;
  WizardForm.FinishedPage.Color := Bg;
  WizardForm.Bevel.Visible := False;
  WizardForm.Bevel1.Visible := False;
  StyleLabel(WizardForm.PageNameLabel, Fg, 12, True);
  StyleLabel(WizardForm.PageDescriptionLabel, Muted, 0, False);
  StyleLabel(WizardForm.WelcomeLabel1, Fg, 20, True);
  StyleLabel(WizardForm.WelcomeLabel2, Muted, 10, False);
  StyleLabel(WizardForm.FinishedHeadingLabel, Fg, 20, True);
  StyleLabel(WizardForm.FinishedLabel, Muted, 10, False);
  StyleLabel(WizardForm.ReadyLabel, Muted, 10, False);
  StyleLabel(WizardForm.StatusLabel, Fg, 0, False);
  StyleLabel(WizardForm.FilenameLabel, Muted, 0, False);
  StyleLabel(WizardForm.PreparingLabel, Muted, 0, False);
  WizardForm.TasksList.Color := Bg;
  WizardForm.TasksList.Font.Color := Fg;
  WizardForm.RunList.Color := Bg;
  WizardForm.RunList.Font.Color := Fg;

  if Reinstalling() then begin
    WizardForm.WelcomeLabel1.Caption := 'Reinstall Write';
    WizardForm.WelcomeLabel2.Caption := 'Write ' + Version + ' is already installed. Continue to install it again, ' +
      'for example to repair it.' + Gap + 'Your notes, notebooks, vault and settings stay exactly as they are.';
  end else if Updating() then begin
    WizardForm.WelcomeLabel1.Caption := 'Update Write';
    WizardForm.WelcomeLabel2.Caption := InstalledSentence() + ' This updates it to ' + Version + ' (beta).' +
      Gap + 'Your notes, notebooks, vault and settings stay exactly as they are: they live in your own ' +
      'folder, not with the program.' + Gap + 'Close Write before you continue.';
  end else begin
    WizardForm.WelcomeLabel1.Caption := 'Install Write';
    WizardForm.WelcomeLabel2.Caption := 'Write ' + Version + ' (beta): private notes, kept on your devices.' + Gap +
      'It installs for you only, with no administrator prompt. Nothing is sent anywhere.' + Gap +
      'Write is still in beta: keep a backup of anything you can''t lose (Settings, Backup).';
  end;
end;

procedure CurPageChanged(CurPageID: Integer);
begin
  if CurPageID = wpSelectTasks then begin
    WizardForm.PageNameLabel.Caption := 'Shortcuts';
    WizardForm.PageDescriptionLabel.Caption := 'Write is always in the Start menu.';
  end;
  if CurPageID = wpReady then begin
    if Updating() and not Reinstalling() then begin
      WizardForm.PageNameLabel.Caption := 'Ready to update';
      if PreviousVersion <> '' then WizardForm.PageDescriptionLabel.Caption := PreviousVersion + ' to {#AppVersion}'
      else WizardForm.PageDescriptionLabel.Caption := 'To {#AppVersion}';
      WizardForm.ReadyLabel.Caption := 'Click Update. Your library isn''t touched.';
      WizardForm.NextButton.Caption := 'Update';
    end else begin
      WizardForm.PageNameLabel.Caption := 'Ready to install';
      WizardForm.PageDescriptionLabel.Caption := 'Write {#AppVersion} (beta)';
      WizardForm.ReadyLabel.Caption := 'Click Install.';
    end;
  end;
  if CurPageID = wpFinished then begin
    if Updating() and not Reinstalling() then begin
      WizardForm.FinishedHeadingLabel.Caption := 'Write is updated';
      WizardForm.FinishedLabel.Caption := 'Version {#AppVersion}. Your notes are where you left them.';
    end else begin
      WizardForm.FinishedHeadingLabel.Caption := 'Write is installed';
      WizardForm.FinishedLabel.Caption := 'You''ll find it in the Start menu.';
    end;
  end;
end;

function NextButtonClick(CurPageID: Integer): Boolean;
begin
  Result := True;
  if (CurPageID = wpReady) and WriteRunning() then begin
    MsgBox('Write is open. Close it first (it saves your notes as it closes), then click ' +
      WizardForm.NextButton.Caption + ' again.', mbInformation, MB_OK);
    Result := False;
  end;
end;

{ Write 1.5.2 and earlier kept the library inside the MSI program folder, and that installer's uninstall deletes the
  whole folder, library included. So the library is moved to its own folder first; if that can't be done, nothing is
  removed or installed. An existing library in the new folder is never overwritten: the old one is set aside. }
function SafeguardLibrary(): String;
var
  OldDir, NewDir: String;
begin
  Result := '';
  OldDir := ExpandConstant('{localappdata}\Write');
  NewDir := ExpandConstant('{localappdata}\Write Library');
  if not DirExists(OldDir + '\library') then Exit;
  if DirExists(NewDir + '\library') then begin
    NewDir := ExpandConstant('{localappdata}\Write Library (older copy)');
    SetAside := NewDir;
  end;
  if DirExists(NewDir + '\library') then begin
    Result := 'Your library couldn''t be moved to safety: ' + NewDir + '\library already exists. Nothing was changed. ' +
      'Move that folder somewhere else, then run this again.';
    Exit;
  end;
  if not ForceDirectories(NewDir) or not RenameFile(OldDir + '\library', NewDir + '\library') then begin
    Result := 'Your library couldn''t be moved out of the old program folder (is Write still open?). Nothing was ' +
      'changed and nothing was removed. Close Write, then run this again.';
    Exit;
  end;
  if FileExists(OldDir + '\ui.json') and not FileExists(NewDir + '\ui.json') then RenameFile(OldDir + '\ui.json', NewDir + '\ui.json');
end;

{ Removes an MSI-installed Write (1.5.3 and earlier) so there's only one Write in Apps, after the library is safe. }
function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code: Integer;
begin
  Result := '';
  if OldMsiProduct = '' then Exit;
  WizardForm.PreparingLabel.Caption := 'Moving your library to its own folder…';
  Result := SafeguardLibrary();
  if Result <> '' then Exit;
  WizardForm.PreparingLabel.Caption := 'Removing the previous installer''s files…';
  if not Exec(ExpandConstant('{sys}\msiexec.exe'), '/x ' + OldMsiProduct + ' /qn /norestart', '', SW_HIDE,
              ewWaitUntilTerminated, Code) then Code := -1;
  { 0: done; 1605: already gone; 3010: done, restart suggested. }
  if (Code <> 0) and (Code <> 1605) and (Code <> 3010) then
    Result := 'The previous version couldn''t be removed (error ' + IntToStr(Code) + '). Remove Write in ' +
      'Settings, Apps, then run this again. Your notes stay: removing the app never deletes the library.';
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  if (CurStep = ssDone) and (SetAside <> '') and not WizardSilent() then
    MsgBox('A library from the older install was found next to the one Write uses now. It was kept, untouched, in ' +
      SetAside + '. Nothing was deleted, but Write can''t open that copy by itself yet: keep the folder until it can.',
      mbInformation, MB_OK);
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if (CurUninstallStep = usPostUninstall) and not UninstallSilent() then
    MsgBox('Write is removed. Your encrypted library is still in ' + ExpandConstant('{localappdata}') +
      '\Write Library. Delete that folder too if you want your notes gone from this computer.', mbInformation, MB_OK);
end;
