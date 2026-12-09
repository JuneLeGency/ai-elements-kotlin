"""Reference PDF request. The file travels in the transport's standard user message."""

from __future__ import annotations

import base64
from binascii import Error as Base64Error
from uuid import uuid4

from a2ui_demo import BASIC_CATALOG, VERSION

ACTION = "attach_supporting_pdf"
PDF_TYPE = "application/pdf"
MAX_BYTES = 4 * 1024 * 1024


def supplied_pdf(body: dict, protocol: str) -> bool:
    """Recognize a bounded inline PDF on the latest user turn without fetching URLs."""
    latest = next((item for item in reversed(body.get("messages") or [])
                   if isinstance(item, dict) and item.get("role") == "user"), {})
    entries = latest.get("content") if protocol == "agui" else latest.get("parts")
    if not isinstance(entries, list):
        return False
    for entry in entries:
        if not isinstance(entry, dict):
            continue
        if protocol == "agui" and entry.get("type") == "document":
            source = entry.get("source")
            if isinstance(source, dict) and source.get("type") == "data" and source.get("mimeType") == PDF_TYPE:
                if valid_pdf(source.get("value")):
                    return True
        elif protocol == "vercel" and entry.get("type") == "file" and entry.get("mediaType") == PDF_TYPE:
            url = entry.get("url")
            prefix = f"data:{PDF_TYPE};base64,"
            if isinstance(url, str) and url.startswith(prefix) and valid_pdf(url[len(prefix):]):
                return True
    return False


def valid_pdf(encoded: object) -> bool:
    if not isinstance(encoded, str) or len(encoded) > 4 * ((MAX_BYTES + 2) // 3):
        return False
    try:
        data = base64.b64decode(encoded, validate=True)
    except (Base64Error, ValueError):
        return False
    return len(data) <= MAX_BYTES and data.startswith(b"%PDF-")


def attachment_surface(action: object, has_pdf: bool) -> list[dict]:
    if action is not None:
        if not isinstance(action, dict) or action.get("name") != ACTION or action.get("sourceComponentId") != "attach":
            return []
        surface = action.get("surfaceId")
        if not isinstance(surface, str) or not surface.startswith("supporting-pdf-") or not has_pdf:
            return []
    accepted = action is not None
    children = ["title", "note"]
    components = [
        {"id": "root", "component": "Card", "child": "body"},
        {"id": "body", "component": "Column", "children": children},
        {"id": "title", "component": "Text", "text": "Supporting PDF received" if accepted else "Attach a supporting PDF"},
        {"id": "note", "component": "Text", "text": "The demo received a PDF and did not store its contents."
         if accepted else "Choose a PDF up to 4 MB to send to this demo agent."},
    ]
    if action is None:
        children.append("attach")
        components.extend([
            {"id": "attach_label", "component": "Text", "text": "Choose and send PDF"},
            {"id": "attach", "component": "Button", "child": "attach_label",
             "action": {"event": {"name": ACTION, "userMessage": "Send supporting PDF"}}},
        ])
    return [{"version": VERSION, "createSurface": {
        "surfaceId": f"supporting-pdf-{uuid4().hex}", "catalogId": BASIC_CATALOG, "components": components,
    }}]
