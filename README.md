# cwMusic Player

Navidrome 클라이언트 음악 플레이어 (Android). Kotlin Multiplatform 공통 로직 +
Jetpack Compose UI + Media3 재생 엔진을 기반으로 하며, iOS 확장은 후속 단계입니다.

기기 연동 서버인 cwMusic Connect는 별도 저장소이며, Player 완성 후 개발합니다.

## 현재 상태: 10단계 (설정·TV 영어화, 대기열 편집, 자동 선곡·스마트 셔플, 플레이리스트 콜라주, 이어서 듣기 카드)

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
  비밀 제외 진단 정보),
  재생 상태 복원(계정별 마지막 대기열·곡·위치·셔플·반복·속도를
  저장해 재실행·재부팅·비정상 종료 후 일시정지 상태로 복원,
  계정 전환 시 이전 계정 상태 저장 후 새 계정 상태 복원,
  오프라인에서는 다운로드한 곡만 복원),
  한국어(기본)·영어 문자열 리소스 분리(시스템 언어 적용,
  설정·TV 화면 포함), 릴리스 빌드 축소(minify·리소스 축소)와
  환경변수/로컬 파일 기반 서명 설정(없으면 unsigned),
  주요 버튼 접근성 설명·48dp 터치 영역,
  대기열 편집(곡 제거·위/아래 순서 이동·전체 비우기, 이미 재생한
  곡 흐리게 표시), 자동 선곡(대기열 소진 전 유사곡 10개씩 보충,
  추천곡 구분 표시, 설정/대기열에서 끄기 가능, 오프라인은
  다운로드만 후보), 스마트 셔플(일반→스마트→끄기 순환, 최근
  24시간 재생 곡 우선순위 하향, 같은 아티스트·앨범 연속 회피,
  해제 시 원래 순서 복원), 플레이리스트 대표 이미지(서버 표지
  우선, 없으면 서로 다른 앨범 커버 4장 콜라주), 이어서 듣기
  카드(복원된 곡을 홈 상단에 표시, 미니 플레이어와 상호 배타,
  미니 플레이어 닫기 시 카드로 전환)
- 앱 ID `kr.ai.cw.music`, Android 10(API 29) 이상
- GitHub Actions에서 단위 테스트 + 디버그 APK 빌드

아직 없는 것: 라이브러리 로컬 동기화, SD/사용자 지정 저장 위치와
기존 다운로드 이동, 내장 가사 추출, 출력 기기별 EQ 자동 적용,
위젯 다른 크기·테마, TV QR 로그인·화면 보호, 기기 연동,
앱 내 언어 선택(현재 시스템 언어), 대기열 드래그 정렬·스와이프
제거·다중 제거, 플레이리스트 표지 업로드, 자동 선곡의 최근 이력
가중(현재는 최근 재생 시드 기준 근사),
실차 Android Auto 검증, 서명된 릴리스 실빌드 검증.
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

## 릴리스 절차

버전은 `androidApp/build.gradle.kts`의 `versionCode`/`versionName`
(현재 1 / 0.1.0)에서 올립니다. 릴리스 빌드는 코드·리소스 축소가
켜져 있습니다.

서명 키는 저장소에 넣지 않습니다. 둘 중 하나로 전달합니다.

1. 로컬: 저장소 루트에 `keystore.properties`(gitignore 처리됨)

   ```properties
   storeFile=/절대/경로/release.jks
   storePassword=...
   keyAlias=...
   keyPassword=...
   ```

2. CI: 환경변수 `CWMUSIC_KEYSTORE_PATH`,
   `CWMUSIC_KEYSTORE_PASSWORD`, `CWMUSIC_KEY_ALIAS`,
   `CWMUSIC_KEY_PASSWORD` (GitHub Secrets에서 주입)

서명 정보가 없으면 릴리스 산출물은 디버그 키로 서명되지 않고
unsigned로 생성됩니다(`app-release-unsigned.apk`). 배포 전에
서명된 빌드로 로그인·재생·다운로드 스모크 테스트를 하고,
`androidApp/build/outputs/mapping/release/mapping.txt`를 해당
버전과 함께 보관합니다(난독화 해제용).

```bash
gradle :androidApp:assembleRelease   # 직접 설치용 APK
gradle :androidApp:bundleRelease     # Google Play용 AAB
```

산출물: `androidApp/build/outputs/apk/release/`,
`androidApp/build/outputs/bundle/release/`. 배포 채널별로는
명세 9.14대로 개발자 승인 후에만 올리고, 릴리스별 대응 소스와
SHA-256 체크섬을 함께 준비합니다.

CI에 릴리스 빌드를 추가하려면 워크플로에 아래 단계를 넣습니다
(서명 Secrets를 먼저 등록한 경우에만 서명 산출물이 됩니다).

```yaml
      - name: Assemble release APK (unsigned without secrets)
        run: gradle :androidApp:assembleRelease --stacktrace
        env:
          CWMUSIC_KEYSTORE_PATH: ${{ secrets.CWMUSIC_KEYSTORE_PATH }}
          CWMUSIC_KEYSTORE_PASSWORD: ${{ secrets.CWMUSIC_KEYSTORE_PASSWORD }}
          CWMUSIC_KEY_ALIAS: ${{ secrets.CWMUSIC_KEY_ALIAS }}
          CWMUSIC_KEY_PASSWORD: ${{ secrets.CWMUSIC_KEY_PASSWORD }}

      - name: Upload release APK
        uses: actions/upload-artifact@v4
        with:
          name: cwMusic-Player-release-apk
          path: androidApp/build/outputs/apk/release/*.apk
          if-no-files-found: error
```

## 구성

| 모듈 | 역할 |
|---|---|
| `shared` | 공통 도메인 모델, Navidrome API 클라이언트 (common/android/jvm) |
| `androidApp` | Compose UI, Media3 재생 엔진 경계, Android 전용 코드 |

버전은 `gradle/libs.versions.toml` 버전 카탈로그에서 관리합니다.

## 라이선스

GNU General Public License v3.0 only (`GPL-3.0-only`).
전문은 [LICENSE](LICENSE)를 참조하세요.
