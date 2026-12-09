"""Check that the attachment request acknowledges only a valid inline PDF on the current turn."""

import base64
import unittest

import a2ui_attachments as attachments


class SupportingPdfTest(unittest.TestCase):
    pdf = base64.b64encode(b"%PDF-1.4\n%%EOF").decode()

    def test_standard_inline_document_is_accepted_for_both_protocols(self):
        agui = {"role": "user", "content": [{"type": "document", "source": {
            "type": "data", "value": self.pdf, "mimeType": "application/pdf",
        }}]}
        ai_sdk = {"role": "user", "parts": [{"type": "file", "url": "data:application/pdf;base64," + self.pdf,
                                             "mediaType": "application/pdf"}]}
        self.assertTrue(attachments.supplied_pdf({"messages": [agui]}, "agui"))
        self.assertTrue(attachments.supplied_pdf({"messages": [ai_sdk]}, "vercel"))
        ai_sdk["parts"][0]["url"] = "https://example.com/report.pdf"
        self.assertFalse(attachments.supplied_pdf({"messages": [ai_sdk]}, "vercel"))

    def test_old_attachment_and_invalid_data_do_not_produce_receipt(self):
        self.assertFalse(attachments.valid_pdf("not-base64"))
        self.assertFalse(attachments.valid_pdf(base64.b64encode(b"Not a PDF").decode()))
        url = f"data:{attachments.PDF_TYPE};base64,{self.pdf}"
        messages = [
            {"role": "user", "parts": [{"type": "file", "url": url, "mediaType": attachments.PDF_TYPE}]},
            {"role": "user", "parts": [{"type": "text", "text": "Next turn"}]},
        ]
        self.assertFalse(attachments.supplied_pdf({"messages": messages}, "vercel"))
        request = attachments.attachment_surface(None, False)[0]["createSurface"]
        action = {"name": attachments.ACTION, "sourceComponentId": "attach", "surfaceId": request["surfaceId"]}
        self.assertEqual([], attachments.attachment_surface(action, False))
        receipt = attachments.attachment_surface(action, True)[0]["createSurface"]
        self.assertTrue(any(c.get("text") == "Supporting PDF received" for c in receipt["components"]))
