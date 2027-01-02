# App Battery Tools

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/app-battery-tools?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/app-battery-tools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/app-battery-tools/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/app-battery-tools/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/app-battery-tools?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/app-battery-tools/releases/latest)
![Android 15+](https://img.shields.io/badge/Android-15%2B-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) | [English](../README.en.md) | **한국어** | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [Русский](README.ru.md) | [Português (BR)](README.pt-BR.md) | [Bahasa Indonesia](README.id.md) | [Türkçe](README.tr.md) | [Español](README.es.md)

설치하려면 Android 15(API 35) 이상을 실행하는 `arm64-v8a` 기기가 필요합니다.

선택한 앱의 불필요한 배터리 및 메모리 소모를 줄여 주는 Vector / Xposed 모듈입니다. App Battery Tools `v0.9.28`은 Android 15~17(targetSdk 37), libxposed API 102 및 10개 언어 전체 현지화를 지원합니다.

안정 버전은 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 또는 [GitHub Releases](https://github.com/OneUI-Mods/app-battery-tools/releases/latest)에서 설치하거나 업데이트할 수 있습니다.

## 기기 부팅 후 자동 시작

기기 부팅 후 자동 시작 여부는 설정에서 켜거나 끌 수 있습니다. 저장된 선택이 없는 경우 기본값은 켜짐이며, 기존에 저장된 꺼짐 설정은 유지됩니다. 자동 시작은 이미 구성된 동작만 복원하며 기능 전체 스위치, 권한 또는 잠금 상태 제한을 덮어쓰지 않습니다. 이 스위치는 **정보** 탭에 있습니다. 꺼 두더라도 지원되는 앱을 열 때 필요한 설정을 가져오는 기능은 계속 사용할 수 있습니다. 설정 데이터 준비는 부팅 후 첫 잠금 해제를 기다렸다가 수행되며 상주 서비스나 주기적 폴링은 추가하지 않습니다.

## 부팅 후 첫 잠금 해제

설정이나 캐시된 분석 결과가 필요한 훅 초기화는 기기 부팅 후 첫 번째 사용자 잠금 해제를 기다렸다가 진행됩니다. 이후 일반적인 화면 잠금에서는 초기화를 다시 수행하지 않습니다. 기존의 화면 꺼짐 절전 및 보안 동작은 그대로 유지됩니다. 잠금 해제 감지는 이벤트 기반으로 동작하며 주기적 확인이나 새로운 상주 서비스를 추가하지 않습니다.

## 지원 기능 (앱 및 구성 요소 43개)

| 앱 또는 구성 요소 | 개별적으로 전환할 수 있는 동작 |
| --- | --- |
| Samsung 디스플레이 조정 | 카메라 사용 후 전용 대기 스레드가 가비지 컬렉션(GC)에 의존하지 않고 유휴 상태가 되도록 허용 |
| Windows와 연결 | 비콘 DB 공유, 핸드오프 실패 후 남은 클라이언트 해제, 연결 해제 후 남아 있는 Nano 스레드 및 UDP 소켓 해제, 미사용 연결 후보 정리, 진단 작업 차단, 투폰 모드 상태 및 Samsung MDX 기능 확인 결과 캐시, 전체 외부 저장소 재스캔 제한 |
| Keikyu App (京急アプリ) | 마케팅 SDK가 권한 변경 확인과 알람 재등록에 사용하는 2종류의 주기적 알람 중지 |
| Home Assistant | 백그라운드 위치 측정을 5분 간격(최소 1분), 최소 이동 거리 50m로 변경. 최대 15분 분량을 묶어 수신하므로 위치 반영이 지연될 수 있음. 존 출입, 고정밀 모드, 일회성 위치 요청은 기존 설정 유지 |
| Govee Home | Wi-Fi 미연결 중 BLE 검색을 중지하고 재연결 시 복구 |
| Sesame (セサミ) | 앱이 보이지 않거나 화면이 꺼졌을 때와 Wi-Fi 미연결 시 BLE 검색 중지를 각각 설정. 항상 중지(기본값 꺼짐)는 앱이 보일 때도 적용. 모든 창이 사라진 후 1.5초 뒤에 GPU 및 글리프 캐시 정리. 웹 기반 기기 설정 화면에서 높이가 500px 또는 400px인 빈 공간을 16px로 축소(기본값 켜짐) |
| Earpiece EQ | 동일한 출력 장치 ID 및 검증용 정규식 계산 결과 재사용 |
| ECOVACS HOME | Matter 컨트롤러 종료 후 전용 멀티캐스트 잠금 해제 및 재사용 시 다시 획득 |
| Weathernews | WxBeacon2를 끄거나 측정 간격을 변경했을 때 오래된 주기적 타이머 중지 |
| SmartThings | mDNS 검색 시작이 중단되어 정리 루틴으로 인계되지 못한 전용 잠금 반환 |
| Tapo | Matter 검색이 동기적으로 시작 실패했을 때 해당 호출이 획득한 잠금 참조 반환 |
| Simeji | 진단 SDK의 500ms 주기 ANR 모니터 등록 비활성화 및 키보드 숨김 후 GPU, 글리프, 오프스크린 버퍼, 미사용 이미지 캐시 및 미사용 네이티브 힙 해제(Insets 기반 IME 전환 포함) |
| Multiple Picture Wallpaper | 모든 배경화면 엔진이 4초간 숨겨진 뒤 GPU 캐시와 미사용 네이티브 힙 해제. 표시 중에도 5초간 정지 상태이면 활성 배경화면 텍스처를 유지한 채 회수 가능한 GPU 스크래치와 미사용 네이티브 힙 정리 |
| Dynamic Island (mtisland) | 모든 앱 아이콘을 화면에 그릴 때만 로드하고 이미지 메모리 캐시 상한을 16 MB로 제한하며 대기 중 GPU 스크래치 버퍼 회수 |
| Galaxy Store | 화면에서 벗어나면 홈 배너 동영상을 중지하고 디코더 해제. 다시 표시되면 스토어 기본 재생 경로로 복구 |
| LANDrop | 소유 중인 Flutter 엔진이 종료된 것을 확인한 뒤 검색용 잠금 해제 |
| Continuity Service | 일부 BLE 중지 요청에서 예외가 발생해도 나머지 BLE 중지 요청을 계속 진행 |
| Digi Police | 지역 알림이 꺼져 있는 동안 불필요한 위치 측정 서비스 시작을 억제하고 서비스 종료 시 등록된 수신기 해제 |
| LINE | 로그 업로드, 사용 통계 집계 및 무료 체험·추천 항목의 주기적 동기화 차단. 통화·메시지 알람, 대화 백업, 검색 인덱싱, 암호화 키 검증은 영향 없음 |
| Otora Monitor | 미디어 세션 목록을 화면 꺼짐 시 최대 60초, 대기 시 15초, 재생 시 2초 동안 재사용. 세션 변경 알림 시 즉시 캐시 무효화 |
| MicroG (Morphe) | 화면 켜짐 시 연결 확인(하트비트)을 최소 15분 뒤, 재연결 시도를 최소 5분 뒤로 예약. 화면 꺼짐 시 각각 최소 30분, 15분으로 늘리고 기기 깨우기 억제. 재연결이나 알림이 지연될 수 있음 |
| 보안 폴더 (MicroG) / SystemUI | 보안 폴더의 모든 창이 사라진 후 4초 뒤 또는 화면이 꺼진 후 2.5초 뒤에 폴더 내 MicroG(Morphe)만 강제 종료합니다. 분할 화면이나 팝업으로 보이는 동안에는 종료하지 않습니다. 기본 프로필(사용자 0)의 MicroG에는 영향을 주지 않습니다. 호환 앱을 다시 실행할 때까지 알림이 오지 않을 수 있습니다. |
| DevCheck / SystemUI | 사용자 0의 DevCheck가 보이지 않고 캐시 상태가 되면 화면이 켜져 있을 때는 15초 후, 꺼져 있을 때는 3초 후에 강제 종료합니다. Shizuku 보조 프로세스도 함께 종료됩니다. 플로팅 모니터나 서비스가 실행 중이면 종료하지 않습니다. |
| Threads · Instagram | 진단 데이터 업로드를 최소 6시간 뒤로 지연하고 집계 작업 차단. Instagram에서는 릴스 미리 불러오기와 일부 주기적 푸시 확인도 차단하며 동일한 백그라운드 가져오기 작업의 재예약을 2시간에 1회로 제한 |
| Samsung Health | 리포트 및 자동 동기화 알람의 기기 깨우기를 억제하고 화면 꺼짐 중 최소 4시간 뒤로 연기. 로그 처리, 수분 섭취 제안, 홈 리포트, 식사·수분 배지 업데이트 차단. 걸음 수 측정과 건강 데이터 동기화 작업은 유지 |
| ChatGPT | 앱 화면이 모두 닫힌 상태에서 새로운 위치 요청을 억제하고 집계 처리를 제한. 원격 세션 서비스는 중지하지 않음 |
| Speedtest | 예약된 백그라운드 리포트 및 분석 작업을 취소하고 새 예약을 차단하며 관련 알람을 최소 6시간 뒤로 지연 |
| Reddit | 백그라운드 알람으로 인한 기기 깨우기를 줄이고 사용 통계 수집·전송, 실험 설정 동기화, 일부 추천 업데이트 차단 |
| X (Twitter) | 백그라운드 깨우기를 줄이고 사용 로그 전송, 설치된 앱 조회, 분석 데이터 정리 차단. 숨김 상태 또는 화면 꺼짐 중 동일 작업의 재예약을 30분에 1회로 제한 |
| YouTube · YouTube (Morphe) | 진단 데이터 업로드, 백그라운드 재생 기기 검색, 추천 검색어 다운로드 차단. 알림 등록, 오프라인 동영상, 설정 동기화는 영향 없음 |
| 백그라운드 GPU 및 네이티브 힙 정리 (Sesame, LINE, Threads, Instagram, Samsung Health, ChatGPT, Speedtest, Reddit, X (Twitter), YouTube, YouTube (Morphe), Google, Samsung Capture, 설정, MacroDroid, Samsung Email, ECOVACS HOME, SmartThings, Tapo, Home Assistant, Govee Home, Weathernews, Keikyu App) | 모든 창이 화면에서 사라진 지 1.5초 후 미해제 GPU 텍스처, 글리프 캐시, 숨겨진 렌더링 컨텍스트 및 미사용 Scudo 네이티브 힙 회수(Google은 숨겨진 오버레이 창도 처리) |
| OneDrive, UgreenConnect, Telegram, Nature Remo, GitHub, Google Photos, Muse | 7개 앱 모두 Android 표준 API를 사용하여 모든 창이 숨겨진 후 1.5초 뒤에 GPU 및 글리프 캐시를 비웁니다. Muse(`com.facebook.aura`)의 FCM 알림은 그대로 수신됩니다. |

DevCheck에는 Pairip이 포함되어 있으므로 Vector에서 `com.android.systemui`를 활성화하고 `flar2.devcheck`는 적용 범위에서 제외하세요. 이 옵션은 기본적으로 켜져 있으며 UID 중요도와 화면 상태가 변경될 때 동작합니다. SystemUI는 종료 직전에 설정, UID, 중요도와 표시 중인 작업을 다시 확인합니다. DevCheck가 강제 종료되면 Shizuku 또는 Sui가 보조 프로세스 `flar2.devcheck:shzk`를 종료합니다.

Govee의 시작 보호 기능과 충돌하지 않도록 앱 시작이 완료된 뒤에만 준비를 시작합니다. 그 이전에 이미 시작된 검색에는 다음 등록 시점부터 적용됩니다.

Govee 또는 Sesame에서 Wi-Fi 제한을 켜면 모바일 데이터만 사용하는 동안 BLE 기기 검색, 자동 잠금 해제 등의 기능이 동작하지 않을 수 있습니다. 기존 Bluetooth 연결은 끊기지 않습니다. 앱이 취소한 검색은 Wi-Fi에 다시 연결되어도 재개되지 않습니다.

지원되는 Samsung 기기에서는 Link to Windows(Windows와 연결)가 시작 및 새로고침 시 Samsung MDX에 동일한 조회를 반복하지 않도록 각 기능의 지원 여부를 동일 프로세스 내에서 최대 10분간 재사용합니다. 이 옵션은 기본적으로 켜져 있으며 기능 지원 여부 변경이 반영되기까지 최대 10분이 걸릴 수 있습니다. 추가 매개변수가 포함된 요청이나 업데이트 화면을 여는 명령은 항상 정상 실행됩니다.

또한 투폰 모드 상태 판정 결과를 60초간 재사용하며, 전체 외부 저장소 스캔을 동일 프로세스 내에서 30분에 1회로 제한합니다. 개별 파일, 하위 폴더 또는 다중 경로 스캔은 항상 허용됩니다. 활성 연결, 알림 동기화 및 파일 전송 간격은 변경하지 않습니다.

EQ의 오디오 처리 및 생존 확인 주기는 변경하지 않습니다. ECOVACS 잠금은 컨트롤러가 종료되었음이 확인된 경우에만 해제합니다. 화면을 닫았다고 해서 Matter 연결을 일괄 종료하는 기능은 아닙니다.

Weathernews 보정은 훅이 로드된 뒤의 센서 설정 변경부터 적용됩니다. 이미 참조를 잃은 타이머를 회수하는 기능은 아닙니다. Simeji에서는 대상 진단 SDK가 새로운 ANR 리포트를 생성하지 못하게 되며, 문자 입력·변환·테마 및 Android 자체의 비정상 종료 처리는 변경되지 않습니다.

백그라운드 GPU 및 네이티브 힙 정리는 대상 앱의 모든 창과 표시 중인 요소가 숨겨진 상태에서만 실행됩니다. 백그라운드 오디오 재생, 화면 속 화면(PiP), 알림 및 앱 상태는 그대로 유지됩니다. Samsung의 백그라운드 동결(프리저)이 프로세스를 일시 정지하기 전에 정리를 마칠 수 있도록 숨김 후 1.5초 뒤에 실행됩니다.

위 표의 LINE부터 YouTube (Morphe)까지의 13개 앱은 Android 표준 프레임워크 API를 사용하므로 앱 내부 코드 분석을 수행하지 않습니다. 지원하는 앱에서는 GPU 정리를 별도 스위치로 전환할 수 있습니다.

작업 차단을 활성화하면 앱 시작 시 WorkManager 작업을 포함해 조건에 맞는 예약된 작업도 함께 취소합니다. 스위치를 꺼도 이미 취소된 예약은 복원되지 않습니다. 업데이트나 동기화가 지연된다면 해당 옵션을 끄고 앱을 다시 시작하세요.

**v0.9.18 이하 버전에서 업데이트하는 경우** — Pairip / LSPatch로 인한 시작 시 크래시를 방지하기 위해 KWGT와 Raincord를 지원 대상에서 제외했습니다. Vector에서 App Battery Tools의 스코프에 둘 중 하나라도 남아 있다면 해당 앱의 선택을 해제하세요.

LANDrop은 해당 화면이 소유한 엔진이 종료된 것을 확인한 경우에만 리소스를 해제하며 백그라운드 전송이나 검색 중에는 해제하지 않습니다. Continuity Service 보정은 원래의 중지 요청이 끝까지 실행되도록 돕습니다.

배터리나 메모리 절감 비율을 일률적으로 보장하지 않습니다. 과거 검증 기록은 [0.5.0 구현 및 검증 기록(일본어)](testing-0.5.0.md)을 참고하세요.

## 좀비 프로세스 감지 및 작업 종료

**좀비** 탭에서는 중복 잔류한 Shizuku/root 보조 서비스, 상위 앱이 종료된 뒤에도 남아 있는 고아 보조 서비스, OS의 Defunct(좀비) 프로세스를 필요할 때 스캔하고 개별 또는 일괄 종료할 수 있습니다.

- 탭을 열거나 새로고침할 때만 온디맨드로 검사하며 백그라운드 폴링은 수행하지 않습니다.
- `system_server`, Shizuku, Sui, Vector 같은 핵심 시스템 데몬은 실수로 종료되지 않도록 항상 보호됩니다.
- 사용하려면 KernelSU 또는 호환 루트 관리자에서 루트 권한(`su`)을 허용해야 합니다.

## Digi Police 설정

**지역 알림 수신(エリア通知を受信する)**이 꺼져 있는데도 위치 측정 서비스가 실행되는 상태를 방지합니다. 지역 알림 서비스가 종료될 때 해당 서비스가 등록한 위치 정보 수신기도 함께 해제합니다. 설정이 켜져 있는 동안에는 요청 간격, 정확도, 지도 및 수신 차단 기능이 원래대로 동작합니다.

## 설정 방법

1. 안정 버전을 설치한 뒤 Vector에서 모듈과 사용할 대상 앱의 스코프를 활성화합니다.
2. App Battery Tools의 **상태** 탭에서 분석이 완료되었는지 확인합니다.
3. 대상 앱을 다시 시작합니다. OS 재부팅은 필요하지 않습니다.

**앱** 탭에는 전체 스위치와 앱별 스위치가 있습니다. Windows와 연결의 7개 항목, Simeji의 ANR 감시 중지 및 메모리 정리, Dynamic Island의 각 항목은 개별적으로 켜고 끌 수 있습니다. 변경 사항은 대상 앱을 다시 시작하면 적용됩니다. 모듈이 SystemUI에 로드되어 있으면 보안 폴더의 MicroG 및 DevCheck 설정이 즉시 적용됩니다.

### 크래시 보호 (CrashGuard)

대상 앱이 실행 직후 반복적으로 충돌하면 CrashGuard(`AppCrashGuard`)가 해당 프로세스에서 훅 등록을 자동으로 차단합니다. 훅이 차단된 앱 목록은 **상태** 탭에서 확인할 수 있습니다.

원인을 해결한 뒤 **상태** 탭에서 **CrashGuard & 분석 캐시 초기화**를 누르면 모든 대상 앱의 보호 상태와 모듈 내부의 훅 탐색 캐시가 삭제되고 탐색이 다시 시작됩니다. 각 대상 앱 내부의 호출자 캐시는 유지됩니다. 분석 완료를 확인한 뒤 차단되었던 앱을 다시 시작하세요.

모듈 버전, 대상 앱 버전 또는 OS 빌드가 변경되면 다음 실행 시 해당 보호 상태가 자동으로 초기화됩니다.

### 외관, 언어 및 라이선스

설정 화면에는 Material 3가 적용되어 있습니다. 지원 기기에서는 **정보** 탭의 **Material You** 스위치로 배경화면 색상에 맞춘 Dynamic Color(켜짐)와 기본 블루 테마(꺼짐)를 즉시 전환할 수 있습니다. 미지원 기기에서는 기본 블루 테마가 사용됩니다.

앱 UI는 한국어, 일본어, 영어, 중국어(간체), 중국어(번체), 러시아어, 포르투갈어(브라질), 인도네시아어, 튀르키예어, 스페인어의 **총 10개 언어**를 지원하며 Android 13 이상의 앱별 언어 설정(`locales_config.xml`)으로 변경할 수 있습니다.

**정보** 탭에서 **오픈소스 라이선스**를 열면 앱 자체와 사용 중인 오픈소스 라이브러리가 하나의 전체 화면 목록으로 표시됩니다. 이름, 라이선스, ID 또는 버전으로 검색할 수 있으며 각 항목을 열어 라이선스 본문을 복사할 수 있습니다.

## 백그라운드 동작

이 모듈 앱 자체에는 상주 서비스, 주기적 타이머, 알람 또는 예약된 작업이 없습니다. 훅은 대상 앱 내부에서 실행되며 초기 탐색 및 Binder 메타데이터 수집 스레드는 작업 완료 후 1초 뒤 유휴 상태가 되면 종료됩니다. 좀비 프로세스 검사 역시 필요할 때만 실행됩니다. Android가 프로세스를 캐시에 유지할 수는 있지만 주기적인 감시는 수행하지 않습니다.

각 대상 앱에 대한 DexKit 훅 탐색 결과는 일치 항목이 없는 경우를 포함해 이 모듈의 비공개 데이터에만 저장됩니다. 탐색은 최초 사용 시 실행되며 모듈·대상 앱·OS 업데이트, 탐색 규칙 변경 또는 수동 초기화 이후 다시 실행됩니다. 탐색이 중단되면 최초 시도를 포함해 최대 3회까지 시도합니다.

호출자 분석이 필요한 앱에서는 컴파일러 최적화로 인해 훅이 우회되는 것을 방지하기 위해 훅 대상 메서드를 호출하는 메서드를 대상 앱 내부에서 확인합니다. 결과는 대상 앱의 코드 캐시에 저장되며 재사용할 수 없을 때만 별도 스레드에서 스캔합니다. 일반 훅 콜백 중에는 DEX 파일을 스캔하지 않습니다.

## 호환성 및 제한 사항

APK 용량을 줄이기 위해 릴리스 빌드에는 R8 코드 축소 및 리소스 축소가 적용되며, 지원 ABI는 `arm64-v8a`만 포함하고 지원되는 10개 언어 리소스(`en`, `ja`, `ko`, `zh-CN`, `zh-TW`, `ru`, `pt-BR`, `id`, `tr`, `es`)만 패키징합니다.

Digi Police 경로는 버전 3.7.0을 기준으로 검증했습니다. Java 서비스와 위치 등록·해제 대상은 DexKit으로 타입, 의미 및 유일성을 검증합니다. 설정 부분은 Dart로 구현되어 있으므로 검증된 AOT 버전에서만 OFF 상태 판정을 활성화합니다. 설정 모델이 변경된 버전에서는 시작 억제를 건너뛰고 상태 화면에 그 이유를 표시하며, 오래된 설정값으로 필요한 알림을 차단하지 않습니다.

배터리 수명 개선 폭은 원래 불필요한 위치 측정이 얼마나 오래 실행되었는지에 따라 달라지며 일률적인 절감률은 보장하지 않습니다.

소스 코드는 [OneUI-Mods/app-battery-tools](https://github.com/OneUI-Mods/app-battery-tools)에 공개되어 있습니다.

개발자 정보: [개발(일본어)](development.md) · [배포(일본어)](releasing.md) · [조사 목록](investigation/README.en.md).

[Build environment / 빌드 환경](build-environment.md)

## 개발 후원하기

이 프로젝트가 도움이 되었다면 [GitHub Sponsors](https://github.com/sponsors/ryuya0124)를 통해 개발을 후원해 주세요.

[![개발 후원하기](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
