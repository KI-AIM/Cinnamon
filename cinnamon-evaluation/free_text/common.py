"""Shared text preparation, self-comparison and local model loading."""
from contextlib import contextmanager
from contextvars import ContextVar
import re
import sys
from typing import List
import pandas as pd
from resemblance.tabular.metrics import MISSING_REPRESENTATION_STRINGS


def get_text_columns(real: pd.DataFrame, synthetic: pd.DataFrame) -> List[str]:
    """
    Resolve TEXT columns strictly from declared dataframe metadata.

    Falling back to all object/string columns is unsafe because it causes
    plain STRING attributes to be treated as TEXT whenever metadata is absent.
    """
    declared = {name for frame in (real, synthetic)
                for name, kind in frame.attrs.get('column_types', {}).items() if str(kind).upper() == 'TEXT'}
    return [name for name in dict.fromkeys([*real.columns, *synthetic.columns]) if name in declared]


def prepare_text_series(series: pd.Series) -> pd.Series:
    """
    Normalizes text values and removes representations of missing values.
    """
    normalized = series.astype("string").str.strip()
    return normalized.replace(list(MISSING_REPRESENTATION_STRINGS), pd.NA).dropna()



def text_pairs(real, synthetic, column):
    """Align texts by row position before dropping any missing values."""
    return enumerate(zip(real.get(column, [None] * len(real)),
                         synthetic.get(column, [None] * len(synthetic))), 1)


def paired_plot(points, label, unit='', maximum=None, notes=()):
    return dict(points=points, y_axis=label,
                point_unit=unit, y_max=maximum, notes=list(notes))


def sentence_tokens(text):
    sentences = []
    if text:
        # shortcut: punctuation segmentation can split abbreviations; use a language model if linguistic boundaries are required.
        for sentence in re.split(r'[.!?]+[\u201d\u201c"\u2019\u00bb)]*(?:\s+|$)|[\r\n]+', text):
            words = re.findall(r'\w+(?:[-\u2019\x27]\w+)*', sentence, flags=re.UNICODE)
            if words:
                sentences.append(words)
    return sentences


def calculate_self_reference(real, synthetic, function, prefer_low=False, **parameters):
    result = {'real': {}, 'synthetic': {}}
    for column in get_text_columns(real, synthetic):
        points = []
        if len(real) != len(synthetic):
            notes = ['Row counts differ; comparison scores are unavailable.']
        else:
            actual, actual_notes = function(real, synthetic, column, **parameters)
            reference, reference_notes = function(real, real, column, **parameters)
            notes = list(dict.fromkeys(actual_notes + reference_notes))
            points = [dict(row=row, original=reference[row], synthetic=value)
                      for row, value in actual.items() if row in reference]
            if len(points) < len(actual):
                notes.append('Rows without a valid original self-comparison are excluded.')
        plot = paired_plot(points, 'Text Comparison', unit='%' if prefer_low else '',
                           maximum=100 if prefer_low else None, notes=notes)
        plot.update(self_reference=True, prefer_low_overlap=prefer_low)
        result['synthetic'][column] = plot
    return result


MODELS = {'nli': 'MoritzLaurer/mDeBERTa-v3-base-mnli-xnli',
          'ppl': 'dbmdz/german-gpt2', 'qgen': 'nbroad/mt5-base-qgen',
          'qa': 'deepset/gelectra-base-germanquad'}
model_cache = ContextVar('language_model_cache', default=None)


@contextmanager
def language_model_cache():
    token = model_cache.set({})
    try:
        yield
    finally:
        model_cache.reset(token)


def model(kind):
    cache = model_cache.get()
    key = ('model', kind)
    if cache is not None and key in cache:
        value = cache[key]
        if isinstance(value, Exception):
            raise value
        return value
    try:
        import torch
        from transformers import (AutoTokenizer, AutoModelForSequenceClassification,
                                  AutoModelForCausalLM, AutoModelForSeq2SeqLM, pipeline)
        if sys.platform == 'darwin':
            torch.set_num_threads(1)
        if kind == 'embedding':
            from .semantic_similarity import COSINE_MODEL, load_model as load_embedding
            value = load_embedding('cosine', COSINE_MODEL)
        elif kind == 'qa':
            value = pipeline('question-answering', model=MODELS[kind], tokenizer=MODELS[kind], device=-1)
        else:
            tokenizer = AutoTokenizer.from_pretrained(MODELS[kind])
            cls = {'nli': AutoModelForSequenceClassification, 'ppl': AutoModelForCausalLM,
                   'qgen': AutoModelForSeq2SeqLM}[kind]
            value = (tokenizer, cls.from_pretrained(MODELS[kind]).eval())
    except (ImportError, OSError, ValueError, RuntimeError) as error:
        if cache is not None:
            cache[key] = error
        raise
    if cache is not None:
        cache[key] = value
    return value
