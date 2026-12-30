import pytest

from cinnamon_text_anonymization.detection_rules import augment_entities


@pytest.fixture
def fallback_text(value: str) -> str:
    return f"Text: {value}."


@pytest.mark.parametrize(
    ("value", "label"),
    [
        ("mail@example.org", "CONTACT_EMAIL"),
        ("name+tag@sub.example.org", "CONTACT_EMAIL"),
        ("contact.07.11@example.org", "CONTACT_EMAIL"),
        ("16.06.2026", "DATE"),
        ("15-06-2025", "DATE"),
        ("29.02.24", "DATE"),
        ("2024-02-29", "DATE"),
        ("2026/06/15", "DATE"),
        ("15/06/2026", "DATE"),
        ("06/15/2026", "DATE"),
        ("07.11", "DATE"),
        ("29/02", "DATE"),
        ("2.5 mg", None),
        ("1-0-1", None),
        ("31.04", None),
        ("29.02.2025", None),
        ("2025/02/29", None),
        ("15.06/2026", None),
    ],
)
def test_augment_entities(fallback_text: str, value: str, label: str | None) -> None:
    entities = augment_entities(fallback_text, [])
    if label is None:
        assert entities == []
        return

    start = fallback_text.index(value)
    expected = {
        "text": value,
        "label": label,
        "start": start,
        "end": start + len(value),
        "score": 1.0,
    }
    assert entities == [expected]

    model_entity = {**expected, "score": 0.99}
    assert augment_entities(fallback_text, [model_entity]) == [model_entity]
