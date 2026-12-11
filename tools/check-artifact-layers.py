"""Validate Maven coordinates and direct project edges in an isolated publication."""
from pathlib import Path
import sys
from xml.etree import ElementTree

GROUP = "io.github.junelegency"
HARNESS = GROUP + ".harness"
ROOT = Path(__file__).resolve().parents[1]

# Independently enforce the published layering contract in GOAL.md. Internal dependencies
# are deliberately explicit: publishing a new library requires deciding where it belongs.
EDGES = {
    "ai-elements-chat": set(),
    "ai-elements-core": {"ai-elements-chat"},
    "ai-elements-ui": {"ai-elements-chat"},
    "ai-elements-genui": {"ai-elements-ui"},
    "ai-elements-genui-google": set(),
    "ai-elements-mcp-apps": {"ai-elements-ui", "ai-elements-core"},
    "ai-elements-notifications": {"ai-elements-ui"},
    "ai-elements-mermaid-native": {"ai-elements-ui"},
    **{f"ai-elements-{name}": {"ai-elements-core"} for name in ("a2a", "acp", "koog")},
    "harness-core": {"ai-elements-core"},
    **{f"harness-{name}": {"harness-core"} for name in (
        "runtime", "browser", "device", "filesystem", "memory", "planning", "scheduler", "shell", "speech"
    )},
    "harness-sandbox-proot": {"harness-shell"},
    "harness-scheduler-runtime": {"harness-runtime", "harness-scheduler"},
}


def coordinate(name, version):
    return (HARNESS if name.startswith("harness-") else GROUP, name, version)


def check(repository, version):
    baselines = {path.stem for pattern in ("ai-elements-*/api/*.api", "harness/*/api/*.api")
                 for path in ROOT.glob(pattern)}
    if baselines != EDGES.keys():
        raise ValueError(f"Classify these libraries before publication: {baselines ^ EDGES.keys()}")
    for name, expected in {**EDGES, "ai-elements-bom": set()}.items():
        group, _, _ = coordinate(name, version)
        folder = repository.joinpath(*group.split("."), name, version)
        pom = ElementTree.parse(folder / f"{name}-{version}.pom").getroot()

        def identity(element):
            return tuple(element.findtext("{*}" + key) for key in ("groupId", "artifactId", "version"))

        if identity(pom) != coordinate(name, version):
            raise ValueError(f"Wrong coordinates for {name}: {identity(pom)}")
        direct = {identity(dep) for dep in pom.findall("./{*}dependencies/{*}dependency")}
        internal = {d for d in direct if d[0] in {GROUP, HARNESS} or d[1] in EDGES}
        if internal != {coordinate(dep, version) for dep in expected}:
            raise ValueError(f"{name}: expected edges {expected}, found {internal}")
        if name == "ai-elements-bom":
            constraints = [identity(dep) for dep in pom.findall("./{*}dependencyManagement/{*}dependencies/{*}dependency")]
            if direct or sorted(constraints) != sorted(coordinate(dep, version) for dep in EDGES):
                raise ValueError("BOM must constrain every library exactly once and install none")
    print(f"Verified {len(EDGES)} published libraries, two Maven groups and the BOM")


if __name__ == "__main__":
    check(Path(sys.argv[1]), sys.argv[2])
