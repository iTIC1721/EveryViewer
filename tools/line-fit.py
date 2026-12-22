"""
Turns the documents tools/line-fit.ps1 made into LineFitTest's assets: copies each to
app/src/androidTest/assets/line-fit/ without the author's name (the repository is public), and
writes lines.txt, where the program that made it starts each line. The HTML pages are kept in the
assets themselves; where Edge breaks their lines at the app's reading width is measured here.

    python tools/line-fit.py <folder of line-fit.ps1>        (needs PyMuPDF: pip install pymupdf)
"""
import glob
import html
import json
import os
import re
import subprocess
import sys
import tempfile
import zipfile

import pymupdf

ASSETS = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'app/src/androidTest/assets/line-fit')
EDGE = r'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
LABEL = re.compile(r'\d+\.|[•●■◆⚫\uf000-\uf0ff]')
START = 9  # letters of a line looked for
HEADING = '번호'  # starts the repeated row in line-fit-library.py's table
LEADER = re.compile(r'[.\s]{3,}')  # the dots of a table of contents


def without_author(src, dst):
    with zipfile.ZipFile(src) as zi, zipfile.ZipFile(dst, 'w', zipfile.ZIP_DEFLATED) as zo:
        for item in zi.infolist():
            data = zi.read(item.filename)
            if item.filename in ('docProps/core.xml', 'docProps/app.xml'):
                text = data.decode('utf-8')
                for tag in ('dc:creator', 'cp:lastModifiedBy', 'Company'):
                    text = re.sub(f'<{tag}>[^<]*</{tag}>', f'<{tag}></{tag}>', text)
                data = text.encode('utf-8')
            zo.writestr(item, data)


def pdf_lines(path):
    """Page, left and top (fractions of the page) and first letters of each line."""
    # Only the spaces that are there, not the room Word leaves between Hangul and Latin letters.
    seen_heading = False
    flags = pymupdf.TEXTFLAGS_WORDS | pymupdf.TEXT_INHIBIT_SPACES
    for number, page in enumerate(pymupdf.open(path)):
        rows = []
        for w in sorted(page.get_text('words', flags=flags), key=lambda w: (w[1] + w[3]) / 2):
            middle = (w[1] + w[3]) / 2
            if rows and middle - rows[-1][0] < 5:
                rows[-1][1].append(w)
            else:
                rows.append((middle, [w]))
        for middle, words in rows:
            words.sort(key=lambda w: w[0])
            # A list's number or bullet is not part of the text.
            if len(words) > 1 and LABEL.fullmatch(words[0][4]):
                words = words[1:]
            text = LEADER.split(words[0][4])[0]
            for a, b in zip(words, words[1:]):
                if len(text) >= START or b[0] - a[2] > 5 or LEADER.search(a[4] + b[4]):  # a tab
                    break
                text += ' ' + b[4]
            # A table's heading row, repeated on its next pages: found once in the app.
            if text == HEADING and seen_heading:
                continue
            seen_heading = seen_heading or text == HEADING
            yield number, words[0][0] / page.rect.width, middle / page.rect.height, text[:START].strip()


MEASURE = '''<script>addEventListener('load', () => {
  const out = [], walk = document.createTreeWalker(document.body, 4);
  let node;
  while (node = walk.nextNode()) {
    if (node.parentNode.tagName === 'SCRIPT') continue;
    for (let i = 0; i < node.data.length; i++) {
      const range = document.createRange();
      range.setStart(node, i); range.setEnd(node, i + 1);
      const box = range.getBoundingClientRect();
      if (node.data[i] === ' ' || box.width) out.push([box.top + box.height / 2, box.left, node.data[i]]);
    }
  }
  document.title = JSON.stringify(out);
})</script>'''


def html_lines(path):
    """The same from Edge, the page 480 CSS px wide, in pages 1000 px tall as the app cuts it."""
    source = open(path, encoding='utf-8').read().replace('<style>', '<style>html{width:480px;overflow-x:hidden}', 1) + MEASURE
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as folder:
        page = os.path.join(folder, 'page.html')
        open(page, 'w', encoding='utf-8').write(source)
        dom = subprocess.run([EDGE, '--headless=new', '--disable-gpu', '--no-first-run', f'--user-data-dir={folder}/profile',
                              '--window-size=520,1000', '--virtual-time-budget=3000', '--dump-dom', 'file:///' + page.replace('\\', '/')],
                             capture_output=True, timeout=60).stdout.decode('utf-8', 'replace')
    letters = json.loads(html.unescape(re.search(r'<title>(.*?)</title>', dom, re.S).group(1)))
    last = None
    for i, (y, x, c) in enumerate(letters):
        if c == ' ' or (last and abs(y - last[0]) < 4 and x > last[1]):
            last = last if c == ' ' else (y, x)
            continue
        last = (y, x)
        text = c
        for y2, _, c2 in letters[i + 1:i + START]:
            if c2 != ' ' and abs(y2 - y) >= 4:
                break
            text += c2
        yield int(y // 1000), x / 480, y % 1000 / 1000, text.strip()


def main(folder):
    os.makedirs(ASSETS, exist_ok=True)
    out = ["# Where Word, PowerPoint and Edge start each line: file, page, left and middle (fractions of the page; an HTML "
           "page is 480 x 1000), first letters. Made by tools/line-fit.py."]
    for path in sorted(glob.glob(os.path.join(folder, '*.docx')) + glob.glob(os.path.join(folder, '*.pptx'))):
        name = os.path.basename(path)
        without_author(path, os.path.join(ASSETS, name))
        found = list(pdf_lines(os.path.splitext(path)[0] + '.pdf'))
        out += [f'{name}\t{p}\t{x:.4f}\t{y:.4f}\t{t}' for p, x, y, t in found]
        print(name, len(found), 'lines')
    for path in sorted(glob.glob(os.path.join(ASSETS, '*.html'))):
        found = list(html_lines(path))
        out += [f'{os.path.basename(path)}\t{p}\t{x:.4f}\t{y:.4f}\t{t}' for p, x, y, t in found]
        print(os.path.basename(path), len(found), 'lines')
    with open(os.path.join(ASSETS, 'lines.txt'), 'w', encoding='utf-8', newline='\n') as f:
        f.write('\n'.join(out) + '\n')


main(sys.argv[1])
