import {Component, Input, ChangeDetectionStrategy} from '@angular/core';
import { ColumnConfiguration } from "@shared/model/column-configuration";
import {HistogramPlotData, StatisticsData} from "../../model/statistics";
import {ChartComponent, Entries} from "../chart/chart.component";
import { EChartsCoreOption } from "echarts/core";
import { DataType } from "../../model/data-type";

@Component({
    selector: 'app-chart-frequency',
    templateUrl: '../chart/chart.component.html',
    styleUrls: ['../chart/chart.component.less'],
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false
})
export class ChartFrequencyComponent extends ChartComponent {
    @Input() public colorScheme!: string;
    @Input() columnConfiguration!: ColumnConfiguration;
    @Input() public data!: Partial<StatisticsData<HistogramPlotData>>;
    @Input() public simple: boolean = false;
    @Input() public limit: number | null = 10;
    @Input() public originalSeriesLabel: string = "Original";
    @Input() public showToolbox: boolean = true;
    @Input() syntheticSeriesLabel: string = "Synthetic";

    protected override createChartOptions(): EChartsCoreOption {
        const plotData = this.data;
        const unit = plotData.synthetic?.unit ?? plotData.real?.unit ?? '%';
        const dataSetLabels: StatisticsData<string> = {
            real: plotData.real?.series_label ?? this.originalSeriesLabel,
            synthetic: plotData.synthetic?.series_label ?? this.syntheticSeriesLabel,
        };

        const colors = this.statisticsService.getColorScheme(this.colorScheme);
        const limit = this.limit;
        const series = [];
        for (const [key, value] of Object.entries(plotData) as Entries<StatisticsData<HistogramPlotData>>) {
            if (!value) continue;
            const bins = value.frequencies;
            const visible = limit ? bins.slice(0, limit) : bins;
            const data = visible.map(bin => ({
                value: bin.value,
                itemStyle: {color: colors[bin.color_index]},
            }));
            if (limit && bins.length > limit) {
                data.push({
                    value: bins.slice(limit).reduce((sum, bin) => sum + (bin.value ?? 0), 0),
                    itemStyle: {color: colors[5]},
                });
            }
            series.push({
                name: dataSetLabels[key],
                type: 'bar',
                data,
                barGap: '-70%',
                barMinHeight: 2,
                color: data.map(bar => bar.itemStyle.color),
            });
        }
        const bins = (plotData.real ?? plotData.synthetic)?.frequencies ?? [];
        const keys = (limit ? bins.slice(0, limit) : bins).map(bin => bin.label);
        if (limit && bins.length > limit) {
            keys.push('Rest');
        }

        const chartTypeName = this.columnConfiguration.type === DataType.TEXT ? (plotData.real?.x_axis ?? plotData.synthetic?.x_axis ?? "Text Length") : "Frequency";
        const chartName = this.createChartName(chartTypeName, plotData as StatisticsData<HistogramPlotData>, this.columnConfiguration, dataSetLabels);

        const options: EChartsCoreOption = {
            ...this.graphOptions(this.simple, chartName, {showToolbox: this.showToolbox}),
            tooltip: {
                trigger: 'axis',
                axisPointer: {
                    type: 'shadow',
                },
                // @ts-ignore
                valueFormatter: (value) => this.statisticsService.formatNumber(value, {dataType: null, max: 3, min: 3, unit: unit})
            },
            xAxis: {
                type: 'category',
                data: keys,
                nameGap: 25,
                nameLocation: 'middle',
            },
            yAxis: {
                max: plotData.real?.y_max ?? plotData.synthetic?.y_max,
                minInterval: 1,
                axisLabel: {
                    show: !this.simple,
                    formatter: unit ? `{value}${unit}` : '{value}'
                },
            },
        };

        // @ts-ignore
        options.series = series;
        return options;
    }
}
