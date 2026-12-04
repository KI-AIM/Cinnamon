"""Text Structure: paired text length, sentence length and sentence count."""
from statistics import mean

import pandas as pd

from .common import get_text_columns, paired_plot, prepare_text_series, sentence_tokens, text_pairs


def sentence_word_counts(text):
    return [len(words) for words in sentence_tokens(text)]


def calculate_paired_length(real, synthetic, measure='text_length'):
    labels = {'text_length': 'Text Length', 'sentence_length': 'Sentence Length (Words)',
              'sentence_count': 'Sentence Count'}
    result = {'real': {}, 'synthetic': {}}
    for column in get_text_columns(real, synthetic):
        points, notes = [], []
        if len(real) != len(synthetic):
            notes.append('Row counts differ; paired lengths are unavailable.')
        else:
            for row, (original, protected) in text_pairs(real, synthetic, column):
                if pd.isna(original) or pd.isna(protected):
                    continue
                original, protected = str(original).strip(), str(protected).strip()
                # An empty protected text counts as zero characters or sentences.
                if prepare_text_series(pd.Series([original])).empty or (
                        protected and prepare_text_series(pd.Series([protected])).empty):
                    continue
                if measure == 'text_length':
                    a, b = len(original), len(protected)
                else:
                    original_counts = sentence_word_counts(original)
                    protected_counts = sentence_word_counts(protected)
                    if not original_counts or (measure == 'sentence_length' and not protected_counts):
                        continue
                    if measure == 'sentence_length':
                        a, b = mean(original_counts), mean(protected_counts)
                    else:
                        a, b = len(original_counts), len(protected_counts)
                points.append(dict(row=row, original=a, synthetic=b))
        result['synthetic'][column] = paired_plot(points, labels[measure], notes=notes)
    return result


def calculate_paired_sentence_length(real, synthetic):
    return calculate_paired_length(real, synthetic, measure='sentence_length')


def calculate_paired_sentence_count(real, synthetic):
    return calculate_paired_length(real, synthetic, measure='sentence_count')
