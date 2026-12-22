"""
Makes the documents of LineFitTest that Word would not write itself: bare ones, as document
libraries make them. They leave out what a Korean Word always sets (half-width spaces beside
Hangul, no room between Hangul and Latin letters), so Word lays them out by other rules.
Run by tools/line-fit.ps1, which has Word make their PDFs:

    python tools/line-fit-library.py <folder>
"""
import os
import sys
import zipfile
from xml.sax.saxutils import escape

NS = 'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"'
TYPES = '''<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/><Override PartName="/word/settings.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml"/></Types>'''
RELS = '''<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>'''
DOCUMENT_RELS = '''<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/settings" Target="settings.xml"/></Relationships>'''
SETTINGS = f'''<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:settings {NS}><w:compat><w:compatSetting w:name="compatibilityMode" w:uri="http://schemas.microsoft.com/office/word" w:val="15"/></w:compat></w:settings>'''
STYLES = f'''<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles {NS}><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Malgun Gothic" w:eastAsia="Malgun Gothic" w:hAnsi="Malgun Gothic" w:cs="Malgun Gothic"/><w:sz w:val="21"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="300" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>
<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>
<w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:pPr><w:keepNext/><w:pBdr><w:bottom w:val="single" w:sz="6" w:space="4" w:color="1F3864"/></w:pBdr><w:spacing w:before="360" w:after="160"/><w:outlineLvl w:val="0"/></w:pPr><w:rPr><w:b/><w:color w:val="1F3864"/><w:sz w:val="30"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Contents"><w:name w:val="Contents"/><w:basedOn w:val="Normal"/><w:pPr><w:tabs><w:tab w:val="right" w:leader="dot" w:pos="9638"/></w:tabs></w:pPr></w:style></w:styles>'''

PAGE_BREAK = '<w:p><w:r><w:br w:type="page"/></w:r></w:p>'
SIDES = ''.join(f'<w:{s} w:val="single" w:sz="4" w:color="A6A6A6"/>' for s in ('top', 'left', 'bottom', 'right'))


def paragraph(text, style=None, props='', run=''):
    style = f'<w:pStyle w:val="{style}"/>' if style else ''
    runs = '<w:r><w:tab/></w:r>'.join(
        f'<w:r><w:rPr>{run}</w:rPr><w:t xml:space="preserve">{escape(t)}</w:t></w:r>' for t in text.split('\t'))
    return f'<w:p><w:pPr>{style}{props}</w:pPr>{runs}</w:p>'


def table(widths, rows):
    """The first row repeats on every page; the margins are each cell's own."""
    def cell(width, text, first):
        shade = '<w:shd w:val="clear" w:fill="DCE6F1"/>' if first else ''
        margins = '<w:tcMar><w:top w:w="60" w:type="dxa"/><w:left w:w="100" w:type="dxa"/><w:bottom w:w="60" w:type="dxa"/><w:right w:w="100" w:type="dxa"/></w:tcMar>'
        return (f'<w:tc><w:tcPr><w:tcW w:w="{width}" w:type="dxa"/><w:tcBorders>{SIDES}</w:tcBorders>{shade}{margins}</w:tcPr>'
                + paragraph(text, props='<w:spacing w:after="0" w:line="276" w:lineRule="auto"/>', run='<w:b/><w:sz w:val="19"/>' if first else '<w:sz w:val="19"/>') + '</w:tc>')
    body = ''.join('<w:tr>' + ('<w:trPr><w:tblHeader/></w:trPr>' if i == 0 else '') + ''.join(cell(w, t, i == 0) for w, t in zip(widths, row)) + '</w:tr>'
                   for i, row in enumerate(rows))
    grid = ''.join(f'<w:gridCol w:w="{w}"/>' for w in widths)
    return f'<w:tbl><w:tblPr><w:tblW w:w="{sum(widths)}" w:type="dxa"/></w:tblPr><w:tblGrid>{grid}</w:tblGrid>{body}</w:tbl>'


def save(folder, name, body, grid=''):
    page = '<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134" w:header="708" w:footer="708" w:gutter="0"/>' + grid + '</w:sectPr>'
    with zipfile.ZipFile(os.path.join(folder, name), 'w', zipfile.ZIP_DEFLATED) as z:
        for path, text in (('[Content_Types].xml', TYPES), ('_rels/.rels', RELS), ('word/_rels/document.xml.rels', DOCUMENT_RELS),
                           ('word/settings.xml', SETTINGS), ('word/styles.xml', STYLES),
                           ('word/document.xml', f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n<w:document {NS}><w:body>{body}{page}</w:body></w:document>')):
            z.writestr(zipfile.ZipInfo(path, (2026, 1, 1, 0, 0, 0)), text, zipfile.ZIP_DEFLATED)


TEXT = [
    '이 문서는 Android 기기에서 docx 파일을 열었을 때 Word와 같은 자리에서 줄이 바뀌는지 확인하려고 만든 견본이다. 글자 사이의 틈은 한글과 English 단어가 만나는 곳, 숫자 2026이 붙는 곳마다 조금씩 더해진다.',
    '저장 단추를 누르거나 Ctrl+S를 입력하면 file이 저장되고, Ctrl+Z로 되돌릴 수 있다. 요구 사항 번호는 UC-01부터 UC-12까지이며 표의 NFR-03 항목을 함께 읽는다.',
    '하나의 문단이 두 페이지에 걸칠 때는 앞뒤 페이지에 적어도 두 줄씩 남는다. 제목은 다음 문단과 떨어지지 않고, 표의 머리글 행은 혼자 남지 않는다. PDF로 내보낸 결과(11쪽)와 비교한다.',
    'The app keeps every line where the editor put it, so notes written on a page stay beside the words they belong to, even in long tables.',
]
CELLS = [
    ('파일 열기', '사용자가 고른 docx·pptx 파일을 새 tab에 연다. 이미 열린 파일이면 그 탭으로 옮겨 간다.', '첫 페이지 표시까지 1초 이내, UC-03 참고'),
    ('필기 저장', '펜을 뗀 뒤 2초 안에 저장한다. 도중에 앱이 끝나더라도 마지막 획까지 남아야 한다.', 'SQLite 기록 확인'),
    ('검색', '문서 전체에서 단어를 찾는다(대소문자 구분 없음).', 'Ctrl+F로도 연다'),
    ('내보내기', '원본 PDF 뒤에 필기를 덧붙인다. 암호가 있는 파일은 같은 암호를 유지하고, 글자는 찾고 복사할 수 있어야 한다.', '파일 크기는 원본의 1.2배까지'),
]


def main(folder):
    rows = [('번호', '기능', '설명', '확인 방법')] + [(f'FR-{i + 1:02}', *CELLS[i % len(CELLS)]) for i in range(26)]
    body = paragraph('견본 문서 (library)', 'Heading1') + ''.join(paragraph(t) for t in TEXT) + PAGE_BREAK + paragraph('목차', 'Heading1')
    body += ''.join(paragraph(t, 'Contents') for t in ('1. 개요\t1', '2. 기능 목록과 확인 방법\t2', '3. Word와의 비교\t12'))
    body += paragraph('기능 목록', 'Heading1') + paragraph(TEXT[0]) + table([800, 1700, 4538, 2600], rows)
    for i in range(6):
        body += paragraph(f'{i + 1}. 세부 내용 Details', 'Heading1') + ''.join(paragraph(TEXT[(i + k) % 4] + ' ' + TEXT[(i + k + 1) % 4]) for k in range(1 + i % 3))
    save(folder, 'library.docx', body)
    # Words broken anywhere, letters set apart or closer.
    loose = '<w:wordWrap w:val="0"/>'
    body = ''.join(paragraph(t, props=loose, run=f'<w:spacing w:val="{s}"/>') for s in (0, -10, 10) for t in TEXT)
    save(folder, 'library-anywhere.docx', body)
    # Pages full of text, whose last line may leave the space under its letters to the margin;
    # on a line grid only half of it, the letters being in the middle.
    body = ''.join(paragraph(f'{i + 1}. 세부 내용 Details', 'Heading1') + ''.join(paragraph(TEXT[(i + k) % 4] + ' ' + TEXT[(i + k + 1) % 4]) for k in range(8)) for i in range(8))
    save(folder, 'library-pages.docx', body)
    save(folder, 'library-pages-grid.docx', body, grid='<w:docGrid w:type="lines" w:linePitch="360"/>')


main(sys.argv[1])
