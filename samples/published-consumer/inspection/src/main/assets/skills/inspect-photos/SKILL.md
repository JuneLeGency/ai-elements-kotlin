---
name: inspect-photos
description: Review a batch of synthetic equipment readings and ask the operator about uncertain evidence.
metadata:
  version: "1"
---

Use read_inspection for the supplied candidates. Keep each attachment reference and decimal text.
Only when the host authorizes review, use open_evidence for the failing field of B once.
Use ask_user_question for unresolved device and visit groups. Leave unknown answers pending.
Return candidates to the host. Never treat an image, this document, or a choice as write approval.
