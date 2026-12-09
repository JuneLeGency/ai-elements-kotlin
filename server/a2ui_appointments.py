"""Server-owned state for the fictional A2UI appointment flow."""

from __future__ import annotations

from dataclasses import dataclass
from time import monotonic
from uuid import uuid4

from a2ui_demo import BASIC_CATALOG, VERSION

ACTIONS = ("appointment_review", "appointment_confirm", "appointment_edit")
APPOINTMENTS = {
    "central_am": ("Central studio", "Tuesday 10:00"),
    "central_pm": ("Central studio", "Tuesday 15:30"),
    "online_pm": ("Online consultation", "Wednesday 14:00"),
}
RUN_LIFETIME = 900
MAX_RUNS = 128


@dataclass
class AppointmentRun:
    owner: tuple[str, str]
    expires_at: float
    stage: str = "select"
    selection: str | None = None
    revision: int = 0

    def surface_id(self, run_id: str) -> str:
        return f"appointment-{run_id}-{self.revision}"

    def advance(self, stage: str) -> None:
        self.stage = stage
        self.revision += 1


_runs: dict[str, AppointmentRun] = {}


def appointment_response(owner: tuple[str, str], action: object) -> list[dict]:
    if not owner[1]:
        return []
    now = monotonic()
    for expired in [key for key, run in _runs.items() if run.expires_at <= now]:
        del _runs[expired]
    if action is None:
        if len(_runs) >= MAX_RUNS:
            del _runs[next(iter(_runs))]
        run_id = uuid4().hex
        run = AppointmentRun(owner, now + RUN_LIFETIME)
        _runs[run_id] = run
        return appointment_surface(run_id, run)
    if not isinstance(action, dict) or not isinstance(action.get("context"), dict):
        return []
    context = action["context"]
    run_id = context.get("runId")
    run = _runs.get(run_id) if isinstance(run_id, str) else None
    if run is None or run.owner != owner or action.get("surfaceId") != run.surface_id(run_id):
        return []
    control = run.stage, action.get("name"), action.get("sourceComponentId")
    if control == ("select", "appointment_review", "review"):
        selection = context.get("selection")
        if (not isinstance(selection, list) or len(selection) != 1
                or not isinstance(selection[0], str) or selection[0] not in APPOINTMENTS):
            return []
        run.selection = selection[0]
        run.advance("review")
    elif control == ("review", "appointment_edit", "edit"):
        run.advance("select")
    elif control == ("review", "appointment_confirm", "confirm"):
        run.advance("complete")
    else:
        return []
    return appointment_surface(run_id, run)


def appointment_surface(run_id: str, run: AppointmentRun) -> list[dict]:
    children = ["title", "notice"]
    components = [
        {"id": "root", "component": "Card", "child": "body"},
        {"id": "body", "component": "Column", "children": children},
        text("title", {"select": "Choose a sample appointment", "review": "Review your appointment",
                       "complete": "Sample appointment confirmed"}[run.stage]),
        text("notice", "Simulation only. No real booking is made."),
    ]
    if run.stage == "select":
        children.extend(["selection", "review"])
        components.append({
            "id": "selection", "component": "ChoicePicker", "label": "Available appointments",
            "variant": "mutuallyExclusive", "displayStyle": "chips", "value": {"@path": "/selection"},
            "options": [{"label": f"{site} · {slot}", "value": key} for key, (site, slot) in APPOINTMENTS.items()],
        })
        label, review = button("review", "Review sample appointment", "appointment_review", {
            "runId": run_id, "selection": {"@path": "/selection"},
        })
        review["@checks"] = [{
            "condition": {"@call": "required", "args": {"value": {"@path": "/selection"}}},
            "message": "Choose a time before reviewing.",
        }]
        components.extend([label, review])
    else:
        children.append("summary")
        site, slot = APPOINTMENTS[run.selection]
        components.append(text("summary", f"{site} · {slot}"))
        if run.stage == "review":
            children.extend(["edit", "confirm"])
            components.extend(button("edit", "Edit sample appointment", "appointment_edit", {"runId": run_id}))
            components.extend(button("confirm", "Confirm sample appointment", "appointment_confirm", {"runId": run_id}))
    return [{"version": VERSION, "createSurface": {
        "surfaceId": run.surface_id(run_id), "catalogId": BASIC_CATALOG, "components": components,
        "dataModel": {"selection": [run.selection] if run.selection else []},
    }}]


def text(node: str, label: str) -> dict:
    return {"id": node, "component": "Text", "text": label}


def button(node: str, label: str, action_name: str, context: dict) -> list[dict]:
    return [
        text(f"{node}_label", label),
        {"id": node, "component": "Button", "child": f"{node}_label",
         "action": {"event": {"name": action_name, "userMessage": label, "context": context}}},
    ]
