from __future__ import annotations

import pytest

from cinnamon_text_anonymization import anonymization_service, surrogation


class FixedFaker:
    def __init__(self, locale: str) -> None:
        self.locale = locale

    def random_int(self, min: int, max: int) -> int:  # noqa: A002
        return 42

    def name(self) -> str:
        return "Pseudonymized Name"


@pytest.fixture
def fixed_faker(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(surrogation, "Faker", FixedFaker)


@pytest.fixture
def valid_entity_case() -> tuple[str, list[dict]]:
    text = "Maria was treated in Berlin."
    entities = [
        {
            "text": "Maria",
            "label": "NAME_PATIENT",
            "start": 0,
            "end": 5,
            "score": 1.0,
        },
        {
            "text": "Berlin",
            "label": "LOCATION_CITY",
            "start": 21,
            "end": 27,
            "score": 1.0,
        },
        {
            "text": "invalid",
            "label": "OTHER",
            "start": -1,
            "end": 2,
            "score": 1.0,
        },
    ]
    return text, entities


@pytest.mark.parametrize("anonymization_mode", ["redact", "pseudonymize"])
def test_apply_anonymization_mode(
    anonymization_mode: str,
    valid_entity_case: tuple[str, list[dict]],
    fixed_faker: None,
) -> None:
    text, entities = valid_entity_case

    result = anonymization_service.apply_anonymization_mode(
        text,
        entities,
        anonymization_mode,
    )

    if anonymization_mode == "redact":
        assert result == "[NAME_PATIENT] was treated in [LOCATION_CITY]."
    else:
        assert result == "Pseudonymized Name was treated in [CITY_001]."
