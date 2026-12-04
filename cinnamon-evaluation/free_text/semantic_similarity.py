"""Semantic Similarity: paired embedding cosine similarity and BERTScore."""
from contextlib import contextmanager
from contextvars import ContextVar

import sys

import numpy as np
import pandas as pd

from .common import calculate_self_reference, prepare_text_series, text_pairs

COSINE_MODEL = 'sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2'
BERT_MODEL = 'bert-base-multilingual-cased'
_cache = ContextVar('semantic_cache', default=None)


@contextmanager
def semantic_cache():
    token = _cache.set({})
    try:
        yield
    finally:
        _cache.reset(token)


def load_model(method, model_name):
    if sys.platform == 'darwin':
        import torch
        # shortcut: macOS wheels load conflicting OpenMP runtimes; remove once they share one runtime.
        torch.set_num_threads(1)
    if method == 'cosine':
        from sentence_transformers import SentenceTransformer
        return SentenceTransformer(model_name, trust_remote_code=False).eval()
    from bert_score import BERTScorer
    # Pin bert-score in requirements: long-text encoding uses its tokenizer and selected layer.
    return BERTScorer(model_type=model_name, lang='de', idf=False,
                      rescale_with_baseline=False, batch_size=1)


def token_windows(tokenizer, text, limit):
    ids = tokenizer.encode(text, add_special_tokens=False, truncation=False)
    width = int(limit) - tokenizer.num_special_tokens_to_add(pair=False)
    if width < 1:
        raise ValueError('Model has no usable token context.')
    return [ids[i:i+width] for i in range(0, len(ids), width)]


def encode_cosine(model, text):
    import torch
    # Overflow windows preserve every token and use the fast tokenizer's special-token processor.
    encoded = model.tokenizer(text, truncation=True, max_length=model.max_seq_length,
                              return_overflowing_tokens=True, padding=True, return_tensors='pt')
    encoded.pop('overflow_to_sample_mapping', None)
    pooled = None
    total = 0
    for i in range(len(encoded['input_ids'])):
        features = {key: value[i:i+1].to(model.device) for key, value in encoded.items()}
        count = int(features['attention_mask'].sum()) - model.tokenizer.num_special_tokens_to_add(pair=False)
        if count <= 0:
            raise ValueError('Text contains no model tokens.')
        with torch.inference_mode():
            vector = model(features)['sentence_embedding'][0].detach().cpu().double()
        pooled = vector * count if pooled is None else pooled + vector * count
        total += count
    vector = pooled / total
    norm = torch.linalg.vector_norm(vector)
    if not torch.isfinite(vector).all() or norm == 0:
        raise ValueError('Embedding is zero or non-finite.')
    return vector / norm, len(encoded['input_ids']) > 1


def cosine_pair(model, original, synthetic):
    a, chunked_a = encode_cosine(model, original)
    b, chunked_b = encode_cosine(model, synthetic)
    return {'cosine': float((a @ b).clamp(-1, 1))}, chunked_a or chunked_b


def encode_bert(scorer, text):
    import torch
    tokenizer, model = scorer._tokenizer, scorer._model
    limit = min(int(tokenizer.model_max_length), int(model.config.max_position_embeddings))
    windows = token_windows(tokenizer, text, limit)
    if not windows:
        raise ValueError('Text contains no model tokens.')
    embeddings, weights = [], []
    for ids in windows:
        encoded = tokenizer.prepare_for_model(ids, add_special_tokens=True,
                    return_special_tokens_mask=True, return_tensors='pt', prepend_batch_axis=True)
        weight = (1 - encoded.pop('special_tokens_mask')[0]).float()
        features = {key: value.to(scorer.device) for key, value in encoded.items()}
        with torch.inference_mode():
            embedding = model(**features)[0][0].detach().cpu()
        embeddings.append(embedding)
        weights.append(weight)
    embeddings, weights = torch.cat(embeddings), torch.cat(weights)
    if not torch.isfinite(embeddings).all() or weights.sum() == 0:
        raise ValueError('Invalid contextual token embeddings.')
    return torch.nn.functional.normalize(embeddings, dim=-1), weights, len(windows) > 1


def bert_pair(scorer, original, synthetic):
    import torch
    reference, reference_weights, chunked_a = encode_bert(scorer, original)
    candidate, candidate_weights, chunked_b = encode_bert(scorer, synthetic)
    # All tokens in this pair can match; blocks bound matrix memory, not matching scope.
    precision_max = torch.full((len(candidate),), -float('inf'))
    recall_max = torch.full((len(reference),), -float('inf'))
    for i in range(0, len(candidate), 256):
        for j in range(0, len(reference), 256):
            similarities = candidate[i:i+256] @ reference[j:j+256].T
            precision_max[i:i+256] = torch.maximum(precision_max[i:i+256], similarities.max(dim=1).values)
            recall_max[j:j+256] = torch.maximum(recall_max[j:j+256], similarities.max(dim=0).values)
    precision = float((precision_max * candidate_weights).sum() / candidate_weights.sum())
    recall = float((recall_max * reference_weights).sum() / reference_weights.sum())
    f1 = 2 * precision * recall / (precision + recall) if precision + recall else 0.0
    return {'precision': precision, 'recall': recall, 'f1': f1}, chunked_a or chunked_b


def calculate_semantic(real, synthetic, column, method, score):
    cache = _cache.get()
    key = ('scores', id(real), id(synthetic), column, method)
    if cache is not None and key in cache:
        scores, notes = cache[key]
    else:
        scores, notes = assess_pairs(real, synthetic, column, method)
        if cache is not None:
            cache[key] = scores, notes
    return {row: values[score] for row, values in scores.items()}, notes


def assess_pairs(real, synthetic, column, method):
    pairs = []
    for row, (original, protected) in text_pairs(real, synthetic, column):
        cleaned = prepare_text_series(pd.Series([original, protected], dtype='string'))
        if len(cleaned) == 2:
            pairs.append((row, *cleaned.tolist()))
    if not pairs:
        return {}, []
    cache = _cache.get()
    key = ('model', method)
    model_name = COSINE_MODEL if method == 'cosine' else BERT_MODEL
    if cache is not None and key in cache:
        model = cache[key]
    else:
        try:
            model = load_model(method, model_name)
        except (ImportError, OSError, ValueError, RuntimeError, KeyError) as error:
            model = error
        if cache is not None:
            cache[key] = model
    if isinstance(model, Exception):
        return {}, [f'Model unavailable ({type(model).__name__}). Check the dependencies and local model cache.']

    scores = {}
    failed = 0
    compare = cosine_pair if method == 'cosine' else bert_pair
    for row, original, protected in pairs:
        try:
            values, _ = compare(model, original, protected)
            if not all(np.isfinite(value) for value in values.values()):
                raise ValueError('Non-finite similarity.')
            scores[row] = values
        except (ValueError, RuntimeError, OSError):
            failed += 1
    return scores, [f'{failed} text pairs failed model scoring.'] if failed else []


def calculate_embedding_cosine(real, synthetic):
    return calculate_self_reference(real, synthetic, function=calculate_semantic, method='cosine', score='cosine')


def calculate_bertscore_precision(real, synthetic):
    return calculate_self_reference(real, synthetic, function=calculate_semantic, method='bert', score='precision')


def calculate_bertscore_recall(real, synthetic):
    return calculate_self_reference(real, synthetic, function=calculate_semantic, method='bert', score='recall')


def calculate_bertscore_f1(real, synthetic):
    return calculate_self_reference(real, synthetic, function=calculate_semantic, method='bert', score='f1')
