"""Offline evaluation of salary business dates against a selected calendar."""

from __future__ import annotations

import json
from datetime import date, timedelta
from pathlib import Path
from typing import Any


def load_dataset(path: str | Path) -> dict[str, Any]:
    with Path(path).open("r", encoding="utf-8") as source:
        return json.load(source)


def evaluate_day(
    day: date,
    dataset: dict[str, Any],
    *,
    selected_scope: str,
) -> dict[str, Any]:
    """Return business-day status without assuming missing calendar coverage.

    ``selected_scope`` must match the selected source. For the 2027 Manaus
    calendar, every listed holiday and bridge day is excluded and unlisted
    weekdays are workdays. Dates outside the calendar's year return unknown.
    """
    coverage = dataset.get("coverage", {})
    if day.year != coverage.get("year"):
        return {
            "date": day.isoformat(),
            "businessDay": None,
            "status": "outside-coverage",
            "reasons": ["No calendar data covers this year."],
        }

    allowed_scopes = {"manaus-2027": "user-selected-workplace"}
    expected_scope = allowed_scopes.get(dataset.get("datasetId"))
    if expected_scope != selected_scope:
        return {
            "date": day.isoformat(),
            "businessDay": None,
            "status": "scope-not-selected",
            "reasons": ["This dataset is not selected for the requested employer/calendar scope."],
        }

    entries = [item for item in dataset.get("entries", []) if item["date"] == day.isoformat()]
    excluded = [
        item for item in entries
        if item.get("businessDayEffect") == "exclude"
        or item.get("businessDayEffect") == "exclude_if_selected"
    ]
    if excluded:
        return {
            "date": day.isoformat(),
            "businessDay": False,
            "status": "non-business-day",
            "reasons": [item["name"] for item in excluded],
        }

    if day.weekday() >= 5:
        return {
            "date": day.isoformat(),
            "businessDay": False,
            "status": "non-business-day",
            "reasons": ["Weekend"],
        }

    return {
        "date": day.isoformat(),
        "businessDay": True,
        "status": "business-day-in-selected-calendar",
        "reasons": [],
    }


def previous_business_day(
    nominal_day: date,
    dataset: dict[str, Any],
    *,
    selected_scope: str,
) -> dict[str, Any]:
    """Walk backward until a known business date, stopping at ambiguity/gaps."""
    candidate = nominal_day
    for _ in range(367):
        result = evaluate_day(candidate, dataset, selected_scope=selected_scope)
        if result["businessDay"] is True:
            return {**result, "nominalDate": nominal_day.isoformat()}
        if result["businessDay"] is None:
            return {
                **result,
                "nominalDate": nominal_day.isoformat(),
                "status": "due-date-needs-confirmation",
            }
        candidate -= timedelta(days=1)
    return {
        "date": None,
        "nominalDate": nominal_day.isoformat(),
        "businessDay": None,
        "status": "no-business-day-found-in-search-window",
        "reasons": ["No known business date was found in the preceding 367 days."],
    }


def nominal_installment_dates(year: int, month: int) -> tuple[date, date]:
    """Return the 15th and 30th, using February's final date for installment 2."""
    import calendar

    _, last_day = calendar.monthrange(year, month)
    second_day = last_day if month == 2 else 30
    return date(year, month, 15), date(year, month, second_day)