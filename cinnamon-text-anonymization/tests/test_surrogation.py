from __future__ import annotations

from datetime import datetime, timedelta
from types import SimpleNamespace
from unittest.mock import Mock

import pandas as pd
import pytest

from cinnamon_text_anonymization import anonymization_service, surrogation
from cinnamon_text_anonymization.anonymization_service import (
    anonymize_data,
    apply_anonymization_mode,
)
from cinnamon_text_anonymization.surrogation import (
    SurrogationService,
    normalize_person_key,
)


class FakeFaker:
    def __init__(self, locale: str) -> None:
        self.locale = locale
        self.name_calls = 0

    def random_int(self, min: int, max: int) -> int:  # noqa: A002
        return 42

    def name(self) -> str:
        self.name_calls += 1
        return f"Surrogate Name {self.name_calls}"

    def uuid4(self) -> str:
        return "00000000-0000-4000-8000-000000000000"


@pytest.fixture
def fake_faker(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(surrogation, "Faker", FakeFaker)


def test_person_key_normalizes_common_german_spelling_variants() -> None:
    assert normalize_person_key("Frau Müller-Lüdenscheidt") == normalize_person_key(
        "Mueller Luedenscheidt"
    )


def test_name_variants_share_one_surrogate(fake_faker: None) -> None:
    service = SurrogationService(date_shift=timedelta(days=1))

    first = service.surrogate("NAME_PATIENT", "Müller-Lüdenscheidt")
    variant = service.surrogate("NAME_DOCTOR", "Mueller Luedenscheidt")

    assert first == variant == "Surrogate Name 1"
    assert service.surrogate("NAME_RELATIVE", "Wagner") == "Surrogate Name 2"


@pytest.mark.parametrize("date_shift", [None, timedelta(days=1), timedelta(days=-7)])
def test_surrogate_date(fake_faker: None, date_shift: timedelta | None) -> None:
    service = SurrogationService(date_shift=date_shift)
    expected_shift = date_shift if date_shift is not None else timedelta(days=42)

    for label, original, date_format in [
        ("DATE_BIRTH", "29.02.1992", "%d.%m.%Y"),
        ("DATE", "31.12.2025", "%d.%m.%Y"),
        ("DATE", "15-06-2025", "%d-%m-%Y"),
        ("DATE", "05/06/2026", "%d/%m/%Y"),
        ("DATE", "06/15/2026", "%m/%d/%Y"),
        ("DATE", "2026-01-03", "%Y-%m-%d"),
        ("DATE", "03.01.2026 15:20", "%d.%m.%Y %H:%M"),
        ("DATE", "2026-01-03T15:20:30", "%Y-%m-%dT%H:%M:%S"),
    ]:
        shifted = datetime.strptime(service.surrogate(label, original), date_format)
        assert shifted - datetime.strptime(original, date_format) == expected_shift

    for index, value in enumerate(["07.11", "29/02", "31.02.2026", "unknown"], start=1):
        expected = f"[DATE_{index:02d}]"
        assert service.surrogate("DATE", value) == expected
        assert service.surrogate("DATE", value) == expected


def test_location_tokens_use_three_digit_sequences(fake_faker: None) -> None:
    service = SurrogationService(date_shift=timedelta(days=1))

    assert service.surrogate("LOCATION_CITY", "Berlin") == "[CITY_001]"
    assert service.surrogate("LOCATION_CITY", "Hamburg") == "[CITY_002]"
    assert service.surrogate("LOCATION_HOSPITAL", "Charité") == "[HOSPITAL_001]"
    assert service.surrogate("LOCATION_ORGANIZATION", "Klinik") == "[ORGANIZATION_001]"
    assert service.surrogate("LOCATION_COUNTRY", "Deutschland") == "[COUNTRY_001]"
    assert service.surrogate("LOCATION_STREET", "Hauptstraße 1") == "[STREET_001]"
    assert service.surrogate("LOCATION_ZIP", "10115") == "[ZIP_001]"


@pytest.mark.parametrize(
    ("label", "value", "expected"),
    [
        ("CONTACT_PHONE", "030 123456", "[CONTACT_PHONE_01]"),
        ("NAME_USERNAME", "user", "[NAME_USERNAME_01]"),
        ("PROFESSION", "Ärztin", "[PROFESSION_01]"),
        ("CONTACT_EMAIL", "mail@example.org", "person-01@example.invalid"),
        ("ID", "123", "00000000-0000-4000-8000-000000000000"),
        ("AGE", "31", "30-39"),
        ("AGE", " 42 Jahre ", "40-49 Jahre"),
        ("AGE", "42-year-old", "40-49-year-old"),
        ("AGE", "ca. 42 Jahre", "[AGE_01]"),
        ("AGE", "unbekannt", "[AGE_01]"),
    ],
)
def test_surrogate(fake_faker: None, label: str, value: str, expected: str) -> None:
    service = SurrogationService(date_shift=timedelta(days=1))

    assert service.surrogate(label, value) == expected
    assert service.surrogate(label, value) == expected


def test_titles_are_preserved_while_names_are_surrogated(fake_faker: None) -> None:
    text = "Frau Müller"
    entities = [
        {"label": "NAME_TITLE", "start": 0, "end": 4, "score": 1.0},
        {"label": "NAME_PATIENT", "start": 5, "end": len(text), "score": 1.0},
    ]

    result = apply_anonymization_mode(
        text,
        entities,
        "pseudonymize",
        surrogation_service=SurrogationService(date_shift=timedelta(days=1)),
    )

    assert result == "Frau Surrogate Name 1"


def test_shared_service_keeps_name_variants_consistent_across_rows(fake_faker: None) -> None:
    class FakeNerModel:
        def predict(self, texts: list[str]) -> list[list[dict]]:
            predictions = []
            for text in texts:
                start = 0
                predictions.append([
                    {
                        "label": "NAME_PATIENT",
                        "start": start,
                        "end": len(text),
                        "score": 1.0,
                    }
                ])
            return predictions

    result = anonymize_data(
        pd.DataFrame({"text": ["Müller", "Mueller"]}),
        ["text"],
        FakeNerModel(),
        confidence_threshold=0.9,
        anonymization_mode="pseudonymize",
    )

    assert result["text"].tolist() == ["Surrogate Name 1", "Surrogate Name 1"]


def test_sensitive_pseudonymization_is_forced_to_redaction(monkeypatch: pytest.MonkeyPatch) -> None:
    model = SimpleNamespace(model_path="model", window_size=128, overlap=16)
    anonymize = Mock(return_value=pd.DataFrame({"text": ["result"]}))
    monkeypatch.setattr(anonymization_service, "get_ner_model", Mock(return_value=model))
    monkeypatch.setattr(anonymization_service, "anonymize_data", anonymize)

    anonymization_service.run_anonymization(
        {
            "modelType": "GELECTRA",
            "columns": ["text"],
            "anonymizationType": "SENSITIVE",
            "anonymizationMode": "pseudonymize",
        },
        pd.DataFrame({"text": ["diagnosis"]}),
    )

    assert anonymize.call_args.kwargs["anonymization_mode"] == "redact"
    assert anonymize.call_args.kwargs["apply_detection_rules"] is False
