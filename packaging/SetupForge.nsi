Unicode true
RequestExecutionLevel user
SilentInstall silent
AutoCloseWindow true
Name "SetupForge"

!ifdef LAUNCHER
OutFile "${PAYLOAD}\SetupForge.exe"
Section
    System::Call 'kernel32::CreateFileW(w "$EXEDIR\SetupForge.lock", i 0x80000000, i 1, p 0, i 3, i 0x80, p 0) p.r1'
    IntCmp $1 -1 busy
    SetOutPath "$EXEDIR"
    System::Call 'kernel32::SetEnvironmentVariableW(w "MAKENSIS_EXE", w "$EXEDIR\tools\nsis\makensis.exe")'

    ExecWait '"$EXEDIR\tools\jdk\bin\javaw.exe" -jar "$EXEDIR\build\libs\SetupForge-Console.jar"' $0
    IfErrors 0 +2
        StrCpy $0 1
    System::Call 'kernel32::CloseHandle(p r1)'
    SetErrorLevel $0
    Goto finished
busy:
    SetErrorLevel 1
finished:
SectionEnd
!else

!define UNINSTALL_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\SetupForge"
OutFile "${INSTALLER}"
InstallDir "$LOCALAPPDATA\Programs\SetupForge"
SilentInstall normal
ShowInstDetails show
Var staging
Var destination
Var placed

Page instfiles
UninstPage uninstConfirm
UninstPage instfiles

!macro Fail Text
    IfSilent +2
        MessageBox MB_ICONSTOP|MB_OK "${Text}"
    SetErrorLevel 1
    Abort
!macroend

!macro CheckDirectory Path Id
    System::Call 'kernel32::GetFileAttributesW(w "${Path}") i.r0'
    IntCmp $0 -1 check_done_${Id}
    IntOp $0 $0 & 0x400
    IntCmp $0 0 check_done_${Id}
    !insertmacro Fail "SetupForge detected a redirected directory."
check_done_${Id}:
!macroend

Function .onInit
    SetShellVarContext current
    StrCpy $INSTDIR "$LOCALAPPDATA\Programs\SetupForge"
    !insertmacro CheckDirectory "$LOCALAPPDATA\Programs" parent
    System::Call 'kernel32::GetFileAttributesW(w "$INSTDIR") i.r0'
    IntCmp $0 -1 clear
    !insertmacro Fail "Uninstall the previous SetupForge version before installing."
clear:
    EnumRegValue $0 HKCU "${UNINSTALL_KEY}" 0
    StrCmp $0 "" check_shortcut
    !insertmacro Fail "A SetupForge uninstall record already exists."
check_shortcut:
    IfFileExists "$SMPROGRAMS\SetupForge.lnk" 0 ready
    !insertmacro Fail "A SetupForge Start menu shortcut already exists."
ready:
FunctionEnd

Function Rollback
    StrCmp $staging "" finished
    SetOutPath "$TEMP"
    StrCpy $2 0
    !include "${REMOVE_FILES}"
    Delete "$INSTDIR\SetupForge.lock"
    Delete "$INSTDIR\Uninstall.exe"
    RMDir "$INSTDIR"
    StrCmp $placed 1 0 finished
    Delete "$SMPROGRAMS\SetupForge.lnk"
    DeleteRegKey HKCU "${UNINSTALL_KEY}"
finished:
    StrCpy $staging ""
FunctionEnd

Function .onInstFailed
    Call Rollback
FunctionEnd

Section
    ClearErrors
    CreateDirectory "$LOCALAPPDATA\Programs"
    IfErrors stage_error
    !insertmacro CheckDirectory "$LOCALAPPDATA\Programs" install_parent
    StrCpy $destination $INSTDIR
    StrCpy $0 "$destination.installing"
    System::Call 'kernel32::CreateDirectoryW(w r0, p 0) i.r1'
    IntCmp $1 0 stage_error
    StrCpy $staging $0
    StrCpy $INSTDIR $staging
    SetOutPath "$INSTDIR"
    IfErrors stage_error
    SetOverwrite try
    ClearErrors
    File /r "${PAYLOAD}\*"
    IfErrors stage_error
    WriteUninstaller "$INSTDIR\Uninstall.exe"
    IfErrors stage_error
    SetOutPath "$TEMP"
    Rename "$staging" "$destination"
    IfErrors stage_error
    StrCpy $INSTDIR $destination
    StrCpy $placed 1
    CreateShortCut "$SMPROGRAMS\SetupForge.lnk" "$INSTDIR\SetupForge.exe"
    IfErrors stage_error
    WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayName" "SetupForge"
    WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayVersion" "${VERSION}"
    WriteRegStr HKCU "${UNINSTALL_KEY}" "Publisher" "fkqlaus"
    WriteRegStr HKCU "${UNINSTALL_KEY}" "InstallLocation" "$INSTDIR"
    WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayIcon" "$INSTDIR\SetupForge.exe"
    WriteRegStr HKCU "${UNINSTALL_KEY}" "UninstallString" '"$INSTDIR\Uninstall.exe"'
    WriteRegStr HKCU "${UNINSTALL_KEY}" "QuietUninstallString" '"$INSTDIR\Uninstall.exe" /S'
    WriteRegDWORD HKCU "${UNINSTALL_KEY}" "NoModify" 1
    WriteRegDWORD HKCU "${UNINSTALL_KEY}" "NoRepair" 1
    IfErrors stage_error
    Goto finished
stage_error:
    Call Rollback
    !insertmacro Fail "SetupForge installation could not be completed."
finished:
SectionEnd

Function un.onInit
    SetShellVarContext current
    StrCpy $INSTDIR "$LOCALAPPDATA\Programs\SetupForge"
    ReadRegStr $0 HKCU "${UNINSTALL_KEY}" "InstallLocation"
    StrCmp $0 $INSTDIR verified
    !insertmacro Fail "SetupForge installation could not be verified."
verified:
    !insertmacro CheckDirectory "$LOCALAPPDATA\Programs" parent
    !insertmacro CheckDirectory "$INSTDIR" root
    !include "${CHECK_DIRS}"
FunctionEnd
Section "Uninstall"
    System::Call 'kernel32::CreateFileW(w "$INSTDIR\SetupForge.lock", i 0x80000000, i 0, p 0, i 3, i 0x80, p 0) p.r1'
    IntCmp $1 -1 busy
    SetOutPath "$TEMP"
    StrCpy $2 0
    !include "${REMOVE_FILES}"
    System::Call 'kernel32::CloseHandle(p r1)'
    StrCmp $2 0 delete_metadata
    !insertmacro Fail "Some SetupForge files could not be removed. Close them and retry."
delete_metadata:
    Delete "$INSTDIR\SetupForge.lock"
    Delete "$INSTDIR\Uninstall.exe"
    RMDir "$INSTDIR"
    Delete "$SMPROGRAMS\SetupForge.lnk"
    DeleteRegKey HKCU "${UNINSTALL_KEY}"
    Goto finished
busy:
    !insertmacro Fail "Close SetupForge before uninstalling it."
finished:
SectionEnd
!endif
