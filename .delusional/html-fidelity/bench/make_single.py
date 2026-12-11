"""Save a web page as one self-contained HTML file (CSS, scripts, images, fonts inlined as data: URIs).

Usage: python make_single.py <url> <out.html>
Network is used only here, on the PC. The app and the reference renderer read the result offline.
"""
import base64
import mimetypes
import re
import sys
import urllib.request
from urllib.parse import urljoin

from bs4 import BeautifulSoup

try:
    import truststore  # the system's certificates (Python's bundle may be out of date)
    truststore.inject_into_ssl()
except ImportError:
    pass

UA = "Mozilla/5.0 (Linux; Android 15; Pixel 6) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
MAX_RESOURCE = 3 * 1024 * 1024
cache = {}


def fetch(url):
    if url in cache:
        return cache[url]
    try:
        req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept-Language": "ko-KR,ko;q=0.9,en;q=0.8"})
        with urllib.request.urlopen(req, timeout=20) as r:
            data = r.read(MAX_RESOURCE + 1)
            ctype = r.headers.get_content_type()
            charset = r.headers.get_content_charset()
        if len(data) > MAX_RESOURCE:
            data = None
    except Exception as e:  # noqa: BLE001 - a missing resource stays missing, as offline
        print("  skip", url, e, file=sys.stderr)
        data, ctype, charset = None, None, None
    cache[url] = (data, ctype, charset)
    return cache[url]


def data_uri(url):
    if url.startswith("data:"):
        return url
    data, ctype, _ = fetch(url)
    if data is None:
        return None
    if not ctype or ctype in ("application/octet-stream", "text/plain"):
        ctype = mimetypes.guess_type(url.split("?")[0])[0] or ctype or "application/octet-stream"
    return f"data:{ctype};base64,{base64.b64encode(data).decode()}"


def text_of(url):
    data, _, charset = fetch(url)
    if data is None:
        return None
    return data.decode(charset or "utf-8", errors="replace")


URL_RE = re.compile(r"url\(\s*(['\"]?)([^'\")]+)\1\s*\)")
IMPORT_RE = re.compile(r"@import\s+(?:url\()?\s*['\"]?([^'\")\s;]+)['\"]?\)?[^;]*;")


def inline_css(css, base, depth=0):
    def imp(m):
        if depth > 3:
            return ""
        u = urljoin(base, m.group(1))
        t = text_of(u)
        return inline_css(t, u, depth + 1) if t else ""

    css = IMPORT_RE.sub(imp, css)

    def rep(m):
        u = m.group(2).strip()
        if u.startswith(("data:", "#")):
            return m.group(0)
        d = data_uri(urljoin(base, u))
        return f'url("{d}")' if d else "url()"

    return URL_RE.sub(rep, css)


def main(url, out):
    raw, _, charset = fetch(url)
    if raw is None:
        sys.exit("page not fetched")
    # bs4 reads <meta charset> when the server does not say; the output is UTF-8 and says so.
    soup = BeautifulSoup(raw, "html.parser", from_encoding=charset)
    for meta in soup.find_all("meta"):
        if meta.get("charset"):
            meta["charset"] = "utf-8"
        elif (meta.get("http-equiv") or "").lower() == "content-type":
            meta["content"] = "text/html; charset=utf-8"
    base = url
    b = soup.find("base", href=True)
    if b:
        base = urljoin(url, b["href"])
        b.decompose()
    for link in soup.find_all("link"):
        if link.attrs is None:  # removed with an earlier one
            continue
        rel = " ".join(link.get("rel", [])).lower()
        href = link.get("href")
        if "stylesheet" in rel and href:
            css = text_of(urljoin(base, href))
            style = soup.new_tag("style")
            if link.get("media"):
                style["media"] = link["media"]
            style.string = inline_css(css, urljoin(base, href)) if css else ""
            link.replace_with(style)
        elif rel and any(r in rel for r in ("preload", "prefetch", "preconnect", "dns-prefetch", "modulepreload", "icon", "manifest")):
            link.decompose()
    for style in soup.find_all("style"):
        if style.string:
            style.string = inline_css(style.string, base)
    for script in soup.find_all("script", src=True):
        js = text_of(urljoin(base, script["src"]))
        del script["src"]
        script.string = (js or "").replace("</script", "<\\/script")
    for tag in soup.find_all(["img", "source", "video", "input", "image"]):
        if tag.attrs is None:
            continue
        for attr in ("src", "poster", "href", "xlink:href", "data-src"):
            v = tag.get(attr)
            if v and not v.startswith("data:"):
                d = data_uri(urljoin(base, v))
                if d:
                    tag[attr] = d
        if tag.get("srcset"):
            first = tag["srcset"].split(",")[-1].strip().split(" ")[0]
            d = data_uri(urljoin(base, first))
            if d:
                tag["srcset"] = d
            else:
                del tag["srcset"]
    for tag in soup.find_all(style=True):
        tag["style"] = inline_css(tag["style"], base)
    for tag in soup.find_all(background=True):
        d = data_uri(urljoin(base, tag["background"]))
        if d:
            tag["background"] = d
    with open(out, "w", encoding="utf-8") as f:
        f.write(str(soup))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
