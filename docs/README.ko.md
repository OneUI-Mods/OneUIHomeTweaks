# One UI Home Tweaks

[日本語](../README.md) · [English](../README.en.md) · 한국어 · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Samsung One UI Home을 커스터마이즈하는 Vector / LSPosed 모듈입니다. 홈과 앱스(드로어)의 글자색, 최근 실행 앱, 라이브 배경화면 연동을 조정하고 볼륨 패널 색상과 빠른 설정창 크기도 변경할 수 있습니다.

최신 서명된 릴리스 APK는 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 또는 [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest)에서 받을 수 있습니다.

설치에는 Android 15(API 35) 이상을 탑재한 64비트(`arm64-v8a`) Samsung Galaxy 기기가 필요합니다. Android 15·16 지원 기기에서는 홈 잠금 해제 애니메이션, 라이브 배경화면 페이지 알림, 시계 왼쪽 날짜 표시(Android 16은 해제 시 배경화면 애니메이션 포함)를 사용할 수 있으며, 나머지 기능은 Android 17 이상이 대상입니다.

홈의 각 앱 이름과 하단 파인더는 글자 바로 뒤 배경의 밝기를 분석해 읽기 쉬운 검정/흰색을 개별 선택할 수 있습니다. 같은 페이지라도 밝은 영역과 어두운 영역에 서로 다른 글자색이 적용됩니다. 상태 표시줄 색상은 변경하지 않습니다.

0.21.52 이후 글래스 효과 설정은 전용 앱 [Galaxy Glass Tools](https://github.com/OneUI-Mods/GalaxyGlassTools)로 분리되었습니다. Android 17 이상에서는 **터치 시 120 Hz 우선**, 앱 실행·종료·제스처 복귀·최근 앱 라이브 카드 애니메이션 경량화, 유휴 캐시/메모리 해제 및 저메모리 시 홈·최근 앱 유지도 지원합니다(초기 개선 내용은 [0.21.235 릴리스 노트](releases/0.21.235.md) 참조).

## 설정 구성

Material 3 기반으로 재설계된 설정 화면은 모든 기능을 4개 탭으로 정리했습니다.

| 탭 | 주요 설정 |
|---|---|
| 홈 | **라벨 색상 및 배경화면** 미리보기, **애니메이션 및 동작**(폴더 복귀, 홈 복귀 블러 해제, 잠금 해제), **최근 실행 앱**(실시간 표시·포커스 알림), **DIY Home**(정렬 저장·진단), **메모리 및 캐시**(최근 앱 스크린샷 보관 수 2~20장, 기본 5장) |
| 표시 | **빠른 설정창 레이아웃** 및 Galaxy Glass Tools 열기, **System UI**(볼륨 패널 색상, 날짜 위치, 조작 시 120 Hz), **배경화면 및 스타일** 라이브 미리보기 |
| 상태 | 대상 프로세스별 적용 상태와 root 권한 확인 |
| 설정 | 앱 테마·**Material You**·언어 변경, 대상 재시작·업데이트, 크래시 보호 초기화, 라이선스 및 도움말 |

## 지원 언어

앱 UI는 다음 **10개 언어**를 지원합니다.

- English (`en`), 日本語 (`ja`), 한국어 (`ko`), 简体中文 (`zh-CN`), 繁體中文 (`zh-TW`), Русский (`ru`), Português (Brasil) (`pt-BR`), Bahasa Indonesia (`id`), Türkçe (`tr`), Español (`es`)

기본값은 기기 언어를 따르며, 앱 내 **설정 → 언어** 선택기 또는 Android 13 이상 **설정 → 애플리케이션 → One UI Home Tweaks → 언어**에서 단독 변경할 수 있습니다.

## 주요 기능

| 기능 | 설정 및 동작 |
|---|---|
| 홈 앱 이름·파인더 | 위치별 자동 / 배경화면 전체 색상 자동 / 검정 / 흰색 / One UI 기본 |
| 앱스(드로어) 앱 이름 | 순정 자동 유지 또는 검정 / 흰색 지정 |
| 인접 아이콘 사라짐 방지 | Home Up 복귀 애니메이션 중 떨어져 배치된 아이콘이 잘못 숨겨지는 현상 보정(기본 ON) |
| 복귀 시 블러 제거 | 아이콘·위젯 블러만 끄고 배경화면 블러는 유지(기본 OFF) |
| 최근 앱에서 마지막 앱 실시간 유지 | Android 17 제스처 최근 앱에서 마지막 앱을 라이브 표시(실험적, 기본 OFF) |
| 최근 앱 포커스 알림 | 기본 / 상실 알림 / 알림 안 함 선택(실험적, 억제 시 MultiStar 포커스 유지 필요, 게임별 스코프 불필요) |
| 서클 투 서치 숨기기 | 검색 전용 작업만 최근 앱에서 숨김(기본 ON) |
| 홈 바 숨기기 | 제스처 탐색 시에만 최근 앱 바 숨김(3버튼·OS 상시 숨김 설정 존중) |
| DIY Home 아이콘 정렬 | DIY Home 유지 상태에서 앱·폴더만 일반 홈 그리드로 정렬·저장·위젯 겹침 방지·회전 배치 보호 및 진단 로그 |
| 폴더 복귀 / 라이브 배경화면 연동 | 폴더에서 실행한 앱 종료 시 폴더 복귀 선택, 페이지 위치 알림, 배경화면 및 스타일 미리보기, MultiplePictureWallpaper 세로 고정 |
| 빠른 설정창 / 볼륨 패널 / 날짜 | Android 16 스타일 공통 배경 및 바·버튼 크기 25~200% 조정, 볼륨 패널 테마(Sound Assistant 포함), 시계 왼쪽 날짜 표시 |

## 필요 환경 및 설치

- Android 15(`minSdk 35`) 이상 `arm64-v8a` Samsung Galaxy(`targetSdk 37`, 전체 기능은 Android 17 / One UI 9 이상).
- modern libxposed API 102 지원 환경(Vector 등). legacy API 82는 미지원.
- 프로세스 재로드 및 크래시 보호 초기화에는 기존 root 환경이 필요합니다. One UI Live Colors에서 이전 시 [마이그레이션 안내(일본어)](package-migration.md)를 참고하세요.

1. [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 또는 [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest)에서 서명된 릴리스 APK를 설치합니다.
2. Vector에서 모듈을 활성화하고 필요한 대상만 선택합니다.
   - **One UI Home** (`com.sec.android.app.launcher`): 잠금 해제, 복귀 블러, 120 Hz(홈), 라벨 색상, 페이지 알림, DIY Home, 최근 앱 실시간 표시·홈 바 숨김
   - **System UI** (`com.android.systemui`): 빠른 설정창, 볼륨 패널, 날짜 위치, 120 Hz(알림창)
   - **배경화면 및 스타일** (`com.samsung.android.app.dressroom`): 라이브 배경화면 미리보기
   - **MultiplePictureWallpaper** (`jp.kamesan.android.multiple_picture_wallpaper_2`): 세로 고정·회전 보정(선택)
   - **Android 시스템** (`system`): 최근 앱 포커스 알림, 홈·최근 앱 메모리 유지, 스크린샷 보관 수(상세는 [설계·제약(일본어)](recents-focus.md))
3. 앱의 **설정 → 대상 재시작·업데이트**로 적용 대상을 다시 로드하고 **상태** 탭에서 응답을 확인합니다.

릴리스 APK는 `arm64-v8a` 전용, R8 코드·리소스 축소, 기능별 DexKit 프로파일 분할, `localeFilters`(10개 언어 한정)로 용량과 메모리 사용을 최소화합니다. 개발자 애니메이션 배율, 앱별 오디오 재생, 순정 앱 목록 고속화는 [Galaxy Settings Tools](https://github.com/OneUI-Mods/GalaxySettingsTools)에서 담당합니다.

## 문제 해결 및 라이선스

반복 시작 충돌 시 `CrashGuard` 및 `SystemServerCrashGuard`가 해당 대상의 훅을 자동 중지합니다(백그라운드 ANR 제외). 버전 변경 시 자동 초기화되며 **설정 → 크래시 보호 → 크래시 보호 초기화**로 수동 해제할 수 있습니다. 문의·버그 제보는 [Issues](https://github.com/OneUI-Mods/OneUIHomeTweaks/issues)에 기기명, Android/One UI 버전, 재현 절차를 함께 올려주세요.

원본 코드는 [MIT License](../LICENSE)이며 의존성 라이선스는 [서드파티 고지](../THIRD_PARTY_NOTICES.md) 및 앱 내 **설정 → 라이선스**에서 확인할 수 있습니다.

## 개발 후원하기

이 프로젝트가 도움이 되었다면 [GitHub Sponsors](https://github.com/sponsors/ryuya0124)를 통해 개발을 후원해 주세요.

[![개발 후원하기](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
