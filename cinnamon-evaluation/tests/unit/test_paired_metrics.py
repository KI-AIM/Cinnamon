import json
import sys
from pathlib import Path

import pandas as pd
import pytest
import yaml

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
from dispatcher import dispatch_metrics
from free_text import common, fact_preservation, rewriting, semantic_similarity
from evaluation_metrics import metric_functions_cross_sectional, metric_functions_longitudinal

metrics = metric_functions_cross_sectional['free_text']


def frame(values):
    result = pd.DataFrame({'note': values})
    result.attrs['column_types'] = {'note': 'TEXT'}
    return result


def plot(name, original, protected):
    return metrics[name + '_distribution'](original, protected)['synthetic']['note']


@pytest.mark.parametrize('format', ['cross-sectional', 'longitudinal'])
def test_catalog_and_available_options_match_pair_calculations(format):
    from app import app

    metrics = (metric_functions_cross_sectional if format == 'cross-sectional'
               else metric_functions_longitudinal)['free_text']
    path = Path(__file__).resolve().parents[2] / 'free_text' / 'overview_free_text_metrics.yaml'
    groups = yaml.safe_load(path.read_text())['free_text']['groups']
    entries = [metric for group in groups for metric in group['metrics']]
    assert len(entries) == len(metrics) == 25
    assert {entry['function_name'] for entry in entries} == metrics.keys()
    assert all(entry['visualization_type'] == 'plot' for entry in entries)
    assert [group['group'] for group in groups] == [
        'Text Structure', 'Rewriting', 'Semantic Similarity', 'Fact Preservation',
    ]
    response = app.test_client().get('/get_evaluation_metrics/' + format)
    assert response.status_code == 200
    options = yaml.safe_load(response.data)['configurations']['free_text']['options']
    assert options.keys() == metrics.keys()
    assert not {'text_distinct_4_distribution', 'text_distinct_5_distribution'} & options.keys()
    modules = ['text_structure', 'rewriting', 'semantic_similarity', 'fact_preservation']
    for order, group in enumerate(groups):
        for metric in group['metrics']:
            assert metrics[metric['function_name']].__module__ == 'free_text.' + modules[order]
            assert options[metric['function_name']]['section'] == {
                'title': group['group'], 'description': group['description'], 'order': order,
            }



def test_lengths_and_lexical_diversity_preserve_row_numbers_and_skip_unavailable_values():
    original, protected = frame(['One. Two.', None, 'Three.']), frame(['One two.', 'Unused.', ''])
    count = plot('text_sentence_count_pair', original, protected)
    assert count['points'] == [dict(row=1, original=2, synthetic=1), dict(row=3, original=1, synthetic=0)]
    assert plot('text_sentence_length_pair', original, protected)['points'] == [dict(row=1, original=1, synthetic=2)]
    assert plot('text_distinct_2', original, protected)['points'] == [dict(row=1, original=100, synthetic=100)]
    assert plot('text_length_pair', original, protected.iloc[:1])['points'] == []


def test_literal_coverage_counts_exclude_ids_and_missing_values():
    original, protected = frame(['One.', 'Two.']), frame(['Aspirin.', None])
    original['age'] = pd.Series([80, None], dtype=object)
    original['medicine'] = ['ASPIRIN', 'B']
    original['key'] = ['1', '2']
    original['empty'] = [None, None]
    original.attrs['column_types'] = {
        'note': 'TEXT', 'age': 'INTEGER', 'medicine': 'STRING', 'key': 'ID', 'empty': 'STRING',
    }
    result = plot('text_pair_attribute_coverage', original, protected)
    assert result['points'] == [dict(row=1, original=2, synthetic=1), dict(row=2, original=1, synthetic=0)]
    assert result['coverage_by_attribute'] == {'age': 0., 'medicine': 50., 'empty': None}


@pytest.mark.parametrize('name', ['text_jaccard', 'text_ngram_2', 'text_ngram_3', 'text_ngram_5'])
def test_overlap_uses_measured_self_reference_and_actual_overlap(name):
    original = frame(['one two three four five', None, 'one two three four five'])
    protected = frame(['one two three four five', 'unused', 'six seven eight nine ten'])
    result = plot(name, original, protected)
    assert result['points'] == [dict(row=1, original=100, synthetic=100), dict(row=3, original=100, synthetic=0)]
    assert result['prefer_low_overlap'] and result['point_unit'] == '%'


def test_perplexity_omits_incomplete_pairs_without_reordering(monkeypatch):
    monkeypatch.setattr(rewriting, 'perplexity', float)
    result = plot('text_perplexity_pair', frame(['10', None, '30']), frame(['20', '100', 'fail']))
    assert result['points'] == [dict(row=1, original=10, synthetic=20)]
    assert result['notes']


def test_all_pair_charts_reach_evaluation_callback(monkeypatch):
    import app

    monkeypatch.setattr(semantic_similarity, 'load_model', lambda *args: object())
    monkeypatch.setattr(semantic_similarity, 'cosine_pair', lambda model, a, b: ({'cosine': 1 if a == b else .7}, False))
    calls, model_calls = [], []

    def bert(model, a, b):
        calls.append((a, b))
        return dict.fromkeys(('precision', 'recall', 'f1'), 1 if a == b else .7), False

    def compare(method, a, b):
        model_calls.append((method, a, b))
        if method == 'nli_cross_reverse':
            return dict(entailment=.4, neutral=.5, contradiction=.1)
        if method.startswith('nli'):
            return dict(entailment=.7, neutral=.25, contradiction=.05)
        return {'score': .2 if method == 'qa_cross_reverse' else .7}

    monkeypatch.setattr(semantic_similarity, 'bert_pair', bert)
    monkeypatch.setattr(fact_preservation, 'paired', compare)
    monkeypatch.setattr(rewriting, 'perplexity', lambda text: 10.)
    posted = []
    monkeypatch.setattr(app.requests, 'post', lambda url, **kwargs: posted.append(kwargs))
    monkeypatch.setattr(app, 'send_callback_error', lambda *args: pytest.fail(str(args[2])))
    attrs = {'configurations': [
        dict(name='note', type='TEXT', index=0, scale='NOMINAL', configurations=[]),
        dict(name='age', type='STRING', index=1, scale='NOMINAL', configurations=[]),
    ]}
    original, protected = frame(['one two three four five']), frame(['one two three four six'])
    original['age'], protected['age'] = ['five'], ['six']
    selected = dict.fromkeys(metrics, {})
    config = {'evaluation_configuration': {'data_format': 'cross-sectional', 'free_text': selected}}
    app.evaluate_data('test', 'http://unused', attrs, config, original, protected)
    result = json.load(posted[0]['files']['metrics_file'][1])['resemblance']['attributes'][0]
    assert set(result['plot']) == {*metrics, 'text_pair_summary'}
    summary = result['plot']['text_pair_summary']
    assert summary['heatmap']['yAxis'] == ['Text_1']
    assert len(summary['heatmap']['xAxis']) == len(metrics)
    assert summary['important_metrics']['mean']['values']['synthetic'] is not None
    coverage = result['plot']['text_pair_attribute_coverage_distribution']['comparison']['coverage_by_attribute']
    assert coverage['real']['frequencies'] == [dict(label='age', value=100, color_index=0)]
    assert coverage['synthetic']['frequencies'] == [dict(label='age', value=0, color_index=10)]
    assert coverage['synthetic']['unit'] == '%' and coverage['synthetic']['y_max'] == 100
    assert len(calls) == 2  # Three BERTScore variants share both inference runs.
    for name in metrics:
        value = result['plot'][name]
        assert value['real']['frequencies'] and value['synthetic']['frequencies']
        assert value['comparison']['display_name'] and value['comparison']['description']
        assert [metric['display_name'] for metric in value['comparison']['important_metrics'].values()] == [
            'Mean', 'Standard Deviation', 'Minimum', 'Maximum',
        ]
    nli = result['plot']['text_nli_cross_entailment_distribution']
    assert nli['comparison']['section']['title'] == 'Fact Preservation'
    assert nli['comparison']['section']['order'] == 3
    assert nli['comparison']['section']['description']
    assert nli['real']['series_label'] == 'Ideal reference'
    assert nli['synthetic']['series_label'] == 'Original → Synthetic'
    assert nli['synthetic']['frequencies'][0]['value'] == .7
    reverse = result['plot']['text_nli_cross_reverse_entailment_distribution']
    assert reverse['real']['frequencies'][0]['value'] == 1.
    assert reverse['synthetic']['series_label'] == 'Synthetic → Original'
    assert reverse['synthetic']['frequencies'][0]['value'] == .4
    assert model_calls == [
        ('nli_cross', 'one two three four five', 'one two three four six'),
        ('nli_cross_reverse', 'one two three four five', 'one two three four six'),
        ('qa_cross_forward', 'one two three four five', 'one two three four six'),
        ('qa_cross_reverse', 'one two three four five', 'one two three four six'),
    ]
    for direction, label, expected in [('forward', 'Original → Synthetic', .7), ('reverse', 'Synthetic → Original', .2)]:
        qa = result['plot'][f'text_qa_cross_{direction}_distribution']
        assert qa['synthetic']['series_label'] == label
        assert qa['synthetic']['frequencies'][0]['value'] == expected
    contradiction = result['plot']['text_nli_cross_contradiction_distribution']
    mean = contradiction['comparison']['important_metrics']['text_nli_cross_contradiction_mean']
    assert mean['values'] == {'real': 0., 'synthetic': .05}
    assert mean['difference']['percentage'] == pytest.approx(5.)
    assert contradiction['comparison']['overview']['resemblance_score']['value'] == pytest.approx(.95)
    f1 = result['plot']['text_bertscore_f1_distribution']['comparison']
    assert f1['important_metrics']['text_bertscore_f1_mean']['difference']['percentage'] == pytest.approx(30)
    assert f1['overview']['resemblance_score']['value'] == pytest.approx(.7)


def test_finished_chart_samples_bars_but_summarizes_all_pairs():
    from free_text.common import paired_plot
    from free_text.presentation import format_paired_plot

    points = [dict(row=row, original=100, synthetic=70 if row > 1 else 0)
              for row in range(1, 5001)]
    chart = format_paired_plot(paired_plot(points, 'Length'), 'text_length_pair_distribution',
                              dict(display_name='Text Length', description='Compares character counts.'))
    bars = chart['synthetic']['frequencies']
    assert len(bars) == 100
    assert bars[0]['label'] == 'Text_2'
    assert bars[-1] == dict(label='Text_1', value=0, color_index=10)
    assert 'points' not in chart['synthetic']
    metrics = chart['comparison']['important_metrics']
    assert metrics['text_length_pair_mean']['values']['synthetic'] == pytest.approx(70 * 4999 / 5000)
    assert metrics['text_length_pair_std']['values']['synthetic'] == pytest.approx(70 / 5000**.5)
    assert chart['comparison']['overview']['resemblance_score']['value'] == pytest.approx(.69986)


def test_score_summary_uses_all_rows_and_ranks_available_scores():
    from free_text.common import paired_plot
    from free_text.presentation import format_score_summary

    length = paired_plot([dict(row=1, original=10, synthetic=5),
                         dict(row=105, original=10, synthetic=10),
                         *(dict(row=row, original=10, synthetic=0) for row in range(4, 105))], 'Length')
    overlap = paired_plot([dict(row=1, original=100, synthetic=80),
                          dict(row=2, original=100, synthetic=10)], 'Overlap')
    overlap['prefer_low_overlap'] = True
    result = format_score_summary([('Length', length), ('Overlap', overlap)], pair_count=105)
    heatmap = result['heatmap']
    assert heatmap['xAxis'] == ['Length', 'Overlap']
    assert heatmap['yAxis'][:4] == ['Text_105', 'Text_2', 'Text_1', 'Text_4']
    assert len(heatmap['yAxis']) == 100 and len(heatmap['seriesData']) == 101
    assert heatmap['seriesData'][0] == [0, 0, 1.]
    assert heatmap['seriesData'][3] == pytest.approx([1, 2, .2])
    assert result['important_metrics']['mean']['values']['synthetic'] == pytest.approx(2.25 / 104)
    assert result['important_metrics']['min']['values']['synthetic'] == 0.


def test_zero_original_retains_absolute_difference_without_percentage_or_score():
    from free_text.common import paired_plot
    from free_text.presentation import format_paired_plot

    data = paired_plot([dict(row=7, original=0, synthetic=.2)], 'Score')
    chart = format_paired_plot(data, 'text_nli_cross_contradiction_distribution',
                              dict(display_name='NLI Contradiction', description='Contradiction probability.'))
    comparison = chart['comparison']
    assert 'overview' not in comparison
    mean = comparison['important_metrics']['text_nli_cross_contradiction_mean']
    assert mean['difference'] == dict(absolute=.2, percentage=None, color_index=0)


def test_dispatcher_routes_raw_and_processed_data_and_validates_selection(capsys):
    original, protected = frame(['raw original']), frame(['raw synthetic'])
    processed_original, processed_protected = frame(['processed original']), frame(['processed synthetic'])
    original.attrs = {'source': 'original'}

    def compare(real, synthetic, suffix=''):
        assert semantic_similarity._cache.get() is not None
        assert common.model_cache.get() is not None
        assert real.attrs['column_types'] == {'note': 'TEXT'}
        return real['note'][0], synthetic['note'][0] + suffix

    functions = {'resemblance': {'compare': compare}, 'free_text': {'compare': compare, 'invalid': compare},
                 'utility': {'unselected': lambda *args: pytest.fail('Unselected metric ran')}}
    config = {'evaluation_configuration': {
        'resemblance': {'compare': None},
        'free_text': {'compare': {'suffix': '!'}, 'unknown': {}, 'invalid': []},
    }}
    result = dispatch_metrics(processed_original, processed_protected, config, functions,
                              raw_data=(original, protected))
    assert result == {'resemblance': {'compare': ('processed original', 'processed synthetic')},
                      'free_text': {'compare': ('raw original', 'raw synthetic!')}, 'utility': {}}
    assert original.attrs == {'source': 'original'}
    warnings = capsys.readouterr().out
    assert "Metric 'unknown' not found" in warnings
    assert "Unexpected parameter format for metric 'invalid'" in warnings
    assert semantic_similarity._cache.get() is None
    assert common.model_cache.get() is None


def test_dispatcher_clears_model_caches_after_failure():
    def fail(*args):
        semantic_similarity._cache.get()['cached'] = object()
        common.model_cache.get()['cached'] = object()
        raise ValueError('Metric failed')

    with pytest.raises(ValueError, match='Metric failed'):
        dispatch_metrics(frame(['original']), frame(['synthetic']),
                         {'evaluation_configuration': {'free_text': {'fail': {}}}},
                         {'free_text': {'fail': fail}})
    assert semantic_similarity._cache.get() is None
    assert common.model_cache.get() is None
