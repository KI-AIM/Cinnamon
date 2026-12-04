import { plainToInstance } from 'class-transformer';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { of } from 'rxjs';
import { NgxEchartsDirective } from 'ngx-echarts';
import { FreeTextInspectionComponent } from './free-text-inspection.component';
import { ChartFrequencyComponent } from '../chart-frequency/chart-frequency.component';
import { ChartCorrelationComponent } from '../chart-correlation/chart-correlation.component';
import { AttributeStatistics, StatisticsValues } from '../../model/statistics';
import { StatisticsService } from '../../services/statistics.service';
import { ProjectConfigurationService } from '../../services/project-configuration.service';
import { SharedModule } from '../../shared.module';

class Inspection extends FreeTextInspectionComponent {
    get groups() { return this.metricGroups; }
}

function attribute(plots: Record<string, unknown>, type = 'TEXT') {
    return plainToInstance(AttributeStatistics, {
        attribute_information: {index: 0, name: 'note', type, scale: 'NOMINAL'},
        important_metrics: {}, details: {}, plot: plots,
    });
}

const chartData = {
    real: {
        x_axis: 'BERTScore F1', y_axis: 'Score', series_label: 'Original ↔ Original', unit: '',
        frequencies: [{label: 'Text_3', value: 1, color_index: 0}, {label: 'Text_2', value: 1, color_index: 0}],
    },
    synthetic: {
        x_axis: 'BERTScore F1', y_axis: 'Score', series_label: 'Original ↔ Synthetic', unit: '',
        frequencies: [{label: 'Text_3', value: .4, color_index: 7}, {label: 'Text_2', value: 1, color_index: 1}],
    },
    comparison: {
        display_name: 'BERTScore F1', description: 'Compares contextual token similarity.', notes: [],
        section: {title: 'Semantic Similarity', description: 'Compares meaning.', order: 2},
        important_metrics: {
            text_bertscore_f1_mean: {
                display_name: 'Mean',
                // Summary uses more observations than the plotted sample.
                values: {real: 1, synthetic: .9},
                difference: {absolute: .1, percentage: 10, color_index: 2},
            },
        },
        overview: {resemblance_score: {value: .9, color_index: 2}},
    },
};

describe('Paired text charts', () => {
    it('passes through paired results and groups them using server metadata', () => {
        const component = new Inspection();
        component.attributes = [
            attribute({
                text_bertscore_f1_distribution: chartData,
            }),
            attribute({text_bertscore_f1_distribution: chartData}, 'STRING'),
        ];
        component.ngOnChanges();
        expect(component.groups.flatMap(group => group.metrics.map(metric => metric.label))).toEqual(['BERTScore F1']);
        const group = component.groups[0].metrics[0];
        expect(group.notes).toEqual([chartData.comparison.description]);
        const mean = group.statistics.important_metrics['text_bertscore_f1_mean'] as StatisticsValues;
        expect(mean).toBeInstanceOf(StatisticsValues);
        expect(mean.values.synthetic).toBe(.9);
        expect(mean.difference.percentage).toBe(10);
        expect(group.statistics.overview!.resemblance_score.value).toBe(.9);

        const section = (title: string, order: number) => ({
            ...chartData, comparison: {...chartData.comparison, section: {title, order, description: title}},
        });
        component.attributes = [
            attribute({semantic: section('Semantic Similarity', 2)}),
            attribute({structure: section('Text Structure', 0), other: section('Semantic Similarity', 2)}),
        ];
        component.ngOnChanges();
        expect(component.groups.map(group => group.section?.title)).toEqual(['Text Structure', 'Semantic Similarity']);
        expect(component.groups[1].metrics.length).toBe(2);
    });

    it('renders the server’s bar order and labels in the Cinnamon chart', async () => {
        await TestBed.configureTestingModule({
            imports: [SharedModule],
            providers: [
                {provide: StatisticsService, useValue: Object.assign(Object.create(StatisticsService.prototype), {
                    getColorScheme: () => Array(11).fill('#008800'),
                })},
                {provide: ProjectConfigurationService, useValue: {
                    projectSettings$: of({metricConfiguration: {colorScheme: 'Default', userDefinedImportance: {}}}),
                    getAllMetrics: ProjectConfigurationService.prototype.getAllMetrics,
                }},
            ],
        }).compileComponents();
        const fixture = TestBed.createComponent(FreeTextInspectionComponent);
        fixture.nativeElement.style.cssText = 'display:block; width:1200px;';
        fixture.componentRef.setInput('attributes', [attribute({
            text_bertscore_f1_distribution: chartData,
            text_pair_summary: {
                display_name: 'Summary',
                description: 'Scores by text pair.',
                heatmap: {
                    xAxis: ['BERTScore F1'],
                    yAxis: ['Text_3', 'Text_2', ...Array.from({length: 11}, (_, i) => `Text_${i + 4}`)],
                    seriesData: [[0, 0, 1], [0, 1, .4]],
                },
                important_metrics: chartData.comparison.important_metrics,
            },
        })]);
        fixture.detectChanges();
        const chartNode = fixture.debugElement.query(By.directive(ChartFrequencyComponent));
        const directive = chartNode.query(By.directive(NgxEchartsDirective)).injector.get(NgxEchartsDirective);
        const heatmap = fixture.debugElement.query(By.directive(ChartCorrelationComponent));
        const heatmapDirective = heatmap.query(By.directive(NgxEchartsDirective)).injector.get(NgxEchartsDirective);
        await Promise.all([
            new Promise(resolve => directive.chartInit.subscribe(resolve)),
            new Promise(resolve => heatmapDirective.chartInit.subscribe(resolve)),
        ]);
        const options = chartNode.componentInstance.chartInstances.getOption();
        expect(options.series.map((series: any) => series.name)).toEqual(['Original ↔ Original', 'Original ↔ Synthetic']);
        expect(options.series[0].data.length).toBe(2);
        expect(options.xAxis[0].data).toEqual(['Text_3', 'Text_2']);
        expect(options.dataZoom ?? []).toEqual([]);
        const summaryOptions = heatmap.componentInstance.chartInstances.getOption();
        expect(summaryOptions.xAxis[0].data).toEqual(['BERTScore F1']);
        expect(summaryOptions.yAxis[0].data.slice(0, 2)).toEqual(['Text_3', 'Text_2']);
        expect(summaryOptions.yAxis[0].inverse).toBeTrue();
        expect(summaryOptions.visualMap[0].show).toBeFalse();
        expect(summaryOptions.dataZoom[0].endValue).toBe(11);
        expect(summaryOptions.series[0].data).toEqual([[0, 0, 1], [0, 1, .4]]);
        expect(fixture.nativeElement.textContent).toContain('Score:');
        expect(fixture.nativeElement.querySelector('h3')?.textContent).toContain('Semantic Similarity');
        expect(fixture.nativeElement.textContent).toContain('Compares meaning.');
        expect(fixture.nativeElement.textContent).not.toContain('Coverage by Attribute');
        expect(fixture.nativeElement.textContent).toContain('Legend');
        expect(fixture.nativeElement.textContent).toContain('Details');
        expect(fixture.nativeElement.querySelector('app-chart-select')).toBeNull();

        const summaryCard = heatmap.nativeElement.closest('app-data-inspection-attribute');
        expect(summaryCard.textContent).not.toContain('Details');
        expect(summaryCard.textContent).toContain('Mean');
        const scrollbar: HTMLElement = heatmap.nativeElement.querySelector('.score-rows-scrollbar');
        expect(scrollbar.scrollHeight).toBe(13 * 24);
        expect(scrollbar.clientHeight).toBe(12 * 24);
        scrollbar.scrollTop = 24;
        scrollbar.dispatchEvent(new Event('scroll'));
        const scrolledOptions = heatmap.componentInstance.chartInstances.getOption();
        expect(scrolledOptions.dataZoom[0].startValue).toBe(1);
        expect(scrolledOptions.dataZoom[0].endValue).toBe(12);
    });
});
