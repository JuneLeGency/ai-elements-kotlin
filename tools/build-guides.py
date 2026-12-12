#!/usr/bin/env python3
"""Build both guide languages from the repository root, sharing one set of media."""
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.parse import urlsplit
from xml.etree import ElementTree as ET
import os
import re
import shutil
import subprocess


def build_chinese(site_url: str) -> None:
    # The GitHub sources use ../assets and ../../assets. They resolve outside Zensical's
    # Chinese docs_dir. Give the compiler the published asset URLs in an isolated copy.
    # Snippets still resolve from the repository cwd, as for the English build.
    with TemporaryDirectory() as tmp:
        stage = Path(tmp)
        source = stage / "docs"
        shutil.copytree("docs/zh", source, ignore=shutil.ignore_patterns("assets"))
        for page in source.rglob("*.md"):
            text = re.sub(r'(\]\(|src="|poster=")(?:\.\./)+assets/', rf'\g<1>{site_url}assets/', page.read_text())
            page.write_text(text)
        config = Path("zensical.zh.toml").read_text()
        config, count = re.subn(r'^docs_dir\s*=\s*"docs/zh"', 'docs_dir = "docs"', config, flags=re.MULTILINE)
        if count != 1:
            raise SystemExit("Expected docs/zh as docs_dir in zensical.zh.toml")
        config = config.replace('"assets/', f'"{site_url}assets/')
        config_path = stage / "zensical.toml"
        config_path.write_text(config)
        subprocess.run(["uvx", "zensical", "build", "--clean", "--strict", "-f", str(config_path)], check=True)
        # Never nest a language under a stale output directory on an incremental build.
        shutil.copytree(stage / "site/zh", "site/zh", dirs_exist_ok=True)


def link_sitemaps(site: Path, site_url: str) -> None:
    """Publish reciprocal, absolute hreflang links on each existing sitemap entry."""
    sitemap = "{http://www.sitemaps.org/schemas/sitemap/0.9}"
    xhtml = "{http://www.w3.org/1999/xhtml}"
    ET.register_namespace("", sitemap[1:-1])
    ET.register_namespace("xhtml", xhtml[1:-1])
    roots = {"en": site_url, "zh": site_url + "zh/"}
    for language, base in roots.items():
        path = site / ("zh" if language == "zh" else "") / "sitemap.xml"
        tree = ET.parse(path)
        for entry in tree.findall(sitemap + "url"):
            loc = entry.findtext(sitemap + "loc", "")
            if not loc.startswith(base):
                raise SystemExit(f"Unexpected URL in {path}: {loc}")
            for old in entry.findall(xhtml + 'link[@rel="alternate"]'):
                entry.remove(old)
            for code, url in roots.items():
                ET.SubElement(entry, xhtml + "link", rel="alternate", hreflang=code, href=url + loc[len(base):])
        ET.indent(tree)
        tree.write(path, encoding="utf-8", xml_declaration=True)


def link_languages(site: Path, site_url: str) -> None:
    # Zensical treats every head alternate as a language root and fetches sitemap.xml
    # beneath it. Put SEO alternates in the sitemaps and use direct menu links.
    link_sitemaps(site, site_url)
    prefix = urlsplit(site_url).path
    alternate = re.compile(r'<(?:link|a)\b(?=[^>]*\bhreflang="(en|zh)")[^>]*>')
    for page in site.rglob("*.html"):
        relative = page.relative_to(site)
        if page.name not in ("index.html", "404.html") or relative.parts[0] == "api" or "assets" in relative.parts:
            continue
        path = relative.as_posix()
        route = path.removeprefix("zh/").removesuffix("index.html")
        if route == "404.html":
            route = ""
        targets = {"en": prefix + route, "zh": prefix + "zh/" + route}

        def translate(match: re.Match) -> str:
            if match[0].startswith("<link") and 'rel="alternate"' in match[0]:
                return ""
            if "md-select__link" not in match[0]:
                return match[0]
            return re.sub(r'\bhref="[^"]*"', f'href="{targets[match[1]]}"', match[0])

        html = alternate.sub(translate, page.read_text())
        if path.startswith("zh/"):
            # Use the local build's screenshots and CSS, including when previewed offline.
            assets = prefix + "assets" if page.name == "404.html" else Path(os.path.relpath(site / "assets", page.parent)).as_posix()
            for attribute in ("src", "href", "poster"):
                html = html.replace(f'{attribute}="{site_url}assets/', f'{attribute}="{assets}/')
        page.write_text(html)


if __name__ == "__main__":
    config = Path("zensical.toml").read_text()
    match = re.search(r'^site_url\s*=\s*"([^"]+/)"', config, re.MULTILINE)
    if not match:
        raise SystemExit("Set site_url to a URL ending in / in zensical.toml")
    base = match[1]
    subprocess.run(["uvx", "zensical", "build", "--clean", "--strict"], check=True)
    build_chinese(base)
    link_languages(Path("site"), base)
