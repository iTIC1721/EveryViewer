# 기준값 (작업 전 스냅샷)

- 코드: `feature/html-fidelity` = 25932df + 측정 장치 연결(`-PhtmlBench`)뿐
- 환경: Pixel_6_API_35 에뮬레이터(Android 15), WebView 124.0.6367.219, 디버그 APK
- 측정: `bash bench/run.sh <stage>/iter -- runs/base-iter`, `python bench/score.py runs/base-iter`
- 릴리스 APK: 16,824,952 B
- 여는 시간·메모리·기존 계측 테스트 실패 목록: 승인 직후 측정해 여기에 더한다

## 요약 (반복용 98개)

```
files 97  word(macro) 0.1896  link 0/6800 = 0.0000  mae 0.0880  ssim 0.5033
REFERENCE FAILED (left out): web-bbc-article, web-daum-news (기준 브라우저 쪽 메모리 부족)
```

묶음별 단어 일치율 평균: 합성 0.367(32개) · Office 0.245(7) · 과학·기술 0.287(4) · 사업 0.090(6) · 출판 0.080(6) · 웹 0.063(23) · 문서 0.008(12) · 사용자 견본 0.095

## 파일별

```
name                                 word  anch    link    mae   ssim
biz-contract                        0.423   300   0/20  0.091 0.347
biz-financials                      0.007   300   0/6   0.100 0.259
biz-form                            0.000   300   0/0   0.080 0.373
biz-newsletter                      0.060   300   0/7   0.134 0.316
biz-report                          0.010   300   0/0   0.092 0.339
biz-timetable                       0.040   300   0/0   0.121 0.250
doc-bash-manual                     0.045    44   0/2320 0.146 0.422
doc-ecma262-intro                   0.017   300   0/0   0.113 0.263
doc-gutenberg-alice                 0.000   177   0/12  0.138 0.287
doc-invoice-tpl                     0.000    29   0/0   0.032 0.703
doc-javadoc-string                  0.000    70   0/169 0.068 0.542
doc-man-ls                          0.000   186   0/16  0.082 0.370
doc-pandoc-manual                   0.021   143   0/361 0.088 0.343
doc-pep8                            0.003   300   0/91  0.094 0.321
doc-revealjs                        0.000    83   0/0   0.331 0.413
doc-rfc9110                         0.012    86   0/2468 0.105 0.220
doc-rustdoc-vec                     0.000    44   0/420 0.087 0.386
doc-sqlite-select                   0.000   219   0/19  0.153 0.185
off-excel-sheet1                        -     0   0/0   0.032 0.781
off-excel-sheet2                        -     0   0/0   0.095 0.129
off-excel-sheet3                        -     0   0/0   0.002 0.978
off-word-arial-mixed                0.048    21   0/0   0.086 0.424
off-word-en-calibri                 0.048    21   0/0   0.109 0.319
off-word-gulim                      0.054    37   0/0   0.114 0.284
off-word-heights                    0.500    24   0/0   0.080 0.393
off-word-ko-short                   0.091    22   0/0   0.069 0.497
off-word-ko-wrap                    0.875     8   0/0   0.064 0.580
off-word-nanumsquare                0.100    30   0/0   0.112 0.272
pub-brochure-ar                     0.010   300   0/0   0.111 0.422
pub-cookbook                        0.130   300   0/0   0.088 0.420
pub-itinerary                       0.023   300   0/0   0.095 0.455
pub-museum                          0.227   300   0/0   0.088 0.379
pub-newspaper                       0.003   300   0/0   0.106 0.218
pub-novel                           0.087   300   0/2   0.105 0.206
sci-apiref                          0.132   266   0/15  0.059 0.511
sci-lecture-ko                      0.020   300   0/0   0.074 0.253
sci-manual                          0.857   265   0/17  0.081 0.542
sci-paper                           0.140   300   0/12  0.106 0.284
syn-bidi-ruby                       0.571    21   0/0   0.009 0.943
syn-code-quote                      0.585    41   0/0   0.065 0.752
syn-dark-scheme                     1.000    61   0/0   0.036 0.827
syn-details                         0.326    89   0/0   0.073 0.599
syn-flex-column-center              0.000    48   0/0   0.052 0.660
syn-flex-ratios                     0.082    49   0/0   0.054 0.595
syn-flex-wrap-cards                 0.094    64   0/0   0.068 0.501
syn-float-columns                   0.196    97   0/0   0.086 0.484
syn-float-image                     0.000    92   0/0   0.094 0.514
syn-forms                           0.034    29   0/0   0.030 0.751
syn-grid-areas                      0.086    70   0/0   0.064 0.655
syn-grid-fr                         0.030    67   0/0   0.066 0.604
syn-iframe-srcdoc                   1.000    36   0/0   0.023 0.878
syn-in-page-links                   0.523   216   0/6   0.145 0.283
syn-inline-block                    0.000    49   0/0   0.080 0.592
syn-inline-svg                      0.963    27   0/0   0.009 0.968
syn-js-generated                    0.000    49   0/0   0.036 0.785
syn-korean                          0.098    82   0/0   0.072 0.577
syn-legacy-tables                   0.212    52   0/0   0.035 0.824
syn-lists-nested                    1.000    59   0/0   0.046 0.761
syn-media-query                     1.000    29   0/0   0.009 0.945
syn-multicol                        0.394    99   0/0   0.088 0.559
syn-overflow-scroll                 0.404    94   0/0   0.063 0.644
syn-position-abs                    0.000    45   0/0   0.055 0.581
syn-selectors                       0.180    50   0/0   0.063 0.672
syn-spacing                         0.551    78   0/0   0.053 0.711
syn-sticky                          0.856   153   0/0   0.131 0.371
syn-table-span                      0.133    15   0/0   0.013 0.894
syn-transforms                      0.208    53   0/0   0.034 0.812
syn-units                           0.867    30   0/0   0.034 0.816
syn-vertical-align                  0.000    17   0/0   0.021 0.859
syn-white-space                     0.341    41   0/0   0.037 0.777
user-report                         0.095    95   0/1   0.090 0.487
web-apple-iphone                        -     0   0/0   0.070 0.270
web-bs-album                        0.000    37   0/0   0.292 0.450
web-bs-blog                         0.000   123   0/0   0.122 0.410
web-bs-checkout                     0.000    57   0/0   0.063 0.644
web-bs-dashboard                    0.000    24   0/0   0.162 0.318
web-bs-pricing                      0.109    46   0/0   0.079 0.583
web-caniuse                         0.216   116   0/0   0.045 0.708
web-coverage-file                   0.003   300   0/539 0.085 0.330
web-coverage-sample                 0.000    20   0/0   0.030 0.705
web-gov-uk                          0.000   148   0/1   0.127 0.419
web-gwern                           0.000   300   0/58  0.099 0.226
web-htmlemail                       0.257    35   0/0   0.063 0.798
web-kotlin-docs                         -     0   0/0   0.000 1.000
web-mdn-flexbox                     0.000   297   0/30  0.080 0.396
web-mdn-grid                        0.000   229   0/41  0.094 0.419
web-namu                            0.000    14   0/0   0.085 0.408
web-paulgraham                      0.000   300   0/0   0.060 0.398
web-python-docs                     0.000   274   0/7   0.083 0.291
web-spacejam                        0.000    18   0/0   0.495 0.037
web-tailwind-home                       -     0   0/0   0.075 0.194
web-whatwg-spec                     0.543   300   0/6   0.119 0.271
web-wiki-en-html                    0.000   150   0/3   0.075 0.380
web-wiki-m-css                      0.313   300   0/153 0.129 0.282
web-zen-001                         0.000   241   0/0   0.033 0.698
web-zen-214                         0.000   244   0/0   0.147 0.385
web-zen-221                         0.000   241   0/0   0.267 0.431

REFERENCE FAILED (left out): web-bbc-article: java.lang.OutOfMemoryError: Failed to allocate a 27695592 byte allocation with 25165824 free bytes a
REFERENCE FAILED (left out): web-daum-news: java.lang.OutOfMemoryError: Failed to allocate a 67028736 byte allocation with 25165824 free bytes a
files 97  word(macro) 0.1896  link 0/6800 = 0.0000  mae 0.0880  ssim 0.5033
```

## 기존 계측 테스트 (Android 15 에뮬레이터, 기준 코드)

173개 중 실패 0, 건너뜀 1(`RenderDump.renderAll`, 입력이 있을 때만 도는 덤프용). 기준 실패 목록: 없음.
