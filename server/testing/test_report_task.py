"""Checks that only the expected report step and conversation can advance a demo run."""

import unittest
from unittest.mock import patch

import a2ui_tasks


class ReportTaskTest(unittest.TestCase):
    def test_rejects_wrong_owner_action_replays_and_expired_tasks(self):
        owner = ("agui", "report-thread")
        started = a2ui_tasks.task_response(owner, None)[0]["createSurface"]
        retry = {
            "name": "report_retry",
            "surfaceId": started["surfaceId"],
            "sourceComponentId": "export",
            "context": started["components"][2]["action"]["event"]["context"],
        }
        self.assertEqual([], a2ui_tasks.task_response(("agui", "another-thread"), retry))
        self.assertEqual([], a2ui_tasks.task_response(owner, {**retry, "sourceComponentId": "prepare"}))
        review = a2ui_tasks.task_response(owner, retry)[0]["createSurface"]
        self.assertEqual("Exported 2 sample records", review["components"][2]["detail"])
        self.assertEqual("waiting", review["components"][3]["status"])
        self.assertEqual([], a2ui_tasks.task_response(owner, retry))

        confirm = {
            "name": "report_continue",
            "surfaceId": review["surfaceId"],
            "sourceComponentId": "review",
            "context": review["components"][3]["action"]["event"]["context"],
        }
        with patch("a2ui_tasks.monotonic", return_value=a2ui_tasks.monotonic() + a2ui_tasks.RUN_LIFETIME):
            self.assertEqual([], a2ui_tasks.task_response(owner, confirm))
