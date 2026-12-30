import logging
from collections.abc import Callable
from typing import Any

import pandas as pd

from cinnamon_text_anonymization.detection_rules import augment_entities
from cinnamon_text_anonymization.inference import utils
from cinnamon_text_anonymization.inference.inference_model import InferenceModel
from cinnamon_text_anonymization.inference.llm_inference import LlmInferenceModel
from cinnamon_text_anonymization.inference.utils import resolve_overlapping_entities
from cinnamon_text_anonymization.surrogation import SurrogationService

logger = logging.getLogger(__name__)

ANONYMIZATION_MODES = {"redact", "pseudonymize"}

BATCH_SIZE = 16
DEFAULT_CONFIDENCE_THRESHOLD = 0.90

NerModel = InferenceModel | LlmInferenceModel

def get_ner_model(model_type: str,
                  batch_size: int = BATCH_SIZE,
                  device: str | None = "auto",
                  llm_profile: str | None = None,
                  llm_profile_configuration: dict[str, Any] | None = None,
                  anonymization_type: str = "PII") -> NerModel:
    """Loads a NER model for inference.

    Args:
        model_type (str): Model type used to select a path from `MODEL_PATHS`.
        batch_size (int): Number of text chunks processed together during inference.
        device (str | None): Device used for inference. Can be "auto", "cpu", "cuda", "cuda:N".
        llm_profile (str | None): Profile name used when model_type is "LLM".
        llm_profile_configuration: Non-secret profile details supplied by the platform.

    Returns:
        The configured NER model as NerModel.
    """
    if model_type == "LLM":
        return LlmInferenceModel(
            profile_name=llm_profile,
            batch_size=batch_size,
            anonymization_type=anonymization_type,
            profile_configuration=llm_profile_configuration,
        )

    model_path = utils.resolve_model_directory(model_type, anonymization_type)
    return InferenceModel(
        model_path=model_path,
        batch_size=batch_size,
        device=device,
    )


def apply_anonymization_mode(
    text: str,
    entities: list[dict],
    anonymization_mode: str,
    surrogation_service: SurrogationService | None = None,
) -> str:
    """Replaces detected entity spans according to the anonymization mode.

    Args:
        text (str): Original text.
        entities (list[dict]): Detected entities with labels and character offsets.
        anonymization_mode (str): The transformation applied to detected entities,
            can be "pseudonymize" or "redact".
        surrogation_service (SurrogationService): The surrogation service used for the pseudonymization.

    Returns:
        The transformed text.
    """
    result = text

    entities = resolve_overlapping_entities(text, entities)

    for entity in sorted(
        entities,
        key=lambda item: item["start"],
        reverse=True,
    ):
        if anonymization_mode == "pseudonymize":
            if surrogation_service is None:
                surrogation_service = SurrogationService()
            original = text[entity["start"] : entity["end"]]
            replacement = surrogation_service.surrogate(entity["label"], original)
        else:
            replacement = f"[{entity['label']}]"

        result = result[: entity["start"]] + replacement + result[entity["end"] :]

    return result


def process_texts(texts: list[str],
                  ner_model: NerModel,
                  confidence_threshold: float,
                  anonymization_mode: str,
                  progress_callback: Callable[[int], None] | None = None,
                  surrogation_service: SurrogationService | None = None,
                  apply_detection_rules: bool = True) -> list[str]:
    """Runs NER and anonymization on a batch of texts.

    Args:
        texts (list[str]): Text values to anonymize.
        ner_model (NerModel): NER model used for entity detection.
        confidence_threshold (float): Minimum entity confidence score to accept.
        anonymization_mode (str): Transformation applied to detected entities.
        progress_callback: Called after completed text values. LLM inference
            reports one value at a time; NER inference reports one batch at a
            time.
        surrogation_service (SurrogationService): The surrogation service used for the pseudonymization.
        apply_detection_rules: Whether e-mail and date fallback matches should
            supplement model predictions.

    Returns:
        The anonymized texts in the same order as the input texts.
    """
    if not texts:
        return []

    if anonymization_mode == "pseudonymize" and surrogation_service is None:
        surrogation_service = SurrogationService()

    anonymized_texts = []

    # Process text cells in bounded batches. Besides limiting memory use, this
    # gives the caller a useful progress boundary for long-running jobs.
    for batch_start in range(0, len(texts), BATCH_SIZE):
        text_batch = texts[batch_start:batch_start + BATCH_SIZE]
        if isinstance(ner_model, LlmInferenceModel) and progress_callback is not None:
            predictions = ner_model.predict(text_batch, progress_callback=progress_callback)
            llm_reports_text_progress = True
        else:
            predictions = ner_model.predict(text_batch)
            llm_reports_text_progress = False

        for text, entities in zip(text_batch, predictions, strict=True):
            filtered_entities = [
                entity
                for entity in entities
                if entity["score"] >= confidence_threshold
            ]
            if apply_detection_rules:
                filtered_entities = augment_entities(text, filtered_entities)

            anonymized_texts.append(
                apply_anonymization_mode(
                    text,
                    filtered_entities,
                    anonymization_mode,
                    surrogation_service=surrogation_service,
                )
            )

        if progress_callback is not None and not llm_reports_text_progress:
            progress_callback(len(text_batch))

    return anonymized_texts



def process_column(data: pd.DataFrame,
                   column_position: int,
                   result: pd.DataFrame,
                   ner_model: NerModel,
                   confidence_threshold: float,
                   anonymization_mode: str,
                   progress_callback: Callable[[int], None] | None = None,
                   surrogation_service: SurrogationService | None = None,
                   apply_detection_rules: bool = True) -> None:
    """Processes the values of `column_position` in `data`.

    Args:
        data (pd.DataFrame): The input data to be processed.
        column_position (int): The position of the column in `data` to be processed.
        result (pd.DataFrame): The result data (a copy of `data`) where the result text will be stored).
        ner_model (InferenceModel): The model used for named entity recognition (NER).
        confidence_threshold (float): Minimum entity confidence score to accept.
        anonymization_mode (str): Transformation applied to detected entities.
        apply_detection_rules (bool): Whether to apply rule based coverage for entities missed by the model,
            currently we support missed e-mails and dates.
    """
    column = data.iloc[:, column_position]

    mask = column.notna() & column.astype(str).ne("")

    texts = column[mask].astype(str).tolist()

    anonymized_texts = process_texts(
        texts=texts,
        ner_model=ner_model,
        confidence_threshold=confidence_threshold,
        anonymization_mode=anonymization_mode,
        progress_callback=progress_callback,
        surrogation_service=surrogation_service,
        apply_detection_rules=apply_detection_rules,
    )

    result.loc[mask, result.columns[column_position]] = anonymized_texts


def anonymize_data(data: pd.DataFrame,
                   target_columns: list[str],
                   ner_model: NerModel,
                   confidence_threshold: float,
                   anonymization_mode: str,
                   progress_callback: Callable[[int], None] | None = None,
                   surrogation_locale: str = "de_DE",
                   apply_detection_rules: bool = True) -> pd.DataFrame:
    """Anonymizes configured text columns in a DataFrame.

    Args:
        data (pd.DataFrame): DataFrame containing the text to anonymize.
        target_columns (list[str]): Column names to anonymize.
        ner_model (NerModel): NER model used for entity detection.
        confidence_threshold (float): Minimum entity confidence score to accept.
        anonymization_mode (str): Transformation applied to detected entities.
        surrogation_locale (str): Faker locale used for pseudonym generation.
        apply_detection_rules (bool): Whether to apply rule based coverage for entities missed by the model,
            currently we support missed e-mails and dates.

    Returns:
        A copy of `data` with anonymized `target_columns`.
    """
    if not 0 <= confidence_threshold <= 1:
        raise ValueError(
            "confidence_threshold must be between 0 and 1."
        )

    result = data.copy(deep=True)

    if data.empty:
        return result

    # All rows and columns in this job share one mapping and date shift.
    surrogation_service = (
        SurrogationService(locale=surrogation_locale)
        if anonymization_mode == "pseudonymize"
        else None
    )

    for column_name in target_columns:
        if column_name not in data.columns:
            logger.warning("Configured text column %r is not present in the DataFrame.",column_name)
            continue

        column_position = data.columns.get_loc(column_name)

        if not isinstance(column_position, int):
            raise ValueError(f"Column name must be unique: {column_name}")

        process_column(
            data=data,
            column_position=column_position,
            result=result,
            ner_model=ner_model,
            confidence_threshold=confidence_threshold,
            anonymization_mode=anonymization_mode,
            progress_callback=progress_callback,
            surrogation_service=surrogation_service,
            apply_detection_rules=apply_detection_rules,
        )

    return result


def run_anonymization(
    config: dict,
    data: pd.DataFrame,
    progress_callback: Callable[[int], None] | None = None,
) -> pd.DataFrame:
    """Runs text anonymization according to the provided configuration.

    Args:
        config (dict): Text anonymization configuration.
        data (pd.DataFrame): DataFrame containing the data to anonymize.

    Returns:
        The anonymized DataFrame.
    """
    logger.info("Starting anonymization job with %s rows.",data.shape[0])

    target_columns = config.get("columns", [])

    if not target_columns:
        logger.info("No text columns configured for anonymization.")
        return data

    model_type = str(config.get("modelType", "")).strip()
    if not model_type:
        raise ValueError("modelType is required for text anonymization")
    anonymization_mode = config.get("anonymizationMode")

    if anonymization_mode not in ANONYMIZATION_MODES:
        raise ValueError(
            f"Unsupported anonymization mode {anonymization_mode}. "
            f"Expected one of {ANONYMIZATION_MODES}."
        )

    confidence_threshold = float(config.get("confidenceThreshold", DEFAULT_CONFIDENCE_THRESHOLD))
    surrogation_locale = str(config.get("surrogationLocale", "de_DE")).strip() or "de_DE"

    llm_profile = config.get("llmProfile", None)
    llm_profile_configuration = (
        config.get("llmProfileConfiguration")
        if model_type == "LLM"
        else None
    )
    anonymization_type = str(config.get("anonymizationType", "PII")).strip().upper()
    if anonymization_type not in {"PII", "SENSITIVE"}:
        raise ValueError(
            f"Unsupported anonymization type {anonymization_type!r}. "
            "Expected PII or SENSITIVE."
        )

    if anonymization_type == "SENSITIVE" and anonymization_mode == "pseudonymize":
        logger.warning(
            "Pseudonymization is not implemented for sensitive labels; falling back to redaction."
        )
        anonymization_mode = "redact"

    if model_type == "LLM":
        if llm_profile is None:
            raise ValueError("No LLM Profile provided for the LLM model")
        if llm_profile_configuration is None:
            raise ValueError(
                "Missing llmProfileConfiguration for the LLM model. "
                "The platform must resolve the selected profile before starting the job."
            )
        if not isinstance(llm_profile_configuration, dict):
            raise ValueError(
                "llmProfileConfiguration must be an object for the LLM model"
            )
        logger.info("Using configured LLM profile %r.", llm_profile)

    ner_model = get_ner_model(
        model_type=model_type,
        batch_size=BATCH_SIZE,
        llm_profile=llm_profile,
        llm_profile_configuration=llm_profile_configuration,
        anonymization_type=anonymization_type,
    )

    logger.info("Using model type=%s from %s (window_size=%s, overlap=%s, batch_size=%s).",
                model_type,
                ner_model.model_path,
                ner_model.window_size,
                ner_model.overlap,
                BATCH_SIZE)

    return anonymize_data(
        data=data,
        target_columns=target_columns,
        ner_model=ner_model,
        confidence_threshold=confidence_threshold,
        anonymization_mode=anonymization_mode,
        progress_callback=progress_callback,
        surrogation_locale=surrogation_locale,
        apply_detection_rules=anonymization_type == "PII",
    )
