import { Component, Input, OnChanges } from '@angular/core';
import { plainToInstance } from 'class-transformer';
import { AttributeStatistics, HistogramPlotData, StatisticsData, TextPairSummary } from '../../model/statistics';
import { DataType } from '../../model/data-type';

interface MetricSection {
    title: string;
    description: string;
    order: number;
}

interface PairedTextPlot extends StatisticsData<HistogramPlotData> {
    comparison?: {
        display_name: string;
        description: string;
        notes: string[];
        important_metrics: AttributeStatistics['important_metrics'];
        overview?: AttributeStatistics['overview'];
        coverage_by_attribute?: StatisticsData<HistogramPlotData>;
        section: MetricSection;
    };
}

interface FreeTextMetric {
    label: string;
    statistics: AttributeStatistics;
    notes: string[];
}

interface FreeTextMetricGroup {
    section: MetricSection;
    metrics: FreeTextMetric[];
}

@Component({
    selector: 'app-free-text-inspection',
    templateUrl: './free-text-inspection.component.html',
    standalone: false,
})
export class FreeTextInspectionComponent implements OnChanges {
    @Input() attributes: AttributeStatistics[] = [];
    @Input() sourceProcess: string | null = null;
    protected metricGroups: FreeTextMetricGroup[] = [];
    protected summaries: AttributeStatistics[] = [];
    protected summaryInfo?: TextPairSummary;

    ngOnChanges(): void {
        const groups = new Map<number, FreeTextMetricGroup>();
        this.summaries = [];
        this.summaryInfo = undefined;
        for (const source of this.attributes) {
            if (source.attribute_information.type !== DataType.TEXT) continue;
            const summary = source.plot?.text_pair_summary;
            if (summary) {
                this.summaryInfo ??= summary;
                this.summaries.push(plainToInstance(AttributeStatistics, {
                    attribute_information: source.attribute_information,
                    important_metrics: summary.important_metrics,
                    details: {},
                    plot: {score_heatmap: summary.heatmap},
                }));
            }
            for (const chart of Object.values(source.plot ?? {}) as PairedTextPlot[]) {
                const comparison = chart?.comparison;
                if (!comparison) continue;
                const section = comparison.section;
                const order = section.order;
                let group = groups.get(order);
                if (!group) {
                    group = {section, metrics: []};
                    groups.set(order, group);
                }
                group.metrics.push({
                    label: comparison.display_name,
                    notes: [comparison.description, ...comparison.notes],
                    statistics: plainToInstance(AttributeStatistics, {
                        attribute_information: source.attribute_information,
                        important_metrics: comparison.important_metrics,
                        details: {},
                        plot: {
                            frequency_plot: {real: chart.real, synthetic: chart.synthetic},
                            coverage_by_attribute: comparison.coverage_by_attribute,
                        },
                        overview: comparison.overview,
                    }),
                });
            }
        }
        this.metricGroups = [...groups.entries()].sort(([a], [b]) => a - b).map(([, group]) => group);
    }
}
