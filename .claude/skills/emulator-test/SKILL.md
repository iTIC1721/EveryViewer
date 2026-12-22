---
name: emulator-test
description: EveryViewer를 에뮬레이터에서 확인하는 방법(에뮬레이터 실행, 디버그 훅으로 파일 열기, adb로 조작, 계측 테스트, 원본 프로그램과 조판 비교). 에뮬레이터를 띄우거나 계측 테스트를 돌리거나 앱 화면을 직접 확인하기 전에 읽는다.
---

# 에뮬레이터 테스트

## 1. 에뮬레이터

- 에뮬레이터는 두 개다: C 드라이브 SDK의 `Pixel_4_XL_API_30`(Android 11)과, C 드라이브 용량 때문에 D 드라이브에 둔 `Pixel_6_API_35`(Android 15; SDK `D:\Android\sdk`, AVD `D:\Android\avd`, `platform-tools`는 C SDK로 연결). Android 15 실행:
  `$env:ANDROID_AVD_HOME='D:\Android\avd'; $env:ANDROID_SDK_ROOT='D:\Android\sdk'; $env:ANDROID_HOME='D:\Android\sdk'; & D:\Android\sdk\emulator\emulator.exe -avd Pixel_6_API_35`
  (`ANDROID_HOME`도 지정해야 한다: 시스템에 C 드라이브 SDK로 잡혀 있으면 그쪽에서 시스템 이미지를 찾다 실패한다)
- 테스트용으로 띄울 때는 `-read-only -no-snapshot-save -no-window`를 붙인다. 탭·설정이 남지 않아 다음 확인에 영향을 주지 않는다. 끝나면 띄운 것만 `adb -s emulator-<포트> emu kill`로 끈다.

## 2. 파일을 넣어 열기

에뮬레이터의 시스템 파일 선택기는 adb 입력으로 파일을 고를 수 없으므로, 디버그 빌드 전용 훅으로 PDF를 연다.

```bash
# 1. 테스트 파일을 앱 내부 저장소로 복사 (Git Bash; 파일마다, 형식은 무엇이든)
#    새로 설치한 직후에는 files/ 폴더가 없으므로 먼저 만든다
adb shell run-as io.github.itic1721.everyviewer mkdir -p files
adb exec-in run-as io.github.itic1721.everyviewer sh -c "cat > files/Sample.pdf" < Sample.pdf
# 2. files/의 파일을 모두 탭으로 열며 실행 (--ez debug_ask_to_bundle true 를 더하면 "따로/묶어서"를 묻는다)
adb shell am start -n io.github.itic1721.everyviewer/com.tabpdf.MainActivity --ez debug_open_test_files true
```

## 3. adb로 조작

- 제스처는 `adb shell input swipe/tap`으로 확인한다. 핀치는 adb로 재현할 수 없으므로 실기기에서 확인.
- 버튼·메뉴는 좌표 대신 `uiautomator dump`로 텍스트나 content-desc의 bounds를 찾아 누른다 (화면 캡처는 축소본이라 좌표 환산이 틀리기 쉽다). 아이콘 버튼에는 화면 낭독기용 설명을 꼭 단다 — 테스트에서도 그것으로 찾는다.
- adb `input` 명령은 하나에 수백 ms가 걸려 실제 손가락보다 훨씬 느리다. 끌기처럼 시간에 민감한 제스처는 한 번의 `adb shell "..."` 안에 이어서 보낸다.
- 닫기 후 실행 취소 스낵바는 약 10초. 스크립트로 확인할 때는 닫기와 실행 취소를 한 번에 보낸다.
- 세션 복원 확인: `adb shell am force-stop io.github.itic1721.everyviewer` 후 훅 없이 `am start`로 다시 실행한다. 이전 세션은 DB에 남으므로, 처음부터 확인하려면 앱을 삭제 후 재설치.
- adb로 `/sdcard`에 push한 파일은 앱이 읽을 수 없다 (소유자가 shell).
- Git Bash에서 adb 경로 인자(`/sdcard/...`)가 Windows 경로로 바뀌지 않게 `MSYS_NO_PATHCONV=1`을 설정한다.
- 테스트 파일은 경로가 짧은 곳(예: `%TEMP%\evtest`)에서 만든다. 세션 임시 폴더는 경로가 길어 Windows 프로그램(python 등)이 실행되지 않는다.
- 다른 앱에서 열기·공유 확인: 테스트 APK를 설치(`installDebugAndroidTest`)하면 그 안의 `TestPdfProvider`가 보내는 앱 역할을 한다.
  `adb shell am start -a android.intent.action.SEND -t application/pdf --eu android.intent.extra.STREAM content://com.tabpdf.test.pdfs/shared.pdf -n io.github.itic1721.everyviewer/com.tabpdf.MainActivity`
- 파일 없이 글만 공유하는 경우: `adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "'공유할 글'" -n io.github.itic1721.everyviewer/com.tabpdf.MainActivity`

## 4. 계측 테스트

- 앱을 지우지 않으려면 `installDebug installDebugAndroidTest`로 설치한 뒤 `am instrument`로 돌린다. 클래스를 골라 돌리려면 `-e class com.tabpdf.ink.InkInputTest`.
- 두 에뮬레이터에서 동시에 돌려도 된다. 빌드나 린트와는 겹치지 않는다: 느려져서 시간에 민감한 테스트가 실패할 수 있다.
- 필기: `adb shell input stylus ...`는 펜(TOOL_TYPE_STYLUS)으로 인식되지 않는다. 펜·측면 버튼·여러 손가락 규칙은 계측 테스트 `InkInputTest`(UiAutomation으로 이벤트 주입)로 확인한다. 이 테스트는 에뮬레이터의 탭·필기·files/·설정을 지운다. 화면이 꺼진 에뮬레이터(막 부팅했거나 잠든 것)에서는 획이 하나도 들어가지 않아 모두 실패하므로 먼저 `adb shell input keyevent KEYCODE_WAKEUP; adb shell svc power stayon true`. 펜 지연·손바닥 무시·S펜 버튼은 실기기로 확인.
- 텍스트 검색·선택·PDF 링크: PDF에서는 Android 12+(SDK 확장 13)·15+에서만 동작하므로 Android 11 에뮬레이터에서는 결과가 없다. PDF는 Android 15 에뮬레이터로, 다른 형식은 계측 테스트 `SearchTest`·`PptxTest`로 확인한다. PDF 링크는 `PdfLinkTest`(테스트 assets의 `links.pdf`), 암호 PDF는 `PdfPasswordTest`(`locked.pdf`, 암호 1234; Android 11에서는 열 수 없음을 확인). 내보내기는 `ExportTest`(회전·CropBox·객체 스트림·암호화 PDF, 텍스트, 이미지; 획이 화면 자리에 나오는지 픽셀로 확인). 실제 PDF 여러 개로 확인할 때는 결과를 PC의 PyMuPDF로 열어 복구 없이 열리는지, 글자·목차가 원본과 같은지 본다. adb `input text`로는 한글을 입력할 수 없다.
- `-PhtmlBench`를 붙여 빌드하면 HTML 조판을 비교하는 견본과 테스트(`.delusional/html-fidelity`, 이 PC에만 있음)가 테스트 APK에 들어간다. 평소 빌드에는 붙이지 않는다.

## 5. 원본 프로그램과 조판 비교

- docx 쪽 맞춤: 계측 테스트 `WordFitTest`가 `androidTest/assets/word-fit/`의 문서(Word로 만든 표)를 Word의 PDF 위치(`word.txt`)와 비교한다. 문서를 새로 만들려면 `powershell -File tools/word-fit.ps1` 후 `python tools/word-fit.py <출력 폴더>` (작성자 이름을 지워 자산으로 복사). 글꼴 치수를 바꾸면 `python tools/office-font-metrics.py`로 다시 만든다(이 PC에 설치된 글꼴 기준).
- 줄 맞춤: 계측 테스트 `LineFitTest`가 `androidTest/assets/line-fit/`의 docx·pptx·html을 Word·PowerPoint·Edge의 줄 시작 위치(`lines.txt`)와 비교한다. 다시 만들려면 `powershell -File tools/line-fit.ps1 <폴더>` 후 `python tools/line-fit.py <폴더>`. HTML 비교는 WebView 92 이상에서만 돈다(Android 11 에뮬레이터는 건너뜀).
- hwp: 한글로 같은 문서를 hwpx로도 저장해 두 파일을 RenderDump로 뽑으면 쪽마다 같아야 한다 (같은 모델로 옮기므로).
- docx·hwpx 조판 비교: 원본을 Word·한글로 PDF로 만든 뒤(이 PC의 Office·한글 COM 자동화), 같은 파일을 `files/render-in/`에 복사하고 `adb shell am instrument -w -e class com.tabpdf.doc.RenderDump io.github.itic1721.everyviewer.test/androidx.test.runner.AndroidJUnitRunner`(앱이 지워지지 않게 단독 실행)로 `files/render-out/`에 쪽 PNG를 뽑아 나란히 본다. 한글의 PDF 내보내기는 전체가 약 16pt 어긋나므로 위치는 hwpx 안의 `Preview/PrvImage.png`로 확인한다. pptx는 PowerPoint COM의 `Slide.Export(경로, "PNG", 폭, 높이)`로 슬라이드마다 그림을 뽑아 비교한다. 사용자 견본 파일은 저장소에 넣지 않는다.
