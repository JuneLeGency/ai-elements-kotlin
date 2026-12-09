"""A2UI v1.0 surfaces for the demo (https://a2ui.org), and the user actions that come back.

The messages follow the A2UI v1.0 envelope and Basic Catalog; `record_fixtures.py` validates them
with the official `a2ui-core` SDK. Each protocol carries them on its A2UI binding:

- AG-UI: an `a2ui-surface` ACTIVITY_SNAPSHOT with `a2ui_operations` (as `@ag-ui/a2ui-middleware`);
  a user action returns in `RunAgentInput.forwardedProps.a2uiAction.userAction`.
- AI SDK: a `data-a2ui` part; a user action returns as a `data-a2ui` part of the user message.
- A2A: a DataPart with `metadata.mimeType = "application/a2ui+json"` (A2UI A2A extension), both ways;
  the concierge's card lists the extension.
"""

from __future__ import annotations

from datetime import date
from typing import Any

VERSION = "1.0"
BASIC_CATALOG = "https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json"
MEDIA_TYPE = "application/a2ui+json"
A2A_EXTENSION = "https://a2ui.org/a2a-extension/a2ui/v1.0"


def booking_form(city: str) -> list[dict[str, Any]]:
    """A hotel booking form: name, date and room, and a Book button that sends them back."""
    surface = f"booking-{city.lower().replace(' ', '-')}"
    components = [
        {"id": "root", "component": "Card", "child": "form"},
        {"id": "form", "component": "Column", "children": ["title", "subtitle", "guest", "date", "room", "actions"]},
        {"id": "title", "component": "Text", "text": {"call": "formatString", "args": {"value": "## Stay in ${/city}"}}},
        {"id": "subtitle", "component": "Text", "text": "Hotel Lumen · from $180 / night", "variant": "caption"},
        {"id": "guest", "component": "TextField", "label": "Guest name", "value": {"path": "/booking/guest"},
         "checks": [{"condition": {"call": "required", "args": {"value": {"path": "/booking/guest"}}}, "message": "Enter the guest's name"}]},
        {"id": "date", "component": "DateTimeInput", "label": "Check-in", "value": {"path": "/booking/date"}, "enableDate": True},
        {"id": "room", "component": "ChoicePicker", "label": "Room", "variant": "mutuallyExclusive", "displayStyle": "chips",
         "options": [{"label": "Standard", "value": "standard"}, {"label": "Deluxe", "value": "deluxe"}, {"label": "Suite", "value": "suite"}],
         "value": {"path": "/booking/room"}},
        {"id": "actions", "component": "Row", "children": ["book"], "justify": "end"},
        {"id": "book_label", "component": "Text", "text": "Book"},
        {"id": "book", "component": "Button", "child": "book_label", "variant": "primary",
         "checks": [{"condition": {"call": "required", "args": {"value": {"path": "/booking/guest"}}}, "message": "Enter the guest's name"}],
         "action": {"event": {"name": "book_hotel", "userMessage": {"call": "formatString", "args": {"value": "Book Hotel Lumen for ${/booking/guest}"}},
                              "context": {"city": {"path": "/city"}, "guest": {"path": "/booking/guest"}, "date": {"path": "/booking/date"}, "room": {"path": "/booking/room"}}}}},
    ]
    return [
        {"version": VERSION, "createSurface": {"surfaceId": surface, "catalogId": BASIC_CATALOG, "sendDataModel": True}},
        {"version": VERSION, "updateComponents": {"surfaceId": surface, "components": components}},
        {"version": VERSION, "updateDataModel": {"surfaceId": surface, "value": {"city": city, "booking": {"guest": "", "date": "2026-10-01", "room": ["deluxe"]}}}},
    ]


def action_from_agui(body: dict[str, Any]) -> dict[str, Any] | None:
    """The A2UI user action of an AG-UI run (`forwardedProps.a2uiAction.userAction`)."""
    return ((body.get("forwardedProps") or {}).get("a2uiAction") or {}).get("userAction")


def action_from_ui_messages(body: dict[str, Any]) -> dict[str, Any] | None:
    """The A2UI user action in the latest AI SDK user message (a `data-a2ui` part)."""
    for message in reversed(body.get("messages") or []):
        if message.get("role") != "user":
            continue
        for part in message.get("parts") or []:
            if part.get("type") == "data-a2ui":
                return next((m["action"] for m in part.get("data") or [] if isinstance(m, dict) and "action" in m), None)
        return None
    return None


def a2a_part(messages: list[dict[str, Any]]):
    """An A2A DataPart carrying A2UI messages (A2UI A2A extension §"Data encoding")."""
    from a2a.types import Part
    from google.protobuf import struct_pb2
    from google.protobuf.json_format import ParseDict

    return Part(data=ParseDict(messages, struct_pb2.Value()), metadata=ParseDict({"mimeType": MEDIA_TYPE}, struct_pb2.Struct()))


def action_from_a2a(message: dict[str, Any]) -> dict[str, Any] | None:
    """The A2UI user action in an A2A message (as JSON): an `application/a2ui+json` DataPart."""
    for part in message.get("parts") or []:
        if (part.get("metadata") or {}).get("mimeType") == MEDIA_TYPE:
            return next((m["action"] for m in part.get("data") or [] if isinstance(m, dict) and "action" in m), None)
    return None


def booking_from_action(action: object) -> tuple[str, str, str] | None:
    """Validate the demo form submission at the business boundary."""
    if not isinstance(action, dict) or action.get("name") != "book_hotel":
        return None
    surface = action.get("surfaceId")
    if not isinstance(surface, str) or not surface.startswith("booking-") or action.get("sourceComponentId") != "book":
        return None
    context = action.get("context")
    if not isinstance(context, dict):
        return None
    guest, check_in, room = (context.get(key) for key in ("guest", "date", "room"))
    if not isinstance(guest, str) or not guest.strip() or len(guest) > 120:
        return None
    if not isinstance(check_in, str):
        return None
    try:
        if date.fromisoformat(check_in).isoformat() != check_in:
            return None
    except ValueError:
        return None
    if not isinstance(room, list) or len(room) != 1 or room[0] not in ("standard", "deluxe", "suite"):
        return None
    return guest.strip(), check_in, room[0]


# Fixed fictional records used by the offline agent. No customer or market data.
FINANCE_EXAMPLES = {
    "stock": ("股票 · 星河科技（DEMO）", "模拟行情 ¥42.80 · 较昨收 +¥0.80", "昨收 ¥42.00 · 今日区间 ¥41.90–43.20"),
    "fund": ("理财 · 示例净值型产品", "单位净值 1.0320 · 模拟持有 1,000 份", "模拟持仓价值 ¥1,032.00 · 净值会波动"),
    "deposit": ("银行存单 · 示例定期存款", "本金 ¥10,000 · 一年期 · 固定年利率 1.50%", "示例按单利计息：到期利息 ¥150.00，本息合计 ¥10,150.00"),
}


def finance_card(kind: str, *, detail: bool = False) -> list[dict[str, Any]]:
    title, summary, explanation = FINANCE_EXAMPLES[kind]
    surface = f"finance-{kind}" + ("-detail" if detail else "")
    children = ["title", "summary", "notice", "details" if detail else "more"]
    components = [
        {"id": "root", "component": "Card", "child": "body"},
        {"id": "body", "component": "Column", "children": children},
        {"id": "title", "component": "Text", "text": title},
        {"id": "summary", "component": "Text", "text": summary},
        {"id": "notice", "component": "Text", "text": "虚构数据 · 仅供界面演示", "variant": "caption"},
    ]
    if detail:
        components.append({"id": "details", "component": "Text", "text": explanation})
        if kind == "deposit":
            children.extend(["mode", "review"])
            components.extend([
                {"id": "mode", "component": "ChoicePicker", "label": "到期处理（模拟）",
                 "variant": "mutuallyExclusive", "displayStyle": "chips", "value": {"path": "/mode"},
                 "options": [{"label": label, "value": mode} for mode, label in MATURITY_MODES.items()]},
                {"id": "review_label", "component": "Text", "text": "核对到期方式"},
                maturity_button("review", "核对到期方式", "finance_review"),
            ])
    else:
        components.extend([
            {"id": "label", "component": "Text", "text": "查看详情"},
            {"id": "more", "component": "Button", "child": "label", "action": {"event": {
                "name": "finance_details", "userMessage": "查看金融卡片详情", "context": {"kind": kind},
            }}},
        ])
    return [
        {"version": VERSION, "createSurface": {"surfaceId": surface, "catalogId": BASIC_CATALOG}},
        {"version": VERSION, "updateComponents": {"surfaceId": surface, "components": components}},
    ]

MATURITY_MODES = {"cash": "转入活期", "renew": "续存本金"}
MATURITY_SURFACE = "finance-deposit-detail"


def maturity_button(component_id: str, label: str, name: str) -> dict[str, Any]:
    # The label node is declared by the caller.
    return {"id": component_id, "component": "Button", "child": f"{component_id}_label",
            "action": {"event": {"name": name, "userMessage": label,
                                 "context": {"mode": {"path": "/mode"}}}}}


def maturity_response(action: dict[str, Any]) -> list[dict[str, Any]]:
    """Return a self-contained review or receipt for the next chat turn."""
    name = action.get("name")
    source = action.get("sourceComponentId")
    surface = action.get("surfaceId")
    review = (name, source, surface) == ("finance_review", "review", MATURITY_SURFACE)
    confirm = (name, source, surface) == ("finance_confirm", "confirm", "finance-deposit-review")
    if not (review or confirm):
        return []
    context = action.get("context")
    modes = context.get("mode") if isinstance(context, dict) else None
    mode = modes[0] if isinstance(modes, list) and len(modes) == 1 else None
    label = MATURITY_MODES.get(mode) if isinstance(mode, str) else None
    if label is None:
        return []
    surface = "finance-deposit-review" if review else "finance-deposit-receipt"
    children = ["feedback"]
    components = [
        {"id": "root", "component": "Card", "child": "body"},
        {"id": "body", "component": "Column", "children": children},
        {"id": "feedback", "component": "Text", "text":
            f"请核对：示例存单到期后{label}。" if review else f"模拟提交成功：{label}。"},
    ]
    if review:
        children.append("confirm")
        components.extend([
            {"id": "confirm_label", "component": "Text", "text": "确认到期方式"},
            {"id": "confirm", "component": "Button", "child": "confirm_label", "action": {"event": {
                "name": "finance_confirm", "userMessage": "确认到期方式", "context": {"mode": modes},
            }}},
        ])
    return [
        {"version": VERSION, "createSurface": {"surfaceId": surface, "catalogId": BASIC_CATALOG}},
        {"version": VERSION, "updateComponents": {"surfaceId": surface, "components": components}},
    ]
