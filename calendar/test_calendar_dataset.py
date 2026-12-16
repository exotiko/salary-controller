"""Offline integrity checks for bundled salary-controller calendar data."""

import json
import unittest
from datetime import date
from pathlib import Path

from business_days import evaluate_day, load_dataset, previous_business_day


DATASET = Path(__file__).with_name("manaus-2027.json")


class CalendarDatasetTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.data = json.loads(DATASET.read_text(encoding="utf-8"))

    def test_dataset_has_explicit_manaus_2027_coverage(self):
        self.assertEqual(self.data["timeZone"], "America/Manaus")
        self.assertEqual(self.data["coverage"]["year"], 2027)
        self.assertEqual(self.data["coverage"]["start"], "2027-01-01")
        self.assertEqual(self.data["coverage"]["end"], "2027-12-31")
        self.assertIn("user-selected-workplace-calendar", self.data["coverage"]["status"])

    def test_every_entry_is_auditable_and_within_coverage(self):
        source_ids = {source["sourceId"] for source in self.data["sources"]}
        entry_ids = set()
        for entry in self.data["entries"]:
            self.assertNotIn(entry["entryId"], entry_ids)
            entry_ids.add(entry["entryId"])
            parsed = date.fromisoformat(entry["date"])
            self.assertEqual(parsed.year, 2027)
            self.assertIn(entry["sourceId"], source_ids)
            self.assertTrue(entry["name"])
            self.assertTrue(entry["sourceCategory"])
            self.assertTrue(entry["reviewStatus"])
            self.assertEqual(entry["businessDayEffect"], "exclude_if_selected")

    def test_source_conflicts_are_not_silently_resolved(self):
        by_id = {entry["entryId"]: entry for entry in self.data["entries"]}
        self.assertEqual(by_id["tiradentes-national"]["date"], "2027-04-21")
        self.assertEqual(by_id["tiradentes-moved"]["date"], "2027-04-23")
        self.assertEqual(by_id["tiradentes-national"]["businessDayEffect"], "exclude_if_selected")
        self.assertEqual(by_id["tiradentes-moved"]["businessDayEffect"], "exclude_if_selected")
        self.assertEqual(by_id["ash-wednesday"]["businessDayEffect"], "exclude_if_selected")
        self.assertEqual(len(self.data["knownIssues"]), 4)

    def test_source_summary_is_preserved(self):
        self.assertEqual(self.data["summaryFromSource"]["nationalHolidayCount"], 10)
        self.assertEqual(self.data["summaryFromSource"]["bridgeDayCount"], 8)
        self.assertEqual(self.data["summaryFromSource"]["daysInYear"], 365)

    def test_calendar_evaluation_is_offline_and_honors_selected_source_scope(self):
        workplace = load_dataset(DATASET)
        self.assertFalse(evaluate_day(date(2027, 2, 9), workplace, selected_scope="user-selected-workplace")["businessDay"])
        self.assertFalse(evaluate_day(date(2027, 2, 10), workplace, selected_scope="user-selected-workplace")["businessDay"])
        self.assertFalse(evaluate_day(date(2027, 4, 21), workplace, selected_scope="user-selected-workplace")["businessDay"])
        self.assertFalse(evaluate_day(date(2027, 4, 23), workplace, selected_scope="user-selected-workplace")["businessDay"])
        self.assertFalse(evaluate_day(date(2027, 2, 8), workplace, selected_scope="user-selected-workplace")["businessDay"])
        self.assertEqual(evaluate_day(date(2027, 2, 9), workplace, selected_scope="manaus-municipal-administration")["status"], "scope-not-selected")
        self.assertTrue(evaluate_day(date(2027, 2, 11), workplace, selected_scope="user-selected-workplace")["businessDay"])
        self.assertEqual(evaluate_day(date(2028, 1, 3), workplace, selected_scope="user-selected-workplace")["status"], "outside-coverage")

    def test_backward_adjustment_stops_at_uncertain_dates(self):
        workplace = load_dataset(DATASET)
        result = previous_business_day(date(2027, 4, 23), workplace, selected_scope="user-selected-workplace")
        self.assertEqual(result["date"], "2027-04-22")
        result = previous_business_day(date(2027, 2, 9), workplace, selected_scope="user-selected-workplace")
        self.assertEqual(result["date"], "2027-02-05")


if __name__ == "__main__":
    unittest.main()