"""Provides surrogates for PIIs, ideas from https://doi.org/10.3390/fi16080281."""

from __future__ import annotations

import re
import unicodedata
from collections import Counter
from collections.abc import Callable
from datetime import timedelta

from faker import Faker

from cinnamon_text_anonymization.detection_rules import parse_date

PII_LABELS = [
    "AGE",
    "CONTACT_EMAIL",
    "CONTACT_PHONE",
    "DATE",
    "DATE_BIRTH",
    "ID",
    "LOCATION_CITY",
    "LOCATION_COUNTRY",
    "LOCATION_HOSPITAL",
    "LOCATION_ORGANIZATION",
    "LOCATION_STREET",
    "LOCATION_ZIP",
    "NAME_DOCTOR",
    "NAME_EXT",
    "NAME_PATIENT",
    "NAME_RELATIVE",
    "NAME_TITLE",
    "NAME_USERNAME",
    "PROFESSION",
]
PERSON_LABELS = frozenset({"NAME_PATIENT", "NAME_DOCTOR", "NAME_RELATIVE", "NAME_EXT"})
LOCATION_LABELS = frozenset(label for label in PII_LABELS if label.startswith("LOCATION_"))


def normalize_person_key(original: str) -> str:
    """Normalizes spelling variants for name lookups without changing the displayed name.

    Args:
        original: Source name to normalize.

    Returns:
        A normalized lookup key.
    """

    value = unicodedata.normalize("NFKD", original).casefold()
    value = "".join(character for character in value if not unicodedata.combining(character))
    value = re.sub(r"\b(?:frau|herr|dr|prof|doktor|professor)\b\.?", " ", value)
    value = re.sub(r"\W+", " ", value).strip()
    return value.replace("ae", "a").replace("oe", "o").replace("ue", "u")


class SurrogationService:
    """Generates consistent surrogates for one anonymization job."""

    def __init__(self, locale: str = "de_DE", date_shift: timedelta | None = None) -> None:
        """Initializes the generators and mapping for this job.

        Args:
            locale (str): Faker locale for generated names.
            date_shift (datetime.timedelta): Shared date offset. If None, the service picks a nonzero offset.
        """
        self._faker = Faker(locale)
        if date_shift is None:
            date_shift = timedelta(days=self._faker.random_int(min=-3650, max=3650) or 1)
        self.date_shift = date_shift
        self._mapping: dict[tuple[str, str], str] = {}
        self._counters: Counter[str] = Counter()
        self._generators: dict[str, Callable[[str], str]] = {
            **dict.fromkeys(PERSON_LABELS, lambda _: str(self._faker.name())),
            "DATE": self._surrogate_date,
            "DATE_BIRTH": self._surrogate_date,
            "NAME_TITLE": lambda original: original,
            "CONTACT_EMAIL": lambda _: f"person-{self._next_number('EMAIL'):02d}@example.invalid",
            "ID": lambda _: str(self._faker.uuid4()),
            "AGE": self._surrogate_age,
        }

    def surrogate(self, label: str, original: str) -> str:
        """Returns a surrogate value for one detected entity occurrence.

        Args:
            label: Detected entity label.
            original: Original value of the detected entity.

        Returns:
            A deterministic surrogate for the current run.
        """
        label = label.upper()
        key = (label, original)
        if label in PERSON_LABELS:
            key = ("PERSON", normalize_person_key(original) or original)

        if key not in self._mapping:
            generate = self._generators.get(label)
            self._mapping[key] = generate(original) if generate else self._token(label)
        return self._mapping[key]

    def _next_number(self, label: str) -> int:
        """Returns the next sequence number for a label."""
        self._counters[label] += 1
        return self._counters[label]

    def _token(self, label: str) -> str:
        """Formats locations with three digits and other tokens with two."""
        if label in LOCATION_LABELS:
            label = label.removeprefix("LOCATION_")
            return f"[{label}_{self._next_number(label):03d}]"
        return f"[{label}_{self._next_number(label):02d}]"

    def _surrogate_age(self, original: str) -> str:
        """Returns a ten-year age range with the original suffix or a token for unsupported ages."""
        match = re.fullmatch(r"(\d{1,3})([ -].*)?", original.strip()) # cases like 42 Jahre
        if not match:
            return self._token("AGE")

        age = int(match.group(1))
        lower_bound = (age // 10) * 10
        return f"{lower_bound}-{lower_bound + 9}{match.group(2) or ''}"

    def _surrogate_date(self, original: str) -> str:
        """Shifts supported dates and returns a token for partial or unsupported dates."""
        parsed = parse_date(original)
        if parsed is None:
            return self._token("DATE")

        value, date_format = parsed
        try:
            return (value + self.date_shift).strftime(date_format)
        except OverflowError:
            return self._token("DATE")
