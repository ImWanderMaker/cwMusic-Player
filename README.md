# cwMusic Player

Navidrome 클라이언트 음악 플레이어 (Android). Kotlin Multiplatform 공통 로직 +
Jetpack Compose UI + Media3 재생 엔진을 기반으로 하며, iOS 확장은 후속 단계입니다.

기기 연동 서버인 cwMusic Connect는 별도 저장소이며, Player 완성 후 개발합니다.

## 현재 상태: 8단계 (홈 구성·수면/속도/A-B·외부 가사·설정 보완)

- Kotlin Multiplatform `shared` 모듈: 도메인 모델, Navidrome Subsonic API
  클라이언트 (`ping`, 앨범 목록, 아티스트/앨범 상세, `search3`,
  즐겨찾기, 플레이리스트 조회·생성·수정·삭제, 스트림/다운로드 URL 생성)
- Android 앱 모듈 (`androidApp`): 서버 선택 + 로그인, 계정 저장
  (Android Keystore AES-GCM 암호화)·자동 로그인·로그아웃,
  하단 탭(홈·검색·보관함·플레이리스트·다운로드), 앨범/아티스트 상세,
  곡 탭 시 Media3 스트리밍 재생 + 미니 플레이어, 커버 아트(Coil 3),
  MediaLibraryService 백그라운드 재생·알림/잠금 화면 제어,
  전체 플레이어(탐색·셔플·반복·좋아요), 대기열 화면,
  곡 메뉴(지금/다음에/마지막에 재생, 플레이리스트 추가, 다운로드),
  플레이리스트 목록·상세·생성·이름 변경·삭제·곡 제거(중복 추가 확인),
  곡/앨범/플레이리스트 수동 다운로드(원본 파일, 동시 3개, 로컬 우선 재생),
  오프라인 모드(재실행 유지, 다운로드 곡만 표시·재생),
  다중 서버/계정 저장·전환 패널·추가·삭제(기존 단일 계정 마이그레이션),
  서버 가사(동기 가사 강조·자동 스크롤, 일반 가사 폴백),
  설정 분류·검색, 테마(블랙/화이트/시스템)·강조색 프리셋,
  스트리밍 음질 선택, 재생 기록 보고(50%·4분, 오프라인 임시 보관),
  자체 10밴드 EQ(±12dB·프리앰프·프리셋·사용자 프리셋, 오디오 세션
  Equalizer로 적용), ReplayGain(자동 기본, 앨범/트랙 규칙),
  Android Auto 라이브러리 탐색(홈 분류·플레이리스트·아티스트·앨범·
  즐겨찾기·다운로드)·검색·음성 검색, 홈 위젯 4×1(RemoteViews),
  Android TV(leanback 런처, 왼쪽 내비게이션·앨범 그리드·앨범 상세,
  회전 커버+동기 가사 재생 화면, 리모컨 포커스),
  다운로드 저장 위치 선택(앱 전용 / 공유 `Music/cwMusic/...` 폴더,
  MediaStore), 스트리밍 자동 캐시(SimpleCache, 기본 켜짐·5GB,
  용량 프리셋·사용량·비우기), JSON 백업/복원(비밀번호 제외,
  파일 있는 다운로드만 등록), 앱 정보·라이선스,
  홈 섹션 표시/숨김·순서 변경(설정, 백업 포함), 수면 타이머
  (시간 지정·현재 곡 종료, 서비스에서 동작), 재생 속도 0.5~2x,
  A-B 구간 반복, 외부 가사 opt-in(LRCLIB, 곡 제목·아티스트·앨범·
  길이만 전송, 우선순위 규칙, 30일 캐시, 잘못된 가사 숨기기),
  설정 분류별 기본값 초기화, 숨겨진 개발자 모드(버전 7회 탭,
  비밀 제외 진단 정보)
- 앱 ID `kr.ai.cw.music`, Android 10(API 29) 이상
- GitHub Actions에서 단위 테스트 + 디버그 APK 빌드

아직 없는 것: 라이브러리 로컬 동기화, SD/사용자 지정 저장 위치와
기존 다운로드 이동, 내장 가사 추출, 출력 기기별 EQ 자동 적용,
위젯 다른 크기·테마, TV QR 로그인·화면 보호, 기기 연동.
단계별 계획은 명세 문서를 따릅니다.

## 빌드

JDK 17과 Android SDK(API 35)가 필요합니다. Gradle Wrapper jar는 저장소에
포함하지 않으므로, 로컬에서는 Gradle 8.9를 설치해 직접 실행합니다.

```bash
gradle :shared:jvmTest :androidApp:testDebugUnitTest
gradle :androidApp:assembleDebug
```

디버그 APK는 `androidApp/build/outputs/apk/debug/`에 생성됩니다.
GitHub에 push하거나 PR을 열면 Actions가 같은 명령을 실행하고
APK를 아티팩트로 올립니다.

## 구성

| 모듈 | 역할 |
|---|---|
| `shared` | 공통 도메인 모델, Navidrome API 클라이언트 (common/android/jvm) |
| `androidApp` | Compose UI, Media3 재생 엔진 경계, Android 전용 코드 |

버전은 `gradle/libs.versions.toml` 버전 카탈로그에서 관리합니다.

## 라이선스

GNU General Public License v3.0 only (`GPL-3.0-only`).
전문은 [LICENSE](LICENSE)를 참조하세요.
