"""Fact Preservation: attribute coverage, bidirectional NLI and QA consistency."""
from collections import Counter
import re
import unicodedata

import numpy as np
import pandas as pd

from .common import get_text_columns, model, model_cache, paired_plot, prepare_text_series, text_pairs
from .semantic_similarity import cosine_pair

MISSING = {'', 'na', 'n/a', 'nan', 'none', 'null', '<na>'}


def normalize(value):
    return unicodedata.normalize('NFKC', str(value)).casefold().strip()


def missing(value):
    return bool(pd.isna(value)) or normalize(value) in MISSING


def calculate_paired_coverage(real, synthetic):
    result = {'real': {}, 'synthetic': {}}
    names = [name for name, kind in real.attrs.get('column_types', {}).items()
             if kind not in {'TEXT', 'ID'} and name in real and name != 'text_extraction_id']
    aligned = len(real) == len(synthetic)
    values_by_row = [
        [(name, normalize(value)) for name, value in zip(names, values) if not missing(value)]
        for values in real[names].itertuples(index=False, name=None)
    ] if names and aligned else []
    totals = Counter(name for values in values_by_row for name, _ in values)
    for column in get_text_columns(real, synthetic):
        points, notes = [], []
        found = Counter()
        if not aligned:
            notes.append('Row counts differ; attribute coverage is unavailable.')
        elif not names:
            notes.append('No structured original attributes are available.')
        else:
            texts = synthetic.get(column, [None] * len(synthetic))
            for row, (values, text) in enumerate(zip(values_by_row, texts), 1):
                if values:
                    # shortcut: literal substrings ignore meaning and negation.
                    protected = '' if missing(text) else normalize(text)
                    matches = [name for name, value in values if value in protected]
                    found.update(matches)
                    points.append(dict(row=row, original=len(values), synthetic=len(matches)))
        plot = paired_plot(points, 'Attribute Coverage (Paired)', notes=notes)
        if aligned and names:
            plot['coverage_by_attribute'] = {
                name: 100 * found[name] / totals[name] if totals[name] else None for name in names
            }
        result['synthetic'][column] = plot
    return result


def sentence_spans(text):
    return [span.strip() for span in re.split(
        r'(?<=[.!?])\s+|[\r\n]+', text) if span.strip()]


def chunks(tokenizer, text, size):
    ids = tokenizer.encode(text, add_special_tokens=False, truncation=False)
    return [tokenizer.decode(ids[i:i+size], skip_special_tokens=True) for i in range(0, len(ids), size)]


def nli_direction(premise, hypothesis):
    import torch
    tokenizer, encoder = model('nli')
    limit = min(512, int(encoder.config.max_position_embeddings))
    # Window-level retrieval: one most-entailing premise window for each hypothesis window.
    size = (limit - tokenizer.num_special_tokens_to_add(pair=True)) // 2 - 8
    premises = chunks(tokenizer, premise, size)
    spans = sentence_spans(hypothesis)
    hypotheses = [window for span in spans for window in chunks(tokenizer, span, size)]
    labels = {str(label).lower(): int(i) for i, label in encoder.config.id2label.items()}
    if set(labels) != {'entailment', 'neutral', 'contradiction'}:
        raise ValueError('Unexpected NLI label mapping')
    scores = []
    for h in hypotheses:
        candidates = []
        for p in premises:
            inputs = tokenizer(p, h, return_tensors='pt', truncation=False)
            if inputs['input_ids'].shape[1] > limit:
                raise ValueError('NLI window exceeds context')
            with torch.inference_mode():
                values = encoder(**inputs).logits[0].softmax(-1).tolist()
            candidates.append({label: values[index] for label, index in labels.items()})
        scores.append(max(candidates, key=lambda x: x['entailment']))
    if not scores:
        raise ValueError('No NLI tokens')
    return {label: float(np.mean([s[label] for s in scores])) for label in labels}


def questions(text):
    import torch
    tokenizer, generator = model('qgen')
    result = {}
    for passage in chunks(tokenizer, text, 96):
        inputs = tokenizer(passage, return_tensors='pt', truncation=False)
        with torch.inference_mode():
            outputs = generator.generate(**inputs, max_new_tokens=64, num_beams=3, num_return_sequences=3)
        for output in outputs:
            question = tokenizer.decode(output, skip_special_tokens=True).strip()
            key = question.rstrip(' ?').casefold()
            if key:
                result.setdefault(key, question)
    return list(result.values())


class NoReferenceAnswers(ValueError):
    """No generated question has a usable answer in its source text."""


def answer_similarity(reference, candidate):
    if not candidate:
        return 0.0
    # Compare literal numbers and common dose/measurement units before semantic matching.
    numeric = r'(?<!\w)([+-]?\d+(?:[.,]\d+)?)\s*(mmhg|mmol|mol|mcg|[µμ]g|mg|kg|ml|cm|mm|g|l|%|°c)?(?!\w)'
    def facts(answer):
        return sorted((number.replace(',', '.'), unit) for number, unit in re.findall(numeric, answer.casefold()))
    negation = r'\b(?:kein(?:e|en|em|er|es)?|nicht|ohne|verneint)\b'
    if facts(reference) != facts(candidate) or bool(re.search(negation, reference.casefold())) != bool(re.search(negation, candidate.casefold())):
        return 0.0
    if reference.casefold() == candidate.casefold():
        return 1.0
    score = cosine_pair(model('embedding'), reference, candidate)[0]['cosine']
    return float(np.clip(score, 0., 1.))


def qa_direction(source, target):
    qa = model('qa')

    def answer(question, text):
        return qa(question=question, context=text, max_seq_len=384, doc_stride=128,
                  max_question_len=128, handle_impossible_answer=True)['answer'].strip()

    values = []
    for question in questions(source):
        if len(qa.tokenizer.encode(question, add_special_tokens=False)) > 128:
            continue
        reference = answer(question, source)
        if reference:
            candidate = reference if source == target else answer(question, target)
            values.append(answer_similarity(reference, candidate))
    if not values:
        raise NoReferenceAnswers()
    return float(np.mean(values))


def paired(method, original, synthetic):
    if method == 'nli_cross':
        return nli_direction(original, synthetic)
    if method == 'nli_cross_reverse':
        return nli_direction(synthetic, original)
    if method == 'qa_cross_reverse':
        return {'score': qa_direction(synthetic, original)}
    return {'score': qa_direction(original, synthetic)}


def calculate_language_model(real, synthetic, method, measure, ideal):
    cache = model_cache.get()
    result = {'real': {}, 'synthetic': {}}
    for column in get_text_columns(real, synthetic):
        key = ('scores', id(real), id(synthetic), column, method)
        if cache is not None and key in cache:
            scores, notes = cache[key]
        else:
            scores, notes = assess_pairs(real, synthetic, column, method)
            if cache is not None:
                cache[key] = scores, notes
        points = [dict(row=row, original=ideal, synthetic=values[measure])
                  for row, values in scores.items()]
        plot = paired_plot(points, 'Text Comparison', unit='', maximum=1, notes=notes)
        plot['ideal_reference'] = True
        plot['observed_label'] = ('Synthetic → Original' if method.endswith('_reverse') else 'Original → Synthetic')
        result['synthetic'][column] = plot
    return result


def assess_pairs(real, synthetic, column, method):
    scores, notes = {}, set()
    if len(real) != len(synthetic):
        return scores, ['Row counts differ; comparison scores are unavailable.']
    for row, (original, protected) in text_pairs(real, synthetic, column):
        cleaned = prepare_text_series(pd.Series([original, protected], dtype='string'))
        if len(cleaned) != 2:
            continue
        try:
            values = paired(method, *cleaned.tolist())
            if not all(np.isfinite(value) for value in values.values()):
                raise ValueError('Non-finite model score')
            scores[row] = values
        except NoReferenceAnswers:
            notes.add('QA excludes pairs without an answerable question in the source text for this direction.')
        except (ImportError, OSError, ValueError, RuntimeError, OverflowError) as error:
            notes.add(f'Model calculation failed ({type(error).__name__}); failed rows are excluded.')
    return scores, sorted(notes)


def calculate_nli_forward_entailment(real, synthetic):
    return calculate_language_model(real, synthetic, method='nli_cross', measure='entailment', ideal=1.0)


def calculate_nli_forward_neutral(real, synthetic):
    return calculate_language_model(real, synthetic, method='nli_cross', measure='neutral', ideal=0.0)


def calculate_nli_forward_contradiction(real, synthetic):
    return calculate_language_model(real, synthetic, method='nli_cross', measure='contradiction', ideal=0.0)


def calculate_nli_reverse_entailment(real, synthetic):
    return calculate_language_model(real, synthetic, method='nli_cross_reverse', measure='entailment', ideal=1.0)


def calculate_nli_reverse_neutral(real, synthetic):
    return calculate_language_model(real, synthetic, method='nli_cross_reverse', measure='neutral', ideal=0.0)


def calculate_nli_reverse_contradiction(real, synthetic):
    return calculate_language_model(real, synthetic, method='nli_cross_reverse', measure='contradiction', ideal=0.0)


def calculate_qa_forward(real, synthetic):
    return calculate_language_model(real, synthetic, method='qa_cross_forward', measure='score', ideal=1.0)


def calculate_qa_reverse(real, synthetic):
    return calculate_language_model(real, synthetic, method='qa_cross_reverse', measure='score', ideal=1.0)
