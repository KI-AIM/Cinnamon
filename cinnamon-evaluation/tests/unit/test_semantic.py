import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
import pytest
from free_text import semantic_similarity as s


def test_windows_keep_every_token():
    class Tokenizer:
        def encode(self, text, **kwargs):
            assert kwargs['truncation'] is False
            return list(range(11))
        def num_special_tokens_to_add(self, pair):
            return 2
    assert s.token_windows(Tokenizer(),'text',6) == [[0,1,2,3],[4,5,6,7],[8,9,10]]


def test_matching_searches_entire_pair_and_respects_precision_recall(monkeypatch):
    import torch
    vectors = {'original': torch.tensor([[1.,0.],[0.,1.]]), 'short': torch.tensor([[1.,0.]]),
               'swapped': torch.tensor([[0.,1.],[1.,0.]])}
    monkeypatch.setattr(s, 'encode_bert', lambda model, text: (vectors[text], torch.ones(len(vectors[text])), False))
    result,_ = s.bert_pair(None,'original','short')
    assert result == {'precision':1.,'recall':.5,'f1':pytest.approx(2/3)}
    assert s.bert_pair(None,'original','swapped')[0]['f1'] == 1


@pytest.mark.skipif(__import__('os').environ.get('RUN_SEMANTIC_MODELS') != '1', reason='Opt-in test downloads multilingual model weights')
def test_real_models_match_reference_and_keep_long_texts():
    import torch
    original = 'Die Patientin hat Fieber und Husten. Sie bekommt eine Behandlung.'
    synthetic = 'Die Patientin hat Husten und Fieber.'
    long = 'Die Patientin hat Fieber. ' * 120
    model = s.load_model('cosine', s.COSINE_MODEL).to('cpu')
    expected = model.encode([original, synthetic], normalize_embeddings=True)
    assert s.cosine_pair(model, original, synthetic)[0]['cosine'] == pytest.approx(float(expected[0] @ expected[1]), abs=1e-5)
    values, chunked = s.cosine_pair(model, long, long)
    assert chunked and values['cosine'] == pytest.approx(1, abs=1e-5)
    scorer = s.load_model('bert', s.BERT_MODEL)
    actual = s.bert_pair(scorer, original, synthetic)[0]
    reference = scorer.score([synthetic], [original])
    for key, value in zip(('precision', 'recall', 'f1'), reference):
        assert actual[key] == pytest.approx(float(value[0]), abs=1e-5)
    embeddings, weights, chunked = s.encode_bert(scorer, long)
    assert chunked
    assert weights.sum() == len(scorer._tokenizer.encode(long, add_special_tokens=False, truncation=False))
    values, chunked = s.bert_pair(scorer, long, long)
    assert chunked and values['f1'] == pytest.approx(1, abs=1e-5)


@pytest.mark.skipif(__import__('os').environ.get('RUN_SEMANTIC_MODELS') != '1', reason='Opt-in production runtime test uses model weights')
def test_models_in_fresh_evaluation_process():
    import subprocess
    script = """
import app
from free_text.semantic_similarity import load_model, cosine_pair, bert_pair, COSINE_MODEL, BERT_MODEL
import torch, sys
original = 'Die Patientin hat Fieber und Husten. ' * 100
synthetic = 'Die Patientin hat Husten. ' * 100
for method, name, calculate in [('cosine', COSINE_MODEL, cosine_pair), ('bert', BERT_MODEL, bert_pair)]:
    model = load_model(method, name)
    if sys.platform == 'darwin':
        assert torch.get_num_threads() == 1
    for _ in range(3):
        values, chunked = calculate(model, original, synthetic)
        assert chunked and all(-1 <= value <= 1 for value in values.values())
print('semantic runtime ok')
"""
    result = subprocess.run([sys.executable, '-c', script],
                            cwd=Path(__file__).resolve().parents[2],
                            capture_output=True, text=True, timeout=180)
    assert result.returncode == 0, result.stderr
    assert 'semantic runtime ok' in result.stdout


