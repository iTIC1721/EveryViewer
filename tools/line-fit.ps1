<#
Makes the documents of LineFitTest with Word and PowerPoint, each with the program's own PDF:
    powershell -File tools/line-fit.ps1 <folder>
then turn them into the test's assets with tools/line-fit.py.
#>
param([string]$Out)
$ErrorActionPreference='Stop'
New-Item -ItemType Directory -Force $Out | Out-Null
$Out=(Resolve-Path $Out).Path
$ko='이 보고서는 2026년 하반기 사업 추진 현황을 정리한 것으로, 각 부서가 제출한 자료를 바탕으로 작성하였다. 주요 지표는 전년 대비 12.4% 상승하였으며, 특히 신규 고객(B2B) 부문의 성장이 두드러졌다. 다만 일부 항목은 집계 기준이 달라 직접 비교하기 어려우므로 주의가 필요하다.'
$ko2='회의에서는 예산 집행률과 향후 일정에 대해 논의하였고, 담당자별 후속 조치를 "11월 30일"까지 마무리하기로 하였다. 세부 내용은 첨부한 표를 참고하기 바란다.'
$en='The committee reviewed the quarterly results and agreed that the long-term plan should be revised before the end of the year, taking into account the higher-than-expected costs of materials and the well-known delays in delivery. A follow-up meeting is scheduled for December 14, 2026.'
$mix='Android 앱에서 docx 파일을 열면 Word와 같은 위치에서 줄이 바뀌어야 한다. 이때 line breaking 규칙과 font metrics가 서로 다르면 paragraph 하나마다 한 줄씩 어긋날 수 있다(예: justify, tab, numbering).'
$pool=@($ko,$en,$mix,$ko2)
$slideText=@('2026년 하반기 사업 추진 현황 및 주요 성과 지표를 정리한 자료입니다','신규 고객(B2B) 부문은 전년 대비 12.4% 성장하였으며 집계 기준 변경에 주의가 필요합니다','The committee reviewed the quarterly results and agreed to revise the long-term plan','Android 앱에서 pptx 파일을 열 때 line breaking 규칙이 다르면 한 줄씩 어긋날 수 있습니다')

$w=New-Object -ComObject Word.Application
$w.DisplayAlerts=0
function Doc($name,[scriptblock]$body){ $d=$w.Documents.Add(); & $body $d; $d.Repaginate(); $d.SaveAs2("$Out\$name.docx",16); $d.ExportAsFixedFormat("$Out\$name.pdf",17); "$name $($d.ComputeStatistics(2)) pages"; $d.Close(0) }
function Paras($d,$n,[scriptblock]$fmt){ $txt=@(); for($i=0;$i -lt $n;$i++){ $txt+=$pool[$i%4] }; $d.Content.Text=($txt -join "`r"); if($fmt){ & $fmt $d } }
function Font($d,$l,$e,$s){ $f=$d.Content.Font; $f.NameAscii=$l; $f.NameOther=$l; $f.NameFarEast=$e; $f.Size=[single]$s }
try{
 # Space before a heading merges with the space after the text above it.
 Doc 'heading' { param($d) Paras $d 12 { param($d) for($i=1;$i -le 12;$i+=4){ $d.Paragraphs.Item($i).Range.Text="1.$i 사업 추진 개요와 기대 효과 (Overview)`r"; $d.Paragraphs.Item($i).Style=-2 } } }
 # ...unless the document asks for both (a compatibility option).
 Doc 'space-sum' { param($d) $d.Compatibility(35)=$true; Paras $d 4 { param($d) $d.Content.ParagraphFormat.SpaceBefore=14; $d.Content.ParagraphFormat.SpaceAfter=8 } }
 # Text after a number starts at the indent, or at the next tab stop; 35 lines on the first page, not 36.
 Doc 'list-number' { param($d) Paras $d 12 { param($d) $d.Content.ListFormat.ApplyNumberDefault() } }
 Doc 'list-flat' { param($d) Paras $d 2 { param($d) $d.Content.ListFormat.ApplyNumberDefault(); $d.Content.ParagraphFormat.LeftIndent=0; $d.Content.ParagraphFormat.FirstLineIndent=0 } }
 Doc 'tabs' { param($d) $t=@(); for($i=0;$i -lt 8;$i++){ $t+="항목 $i`t"+$pool[$i%4]; $t+="이름:`t홍길동`t연락처:`t010-1234-5678" }; $d.Content.Text=($t -join "`r") }
 Doc 'contents' { param($d) $d.Content.Text="1. 사업 개요`t3`r1.1 추진 배경과 필요성`t12`r2. 세부 추진 계획 및 일정`t105`r이름`t가운데`t끝"; foreach($p in $d.Paragraphs){ [void]$p.TabStops.Add(451.3,2) }; [void]$d.Paragraphs.Item(4).TabStops.Add(225,1) }
 # The page's line grid, also with a line spacing and turned off for the paragraphs.
 Doc 'grid' { param($d) $d.PageSetup.LayoutMode=2; $d.PageSetup.LinesPage=36; Paras $d 8 }
 Doc 'grid-15' { param($d) $d.PageSetup.LayoutMode=2; Paras $d 8 { param($d) $d.Content.Font.Size=[single]10; $d.Content.ParagraphFormat.SpaceAfter=0; $d.Content.ParagraphFormat.LineSpacingRule=1 } }
 Doc 'grid-off' { param($d) $d.PageSetup.LayoutMode=2; Paras $d 8 { param($d) $d.Content.Font.Size=[single]10; $d.Content.ParagraphFormat.SpaceAfter=0; $d.Content.ParagraphFormat.DisableLineHeightGrid=$true } }
 # Widths: a font of a size that isn't whole dots, letter spacing, hyphens at the line's end.
 Doc 'hcr-batang' { param($d) Paras $d 4 { param($d) Font $d '함초롬바탕' '함초롬바탕' 10.5 } }
 Doc 'spaced' { param($d) Paras $d 4 { param($d) $d.Content.Font.Spacing=[single]1; $d.Content.ParagraphFormat.Alignment=0 } }
 Doc 'indent' { param($d) Paras $d 4 { param($d) $d.Content.ParagraphFormat.FirstLineIndent=10; $d.Content.ParagraphFormat.LeftIndent=20; $d.Content.ParagraphFormat.RightIndent=15 } }
 # As document libraries write them, without what a Korean Word sets.
 python (Join-Path $PSScriptRoot 'line-fit-library.py') $Out
 foreach($name in 'library','library-anywhere','library-pages','library-pages-grid'){ $d=$w.Documents.Open("$Out\$name.docx",$false,$true); $d.ExportAsFixedFormat("$Out\$name.pdf",17); "$name $($d.ComputeStatistics(2)) pages"; $d.Close(0) }
} finally { $w.Quit() }

$a=New-Object -ComObject PowerPoint.Application
try{
 $p=$a.Presentations.Add(0)
 foreach($f in @(@('맑은 고딕','맑은 고딕'),@('Calibri','맑은 고딕'),@('Arial','굴림'),@('Times New Roman','바탕'))){ foreach($bullet in 0,1){
  $s=$p.Slides.Add($p.Slides.Count+1,12)
  $b=$s.Shapes.AddTextbox(1,40,40,430,300); $b.TextFrame.WordWrap=-1; $b.TextFrame.AutoSize=0; $b.Width=430; $b.Height=450
  $r=$b.TextFrame.TextRange; $r.Text=($slideText -join "`r"); $r.Font.Size=18; $r.Font.Name=$f[0]; $r.Font.NameAscii=$f[0]; $r.Font.NameOther=$f[0]; $r.Font.NameFarEast=$f[1]
  if($bullet){ $r.ParagraphFormat.Bullet.Visible=-1; $b.TextFrame2.TextRange.ParagraphFormat.LeftIndent=18; $b.TextFrame2.TextRange.ParagraphFormat.FirstLineIndent=-18 }
 }}
 $p.SaveAs("$Out\slides.pptx",24); $p.SaveCopyAs("$Out\slides.pdf",32)
 $p.Close()
} finally { if($a.Presentations.Count -eq 0){ $a.Quit() } }
