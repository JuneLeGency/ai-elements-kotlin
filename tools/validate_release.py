#!/usr/bin/env python3
"""Fail closed before any release side effects. Run from the repository root."""
import re
import sys
from pathlib import Path


def validate(tag: str, properties: str, changelog: str) -> str:
    if not re.fullmatch(r"v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)", tag):
        raise ValueError("Expected a stable vX.Y.Z tag")
    version = tag[1:]
    if re.findall(r"^VERSION_NAME=(.+)$", properties, re.M) != [version]:
        raise ValueError("VERSION_NAME must exactly match the tag (no SNAPSHOT)")
    heading = f"## {version}"
    if changelog.splitlines().count(heading) != 1:
        raise ValueError("Expected exactly one final CHANGELOG heading: " + heading)
    section = changelog.split(heading + "\n", 1)[1].split("\n## ", 1)[0]
    if not section.strip():
        raise ValueError("Release notes must not be empty")
    return version


def validate_docs(version: str, documents: dict[str, str]) -> None:
    for name, text in documents.items():
        coordinates = re.findall(r'io\.github\.junelegency:ai-elements-bom:([^"\s)]+)', text)
        if not coordinates or set(coordinates) != {version}:
            raise ValueError(f"{name}: BOM coordinates must use release {version}")
        scheduler_coordinates = re.findall(r'io\.github\.junelegency:ai-elements-scheduler-bom:([^"\s)]+)', text)
        if scheduler_coordinates and set(scheduler_coordinates) != {version}:
            raise ValueError(f"{name}: scheduler BOM coordinates must use release {version}")
        if "-SNAPSHOT" in text:
            raise ValueError(f"{name}: remove lingering SNAPSHOT references before release")
        if "not released yet" in text.lower() or "尚未公开发布" in text:
            raise ValueError(f"{name}: remove the unreleased installation notice")


def validate_index_docs(version: str, documents: dict[str, str]) -> None:
    expected_apk = f"releases/download/v{version}/ai-elements-demo-{version}.apk"
    expected_tag = f"releases/tag/v{version}"
    for name, text in documents.items():
        apks = re.findall(r"releases/download/v[^/\s)]+/ai-elements-demo-[^\s)]+\.apk", text)
        if not apks or set(apks) != {expected_apk}:
            raise ValueError(f"{name}: demo APK link must target {expected_apk}")
        tags = re.findall(r"releases/tag/v[^\s)]+", text)
        if not tags or set(tags) != {expected_tag}:
            raise ValueError(f"{name}: release tag link must target {expected_tag}")


if __name__ == "__main__":
    try:
        version = validate(sys.argv[1], Path("gradle.properties").read_text(), Path("CHANGELOG.md").read_text())
        validate_docs(version, {name: re.sub(r'--8<-- "(tools/doc-snippets/[^"]+)"',
                         lambda match: Path(match[1]).read_text(), Path(name).read_text()) for name in (
            "README.md", "README.zh-CN.md", "docs/getting-started/installation.md", "docs/zh/getting-started/installation.md",
        )})
        validate_index_docs(version, {name: Path(name).read_text() for name in (
            "docs/index.md", "docs/zh/index.md",
        )})
    except (IndexError, ValueError) as error:
        sys.exit(str(error))
