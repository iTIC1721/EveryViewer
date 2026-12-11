"""Feature pages for the HTML fidelity corpus (seed fixed). Usage: python make_synthetic.py <out dir>"""
import base64
import os
import random
import struct
import sys
import zlib

rnd = random.Random(1721)
SYL = ["ka", "lo", "mi", "ren", "tos", "vel", "dar", "qui", "ne", "sor", "pal", "tem", "gru", "fin", "bor", "lux", "mar", "ost", "zen", "cri", "dol", "hav", "jum", "wex"]
KO = ["가", "나", "다", "라", "마", "바", "사", "아", "자", "차", "카", "타", "파", "하", "강", "물", "빛", "길", "숲", "별", "들", "꽃", "산", "바람", "하늘", "구름"]


def word():
    return "".join(rnd.choice(SYL) for _ in range(rnd.randint(1, 4)))


def words(n):
    return " ".join(word() for _ in range(n))


def sent(n=12):
    s = words(n)
    return s[0].upper() + s[1:] + "."


def para(k=4):
    return " ".join(sent(rnd.randint(6, 16)) for _ in range(k))


def ko(n=30):
    return " ".join("".join(rnd.choice(KO) for _ in range(rnd.randint(1, 4))) for _ in range(n)) + "."


def png(w, h, color):
    raw = b"".join(b"\x00" + bytes(color) * w for _ in range(h))
    def chunk(t, d):
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    data = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b"")
    return "data:image/png;base64," + base64.b64encode(data).decode()


def page(title, css, body):
    return f"""<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>{title}</title>
<style>body{{font-family:sans-serif;margin:8px}}{css}</style></head><body>{body}</body></html>"""


IMG = png(120, 80, (70, 130, 180))
P = {}
P["flex-nav"] = page("flex nav", "nav{display:flex;gap:12px;background:#eee;padding:8px} nav a{color:#036} .grow{flex:1}",
    "<nav><a>" + "</a><a>".join(word() for _ in range(4)) + "</a><span class=grow></span><a>" + word() + "</a></nav>" + "".join(f"<p>{para()}</p>" for _ in range(4)))
P["flex-wrap-cards"] = page("cards", ".cards{display:flex;flex-wrap:wrap;gap:10px}.card{flex:1 1 140px;border:1px solid #ccc;padding:8px;border-radius:6px}",
    "<h1>" + words(3) + "</h1><div class=cards>" + "".join(f"<div class=card><h3>{words(2)}</h3><p>{sent(10)}</p></div>" for _ in range(7)) + "</div>")
P["flex-column-center"] = page("center", ".box{display:flex;flex-direction:column;align-items:center;justify-content:center;height:300px;background:#fafafa}.row{display:flex;justify-content:space-between;align-items:flex-end}",
    f"<div class=box><h2>{words(3)}</h2><p>{sent(8)}</p><button>{word()}</button></div><div class=row><span style='font-size:30px'>{word()}</span><span>{word()}</span><span style='font-size:12px'>{word()}</span></div>" + f"<p>{para()}</p>")
P["flex-ratios"] = page("ratios", ".r{display:flex}.r>div{padding:6px;border:1px solid #999}.a{flex:2}.b{flex:1}.c{flex:0 0 100px}",
    "".join(f"<div class=r><div class=a>{sent(10)}</div><div class=b>{sent(6)}</div><div class=c>{words(3)}</div></div>" for _ in range(4)))
P["grid-fr"] = page("grid fr", ".g{display:grid;grid-template-columns:1fr 2fr 1fr;gap:8px}.g>div{background:#eef;padding:6px}",
    "<div class=g>" + "".join(f"<div>{sent(rnd.randint(4,12))}</div>" for _ in range(9)) + "</div>" + f"<p>{para()}</p>")
P["grid-areas"] = page("grid areas", ".l{display:grid;grid-template-areas:'h h' 's m' 'f f';grid-template-columns:120px 1fr;gap:6px}header{grid-area:h;background:#333;color:#fff;padding:8px}aside{grid-area:s;background:#ddd}main{grid-area:m}footer{grid-area:f;border-top:1px solid #aaa}",
    f"<div class=l><header>{words(3)}</header><aside><ul>" + "".join(f"<li>{word()}</li>" for _ in range(5)) + f"</ul></aside><main><p>{para()}</p><p>{para()}</p></main><footer>{sent(6)}</footer></div>")
P["grid-autofill"] = page("autofill", ".g{display:grid;grid-template-columns:repeat(auto-fill,minmax(100px,1fr));gap:6px}.g>div{border:1px solid #bbb;padding:4px;text-align:center}",
    "<div class=g>" + "".join(f"<div><img src='{IMG}' width=60 height=40><br>{word()}</div>" for _ in range(11)) + "</div>")
P["float-image"] = page("float", "img.f{float:left;margin:0 10px 6px 0}img.r{float:right;margin-left:10px}",
    f"<p><img class=f src='{IMG}'>{para(5)}</p><p><img class=r src='{IMG}' width=90>{para(4)}</p><p>{para()}</p>")
P["float-columns"] = page("float cols", ".c{float:left;width:48%;margin-right:2%}.clear{clear:both}.cf::after{content:'';display:table;clear:both}",
    f"<div class=cf><div class=c>{para()}</div><div class=c>{para()}</div></div><p>{para()}</p><div class=c>{para(2)}</div><div class=clear></div><p>{para(2)}</p>")
P["position-abs"] = page("absolute", ".card{position:relative;border:1px solid #ccc;padding:20px;margin:20px 0}.badge{position:absolute;top:-10px;right:10px;background:#c00;color:#fff;padding:2px 8px}.corner{position:absolute;bottom:4px;left:4px;font-size:11px}",
    "".join(f"<div class=card><span class=badge>{word()}</span><p>{sent(14)}</p><span class=corner>{word()}</span></div>" for _ in range(4)))
P["position-fixed"] = page("fixed", "header{position:fixed;top:0;left:0;right:0;height:40px;background:#123;color:#fff;padding:8px}body{padding-top:60px}",
    f"<header>{words(3)}</header>" + "".join(f"<p>{para()}</p>" for _ in range(8)))
P["sticky"] = page("sticky", "h2{position:sticky;top:0;background:#fff;margin:0;padding:6px 0}",
    "".join(f"<h2>{words(2)}</h2><p>{para()}</p>" for _ in range(5)))
P["inline-block"] = page("inline-block", ".b{display:inline-block;width:100px;height:60px;margin:4px;vertical-align:top;border:1px solid #888;padding:4px}.btn{display:inline-block;padding:6px 14px;background:#06c;color:#fff;border-radius:4px;margin:3px}",
    "".join(f"<div class=b>{words(3)}</div>" for _ in range(7)) + "<p>" + "".join(f"<a class=btn>{word()}</a>" for _ in range(6)) + f"</p><p>{para()}</p>")
P["table-auto"] = page("table auto", "table{border-collapse:collapse}td,th{border:1px solid #999;padding:4px}",
    "<table><tr>" + "".join(f"<th>{word()}</th>" for _ in range(4)) + "</tr>" + "".join("<tr>" + "".join(f"<td>{words(rnd.choice([1,1,2,8]))}</td>" for _ in range(4)) + "</tr>" for _ in range(8)) + "</table>" + f"<p>{para()}</p>")
P["table-fixed"] = page("table fixed", "table{table-layout:fixed;width:100%;border-collapse:collapse}td{border:1px solid #666;padding:3px;overflow:hidden}",
    "<table><colgroup><col style='width:20%'><col style='width:50%'><col></colgroup>" + "".join("<tr>" + "".join(f"<td>{words(rnd.randint(1,7))}</td>" for _ in range(3)) + "</tr>" for _ in range(8)) + "</table>")
P["table-span"] = page("spans", "table{border-collapse:collapse;width:100%}td{border:1px solid #444;padding:4px}",
    f"<table><tr><td rowspan=2>{words(2)}</td><td colspan=2>{words(3)}</td></tr><tr><td>{word()}</td><td>{words(4)}</td></tr><tr><td colspan=3 style='text-align:center'>{sent(8)}</td></tr></table>")
P["pseudo-content"] = page("pseudo", "ol{counter-reset:s;list-style:none}li{counter-increment:s}li::before{content:counter(s) '. ';font-weight:bold;color:#c60}.q::before{content:'\\201C';font-size:40px}.tag::after{content:' new';color:#090}",
    "<ol>" + "".join(f"<li>{sent(8)}</li>" for _ in range(6)) + f"</ol><p class=q>{sent(12)}</p><p><span class=tag>{word()}</span> {sent(6)}</p>")
P["selectors"] = page("selectors", "li:nth-child(odd){background:#eee;font-size:20px}li:nth-child(3n){padding-left:30px}h2+p{font-size:22px}h2~p{margin-left:20px}p:first-of-type{font-weight:bold}input:checked+label{font-size:24px}",
    "<ul>" + "".join(f"<li>{sent(5)}</li>" for _ in range(7)) + f"</ul><h2>{words(2)}</h2><p>{sent(10)}</p><p>{sent(10)}</p><p>{sent(10)}</p><input type=checkbox checked><label>{words(2)}</label>")
P["units"] = page("units", "html{font-size:20px}.a{font-size:1.5rem;width:calc(100% - 4rem);margin:0 2rem}.b{width:50vw;background:#efe}.c{font-size:0.8em;padding:1em}.d{width:calc(50% + 20px);border:1px solid}",
    f"<p class=a>{sent(10)}</p><div class=b>{sent(10)}</div><div class=c>{sent(14)}</div><div class=d>{sent(12)}</div>")
P["container-center"] = page("center", ".w{max-width:300px;margin:0 auto;border:1px solid #ccc;padding:10px}.n{min-width:600px;background:#fee}",
    f"<div class=w><p>{para()}</p></div><div class=n>{sent(30)}</div><p>{para()}</p>")
P["multicol"] = page("columns", ".c{columns:2;column-gap:20px}",
    f"<div class=c><p>{para(5)}</p><p>{para(4)}</p></div><p>{para()}</p>")
P["white-space"] = page("ws", "pre{background:#f4f4f4}.nw{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.pw{white-space:pre-wrap}.long{word-break:break-all}",
    f"<pre>{words(4)}\n    {words(5)}\n        {words(3)}</pre><p class=nw>{sent(30)}</p><p class=pw>{words(3)}     {words(3)}\n{words(4)}</p><p class=long>{''.join(word() for _ in range(25))}</p>")
P["spacing"] = page("spacing", ".a{line-height:2}.b{letter-spacing:3px}.c{word-spacing:10px}.d{text-indent:40px;text-align:justify}.e{text-transform:uppercase;font-variant:small-caps}",
    f"<p class=a>{para()}</p><p class=b>{sent(12)}</p><p class=c>{sent(12)}</p><p class=d>{para()}</p><p class=e>{sent(8)}</p>")
P["box-model"] = page("box", ".a{box-sizing:border-box;width:100%;padding:20px;border:8px solid #369}.b{width:200px;padding:20px;border:5px solid #963}.m1{margin:30px 0}.m2{margin:-15px 0 0 20px}",
    f"<div class=a>{sent(15)}</div><div class=b>{sent(15)}</div><p class=m1>{sent(10)}</p><p class=m1>{sent(10)}</p><p class=m2>{sent(10)}</p>")
P["hidden"] = page("hidden", ".h{display:none}.v{visibility:hidden}.sr{position:absolute;width:1px;height:1px;overflow:hidden;clip:rect(0 0 0 0)}",
    f"<p>{sent(8)}</p><p class=h>{sent(8)}</p><p class=v>{sent(8)}</p><p>{sent(8)}<span class=sr>{words(3)}</span></p><p>{para()}</p>")
P["details"] = page("details", "summary{font-weight:bold}",
    f"<details><summary>{words(3)}</summary><p>{para()}</p></details><details open><summary>{words(3)}</summary><p>{para()}</p></details><p>{para()}</p>")
P["forms"] = page("forms", "label{display:block;margin-top:8px}input,select,textarea{width:100%;box-sizing:border-box}",
    f"<form><label>{word()}</label><input value='{words(2)}'><label>{word()}</label><select><option>{word()}</option></select><label>{word()}</label><textarea rows=3>{sent(8)}</textarea><button>{word()}</button> <input type=checkbox> {word()}</form><p>{para()}</p>")
P["bidi-ruby"] = page("bidi", "",
    f"<p>{sent(6)}</p><p dir=rtl>مرحبا بالعالم هذا نص عربي للاختبار</p><p>{word()} <bdi>שלום עולם</bdi> {word()}</p><p><ruby>漢<rt>han</rt>字<rt>zi</rt></ruby> {sent(5)}</p>")
P["images"] = page("images", ".cover{width:100%;height:100px;object-fit:cover}figure{margin:10px;border:1px solid #ccc}figcaption{font-size:12px;text-align:center}",
    f"<img src='{IMG}'><img src='{IMG}' width=200 height=50><img class=cover src='{IMG}'><figure><img src='{IMG}' style='width:100%'><figcaption>{sent(5)}</figcaption></figure><p>{para()}</p>")
P["inline-svg"] = page("svg", "",
    f"<p>{sent(6)}</p><svg width=300 height=120 viewBox='0 0 300 120'><rect x=10 y=10 width=100 height=60 fill='#4a8'/><circle cx=200 cy=60 r=40 fill='#c55'/><text x=20 y=100>{word()}</text></svg><p>{para()}</p>")
P["transforms"] = page("transforms", ".t{transform:translateX(60px)}.r{transform:rotate(-5deg);display:inline-block;background:#ffd}.s{transform:scale(0.8);transform-origin:left top}",
    f"<p class=t>{sent(8)}</p><p><span class=r>{words(3)}</span></p><div class=s><p>{para()}</p></div><p>{sent(10)}</p>")
P["lists-nested"] = page("lists", "ul ul{list-style:square}ol{list-style:upper-roman}.none{list-style:none;padding:0}",
    "<ul>" + "".join(f"<li>{sent(6)}<ul><li>{sent(5)}</li><li>{sent(4)}</li></ul></li>" for _ in range(3)) + "</ul><ol>" + "".join(f"<li>{sent(5)}</li>" for _ in range(4)) + "</ol><ul class=none>" + "".join(f"<li>{sent(5)}</li>" for _ in range(3)) + "</ul>")
P["code-quote"] = page("code", "blockquote{border-left:4px solid #ccc;margin:0;padding-left:12px;color:#555}pre{overflow:auto;background:#272822;color:#f8f8f2;padding:10px}",
    f"<blockquote><p>{para()}</p></blockquote><pre><code>fun {word()}() {{\n    val {word()} = {rnd.randint(1,999)}\n    return {word()}\n}}</code></pre><p>{sent(10)} <code>{word()}</code> {sent(6)}</p>")
P["korean"] = page("ko", ".k{word-break:keep-all}",
    f"<h1>{ko(3)}</h1><p>{ko(60)}</p><p class=k>{ko(60)}</p><table border=1><tr><td>{ko(5)}</td><td>{ko(12)}</td></tr></table>")
P["iframe-srcdoc"] = page("iframe", "iframe{width:100%;height:150px;border:1px solid #999}",
    f"<p>{sent(8)}</p><iframe srcdoc='<p>{sent(10)}</p>'></iframe><p>{para()}</p>")
P["js-generated"] = page("js", "",
    f"<div id=out></div><script>const d=document.getElementById('out');for(const t of {[words(6) for _ in range(5)]!r}){{const p=document.createElement('p');p.textContent=t;d.appendChild(p)}}</script><noscript><p>{words(5)}</p></noscript><p>{para()}</p>")
P["in-page-links"] = page("toc", "nav a{display:block}",
    "<nav>" + "".join(f"<a href='#s{i}'>{words(2)} {i}</a>" for i in range(6)) + "</nav>" + "".join(f"<h2 id=s{i}>{words(2)}</h2><p>{para(5)}</p>" for i in range(6)) + "<p><a href='#top-anchor'>back</a></p>")
P["media-query"] = page("responsive", ".cols{display:flex}.cols>div{flex:1;padding:6px}@media (max-width:600px){.cols{display:block}.wide-only{display:none}}@media (min-width:601px){.narrow-only{display:none}}",
    f"<div class=cols><div>{para(2)}</div><div>{para(2)}</div></div><p class=wide-only>{sent(6)}</p><p class=narrow-only>{sent(6)}</p>")
P["legacy-tables"] = page("legacy", "",
    f"<table width=100% bgcolor=#ffffcc cellpadding=6><tr><td width=30% valign=top><font size=2>{words(8)}</font></td><td><font face=serif size=4>{para()}</font></td></tr></table><center>{sent(6)}</center><p align=right>{sent(6)}</p>")
P["headings-text"] = page("plain", "",
    "".join(f"<h{i}>{words(3)}</h{i}><p>{para()} <b>{words(2)}</b> <i>{words(2)}</i> <u>{word()}</u> <s>{word()}</s> x<sup>2</sup> H<sub>2</sub>O <mark>{word()}</mark></p>" for i in range(1, 7)))
P["dark-scheme"] = page("dark", ":root{color-scheme:light dark}@media (prefers-color-scheme:dark){body{background:#111;color:#eee}}",
    f"<p>{para()}</p><p>{para()}</p>")
P["overflow-scroll"] = page("overflow", ".s{height:120px;overflow:auto;border:1px solid #888}.x{overflow-x:auto;white-space:nowrap}",
    f"<div class=s><p>{para(6)}</p></div><div class=x>{sent(40)}</div><p>{para()}</p>")
P["vertical-align"] = page("valign", "td{height:80px;border:1px solid}.m{vertical-align:middle}.b{vertical-align:bottom}",
    f"<table><tr><td>{word()}</td><td class=m>{word()}</td><td class=b>{word()}</td><td>{sent(12)}</td></tr></table><p>{word()} <img src='{IMG}' width=40 style='vertical-align:middle'> {sent(6)}</p>")


def main(out):
    os.makedirs(out, exist_ok=True)
    for name, html in P.items():
        with open(os.path.join(out, f"syn-{name}.html"), "w", encoding="utf-8") as f:
            f.write(html)
    print(len(P), "pages")


if __name__ == "__main__":
    main(sys.argv[1])
