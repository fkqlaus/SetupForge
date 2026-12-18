# SetupForge

**English** · [한국어](README.ko.md)

Turn an executable JAR into a Windows installer. Manage the apps you install from one desktop window.

Each installer bundles a private Java runtime. Users can run the app without installing Java or changing `PATH`. On your own machine, you can see which app owns a port, check its HTTP health, and read its logs before deciding whether to restart it.

[Download](#download-for-windows-x64) · [Quick start](#quick-start) · [Package your app](#package-your-app) · [Manage apps](#manage-apps) · [Troubleshooting](#troubleshooting) · [Build from source](#build-from-source)

> The desktop interface is currently in Korean. This guide pairs the labels on screen with their English meanings. You can also build installers from PowerShell.

## Download for Windows x64

[Download installer (.exe)](https://github.com/fkqlaus/SetupForge/releases/download/v1.0.0/SetupForge-Setup-1.0.0.exe) · [Download portable ZIP](https://github.com/fkqlaus/SetupForge/releases/download/v1.0.0/SetupForge-Portable-1.0.0.zip)

The downloads include Java and NSIS. You can build installers without installing Java, Git, or NSIS separately or setting environment variables. The executables are unsigned, so Windows may display a publisher warning.

- **Installer** — Run `SetupForge-Setup-1.0.0.exe`, complete the installation, then open **SetupForge** from the Start menu.
- **Portable ZIP** — Extract the entire archive and double-click `SetupForge.exe` in the extracted folder.

![SetupForge showing Pulse Demo serving HTTP 200 on TCP 18765 alongside a stopped Batch Collector](docs/images/manager.png)

Store your own projects outside the SetupForge installation folder. To update, exit SetupForge and uninstall the previous version first. If personal files keep the old installation folder in place, move that folder elsewhere before reinstalling.

## Quick start

Try Pulse Demo, the bundled HTTP server that logs a message every five seconds. Leave TCP port `18765` free.

1. In SetupForge, choose **설치 파일 제작** (Build installer) → **프로젝트 열기** (Open project). Open `examples\PulseDemo.properties` from the SetupForge folder. The installer places that folder at `%LOCALAPPDATA%\Programs\SetupForge`. For the ZIP, use the folder containing `SetupForge.exe`.
2. Under **프로그램** (Application), choose a writable **출력 폴더** (Output folder). Click **설치 파일 만들기** (Build installer), then **출력 폴더 열기** (Open output folder).
3. Run `pulse-demo-Setup-1.0.0.exe` and complete the installation. In SetupForge, open **프로그램 관리** (Manage apps), select **Pulse Demo**, and click **시작** (Start).
4. Check for **TCP 18765**, **HTTP 200**, and a new log line every five seconds. Opening `http://127.0.0.1:18765/health` in a browser should show `OK`.

## Package your app

1. Open SetupForge. Choose **설치 파일 제작** (Build installer) → **프로젝트 열기** (Open project) and open [PulseDemo.properties](examples/PulseDemo.properties) as a starting point.
2. Under **프로그램** (Application), select your executable JAR. Give it a unique ID such as `report-worker`, a display name, a numeric version such as `1.0.0`, and an output folder. Replace the demo health URL with your own or clear it for process-only monitoring.
3. Under **설치 옵션** (Installation options), choose which shortcuts and sign-in options users see. Edit each label, description, and default selection. Use **설치 옵션 미리보기** to preview the choices.
4. Under **트레이 관리** (Tray), choose which actions to expose. Use **프로젝트 저장** (Save project) to save a new properties file, then **설치 파일 만들기** (Build installer) to create `<id>-Setup-<version>.exe`.

![Installer options for a desktop shortcut, Start menu entry and launch at Windows sign-in](docs/images/builder.png)

**What gets bundled?** Supply one trusted JAR with a manifest `Main-Class` and its dependencies inside. SetupForge inspects class files to select the lowest supported Java version (8, 17 or 21). Test the result on a target machine, especially if your code uses newer APIs. External DLLs, configuration files and databases require separate setup.

## Manage apps

The dashboard lists SetupForge apps installed for the current Windows account. Select a row to inspect CPU, memory, PID, listening TCP ports and bound UDP ports for its Java process.

| On screen | Action |
| --- | --- |
| 시작 / 중지 / 재시작 | Start, stop or restart the app. Save work first. Windows may stop the process before it finishes cleanup. |
| 전체 화면 / 로그 폴더 | View up to 250 recent log lines in full screen (`Esc` to return) or open the log folder. |
| 외부 관리 | A standalone manager controls the app. Exit that manager from its tray menu before starting the app here. |
| 제거… | Stop the app first, then confirm its name and ID to uninstall. Logs and data remain under `%LOCALAPPDATA%\SetupForge\<id>\`. |
| SetupForge 종료 | Exit SetupForge and stop the apps it manages. Closing the window hides it when the system tray is available. |

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| The installer already exists | Change the output folder or version. SetupForge never overwrites an existing installer. |
| The app ID is rejected | Use 2–40 lowercase ASCII letters, digits or hyphens. Start with a letter and avoid reserved Windows device names. |
| The demo stops immediately | Check the log for a port conflict. Run `Get-NetTCPConnection -LocalPort 18765` to identify the owner. |

Before distributing an installer, review signing and redistribution requirements for the bundled components. Keep credentials out of logs and shared project files.

## Build from source

Build [Pulse Demo](examples/PulseDemo.java), a small local HTTP server that writes a log entry every five seconds. Leave TCP port `18765` free for the demo.

| Machine | Requirements |
| --- | --- |
| Build PC | Windows x64, PowerShell, Git, a full JDK 21 with `jpackage.exe`, and NSIS 3 with `makensis.exe` |
| Target PC | Windows x64. The generated installer includes the runtime and can run independently of the SetupForge desktop app. |

### 1. Prepare the build PC

Set `JAVA_HOME` to the JDK directory. If NSIS is outside the standard Program Files directories, set `MAKENSIS_EXE` to the full path of `makensis.exe`. Run these commands in PowerShell.

```powershell
git clone https://github.com/fkqlaus/SetupForge.git
cd SetupForge
```

Run all remaining commands from the repository root. The first run needs internet access for Gradle, test dependencies, and the Temurin Java 8, 17 and 21 runtimes. The [runtime script](prepare-runtimes.ps1) checks each download against its SHA-256 checksum and skips existing runtime directories.

```powershell
.\prepare-runtimes.ps1
.\gradlew.bat test jar
.\examples\build-demo.cmd
```

This creates `build/libs/SetupForge-Console.jar` and `build/PulseDemo.jar`.

### 2. Build the installer

```powershell
& "$env:JAVA_HOME\bin\java.exe" -jar .\build\libs\SetupForge-Console.jar --build .\examples\PulseDemo.properties .\build\installers
```

The last two arguments specify the [project file](examples/PulseDemo.properties) and output directory. SetupForge resolves relative JAR paths from the working directory. An optional final argument accepts the full path to `makensis.exe`.

### 3. Install and check the demo

```powershell
.\SetupForge.cmd
.\build\installers\pulse-demo-Setup-1.0.0.exe
```

Finish the installer, then open **프로그램 관리** (Manage apps). Select **Pulse Demo** and click **시작** (Start) if it is stopped. Building an EXE alone does not add an app to the list.

Look for **TCP 18765**, **HTTP 200**, and a new log line every five seconds. To check the server directly, run `Invoke-RestMethod http://127.0.0.1:18765/health` in PowerShell. It should return `OK`.

### Build the SetupForge distribution

From the repository root, place the full Windows x64 JDK 21 under `tools/jdk` and the complete NSIS 3 distribution under `tools/nsis`. Run `prepare-runtimes.ps1` to populate the Java 8, 17, and 21 runtime directories. Run the following command from the repository root.

```powershell
.\packaging\build-release.ps1
```

The script builds and tests SetupForge, then produces the Windows installer and portable ZIP in `dist/`. It refuses to overwrite an existing distribution for the same version.
