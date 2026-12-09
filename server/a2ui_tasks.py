"""Reference workflow for the optional A2UI presentation catalog."""

from __future__ import annotations

import csv
import io
from dataclasses import dataclass
from time import monotonic
from uuid import uuid4

from a2ui_demo import BASIC_CATALOG, VERSION

PRESENTATION = "https://junelegency.github.io/ai-elements-kotlin/catalogs/presentation/v1/catalog.json"
ACTIONS = ("report_retry", "report_continue")
RUN_LIFETIME = 900
MAX_RUNS = 128


@dataclass
class ReportRun:
    owner: tuple[str, str]
    expires_at: float
    stage: str = "failed"
    exported_rows: int = 0

    def retry_export(self) -> None:
        # Regenerate only the failed export, using an in-memory sample report.
        report = io.StringIO()
        csv.writer(report).writerows([["item", "count"], ["books", 3], ["maps", 2]])
        report.seek(0)
        self.exported_rows = sum(1 for _ in csv.DictReader(report))
        self.stage = "review"


_runs: dict[str, ReportRun] = {}


def task_response(owner: tuple[str, str], action: object) -> list[dict]:
    """Advance only the server-owned run and expected step of this conversation."""
    if not owner[1]:
        return []
    now = monotonic()
    for expired in [key for key, run in _runs.items() if run.expires_at <= now]:
        del _runs[expired]
    if action is None:
        if len(_runs) >= MAX_RUNS:
            del _runs[next(iter(_runs))]
        run_id = uuid4().hex
        run = ReportRun(owner, now + RUN_LIFETIME)
        _runs[run_id] = run
        return task_surface(run_id, run)
    if not isinstance(action, dict) or not isinstance(action.get("context"), dict):
        return []
    run_id = action["context"].get("runId")
    run = _runs.get(run_id) if isinstance(run_id, str) else None
    if run is None or run.owner != owner or action.get("surfaceId") != surface_id(run_id, run.stage):
        return []
    control = action.get("name"), action.get("sourceComponentId")
    if (run.stage, control) == ("failed", ("report_retry", "export")):
        run.retry_export()
    elif (run.stage, control) == ("review", ("report_continue", "review")):
        run.stage = "complete"
    else:
        return []
    return task_surface(run_id, run)


def surface_id(run_id: str, stage: str) -> str:
    return f"report-{run_id}-{stage}"


def task_surface(run_id: str, run: ReportRun) -> list[dict]:
    """Send a self-contained snapshot for the new chat turn."""
    components = [
        {"id": "root", "component": "TaskProgress", "@catalogId": PRESENTATION,
         "title": "Sample report", "children": ["prepare", "export", "review"]},
        task_step("prepare", "Prepare report", "complete"),
        task_step("export", "Export report", "failed" if run.stage == "failed" else "complete"),
        task_step("review", "Review recipients",
                  {"failed": "pending", "review": "waiting", "complete": "complete"}[run.stage]),
    ]
    if run.stage == "failed":
        components[2]["detail"] = "Sample export interrupted"
        components[2]["action"] = event("report_retry", "Retry report export", run_id)
    else:
        components[2]["detail"] = f"Exported {run.exported_rows} sample records"
    if run.stage == "review":
        components[3]["action"] = event("report_continue", "Confirm report review", run_id)
    elif run.stage == "complete":
        components[3]["detail"] = "Sample review confirmed"
    return [{"version": VERSION, "createSurface": {
        "surfaceId": surface_id(run_id, run.stage), "catalogId": BASIC_CATALOG, "components": components,
    }}]


def task_step(step_id: str, label: str, status: str) -> dict:
    return {"id": step_id, "component": "TaskStep", "@catalogId": PRESENTATION, "label": label, "status": status}


def event(name: str, message: str, run_id: str) -> dict:
    return {"event": {"name": name, "userMessage": message, "context": {"runId": run_id}}}
