# cwMusic Player

**Navidrome에 보관한 음악을 스트리밍하거나 원본으로 내려받아 듣는 Android 음악 플레이어입니다.** 앨범 커버가 담긴 LP 위로 가사를 띄우고, 홈 화면에서 최근에 들은 곡을 바탕으로 새로운 음악을 추천받을 수 있습니다.

**Android 10 이상** · **앱 버전 0.1.0** · [최신 빌드](https://github.com/ImWanderMaker/cwMusic-Player/actions/workflows/build.yml?query=branch%3Amain) · [GPL-3.0-only](LICENSE)

## 시작하기

### 앱 설치

현재 GitHub Actions에서 개발용 디버그 APK를 제공합니다. 정식 릴리스는 아직 배포하지 않았습니다.

1. GitHub에 로그인하고 [main 브랜치 빌드 목록](https://github.com/ImWanderMaker/cwMusic-Player/actions/workflows/build.yml?query=branch%3Amain)에서 가장 최근에 성공한 실행을 엽니다.
2. 실행 결과 하단의 **Artifacts**에서 **cwMusic-Player-debug-apk**를 내려받습니다.
3. ZIP 파일의 압축을 풀고 Android 기기에서 APK를 열어 설치합니다.

### 서버 연결

음악을 재생하려면 사용 중인 서버의 계정이 필요합니다.

| 서버 | 로그인 방법 |
| --- | --- |
| cwMusic | 기본 서버를 선택하고 아이디와 비밀번호를 입력합니다. 서버 주소는 자동으로 적용됩니다. |
| 개인 Navidrome | 일반 Navidrome을 선택하고 서버 이름, 주소, 아이디와 비밀번호를 입력합니다. 예를 들어 서버 주소가 `https://music.example.com`이면 해당 주소를 그대로 사용합니다. |

여러 서버와 계정을 등록할 수 있습니다. 홈 왼쪽 위의 서버명과 계정명을 누르면 다른 계정으로 전환할 수 있습니다. 첫 동기화가 끝나면 홈 하단에서 현재 계정으로 볼 수 있는 곡·앨범·아티스트 수와 폴더 수, 전체 용량, 총 재생 시간을 확인할 수 있습니다.

## 음악 듣기

### 내 취향에 맞춘 홈

- **스마트 추천**은 최근 재생 이력과 현재 곡을 바탕으로 최대 5곡을 보여 줍니다. 전체 재생을 누르거나 원하는 곡부터 들을 수 있습니다. 새로고침해도 현재 대기열은 유지됩니다.
- **자동 선곡**은 재생목록이 끝날 때 어울리는 곡을 대기열에 이어 붙입니다. 원래 플레이리스트는 그대로 유지됩니다.
- **환경설정 → 홈 화면**에서 스마트 추천, 최근 추가, 최근 재생, 최다 재생, 랜덤 추천, 즐겨찾기 앨범을 켜고 끌 수 있습니다. 각 항목의 **≡** 손잡이를 끌어 원하는 순서로 배치하세요.

### 플레이어와 가사

전체 플레이어에서 **가사**를 누르면 회전하는 LP 위에 가사가 표시됩니다. 동기화 가사는 현재 줄을 자동으로 따라가며, 원하는 줄을 눌러 그 구간으로 이동할 수 있습니다.

| 조작 | 동작 |
| --- | --- |
| 전체 플레이어 오른쪽 위 **⋮** | 현재 곡 메뉴 열기. **곡 상세 정보**에서 코덱, 비트레이트, 샘플레이트 등 확인 |
| 가사·대기열 아래의 펼침 버튼 | 별점, 공유, 수면 타이머, 재생 속도, A-B 반복 표시 |
| 미니 플레이어에서 왼쪽 또는 오른쪽으로 밀기 | 다음 곡 또는 이전 곡 재생 |
| 미니 플레이어에서 위로 밀기 또는 길게 누르기 | 전체 플레이어 또는 현재 곡 메뉴 열기 |
| 미니 플레이어에서 아래로 밀기 | 일시정지하고 닫기. 홈의 **이어서 듣기**에서 재개 |

기본 테마는 블랙이며 포인트 색상을 직접 선택할 수 있습니다. 음향 효과에는 10밴드 이퀄라이저와 ReplayGain이 있습니다. ReplayGain은 기본적으로 꺼져 있으며 자동·트랙·앨범 모드를 선택할 수 있습니다.

### 라이브러리와 플레이리스트

- 곡, 아티스트, 앨범, 장르, 발매 연도, 즐겨찾기, 별점 등으로 음악을 탐색하고 한글 초성으로 검색할 수 있습니다.
- 플레이리스트를 만들고 곡을 추가하거나 드래그로 순서를 변경할 수 있습니다. 대기열에서도 같은 방식으로 곡을 옮길 수 있습니다.
- 잠금 화면, 알림, 홈 화면 위젯과 블루투스 기기에서 재생을 제어할 수 있습니다.

### 다운로드와 오프라인 재생

곡·앨범·플레이리스트의 다운로드 버튼을 누르면 원본 음원을 저장합니다. 같은 서버에서 이미 저장한 곡은 다른 플레이리스트에서도 다운로드 완료로 표시됩니다. 재생할 때는 기기에 저장한 원본을 먼저 사용합니다.

**환경설정 → 다운로드**에서 저장 위치와 허용할 네트워크를 지정할 수 있습니다.

| 저장 위치 | 특징 |
| --- | --- |
| 공유 음악 폴더 | `Music/cwMusic/{서버명}/{앨범 아티스트}/{앨범명}/` 아래에 저장하며 앱을 삭제해도 파일이 남습니다. |
| 앱 전용 저장소 | 앱을 삭제하면 함께 삭제됩니다. |
| 사용자 지정 폴더 | SD카드를 포함해 사용자가 선택한 위치에 저장합니다. |

오프라인 모드를 켜면 전체 플레이어 상단에 **오프라인 모드**가 표시되며 다운로드한 곡만 재생합니다. 스트리밍 캐시는 자동으로 관리되며 오프라인 다운로드 목록에 포함되지 않습니다.

## 지원 범위

- 다운로드와 공유는 서버 설정 및 계정 권한에 따라 달라집니다. 플레이리스트 표지 업로드와 공유 링크 관리 일부 동작은 서버 버전별 확인이 필요합니다.
- 라이브러리 전체 동기화는 서버의 `search3` 빈 검색어 조회를 사용합니다. 서버가 이 요청을 제한하면 기존 색인을 유지합니다.
- 현재 배포 대상은 Android입니다. cwMusic Connect를 이용한 기기 간 재생 전환, 원격 제어, 설정 동기화와 TV QR 로그인을 지원합니다. TV QR 로그인은 서버에서 TV 전용 키 발급이 검증되어 tvPairing이 켜진 경우에만 동작합니다.

## 개발자용 빌드

[GitHub Actions 빌드 설정](.github/workflows/build.yml)과 같은 환경을 사용합니다. 저장소에는 Gradle Wrapper JAR가 포함되어 있지 않으므로 Gradle을 별도로 설치하세요.

| 도구 | 버전 |
| --- | --- |
| JDK | 17 |
| Gradle | 8.9 |
| Android SDK | API 35 · Build Tools 35.0.0 |

저장소 루트에서 단위 테스트와 디버그 빌드를 실행합니다.

```bash
gradle :shared:jvmTest :androidApp:testDebugUnitTest
gradle :androidApp:assembleDebug
```

APK는 `androidApp/build/outputs/apk/debug/`에 생성됩니다.

<details>
<summary>릴리스 빌드와 서명</summary>

[Android 빌드 설정](androidApp/build.gradle.kts)에서 앱 버전과 서명 구성을 관리합니다. 서명 정보는 환경 변수 또는 저장소 루트의 로컬 `keystore.properties` 파일로 전달합니다. 키 파일과 비밀번호를 저장소에 커밋하지 마세요.

| 환경 변수 | 로컬 속성 |
| --- | --- |
| `CWMUSIC_KEYSTORE_PATH` | `storeFile` |
| `CWMUSIC_KEYSTORE_PASSWORD` | `storePassword` |
| `CWMUSIC_KEY_ALIAS` | `keyAlias` |
| `CWMUSIC_KEY_PASSWORD` | `keyPassword` |

```bash
gradle :androidApp:assembleRelease
gradle :androidApp:bundleRelease
```

서명 정보가 없으면 릴리스 산출물은 서명되지 않습니다.

</details>

### 프로젝트 구성

- [androidApp](androidApp/) — Jetpack Compose 화면, Media3 재생, 다운로드 및 Android 시스템 연동
- [shared](shared/) — Kotlin Multiplatform 기반 공통 모델과 Navidrome API 클라이언트
- [버전 카탈로그](gradle/libs.versions.toml) — 플러그인 및 라이브러리 버전

## 라이선스

[GNU General Public License v3.0 only](LICENSE)
