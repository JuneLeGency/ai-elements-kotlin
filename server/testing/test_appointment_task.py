"""The reference appointment uses server-reviewed data and rejects stale actions."""

import unittest
from unittest.mock import patch

import a2ui_appointments


def action(surface, node_id, **context):
    node = next(node for node in surface["components"] if node["id"] == node_id)
    event = node["action"]["event"]
    return {
        "name": event["name"], "surfaceId": surface["surfaceId"], "sourceComponentId": node_id,
        "context": {**event["context"], **context},
    }


class AppointmentTest(unittest.TestCase):
    owner = ("vercel", "appointment-tests")

    def advance(self, submission=None):
        return a2ui_appointments.appointment_response(self.owner, submission)

    def test_selection_and_confirmation_are_validated(self):
        select = self.advance()[0]["createSurface"]
        self.assertEqual([], self.advance(action(select, "review", selection=["invented-slot"])))
        review = self.advance(action(select, "review", selection=["central_am"]))[0]["createSurface"]
        self.assertEqual([], self.advance(action(select, "review", selection=["online_pm"])))
        self.assertEqual([], a2ui_appointments.appointment_response(
            ("vercel", "another-thread"), action(review, "confirm"),
        ))
        edited = self.advance(action(review, "edit"))[0]["createSurface"]
        self.assertNotEqual(select["surfaceId"], edited["surfaceId"])
        self.assertEqual(["central_am"], edited["dataModel"]["selection"])
        review = self.advance(action(edited, "review", selection=["online_pm"]))[0]["createSurface"]
        confirm = action(review, "confirm", selection=["central_am"])
        receipt = self.advance(confirm)[0]["createSurface"]
        summary = next(node["text"] for node in receipt["components"] if node["id"] == "summary")
        self.assertEqual("Online consultation · Wednesday 14:00", summary)
        self.assertEqual([], self.advance(confirm))

    def test_expired_appointment_is_rejected(self):
        select = self.advance()[0]["createSurface"]
        review = action(select, "review", selection=["central_am"])
        with patch("a2ui_appointments.monotonic", return_value=a2ui_appointments.monotonic() + a2ui_appointments.RUN_LIFETIME):
            self.assertEqual([], self.advance(review))
