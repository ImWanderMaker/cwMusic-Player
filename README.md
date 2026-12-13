# cwMusic Player

Navidrome 클라이언트 음악 플레이어 (Android). Kotlin Multiplatform 공통 로직 +
Jetpack Compose UI + Media3 재생 엔진을 기반으로 하며, iOS 확장은 후속 단계입니다.

기기 연동 서버인 cwMusic Connect는 별도 저장소이며, Player 완성 후 개발합니다.

## 현재 상태: Player 명세 구현 완료 (잔여 1/3·2/3·3/3 최종 감사 반영)

표시명은 앱 `cwMusic Player`, 서버 `cw Music`입니다. 아래는 코드에
실제로 들어간 기능이며, 실기기·실서버·실차에서 검증된 것과는
구분합니다(아래 "한계" 참조).

### 구현 완료

- **서버·계정**: cw Music(고정 HTTPS, 주소 숨김)/일반 Navidrome
  선택, HTTP 경고·동의, 다중 서버·계정 추가·전환·삭제(삭제 시
  로컬 라이브러리·검색 기록·재생 상태 정리, 다운로드 파일 유지),
  Keystore AES-GCM 암호화 저장·자동 로그인, 역할(다운로드/공유
  권한) 반영.
- **재생**: 다운로드 원본 우선, Wi-Fi/모바일/로밍 음질 정책,
  재생 중 음질 변경 시 위치 유지, 실제 소스 코덱·비트레이트
  표시, Gapless 켜기/끄기, 10밴드 EQ(프리앰프·프리셋·사용자
  프리셋·출력 기기별 자동 적용), ReplayGain(자동/트랙/앨범/끄기),
  수면 타이머, 0.5~2배속, A-B 반복, 이전 곡 3초 규칙/항상 이전,
  대기열 교체·다음/마지막 삽입, 일반/스마트 셔플, 반복,
  목록 종료 정책(자동 선곡 기본·종료·처음부터), 자동 선곡
  10곡 보충(추천곡 구분, 오프라인은 다운로드만), 재생 상태
  복원(계정별), 이어서 듣기 카드, 미니 플레이어 제스처.
- **대기열**: 드래그 정렬, 왼쪽 스와이프 제거, 다중 제거,
  전체 비우기, 현재 곡으로 이동, 다운로드 표시, 자동 선곡 스위치.
- **다운로드·오프라인**: 곡/앨범/플레이리스트/즐겨찾기/다중/
  대기열 수동 다운로드(원본, 태그·내장 이미지 보존), 앱 전용/
  공유 `Music/cwMusic/{서버명}/{앨범 아티스트}/{앨범명}/`/SAF 사용자
  지정(SD 포함) 저장 위치, 재설치 시 공유 폴더 기존 파일
  재인식(서버명 없는 `Music/cwMusic/{앨범 아티스트}/...` 경로 포함, 서버 곡
  매칭 실패 시 로컬 파일로 목록·재생), 기존 파일 이동,
  네트워크 정책·동시 수, 진행/대기/실패 관리,
  일시정지·재개·취소·재시도, 재부팅 복원, 외부 삭제 검사,
  완료 목록 탐색·정렬·검색, 스트리밍 캐시(기본 5GB, 프리셋·
  사용자 지정 상한·사용량·비우기·여유 공간 경고), 수동
  오프라인 모드(다운로드만 표시·재생, 편집 차단, 재생 기록
  임시 보관), 서버 장애 대응(자동 오프라인/중단/질문).
- **라이브러리·검색**: 홈 섹션(최근 재생/나의 플레이리스트/
  랜덤/최근 추가/최다 재생/즐겨찾기/장르 등, 표시·순서 설정,
  당겨서 갱신, 섹션 전체 보기), 보관함 9분류와 정렬·초성 점프·
  리스트/그리드·다중 선택·화면별 보기 기억, 통합 검색
  (필터·최상위 결과·최근 검색어·초성/띄어쓰기 무시), 앨범/
  아티스트/플레이리스트 상세(축소 헤더, 별점·즐겨찾기·공유·
  인기곡·유사 아티스트 등), 플레이리스트 편집 전체(생성·삭제·
  복제·설명/공개·표지 업로드/삭제·드래그 재정렬 서버 검증·
  중복 확인), 별점, 공유 링크 생성·만료·관리, 곡 상세 정보.
- **라이브러리 로컬 동기화(9.5/9.13)**: 계정별 SQLite 색인에
  곡·앨범·아티스트·플레이리스트를 저장해 보관함·검색이 저장
  정보를 먼저 사용합니다. 전체 곡/별점/앨범 아티스트/연도의
  기존 페이지 상한이 해소되고 초성 검색이 전체 색인을
  대상으로 합니다. 실행·포그라운드 복귀 시 백그라운드 동기화,
  최초 동기화 진행 표시, 설정에서 즉시/전체 재동기화와 마지막
  동기화 상태·통계(곡/앨범/아티스트 수, 총 재생, 장르 비율,
  최다 재생 곡)를 제공합니다. 실패 시 기존 색인을 유지합니다.
- **가사**: 서버 동기/일반, 내장 가사(ID3 USLT·FLAC Vorbis),
  외부 가사 opt-in(LRCLIB, 9.9 우선순위, 30일 캐시, 잘못된
  가사 숨기기·재검색), 글자 크기·싱크 보정, TV 규칙.
- **화면·기기**: 블랙/화이트/시스템 테마, 강조색 프리셋+직접
  선택, 반응형(폰 가로/폴더블/태블릿 분할·내비게이션 레일),
  회전 LP 전체 플레이어, 위젯 2×2/4×1/4×2/4×4(인스턴스별
  테마·투명도), Android Auto 탐색·검색·음성, Bluetooth 정책
  (연결만으로 재생 안 함, 출력 분리 시 일시정지), Android TV
  (왼쪽 내비게이션·그리드·상세·회전 LP+동기 가사·화면 보호
  켜기/대기 시간), 시작 화면·애니메이션, 뒤로가기/종료 정책.
- **환경설정 17분류(9.1)**: 서버 및 계정, 멀티 디바이스
  (연동/독립 모드·연결 서버 주소·기기 이름 저장), 재생, 음질,
  음향 효과, 다운로드, 저장 공간 및 캐시, 오프라인, 화면 및
  테마, 홈 화면, 가사, 라이브러리, 언어(한국어/영어/시스템,
  앱 내 선택 즉시 적용), 백업 및 복원(JSON, 비밀번호 제외),
  개발자 옵션(버전 7회 탭, 상세 기록 7일/50MB, 비밀 제외
  진단 ZIP 내보내기), 앱 정보(버전·정식/베타 구분·GitHub
  릴리스 업데이트 확인과 변경 사항·알림 켜기/끄기, 자동 설치
  없음), 앱 종료. 설정 검색과 분류별 기본값 초기화를
  제공합니다.
- **데이터 관리(9.12)**: 환경설정만 초기화, 캐시 삭제,
  검색 기록 삭제, 라이브러리 초기화, 다운로드 정보 재구성,
  앱 전체 초기화(다운로드 파일 삭제는 별도 선택, 기본 보존).
- **오류·복구(11.5)**: AUTH_EXPIRED/FORBIDDEN/NOT_FOUND/
  STALE_REV/BUSY/TRANSFER_TIMEOUT/RATE_LIMITED/
  CONNECT_UNAVAILABLE/MUSIC_UNAVAILABLE/STORAGE_DETACHED/
  STORAGE_FULL/UNSUPPORTED 코드 매핑(Subsonic 코드·HTTP 상태),
  재시도 가능 오류만 지수 백오프로 재시도(권한·인증 오류는
  자동 재시도 금지), 번역된 안내 문구.
- 한국어(기본)·영어 문자열 분리, 앱 ID `kr.ai.cw.music`,
  Android 10(API 29) 이상, 릴리스 축소·서명 설정 구조.

### 제외 목록과 사유

- **cwMusic Connect 필요**: 기기 연동 재생·리모컨(5장),
  연결 서버 설정 동기화(9.3), TV QR 로그인, 폰 리모컨,
  등록 기기 관리·원격 로그아웃. 멀티 디바이스 설정 분류는
  모드·주소·기기 이름을 기기에 저장만 하며, 연동 자체를
  흉내 내지 않습니다.
- **실차·실기기 검증(6.1 등)**: Tesla/Android Auto 실차
  100곡·5시간 시험, 단말별 절전·잠금 화면, SD 분리, 위젯·TV
  실기기 동작은 코드 구현과 별개로 실제 기기 검증이 필요합니다.
- **범위 밖**: iOS, Wear OS 전용 앱(기본 미디어 제어만),
  크로스페이드, 아티스트/장르 일괄 다운로드, 스마트
  플레이리스트, 대기열을 플레이리스트로 저장, 앱 내
  회원가입·비밀번호 변경, 앱 잠금 PIN/생체인증.
- **서명·스토어 제출**: 릴리스 서명 키 등록, Google Play/
  GitHub Releases 공개 승인·업로드는 개발자 절차이며 코드
  범위가 아닙니다(아래 릴리스 절차 참조).

### 한계

- 로컬 환경에서 컴파일할 수 없어 정적 점검(한영 키 일치,
  R 참조, XML, 중괄호)으로 확인했습니다. 최종 확인은 GitHub
  Actions 빌드입니다.
- 공유 링크 만료 해제, 플레이리스트 ID 자체 공유, 표지
  업로드 폼은 Navidrome v0.65.0 실서버 검증이 필요합니다.
- 라이브러리 동기화는 `search3` 빈 검색어 전체 페이징에
  의존합니다. 서버가 이를 제한하면 동기화가 실패로 기록되고
  기존 색인이 유지되며, 보관함은 서버 페이지 조회로 폴백합니다.
- Gapless 끄기는 자동 전환 시 짧은 간격을 넣는 방식이며,
  간격 중 사용자가 일시정지를 누른 경우까지 구분하지 못합니다.
- 업데이트 확인은 GitHub Releases 조회만 하며 다운로드·설치는
  하지 않습니다. Play 설치본은 Play 업데이트 체계를 따릅니다.
- 자동 선곡의 최근 이력 가중은 최근 재생 시드 기준 근사입니다.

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
