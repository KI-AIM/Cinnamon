from free_text.semantic_similarity import semantic_cache
from free_text.common import language_model_cache


def dispatch_metrics(real_data, synthetic_data, config, metric_functions, raw_data=None):
    """Run selected metrics with raw text inputs and evaluation-scoped model caches."""
    selected = config.get('evaluation_configuration', {})
    results = {}
    with semantic_cache(), language_model_cache():
        for category, functions in metric_functions.items():
            results[category] = {}
            frames = (real_data, synthetic_data)
            if category == 'free_text' and raw_data is not None:
                frames = tuple(raw.copy(deep=False) for raw in raw_data)
                for raw, processed in zip(frames, (real_data, synthetic_data)):
                    raw.attrs = processed.attrs.copy()
            for metric, params in selected.get(category, {}).items():
                if metric not in functions:
                    print(f"Warning: Metric '{metric}' not found in {category} and will be skipped.")
                elif params is None or isinstance(params, dict):
                    results[category][metric] = functions[metric](*frames, **(params or {}))
                else:
                    print(f"Warning: Unexpected parameter format for metric '{metric}'.")
    return results
