# SetupForge

[English](README.md) · **한국어**

실행 가능한 JAR를 Windows 설치 파일로 만들고, 설치한 앱을 한 화면에서 관리합니다.

설치 파일에 앱 전용 Java 런타임이 들어갑니다. 사용자는 Java를 따로 설치하거나 `PATH`를 바꿀 필요가 없습니다. 관리 화면에서는 포트를 사용하는 앱을 찾고, HTTP 응답과 실시간 로그를 확인한 뒤 필요한 앱만 재시작할 수 있습니다.

[다운로드](#windows-x64-다운로드) · [빠른 시작](#빠른-시작) · [내 앱 배포하기](#내-앱-배포하기) · [프로그램 관리](#프로그램-관리) · [문제 해결](#문제-해결) · [소스에서 빌드하기](#소스에서-빌드하기)

## Windows x64 다운로드

[설치 파일 다운로드 (.exe)](https://github.com/fkqlaus/SetupForge/releases/download/v1.0.0/SetupForge-Setup-1.0.0.exe) · [포터블 ZIP 다운로드](https://github.com/fkqlaus/SetupForge/releases/download/v1.0.0/SetupForge-Portable-1.0.0.zip)

Java와 NSIS가 들어 있습니다. Java, Git, NSIS를 따로 설치하거나 환경 변수를 설정하지 않아도 설치 파일을 만들 수 있습니다. 실행 파일은 서명되지 않아 Windows에서 게시자 경고가 표시될 수 있습니다.

- **설치 파일** — `SetupForge-Setup-1.0.0.exe`를 실행해 설치한 뒤 시작 메뉴에서 **SetupForge**를 엽니다.
- **포터블 ZIP** — ZIP 전체를 압축 해제한 뒤 폴더 안의 `SetupForge.exe`를 더블클릭합니다.

![Pulse Demo의 TCP 18765 포트와 HTTP 200 응답, 중지된 Batch Collector가 함께 표시된 관리 화면](docs/images/manager.png)

직접 만든 프로젝트는 SetupForge 설치 폴더 밖에 보관하세요. 업데이트할 때는 SetupForge를 종료하고 이전 버전을 제거합니다. 개인 파일이 들어 있어 기존 폴더가 남았다면 폴더를 다른 위치로 옮긴 후 다시 설치하세요.

## 빠른 시작

5초마다 로그를 남기는 내장 HTTP 서버 Pulse Demo를 실행해 봅니다. TCP 포트 `18765`를 비워 두세요.

1. SetupForge에서 **설치 파일 제작** → **프로젝트 열기**를 누르고 SetupForge 폴더의 `examples\PulseDemo.properties`를 엽니다. 설치 파일로 설치했다면 `%LOCALAPPDATA%\Programs\SetupForge`가 기준입니다. 포터블 ZIP은 `SetupForge.exe`가 있는 폴더가 기준입니다.
2. **프로그램** 탭에서 쓰기 가능한 **출력 폴더**를 고릅니다. **설치 파일 만들기**를 누른 뒤 **출력 폴더 열기**를 선택합니다.
3. `pulse-demo-Setup-1.0.0.exe`를 실행해 설치하고, SetupForge의 **프로그램 관리**에서 **Pulse Demo**를 선택한 뒤 **시작**을 누릅니다.
4. **TCP 18765**와 **HTTP 200**이 표시되고 5초마다 로그가 추가되는지 확인하세요. 브라우저에서 `http://127.0.0.1:18765/health`를 열면 `OK`가 표시됩니다.

## 내 앱 배포하기

1. SetupForge를 실행하고 **설치 파일 제작** → **프로젝트 열기**에서 [PulseDemo.properties](examples/PulseDemo.properties)를 엽니다.
2. **프로그램**에서 내 실행 JAR를 선택합니다. 앱 ID(예시 `report-worker`), 표시 이름, 숫자 버전(예시 `1.0.0`), 출력 폴더를 지정하세요. 상태 검사 주소를 내 앱 주소로 바꾸거나, 프로세스 상태만 확인하려면 비워 두세요.
3. **설치 옵션**에서 바탕 화면 바로가기, 시작 메뉴 등록, 로그인 시 자동 시작 중 설치 화면에 표시할 항목을 고릅니다. 문구와 설명, 기본 선택 여부를 바꾼 뒤 **설치 옵션 미리보기**로 확인하세요.
4. **트레이 관리**에서 사용할 메뉴를 고릅니다. **프로젝트 저장**으로 새 설정 파일을 저장하고 **설치 파일 만들기**를 누르면 `<앱 ID>-Setup-<버전>.exe`가 생성됩니다.

![바탕 화면 바로가기와 시작 메뉴 등록, 로그인 시 자동 시작을 설정하는 화면](docs/images/builder.png)

**무엇이 포함되나요?** 매니페스트에 `Main-Class`가 있고 의존성을 포함한 신뢰할 수 있는 실행 JAR 하나를 준비하세요. SetupForge는 클래스 파일을 분석해 Java 8·17·21 중 실행 가능한 가장 낮은 버전을 선택합니다. 최신 API를 사용한다면 대상 PC에서 실제 동작을 확인하세요. 외부 DLL, 설정 파일, 데이터베이스는 별도로 준비해야 합니다.

## 프로그램 관리

현재 Windows 계정에 설치한 SetupForge 앱을 표시합니다. 목록에서 앱을 선택하면 해당 Java 프로세스의 CPU, 메모리, PID, 수신 중인 TCP 포트와 바인딩된 UDP 포트를 확인할 수 있습니다.

| 화면 표시 | 사용법 |
| --- | --- |
| 시작 / 중지 / 재시작 | 선택한 앱을 제어합니다. Windows에서 종료 처리가 끝나기 전에 프로세스가 중지될 수 있으니 먼저 작업을 저장하세요. |
| 전체 화면 / 로그 폴더 | 최근 로그를 최대 250줄까지 전체 화면으로 보거나 로그 폴더를 엽니다. `Esc`로 돌아옵니다. |
| 외부 관리 | 개별 관리자가 실행 중입니다. 해당 트레이 메뉴에서 관리자를 종료한 다음 통합 화면에서 시작하세요. |
| 제거… | 앱을 중지한 뒤 이름과 ID를 확인하고 제거하세요. 로그와 데이터는 `%LOCALAPPDATA%\SetupForge\<앱 ID>\` 아래에 남습니다. |
| SetupForge 종료 | 통합 관리자가 실행한 앱도 함께 중지합니다. 시스템 트레이를 사용할 수 있을 때 창의 닫기 버튼을 누르면 창만 숨깁니다. |

## 문제 해결

| 증상 | 확인할 내용 |
| --- | --- |
| 같은 이름의 설치 파일이 있습니다 | 기존 파일을 덮어쓰지 않으므로 출력 폴더나 버전을 바꾸세요. |
| 앱 ID를 사용할 수 없습니다 | 영문 소문자로 시작하고 소문자, 숫자, 하이픈을 조합해 2~40자로 지정하세요. Windows 예약 장치 이름은 사용할 수 없습니다. |
| 예제가 시작 직후 종료됩니다 | 로그에서 포트 충돌을 확인하세요. `Get-NetTCPConnection -LocalPort 18765`로 포트를 사용하는 프로세스를 찾을 수 있습니다. |

설치 파일을 배포하기 전에 코드 서명과 포함된 구성 요소의 재배포 조건을 확인하세요. 로그와 공유할 프로젝트 파일에 인증 정보가 남지 않도록 주의하세요.

## 소스에서 빌드하기

5초마다 로그를 남기는 로컬 HTTP 서버 [Pulse Demo](examples/PulseDemo.java)를 설치해 봅니다. 예제에서 사용할 TCP 포트 `18765`를 비워 두세요.

| 환경 | 준비물 |
| --- | --- |
| 설치 파일을 만드는 PC | Windows x64, PowerShell, Git, `jpackage.exe`가 포함된 JDK 21, `makensis.exe`가 포함된 NSIS 3 |
| 앱을 설치할 PC | Windows x64. 설치 파일에 런타임이 들어 있어 SetupForge 관리 도구 없이도 앱을 실행할 수 있습니다. |

### 1. 제작 환경 준비하기

`JAVA_HOME`을 JDK 설치 폴더로 지정하세요. NSIS를 기본 Program Files 폴더 외의 위치에 설치했다면 `MAKENSIS_EXE`에 `makensis.exe`의 전체 경로를 지정하세요. PowerShell에서 다음 명령을 실행합니다.

```powershell
git clone https://github.com/fkqlaus/SetupForge.git
cd SetupForge
```

이후 명령은 모두 저장소 루트에서 실행하세요. 처음에는 Gradle, 테스트 의존성, Temurin Java 8·17·21 런타임을 내려받기 위해 인터넷 연결이 필요합니다. [런타임 준비 스크립트](prepare-runtimes.ps1)는 내려받은 파일의 SHA-256 체크섬을 확인하고 이미 런타임 폴더가 있는 버전은 건너뜁니다.

```powershell
.\prepare-runtimes.ps1
.\gradlew.bat test jar
.\examples\build-demo.cmd
```

실행이 끝나면 `build/libs/SetupForge-Console.jar`와 `build/PulseDemo.jar`가 생성됩니다.

### 2. 설치 파일 만들기

```powershell
& "$env:JAVA_HOME\bin\java.exe" -jar .\build\libs\SetupForge-Console.jar --build .\examples\PulseDemo.properties .\build\installers
```

`--build` 뒤에 [프로젝트 파일](examples/PulseDemo.properties)과 출력 폴더를 차례로 지정합니다. 프로젝트에 적힌 JAR의 상대 경로는 명령을 실행한 폴더가 기준입니다. 필요하면 마지막 인자로 `makensis.exe`의 전체 경로를 추가하세요.

### 3. 예제 설치 및 동작 확인하기

```powershell
.\SetupForge.cmd
.\build\installers\pulse-demo-Setup-1.0.0.exe
```

설치 마법사를 끝낸 뒤 **프로그램 관리**에서 **Pulse Demo**를 선택하세요. 중지 상태라면 **시작**을 누릅니다. EXE를 만들기만 하면 목록에 표시되지 않습니다.

화면에 **TCP 18765**와 **HTTP 200**이 표시되고 5초마다 로그가 한 줄씩 추가되는지 확인하세요. PowerShell에서 `Invoke-RestMethod http://127.0.0.1:18765/health`를 실행하면 서버가 `OK`를 반환합니다.

### SetupForge 자체 배포본 만들기

저장소 루트의 `tools/jdk`에 Windows x64용 JDK 21 전체를, `tools/nsis`에 NSIS 3 전체를 준비하세요. `prepare-runtimes.ps1`로 Java 8·17·21 런타임을 준비한 뒤 다음을 실행합니다.

```powershell
.\packaging\build-release.ps1
```

SetupForge 빌드와 테스트를 거쳐 `dist/`에 Windows 설치 파일과 포터블 ZIP을 생성합니다. 같은 버전의 배포 파일이 있으면 덮어쓰지 않습니다.
