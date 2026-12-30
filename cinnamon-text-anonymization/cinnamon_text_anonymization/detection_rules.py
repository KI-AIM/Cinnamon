"""Provides fallback detection for e-mail addresses and dates."""

from __future__ import annotations

import re
from datetime import datetime
from typing import Any

EMAIL_RE = re.compile(
    r"(?<![\w.+-])[\w.!#$%&'*+/=?^`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"
    r"(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+(?![\w-]|\.\w)"
)
# Matches a full candidate first so an invalid date cannot fall back to just its day and month.
DATE_RE = re.compile(r"(?<!\d)(?:\d{1,4}[./-]\d{1,2}[./-]\d{1,4}|\d{2}[./]\d{2})(?!\d)")
DATE_FORMATS = {
    ".": ("%d.%m.%Y", "%d.%m.%y"),
    "-": ("%d-%m-%Y", "%Y-%m-%d"),
    "/": ("%d/%m/%Y", "%m/%d/%Y", "%Y/%m/%d"),
}
DATETIME_FORMATS = (
    "%d.%m.%Y %H:%M",
    "%d.%m.%Y %H:%M:%S",
    "%Y-%m-%d %H:%M",
    "%Y-%m-%d %H:%M:%S",
    "%Y-%m-%dT%H:%M",
    "%Y-%m-%dT%H:%M:%S",
)


def parse_date(value: str) -> tuple[datetime, str] | None:
    """Parses a full date or timestamp and preserves its format for surrogation.

    Args:
        value: Date or timestamp from the source text.

    Returns:
        The parsed value and its format, or None for partial or invalid dates.
    """
    separator = re.search(r"[./-]", value)
    if not separator:
        return None

    formats = DATETIME_FORMATS if ":" in value else DATE_FORMATS[separator.group()]
    for date_format in formats:
        try:
            return datetime.strptime(value, date_format), date_format
        except ValueError:
            continue
    return None


def _is_valid_date(value: str) -> bool:
    """Validates partial dates against a leap year so February 29 is accepted."""
    if re.fullmatch(r"\d{2}[./]\d{2}", value):
        value = value.replace("/", ".") + ".2000"
    return parse_date(value) is not None


def augment_entities(text: str, entities: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Adds only uncovered e-mail and date matches to model predictions.

    Args:
        text: Source text used for model predictions.
        entities: Entity dictionaries returned by the NER model.

    Returns:
        A new entity list containing model predictions and missed e-mail/date
        matches.
    """
    augmented = list(entities)
    for label, pattern in (("CONTACT_EMAIL", EMAIL_RE), ("DATE", DATE_RE)):
        # Matches within one finditer pass never overlap each other.
        covered = [(entity["start"], entity["end"]) for entity in augmented]
        for match in pattern.finditer(text):
            start, end = match.span()
            if any(left <= start and end <= right for left, right in covered):
                continue
            value = match.group()
            if label == "DATE" and not _is_valid_date(value):
                continue
            augmented.append({"text": value, "label": label, "start": start, "end": end, "score": 1.0})
    return augmented
