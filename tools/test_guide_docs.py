"""Offline checks for the two-language GitHub Pages build. No Gradle or Zensical needed."""
from pathlib import Path
from runpy import run_path
from tempfile import TemporaryDirectory
from unittest.mock import patch
import os
import unittest


TOOLS = Path(__file__).resolve().parent
builder = run_path(str(TOOLS / "build-guides.py"))
validate = run_path(str(TOOLS / "check-docs.py"))["check"]
BASE = "https://example.org/products/kotlin/"


def write(name, text=""):
    path = Path(name)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text)
    return path


class GuideDocsTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.addCleanup(os.chdir, Path.cwd())
        os.chdir(temp.name)

    def test_staging_keeps_source_media_paths_and_skips_the_assets_symlink(self):
        source = write("docs/zh/guides/demo.md", "![demo](../../assets/demo.webp)")
        write("docs/assets/demo.webp")
        Path("docs/zh/assets").symlink_to("../assets", target_is_directory=True)
        write("zensical.zh.toml", 'docs_dir = "docs/zh"\nlogo = "assets/logo.svg"\n')

        def compile_chinese(command, check):
            self.assertTrue(check)
            self.assertIn("--strict", command)
            config = Path(command[command.index("-f") + 1])
            stage = config.parent
            self.assertIn(BASE + "assets/logo.svg", config.read_text())
            self.assertFalse((stage / "docs/assets").exists())
            self.assertIn(BASE + "assets/demo.webp", (stage / "docs/guides/demo.md").read_text())
            write(stage / "site/zh/index.html", "compiled")

        with patch("subprocess.run", side_effect=compile_chinese):
            builder["build_chinese"](BASE)
        self.assertEqual("![demo](../../assets/demo.webp)", source.read_text())
        self.assertEqual("compiled", Path("site/zh/index.html").read_text())

    def test_nested_language_links_and_shared_media_under_a_custom_prefix(self):
        write("zensical.toml", f'site_url = "{BASE}"')
        write("README.md")
        write("README.zh-CN.md")
        write("ai-elements-sample/api/ai-elements-sample.api")
        write("site/api/scripts/pages.json", "[{}]")
        write("site/api/ai-elements-sample/symbol.html")
        write("site/assets/guide.css")
        write("site/assets/demo.webp")
        embedded = write("site/zh/assets/widget/index.html", '<a href="/" hreflang="en">Embedded</a>')
        for language, prefix in (("en", ""), ("zh", "zh/")):
            write(f"docs/{prefix}guides/demo.md")
            write(f"site/{prefix}search.json", '{"config":{"lang":["' + language + '"]},"items":[{}]}')
            write(f"site/{prefix}sitemap.xml", '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">'
                  f'<url><loc>{BASE}{prefix}</loc></url><url><loc>{BASE}{prefix}guides/demo/</loc></url></urlset>')
            links = "".join(
                f'<link href="/" rel="alternate" hreflang="{code}"><a class="md-select__link" hreflang="{code}" href="/"></a>'
                for code in ("en", "zh")
            )
            body = f'<html lang="{language}">{links}<link rel="stylesheet" href="{BASE}assets/guide.css">'
            body += '<a href="https://example.com/terms" hreflang="en">Terms</a>'
            write(f"site/{prefix}index.html", body + f'<link rel="canonical" href="{BASE}{prefix}">')
            write(f"site/{prefix}404.html", body)
            write(f"site/{prefix}guides/demo/index.html", body + f'<link rel="canonical" href="{BASE}{prefix}guides/demo/">'
                  f'<video poster="{BASE}assets/demo.webp"></video>')
        builder["link_languages"](Path("site"), BASE)
        validate(Path("site"))
        nested = Path("site/zh/guides/demo/index.html")
        html = nested.read_text()
        self.assertIn('poster="../../../assets/demo.webp"', html)
        self.assertIn('href="https://example.com/terms"', html)
        self.assertEqual(1, html.count('href="/products/kotlin/guides/demo/"'))
        self.assertNotIn('rel="alternate"', html)
        self.assertEqual(2, len(list(Path("site").rglob("sitemap.xml"))))
        self.assertIn(f'hreflang="en" href="{BASE}guides/demo/"', Path("site/zh/sitemap.xml").read_text())
        self.assertIn('href="/products/kotlin/assets/guide.css"', Path("site/zh/404.html").read_text())
        self.assertIn('href="/"', embedded.read_text())

        # Both mistaken home links and root-relative media can exist on disk but fail on Pages.
        nested.write_text(html.replace("/products/kotlin/guides/demo/", "/products/kotlin/")
                          .replace("../../../assets/guide.css", "/assets/guide.css")
                          .replace("demo.webp", "missing.webp") + '<link rel="alternate" hreflang="en" href="/">')
        sitemap = Path("site/zh/sitemap.xml")
        sitemap.write_text(sitemap.read_text().replace(BASE + "guides/demo/", BASE))
        write("site/search.json", '{"config":{"lang":["zh"]},"items":[]}')
        with self.assertRaises(SystemExit) as failure:
            validate(Path("site"))
        for problem in ("language menu", "nested sitemap", "sitemap language", "search index", "link outside", "missing.webp"):
            self.assertIn(problem, str(failure.exception))
