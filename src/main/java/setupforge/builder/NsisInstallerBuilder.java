package setupforge.builder;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import setupforge.install.InstallationSettings;

final class NsisInstallerBuilder implements InstallerBuilder {
    @Override
    public Path compile(BuildProject project, ApplicationPackager.ApplicationImage image, Path work,
                        Path nsis, Consumer<String> log) throws IOException, InterruptedException {
        Path script = work.resolve("installer.nsi");
        Files.writeString(script, stampOwnerAndRender(project, image, work));
        CommandRunner.run(List.of(nsis.toString(), "/INPUTCHARSET", "UTF8", "/V2", script.toString()),
                work, log, "Windows 설치 파일 작성");
        Path setup = work.resolve("installer.exe");
        if (!Files.isRegularFile(setup)) {
            throw new IOException("NSIS가 설치 실행 파일을 만들지 않았습니다.");
        }
        return setup;
    }

    String stampOwnerAndRender(BuildProject project, ApplicationPackager.ApplicationImage image, Path work)
            throws IOException {
        String owner = UUID.randomUUID().toString();
        Path settings = image.directory().resolve("app/manager.properties");
        if (!Files.isRegularFile(settings) || Files.isSymbolicLink(settings)) {
            throw new IOException("실행 이미지의 관리자 설정 파일을 찾지 못했습니다.");
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(settings)) {
            properties.load(reader);
        }
        properties.setProperty(InstallationSettings.OWNER_PROPERTY, owner);
        try (Writer writer = Files.newBufferedWriter(settings)) {
            properties.store(writer, "SetupForge");
        }
        return render(project, image, work, owner);
    }

    String render(BuildProject project, ApplicationPackager.ApplicationImage image, Path work) throws IOException {
        return render(project, image, work, UUID.randomUUID().toString());
    }

    private String render(BuildProject project, ApplicationPackager.ApplicationImage image, Path work,
                          String owner) throws IOException {
        String id = project.id();
        String key = "Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\SetupForge-" + id;
        String installDir = "$LOCALAPPDATA\\Programs\\SetupForge-" + id;
        List<Path> paths;
        try (Stream<Path> tree = Files.walk(image.directory())) {
            paths = tree.filter(path -> !path.equals(image.directory()))
                    .sorted(Comparator.reverseOrder()).toList();
        }
        StringBuilder script = new StringBuilder("""
                Unicode true
                RequestExecutionLevel user
                SetCompressor zlib
                !include "MUI2.nsh"
                """);
        line(script, "Name " + quote(project.name()));
        line(script, "OutFile \"installer.exe\"");
        line(script, "InstallDir \"" + installDir + "\"");
        script.append("""
                !define MUI_ABORTWARNING
                !insertmacro MUI_PAGE_WELCOME
                !insertmacro MUI_PAGE_COMPONENTS
                !insertmacro MUI_PAGE_INSTFILES
                !insertmacro MUI_PAGE_FINISH
                !insertmacro MUI_UNPAGE_CONFIRM
                !insertmacro MUI_UNPAGE_INSTFILES
                !insertmacro MUI_LANGUAGE "Korean"
                """);
        line(script, "Function .onInit");
        line(script, "  StrCpy $INSTDIR \"" + installDir + "\"");
        line(script, "  SetShellVarContext current");
        guardDirectory(script, "\"$LOCALAPPDATA\\Programs\"");
        line(script, "  IfFileExists \"$INSTDIR\" already_exists");
        line(script, "  IfFileExists \"$INSTDIR\\.\" already_exists");
        for (BuildProject.Feature feature : BuildProject.Feature.values()) {
            if (choice(project, feature).included()) {
                line(script, "  IfFileExists \"" + shortcut(feature, id) + "\" already_exists");
            }
        }
        line(script, "  Call CheckUninstallKey");
        line(script, "  Return");
        line(script, "  already_exists:");
        line(script, "  MessageBox MB_ICONSTOP \"기존 설치 또는 이름이 같은 파일이 있습니다. 기존 설치를 확인하세요.\" /SD IDOK");
        line(script, "  SetErrorLevel 2");
        line(script, "  Abort");
        line(script, "FunctionEnd");
        line(script, "Function CheckUninstallKey");
        line(script, "  System::Call 'advapi32::RegOpenKeyExW(p 0x80000001, w \"" + key
                + "\", i 0, i 1, *p .r0) i .r1'");
        line(script, "  StrCmp $1 0 0 +2");
        line(script, "  System::Call 'advapi32::RegCloseKey(p r0)'");
        line(script, "  StrCmp $1 2 key_available");
        line(script, "  MessageBox MB_ICONSTOP \"같은 앱 ID의 설치 등록이 있거나 설치 등록을 확인할 수 없습니다.\" /SD IDOK");
        line(script, "  SetErrorLevel 2");
        line(script, "  Abort");
        line(script, "  key_available:");
        line(script, "FunctionEnd");
        line(script, "Section \"프로그램 파일 (필수)\" MainSection");
        line(script, "  SectionIn RO");
        line(script, "  Call CheckUninstallKey");
        line(script, "  SetOutPath \"$INSTDIR\"");
        line(script, "  SetOverwrite off");
        line(script, "  File /r \"" + literal(work.relativize(image.directory()).toString()) + "\\*.*\"");
        line(script, "  WriteUninstaller \"$INSTDIR\\Uninstall.exe\"");
        line(script, "  WriteRegStr HKCU \"" + key + "\" \"SetupForgeOwner\" " + quote(owner));
        line(script, "  WriteRegStr HKCU \"" + key + "\" \"DisplayName\" " + quote(project.name()));
        line(script, "  WriteRegStr HKCU \"" + key + "\" \"DisplayVersion\" " + quote(project.version()));
        line(script, "  WriteRegStr HKCU \"" + key + "\" \"InstallLocation\" \"$INSTDIR\"");
        line(script, "  WriteRegStr HKCU \"" + key + "\" \"UninstallString\" '$\\\"$INSTDIR\\Uninstall.exe$\\\"'");
        line(script, "  WriteRegDWORD HKCU \"" + key + "\" \"NoModify\" 1");
        line(script, "  WriteRegDWORD HKCU \"" + key + "\" \"NoRepair\" 1");
        line(script, "SectionEnd");

        for (BuildProject.Feature feature : BuildProject.Feature.values()) {
            BuildProject.Choice metadata = choice(project, feature);
            if (metadata.included()) {
                line(script, "Section " + (metadata.selected() ? "" : "/o ")
                        + quote(metadata.title()) + " " + feature.name());
                line(script, "  ClearErrors");
                line(script, "  CreateShortCut \"" + shortcut(feature, id) + "\" \"$INSTDIR\\"
                        + literal(image.launcher()) + "\" " + quote(image.arguments()));
                line(script, "  IfErrors +2");
                line(script, "  WriteRegDWORD HKCU \"" + key + "\" \"" + feature.name() + "\" 1");
                line(script, "SectionEnd");
            }
        }
        line(script, "!insertmacro MUI_FUNCTION_DESCRIPTION_BEGIN");
        for (BuildProject.Feature feature : BuildProject.Feature.values()) {
            BuildProject.Choice metadata = choice(project, feature);
            if (metadata.included()) {
                line(script, "  !insertmacro MUI_DESCRIPTION_TEXT $" + "{" + feature.name()
                        + "} " + quote(metadata.description()));
            }
        }
        line(script, "!insertmacro MUI_FUNCTION_DESCRIPTION_END");

        line(script, "Function un.onInit");
        line(script, "  SetShellVarContext current");
        line(script, "  StrCmp $INSTDIR \"" + installDir + "\" +3");
        line(script, "  SetErrorLevel 2");
        line(script, "  Abort");
        line(script, "FunctionEnd");
        line(script, "Section \"Uninstall\"");
        line(script, "  SetOutPath \"$TEMP\"");
        acquireManagerLock(script, id);
        guardDirectory(script, "\"$LOCALAPPDATA\\Programs\"");
        guardDirectory(script, "\"$INSTDIR\"");
        for (Path path : paths.stream().filter(Files::isDirectory).sorted().toList()) {
            guardDirectory(script, installedPath(image, path));
        }
        line(script, "  ReadRegStr $9 HKCU \"" + key + "\" \"SetupForgeOwner\"");
        line(script, "  StrCmp $9 " + quote(owner) + " 0 owner_mismatch");
        for (Path path : paths) {
            if (Files.isSymbolicLink(path)) {
                throw new IOException("실행 이미지에 심볼릭 링크가 포함되어 있습니다.");
            }
            if (Files.isDirectory(path)) {
                line(script, "  RMDir " + installedPath(image, path));
            } else {
                deleteFile(script, installedPath(image, path));
            }
        }
        line(script, "  ReadRegStr $9 HKCU \"" + key + "\" \"SetupForgeOwner\"");
        line(script, "  StrCmp $9 " + quote(owner) + " 0 registry_preserved");
        for (BuildProject.Feature feature : BuildProject.Feature.values()) {
            if (choice(project, feature).included()) {
                removeOwnedShortcut(script, image, feature, key, id);
            }
        }
        line(script, "  registry_preserved:");
        deleteFile(script, "\"$INSTDIR\\Uninstall.exe\"");
        line(script, "  RMDir \"$INSTDIR\"");
        line(script, "  StrCmp $9 " + quote(owner) + " 0 +2");
        line(script, "  DeleteRegKey HKCU \"" + key + "\"");
        line(script, "  StrCmp $8 -1 +2");
        line(script, "  System::Call 'kernel32::CloseHandle(p r8)'");
        line(script, "  Goto uninstall_done");
        line(script, "  owner_mismatch:");
        line(script, "  StrCmp $8 -1 +2");
        line(script, "  System::Call 'kernel32::CloseHandle(p r8)'");
        line(script, "  MessageBox MB_ICONSTOP \"현재 설치 등록이 이 제거기에 속하지 않아 제거를 중단했습니다.\" /SD IDOK");
        line(script, "  SetErrorLevel 2");
        line(script, "  Abort");
        line(script, "  uninstall_failed:");
        line(script, "  StrCmp $8 -1 +2");
        line(script, "  System::Call 'kernel32::CloseHandle(p r8)'");
        line(script, "  MessageBox MB_ICONSTOP \"일부 파일을 제거하지 못했습니다. 사용 중인 프로그램을 닫고 제거를 다시 실행하세요.\" /SD IDOK");
        line(script, "  SetErrorLevel 2");
        line(script, "  Abort");
        line(script, "  uninstall_done:");
        line(script, "SectionEnd");
        return script.toString();
    }

    private static void acquireManagerLock(StringBuilder script, String id) {
        String lock = "$LOCALAPPDATA\\SetupForge\\" + id + "\\manager.lock";
        line(script, "  StrCpy $8 -1");
        line(script, "  IfFileExists \"" + lock + "\" 0 manager_idle");
        line(script, "  System::Call 'kernel32::CreateFileW(w \"" + lock + "\", i 0x80000000, "
                + "i 0, p 0, i 3, i 0x80, p 0) p .r8'");
        line(script, "  StrCmp $8 -1 0 manager_idle");
        line(script, "  MessageBox MB_ICONSTOP \"프로그램을 완전히 종료한 뒤 제거를 다시 실행하세요.\" /SD IDOK");
        line(script, "  SetErrorLevel 2");
        line(script, "  Abort");
        line(script, "  manager_idle:");
    }

    private static void removeOwnedShortcut(StringBuilder script, ApplicationPackager.ApplicationImage image,
                                            BuildProject.Feature feature, String key, String id) {
        String shortcut = shortcut(feature, id);
        String end = "shortcut_done_" + feature.name();
        String check = """
                $ErrorActionPreference = 'Stop'
                $link = (New-Object -ComObject WScript.Shell).CreateShortcut($env:SF_LINK)
                if (($link.TargetPath -ieq $env:SF_TARGET) -and ($link.Arguments -ceq $env:SF_ARGS)) { exit 0 }
                exit 1
                """;
        String encoded = Base64.getEncoder().encodeToString(check.getBytes(StandardCharsets.UTF_16LE));
        line(script, "  ReadRegDWORD $0 HKCU \"" + key + "\" \"" + feature.name() + "\"");
        line(script, "  StrCmp $0 1 0 " + end);
        line(script, "  IfFileExists \"" + shortcut + "\" 0 " + end);
        setProcessEnv(script, "SF_LINK", shortcut);
        setProcessEnv(script, "SF_TARGET", "$INSTDIR\\" + literal(image.launcher()));
        setProcessEnv(script, "SF_ARGS", literal(image.arguments()));
        line(script, "  nsExec::Exec /TIMEOUT=10000 '\"$SYSDIR\\WindowsPowerShell\\v1.0\\powershell.exe\" "
                + "-NoLogo -NoProfile -NonInteractive -EncodedCommand " + encoded + "'");
        line(script, "  Pop $0");
        line(script, "  StrCmp $0 0 0 " + end);
        deleteFile(script, "\"" + shortcut + "\"");
        line(script, "  " + end + ":");
    }

    private static void deleteFile(StringBuilder script, String path) {
        line(script, "  ClearErrors");
        line(script, "  Delete " + path);
        line(script, "  IfErrors uninstall_failed");
    }

    private static void setProcessEnv(StringBuilder script, String key, String value) {
        line(script, "  System::Call 'kernel32::SetEnvironmentVariableW(w \"" + key + "\", w \"" + value + "\")'");
    }

    private static void guardDirectory(StringBuilder script, String path) {
        line(script, "  System::Call 'kernel32::GetFileAttributesW(w " + path + ") i .r7'");
        line(script, "  IntCmp $7 -1 +6 0 0");
        line(script, "  IntOp $7 $7 & 0x400");
        line(script, "  IntCmp $7 0 +4 0 0");
        line(script, "  MessageBox MB_ICONSTOP \"연결된 폴더가 감지되어 작업을 중단합니다.\" /SD IDOK");
        line(script, "  SetErrorLevel 2");
        line(script, "  Abort");
    }

    private static BuildProject.Choice choice(BuildProject project, BuildProject.Feature feature) {
        return project.features().getOrDefault(feature, BuildProject.defaultChoice(feature));
    }

    private static String installedPath(ApplicationPackager.ApplicationImage image, Path file) {
        return "\"$INSTDIR\\" + literal(image.directory().relativize(file).toString()) + "\"";
    }

    private static String shortcut(BuildProject.Feature feature, String id) {
        String root = switch (feature) {
            case DESKTOP -> "$DESKTOP";
            case START_MENU -> "$SMPROGRAMS";
            case AUTOSTART -> "$SMSTARTUP";
        };
        return root + "\\SetupForge-" + id + ".lnk";
    }

    private static void line(StringBuilder script, String text) {
        script.append(text).append('\n');
    }

    private static String quote(String value) {
        return "\"" + literal(value) + "\"";
    }

    private static String literal(String value) {
        if (value.contains("$" + "{") || value.contains("$%") || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("설치 문구나 파일 이름에 NSIS 변수 표기 또는 제어 문자를 사용할 수 없습니다.");
        }
        return value.replace("$", "$$").replace("\"", "$\\\"");
    }
}