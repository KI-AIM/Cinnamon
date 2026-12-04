"""Rewriting: word reuse, lexical diversity and perplexity."""
from collections import Counter
import math
import re
import unicodedata

import numpy as np
import pandas as pd

from .common import (
    calculate_self_reference, get_text_columns, model, paired_plot,
    prepare_text_series, sentence_tokens, text_pairs,
)


def tokens(value):
    cleaned = prepare_text_series(pd.Series([value], dtype='string'))
    if cleaned.empty:
        return []
    return re.findall(r"\w+(?:[-’']\w+)*", unicodedata.normalize('NFKC', cleaned.iloc[0]).casefold())


def mattr(words):
    if not words:
        return None
    width = min(50, len(words))
    counts = Counter(words[:width])
    total = len(counts)
    for i in range(width, len(words)):
        previous = words[i-width]
        counts[previous] -= 1
        if not counts[previous]:
            del counts[previous]
        counts[words[i]] += 1
        total += len(counts)
    return 100 * total / (width * (len(words) - width + 1))


def diversity(words, measure):
    if measure == 'mattr':
        return mattr(words)
    count = len(words) - measure + 1
    if count > 0:
        return 100 * len({tuple(words[i:i+measure]) for i in range(count)}) / count
    return None


def calculate_lexical(real, synthetic, measure):
    label = 'MATTR' if measure == 'mattr' else f'Distinct-{measure}'
    result = {'real': {}, 'synthetic': {}}
    for column in get_text_columns(real, synthetic):
        points, notes = [], []
        if len(real) != len(synthetic):
            notes.append('Row counts differ; paired lexical diversity is unavailable.')
        else:
            for row, (original, protected) in text_pairs(real, synthetic, column):
                a, b = diversity(tokens(original), measure), diversity(tokens(protected), measure)
                if a is not None and b is not None:
                    points.append(dict(row=row, original=a, synthetic=b))
        result['synthetic'][column] = paired_plot(points, label, unit='%', maximum=100, notes=notes)
    return result


def jaccard_scores(real, synthetic, column):
    scores = {}
    for row, (original, protected) in text_pairs(real, synthetic, column):
        a, b = set(tokens(original)), set(tokens(protected))
        if a and b:
            scores[row] = 100 * len(a & b) / len(a | b)
    return scores, []


def calculate_mattr(real, synthetic):
    return calculate_lexical(real, synthetic, measure='mattr')


def calculate_distinct_1(real, synthetic):
    return calculate_lexical(real, synthetic, measure=1)


def calculate_distinct_2(real, synthetic):
    return calculate_lexical(real, synthetic, measure=2)


def calculate_distinct_3(real, synthetic):
    return calculate_lexical(real, synthetic, measure=3)


def calculate_token_jaccard(real, synthetic):
    return calculate_self_reference(real, synthetic, function=jaccard_scores, prefer_low=True)


def ngrams(text, n):
    for words in sentence_tokens(unicodedata.normalize('NFKC', text).casefold()):
        for start in range(len(words) - n + 1):
            yield tuple(words[start:start + n])


def overlap_scores(real, synthetic, column, n):
    scores = {}
    for row, (original, text) in text_pairs(real, synthetic, column):
        pair = prepare_text_series(pd.Series([original, text], dtype='string'))
        if len(pair) != 2:
            continue
        reference = set(ngrams(pair.iloc[0], n))
        generated = list(ngrams(pair.iloc[1], n))
        if reference and generated:
            scores[row] = 100 * sum(sequence in reference for sequence in generated) / len(generated)
    return scores, []


def calculate_ngram_2_overlap(real, synthetic):
    return calculate_self_reference(real, synthetic, function=overlap_scores, prefer_low=True, n=2)


def calculate_ngram_3_overlap(real, synthetic):
    return calculate_self_reference(real, synthetic, function=overlap_scores, prefer_low=True, n=3)


def calculate_ngram_5_overlap(real, synthetic):
    return calculate_self_reference(real, synthetic, function=overlap_scores, prefer_low=True, n=5)


def perplexity(text):
    import torch
    tokenizer, encoder = model('ppl')
    ids = tokenizer.encode(text, add_special_tokens=False, truncation=False)
    if len(ids) < 2:
        raise ValueError('Perplexity needs at least two tokens')
    limit = min(512, int(encoder.config.max_position_embeddings))
    stride = limit // 2
    previous_end, loss_sum, count = 1, 0., 0
    for end in range(min(limit, len(ids)), len(ids) + stride, stride):
        end = min(end, len(ids))
        start = max(0, end - limit)
        inputs = torch.tensor([ids[start:end]])
        labels = inputs.clone()
        labels[:, :previous_end-start] = -100
        valid = int((labels[:, 1:] != -100).sum())
        with torch.inference_mode():
            loss_sum += float(encoder(input_ids=inputs, labels=labels).loss) * valid
        count += valid
        previous_end = end
        if end == len(ids):
            break
    assert count == len(ids)-1
    return math.exp(loss_sum / count)


def calculate_paired_perplexity(real, synthetic):
    result = {'real': {}, 'synthetic': {}}
    for column in get_text_columns(real, synthetic):
        points, notes = [], set()
        if len(real) != len(synthetic):
            notes.add('Row counts differ; paired perplexity is unavailable.')
        else:
            for row, pair in text_pairs(real, synthetic, column):
                cleaned = prepare_text_series(pd.Series(pair, dtype='string'))
                if len(cleaned) != 2:
                    continue
                try:
                    original, protected = map(perplexity, cleaned)
                    if np.isfinite(original) and np.isfinite(protected):
                        points.append(dict(row=row, original=original, synthetic=protected))
                except (ImportError, OSError, ValueError, RuntimeError, OverflowError) as error:
                    notes.add(f'Perplexity calculation failed ({type(error).__name__}); failed rows are excluded.')
        result['synthetic'][column] = paired_plot(points, 'Perplexity (Paired)', notes=sorted(notes))
    return result
