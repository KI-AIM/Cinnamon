"""Build the finished Cinnamon result for a paired text comparison."""
from math import floor, isfinite
from statistics import fmean, stdev


def relative_deviation(original, protected):
    if original == protected:
        return 0.
    if original == 0:
        return None
    percentage = 100 * (abs(original - protected) / abs(original))
    return percentage if isfinite(percentage) else None


def color_index(deviation):
    return 0 if deviation is None else min(10, floor(deviation / 10) + 1)


def summarize(values):
    if not values:
        return [None] * 4
    return [fmean(values), stdev(values) if len(values) > 1 else None, min(values), max(values)]


SUMMARY_STATS = (('mean', 'Mean'), ('std', 'Standard Deviation'), ('min', 'Minimum'), ('max', 'Maximum'))


def point_deviation(plot, point):
    if plot.get('prefer_low_overlap'):
        return point['synthetic']
    if plot.get('ideal_reference'):
        return 100 * abs(point['original'] - point['synthetic'])
    return relative_deviation(point['original'], point['synthetic'])


def format_score_summary(plots, pair_count):
    """Prepare a score heatmap from the full set of paired measurements."""
    rows = {row: [] for row in range(1, pair_count + 1)}
    for column, (_, plot) in enumerate(plots):
        for point in plot['points']:
            deviation = point_deviation(plot, point)
            if deviation is not None:
                rows[point['row']].append((column, 1 - min(100, deviation) / 100))
    averages = {row: fmean(score for _, score in cells) for row, cells in rows.items() if cells}
    ranked = sorted(rows, key=lambda row: (-averages.get(row, -1), row))[:100]
    description = 'Statistics across the average scores of text pairs with at least one measured score.'
    metrics = {
        name: dict(display_name=label, description=description, values=dict(synthetic=value))
        for (name, label), value in zip(SUMMARY_STATS, summarize(averages.values()))
    }
    return {
        'heatmap': {
            'xAxis': [label for label, _ in plots],
            'yAxis': [f'Text_{row}' for row in ranked],
            'seriesData': [[column, y, score] for y, row in enumerate(ranked) for column, score in rows[row]],
        },
        'important_metrics': metrics,
    }


def format_paired_plot(plot, name, metadata):
    points = plot['points']
    prefer_low = plot.get('prefer_low_overlap', False)
    unit = plot['point_unit']
    ideal_reference = plot.get('ideal_reference', False)

    def deviation(original, protected):
        if ideal_reference:
            return 100 * abs(original - protected)
        return relative_deviation(original, protected)
    metrics = {}
    original = summarize([p['original'] for p in points])
    protected = summarize([p['synthetic'] for p in points])
    prefix = name.removesuffix('distribution')
    for (stat, label), a, b in zip(SUMMARY_STATS, original, protected):
        metric = dict(display_name=label, description=metadata['description'], unit=unit,
                      interpretation=('Diff (%) expresses the absolute distance to the ideal as a percentage of the 0–1 scale.'
                                      if ideal_reference else
                                      'Diff (%) uses the original value as its reference. '
                                      'When only the original is zero, the percentage is undefined.'),
                      values=dict(real=a, synthetic=b))
        if a is not None and b is not None:
            percentage = deviation(a, b)
            color = b if prefer_low and stat != 'std' else percentage
            metric['difference'] = dict(absolute=abs(a - b), percentage=percentage, color_index=color_index(color))
        metrics[prefix + stat] = metric

    def rank(point):
        deviation = point_deviation(plot, point)
        return (deviation if deviation is not None else float('inf'), point['row'])

    ranked = sorted(points, key=rank)
    if len(ranked) > 100:
        selected = [ranked[floor(i * (len(ranked) - 1) / 99 + .5)] for i in range(100)]
    else:
        selected = ranked

    original_label, protected_label = None, None
    if ideal_reference:
        original_label = 'Ideal reference'
        protected_label = plot.get('observed_label', 'Original ↔ Synthetic')
    elif plot.get('self_reference'):
        original_label, protected_label = 'Original ↔ Original', 'Original ↔ Synthetic'
    frequencies = {
        side: [
            dict(label=f'Text_{p["row"]}', value=p[field],
                 color_index=0 if side == 'real' else color_index(point_deviation(plot, p)))
            for p in selected
        ]
        for side, field in [('real', 'original'), ('synthetic', 'synthetic')]
    }
    label = metadata['display_name']
    series = {
        side: dict(x_axis=label, y_axis=plot['y_axis'], y_max=plot['y_max'], unit=unit,
                   series_label=series_label, frequencies=frequencies[side])
        for side, series_label in [('real', original_label), ('synthetic', protected_label)]
    }
    mean_deviation = metrics[prefix + 'mean'].get('difference', {}).get('percentage')
    comparison = dict(display_name=label, description=metadata['description'],
                      notes=plot['notes'], important_metrics=metrics)
    if metadata.get('section'):
        comparison['section'] = metadata['section']
    if 'coverage_by_attribute' in plot:
        coverage = plot['coverage_by_attribute']
        axes = dict(x_axis='Coverage by Attribute', y_axis='Coverage', y_max=100, unit='%')
        comparison['coverage_by_attribute'] = {
            'real': dict(**axes, series_label='Ideal coverage', frequencies=[
                dict(label=attribute, value=100 if value is not None else None, color_index=0)
                for attribute, value in coverage.items()
            ]),
            'synthetic': dict(**axes, series_label='Synthetic coverage', frequencies=[
                dict(label=attribute, value=value,
                     color_index=color_index(100 - value) if value is not None else 0)
                for attribute, value in coverage.items()
            ]),
        }
    if mean_deviation is not None:
        comparison['overview'] = {
            'resemblance_score': dict(value=1 - min(100, mean_deviation) / 100, color_index=color_index(mean_deviation)),
        }
    return {**series, 'comparison': comparison}
