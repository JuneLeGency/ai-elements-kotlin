#!/usr/bin/env python3
"""Validate the built user guide and ensure Dokka contains every published module."""
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import unquote, urlsplit
from xml.etree import ElementTree as ET
import json
import os
import re
import sys


class Page(HTMLParser):
    def __init__(self, path):
        super().__init__()
        self.language = None
        self.ids = set()
        self.targets = []
        self.alternates = {"a": [], "link": []}
        self.canonical = []
        self.feed(path.read_text())

    def handle_starttag(self, tag, attributes):
        attrs = dict(attributes)
        if tag == "html":
            self.language = attrs.get("lang")
        if "id" in attrs:
            self.ids.add(attrs["id"])
        language_link = (
            tag == "link" and attrs.get("rel") == "alternate"
            or tag == "a" and "md-select__link" in attrs.get("class", "").split()
        )
        if language_link and "hreflang" in attrs:
            self.alternates[tag].append((attrs["hreflang"], attrs.get("href")))
        if tag == "link" and attrs.get("rel") == "canonical":
            self.canonical.append(attrs.get("href"))
        if tag == "video" and "poster" in attrs:
            self.targets.append(attrs["poster"])
        link = tag == "a" or tag == "link" and attrs.get("rel") in ("alternate", "stylesheet", "icon", "canonical")
        key = "href" if link else "src" if tag in ("img", "source", "video", "script") else None
        if key and key in attrs:
            self.targets.append(attrs[key])


def check_indexes(root, base_url, routes, errors):
    """Check each locale's published search index and reciprocal sitemap annotations."""
    roots = {"en": base_url, "zh": base_url + "zh/"}
    for locale, base in roots.items():
        directory = root / ("zh" if locale == "zh" else "")
        search = json.loads((directory / "search.json").read_text())
        if locale not in search.get("config", {}).get("lang", []) or not search.get("items"):
            errors.append(f"{locale}: empty or mislocalized search index")
        sitemap = ET.parse(directory / "sitemap.xml")
        pages = []
        for entry in sitemap.findall("{http://www.sitemaps.org/schemas/sitemap/0.9}url"):
            loc = entry.findtext("{http://www.sitemaps.org/schemas/sitemap/0.9}loc", "")
            pages.append(loc)
            links = entry.findall('{http://www.w3.org/1999/xhtml}link[@rel="alternate"]')
            expected = {(lang, url + loc.removeprefix(base)) for lang, url in roots.items()}
            if len(links) != 2 or {(link.get("hreflang"), link.get("href")) for link in links} != expected:
                errors.append(f"{loc}: incorrect sitemap language links")
        if sorted(pages) != sorted(base + route for route in routes):
            errors.append(f"{locale}: sitemap does not cover each guide exactly once")


def check(root):
    root = root.resolve()
    config = Path("zensical.toml").read_text()
    match = re.search(r'^site_url\s*=\s*"([^"]+/)"', config, re.MULTILINE)
    if not match:
        raise SystemExit("Set site_url to a URL ending in / in zensical.toml")
    site_url = match[1]
    base = urlsplit(site_url)
    errors = []
    cache = {}
    def parse(path):
        if path not in cache:
            cache[path] = Page(path)
        return cache[path]
    pages = [
        p for p in root.rglob("*.html")
        if p.name in ("index.html", "404.html") and p.relative_to(root).parts[0] != "api"
        and "assets" not in p.relative_to(root).parts
    ]
    if not pages:
        errors.append("No documentation pages generated")
    guide_routes = set()
    for page in pages:
        parsed = parse(page)
        expected_language = "zh" if page.relative_to(root).parts[0] == "zh" else "en"
        if (parsed.language or "").split("-")[0].lower() != expected_language:
            errors.append(f"{page.relative_to(root)}: expected {expected_language} HTML language")
        route = page.relative_to(root).as_posix().removesuffix("index.html")
        path = route.removeprefix("zh/")
        if path == "404.html":
            path = ""
        else:
            guide_routes.add(path)
            if parsed.canonical != [site_url + route]:
                errors.append(f"{page.relative_to(root)}: incorrect canonical URL")
        routes = {("en", base.path + path), ("zh", base.path + "zh/" + path)}
        if parsed.alternates["link"]:
            errors.append(f"{page.relative_to(root)}: head language links trigger nested sitemap requests")
        if len(parsed.alternates["a"]) != len(routes) or set(parsed.alternates["a"]) != routes:
            errors.append(f"{page.relative_to(root)}: incorrect language menu links")
        for target in parsed.targets:
            url = urlsplit(target)
            if (url.scheme or url.netloc) and not (
                url.netloc == base.netloc and url.path.startswith(base.path)
            ):
                continue
            path = unquote(url.path)
            if path.startswith(base.path):
                resolved = root / path.removeprefix(base.path)
            elif path.startswith("/"):
                errors.append(f"{page.relative_to(root)}: link outside {base.path}: {target}")
                continue
            else:
                resolved = (page.parent / path).resolve() if path else page
            if resolved.is_dir():
                resolved /= "index.html"
            if not resolved.resolve().is_relative_to(root):
                errors.append(f"{page.relative_to(root)}: link leaves site output: {target}")
            elif not resolved.is_file():
                errors.append(f"{page.relative_to(root)}: missing {target}")
            elif url.fragment and resolved.suffix == ".html":
                other = parse(resolved)
                if unquote(url.fragment) not in other.ids:
                    errors.append(f"{page.relative_to(root)}: missing anchor {target}")
    check_indexes(root, site_url, guide_routes, errors)
    english_sources = {p.relative_to(Path("docs")) for p in Path("docs").rglob("*.md")
                       if "zh" not in p.relative_to(Path("docs")).parts and "assets" not in p.parts}
    for relative in english_sources:
        if not (Path("docs/zh") / relative).is_file():
            errors.append(f"Missing Chinese documentation counterpart: {relative}")
        output = relative.with_suffix("") if relative.name != "index.md" else relative.parent
        for locale in ("", "zh"):
            expected = root / locale / output / "index.html"
            if not expected.is_file():
                errors.append(f"Missing generated guide: {expected.relative_to(root)}")
    # GitHub's Markdown renderer cannot traverse an asset-directory symlink.
    # Validate source image paths as well as the generated site's copied assets.
    sources = [Path("README.md"), Path("README.zh-CN.md"), *Path("docs").rglob("*.md")]
    for source in sources:
        for image in re.findall(r'(?:src="|poster="|!\[[^\]]*\]\()([^"\s)]+)', source.read_text()):
            url = urlsplit(image)
            if url.scheme or url.netloc or url.path.startswith("/"):
                continue
            target = Path(os.path.normpath(source.parent / unquote(url.path)))
            if not target.is_file():
                errors.append(f"{source}: missing screenshot {image}")
            elif any(path.is_symlink() for path in (target, *target.parents)):
                errors.append(f"{source}: screenshot traverses a symlink unsupported by GitHub: {image}")
    # Baselines are the published library inventory, excluding the BOM (no API).
    modules = sorted([*Path(".").glob("ai-elements-*/api/*.api"), *Path("harness").glob("*/api/*.api")])
    if not modules:
        errors.append("No published API baselines found")
    for baseline in modules:
        module = root / "api" / baseline.parent.parent
        symbols = [p for p in module.rglob("*.html") if p.name not in ("index.html", "navigation.html")]
        if not symbols:
            errors.append(f"Dokka generated no symbol pages for {baseline.stem}")
    search = root / "api/scripts/pages.json"
    if not search.is_file() or len(json.loads(search.read_text())) < len(modules):
        errors.append("Dokka search index is empty or incomplete")
    if errors:
        raise SystemExit("\n".join(errors))
    print(f"Checked {len(pages)} guide pages and {len(modules)} API modules: links, images, anchors and non-empty symbol output")


if __name__ == "__main__":
    check(Path(sys.argv[1] if len(sys.argv) > 1 else "site"))
