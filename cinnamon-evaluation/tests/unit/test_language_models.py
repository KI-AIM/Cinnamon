import sys
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[2]))
from types import SimpleNamespace
import numpy as np
import pandas as pd
import pytest
from free_text import common, fact_preservation as facts, rewriting


def frame(values):
    f=pd.DataFrame({'note':values}); f.attrs['column_types']={'note':'TEXT'}
    return f


def test_ppl_masks_each_token_once_and_uses_weighted_loss(monkeypatch):
    class Tokenizer:
        def encode(self,text,**kwargs): return list(range(int(text)))
    class Encoder:
        config=SimpleNamespace(max_position_embeddings=8)
        seen=[]
        def __call__(self,input_ids,labels):
            self.seen.extend(labels[0,1:][labels[0,1:]!=-100].tolist())
            return SimpleNamespace(loss=2.)
    encoder=Encoder()
    monkeypatch.setattr(rewriting,'model',lambda _: (Tokenizer(),encoder))
    for size in (2,7,8,9,16,19):
        encoder.seen=[]
        assert rewriting.perplexity(str(size))==pytest.approx(np.exp(2))
        assert encoder.seen==list(range(1,size))
    with pytest.raises(ValueError):rewriting.perplexity('1')


@pytest.mark.skipif(__import__('os').environ.get('RUN_LANGUAGE_MODELS')!='1',reason='Downloads model weights')
def test_real_models_short_reference_and_long_context():
    import torch
    with common.language_model_cache():
        text='Die Patientin hat Fieber und erhält Paracetamol.'
        tokenizer,encoder=rewriting.model('ppl')
        ids=tokenizer(text,add_special_tokens=False,return_tensors='pt')['input_ids']
        with torch.inference_mode():
            expected=float(encoder(input_ids=ids,labels=ids).loss.exp())
        assert rewriting.perplexity(text)==pytest.approx(expected,rel=1e-5)
        assert np.isfinite(rewriting.perplexity(text*90))
        scores=facts.paired('nli_cross',text,'Die Patientin hat Fieber.')
        assert scores['entailment']>.8
        assert sum(scores.values())==pytest.approx(1,abs=1e-5)
        long_scores=facts.nli_direction(text*50,text*30)
        assert sum(long_scores.values())==pytest.approx(1,abs=1e-5)
        qa=facts.paired('qa_cross_forward',text,text)
        assert qa['score']>.99


def test_nli_swaps_premise_and_hypothesis_for_reverse_direction(monkeypatch):
    directions = []

    def nli(premise, hypothesis):
        directions.append((premise, hypothesis))
        return {'entailment': .6}

    monkeypatch.setattr(facts, 'nli_direction', nli)
    assert facts.paired('nli_cross', 'original', 'synthetic') == {'entailment': .6}
    assert facts.paired('nli_cross_reverse', 'original', 'synthetic') == {'entailment': .6}
    assert directions == [('original', 'synthetic'), ('synthetic', 'original')]


def test_cross_qa_scores_missing_and_mismatched_facts_as_zero(monkeypatch):
    assert facts.answer_similarity('5 mg', '50 mg') == 0
    assert facts.answer_similarity('5 mg', '5 g') == 0
    assert facts.answer_similarity('kein Fieber', 'Fieber') == 0
    assert facts.answer_similarity('5 mg', '') == 0
    answers = {
        ('Welche Dosis?', 'original'): '5 mg',
        ('Welche Dosis?', 'synthetic'): '',
        ('Welches Symptom?', 'original'): 'Fieber',
        ('Welches Symptom?', 'synthetic'): 'Fieber',
    }

    class Model:
        tokenizer = SimpleNamespace(encode=lambda _, **kwargs: [1])

        def __call__(self, *, question, context, handle_impossible_answer, **kwargs):
            assert handle_impossible_answer
            return {'answer': answers[question, context]}

    monkeypatch.setattr(facts, 'model', lambda _: Model())
    monkeypatch.setattr(facts, 'questions', {'original': ['Welche Dosis?'], 'synthetic': ['Welches Symptom?']}.__getitem__)
    original, synthetic = frame(['original']), frame(['synthetic'])
    assert facts.paired('qa_cross_forward', 'original', 'synthetic') == {'score': 0.}
    assert facts.paired('qa_cross_reverse', 'original', 'synthetic') == {'score': 1.}
    answers['Welches Symptom?', 'synthetic'] = ''
    assert facts.assess_pairs(original, synthetic, 'note', 'qa_cross_forward') == ({1: {'score': 0.}}, [])
    result, notes = facts.assess_pairs(original, synthetic, 'note', 'qa_cross_reverse')
    assert result == {}
    assert 'answerable question in the source text' in notes[0]
