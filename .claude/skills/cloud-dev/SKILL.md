---
name: cloud-dev
description: EveryViewer를 Claude 클라우드 세션(Linux VM, PC 없이)에서 빌드하고 테스트하는 방법. 환경 설정, JVM 테스트와 VM 안 에뮬레이터 쓰는 법, 클라우드에서 못 하는 일. `CLAUDE_CODE_REMOTE`가 `true`이거나 Linux에서 이 저장소를 작업할 때, 또는 JVM 테스트(testDebugUnitTest)를 고칠 때 읽는다.
---

# 클라우드 세션에서 개발하기

GitHub Actions와 유료·사용량 제한이 있는 외부 서비스(Firebase Test Lab 등)는 쓰지 않는다. 테스트는 모두 VM 안에서 돌린다.

## 1. 환경 (한 번만)

claude.ai/code에 `EveryViewer` 환경이 있다. 세션을 시작할 때 이 환경을 고른다(다른 환경은 `dl.google.com`이 막혀 있을 수 있다). 들어 있는 것:

- 허용 도메인: `dl.google.com` (패키지 관리자 기본 목록은 켜 둔다)
- 환경 변수: `ANDROID_HOME=/opt/android-sdk`
- 설정 스크립트: [tools/cloud/setup.sh](../../../tools/cloud/setup.sh)의 내용 전체. 고치면 환경에도 다시 붙여 넣는다.
- 커밋 작성자: 사용자(기존 커밋과 같은 이름·이메일). 커밋 전에 `git var GIT_AUTHOR_IDENT`가 Claude로 나오면 `git config user.name`·`user.email`을 기존 커밋(`git log -1 --format="%an %ae" origin/main`)과 같게 맞춘다.

`/opt/android-sdk`가 없으면 설정이 안 된 환경이다. `bash tools/cloud/setup.sh`를 직접 돌리고(1분쯤) 사용자에게 알린다.
Maven Central은 있는 파일도 404·429로 거절할 때가 있어, 설정 스크립트가 Google의 미러로 돌린다.

## 2. 테스트

| 언제 | 무엇 | 명령 |
|---|---|---|
| 코드를 고칠 때마다 | JVM 테스트 (Robolectric, Android 15로) | `./gradlew testDebugUnitTest` |
| 머지 전 | JVM 테스트를 Android 11로도 | `./gradlew testDebugUnitTest -PjvmSdk=30` |
| 머지 전 | JVM에서 못 도는 테스트 | 아래 에뮬레이터 |

```bash
tools/cloud/emulator.sh start 30    # 또는 35. 백그라운드로 돌린다
tools/cloud/device-tests.sh         # NeedsDevice·NeedsInk 표시가 있는 테스트만. 백그라운드로 돌린다
tools/cloud/emulator.sh stop
```

- KVM이 없어 에뮬레이터는 CPU 한 코어로 흉내 낸다. 켜는 데 Android 11은 13분, 15는 10분, 기기 테스트 61개에 30분쯤 걸린다. 빌드나 JVM 테스트와 겹치면 더 느려져 시간 제한에 걸린다. redroid는 커널에 binder가 없어 쓸 수 없다.
- 기다리는 시간은 `patience` 인자로 늘린다(`device-tests.sh`가 10배로 준다). 기기 테스트에서 시간을 재거나 기다릴 때는 `patience(ms)`를 쓴다. HTML 페이지의 시간 제한도 `WebDocument.patience`로 같이 늘린다(앱에서는 늘 1).
- Android 15 이미지는 그대로 켜면 쓸 수 없어 `emulator.sh`가 두 가지를 고친다. 시스템 시간 제한을 20배로 늘리고(앱이 뜨는 중에 강제로 끝난다), WebView를 1바이트 고친 사본으로 덮는다(가속 없는 에뮬레이터가 `phaddd` 명령을 틀리게 계산해 WebView가 시작할 때마다 끝난다). 스크립트가 `WebView has changed`로 멈추면 이미지의 WebView가 바뀐 것이니 고칠 자리를 다시 찾는다.
- 스크립트 없이 켠 에뮬레이터나 다른 이미지에서 HTML 테스트가 `Page process ended`로 모두 실패하면 앱보다 이 문제를 먼저 의심한다(`logcat`에 `signal 5`).
- 에뮬레이터 이미지는 화면 그리기가 꺼진 채 나온다(`debug.hwui.drawing_enabled=0`). 그러면 필기 획이 끝나지 않아 필기 테스트가 모두 실패한다. `emulator.sh`가 켠다.
- 끝나지 않는 테스트는 10분 뒤 실패로 끝난다(`device-tests.sh`).
- 화면 확인은 `emulator-test` 스킬의 2~3장과 같다. 핀치, 펜 지연, S펜은 실기기로 확인한다.

## 3. JVM 테스트

- 소스는 계측 테스트와 같다(`app/src/androidTest`). 새 테스트도 거기에 쓰면 양쪽에서 돈다.
- 기기에만 있는 것(WebView, 격리 프로세스, 터치·펜 입력, PDF 렌더링, 다른 앱의 파일)이 필요하면 `@Category(NeedsDevice::class)`를 단다.
- 필기 획을 만들면 `@Category(NeedsInk::class)`를 단다. Jetpack Ink의 네이티브 라이브러리는 Android와 Linux용만 있어 Windows의 JVM 테스트에서는 빠진다.
- 앱은 `TestTabPdfApp`으로 뜬다: 격리 프로세스 대신 앱 안에서 그림을 읽는다(Android 8.0처럼).
- `SystemClock`은 저절로 흐르지 않는다. 걸린 시간과 기다리는 반복문의 끝은 `millis()`(`Patience.kt`)로 잰다. `SystemClock`으로 재면 시간 검사가 항상 통과한다.
- `android.graphics.pdf.PdfDocument`(PDF 만들기)는 Robolectric에서 돌지 않는다. 쓰는 테스트는 `NeedsDevice`다.
- Android 11 JVM 테스트의 `BundleTest`는 Windows에서만 실패한다(파일 경로 차이).
- 끊긴 실행 뒤 `EOFException`이 나면 `app/build/test-results/testDebugUnitTest`를 지운다.

## 4. 클라우드에서 하지 않는 일

- **릴리스**: 서명 키를 클라우드에 두지 않는다. 태그 푸시도 거절된다. 서명, 태그, `gh release create`는 PC에서 한다.
- **원본 프로그램과 비교할 자료 만들기**: Word·PowerPoint·한글과 Windows 글꼴이 있어야 한다. 만들어 둔 자료와 비교하는 테스트(`WordFitTest`, `LineFitTest`)는 클라우드에서도 돈다.

VM은 쉬면 멈추고 회수될 수 있다. 푸시하지 않은 커밋은 사라지므로 작업 브랜치를 자주 올린다(`git-workflow`).
