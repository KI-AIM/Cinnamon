import { ColumnConfiguration } from "./column-configuration";
import { plainToInstance, Transform, Type } from "class-transformer";
import { TransformFnParams } from "class-transformer/types/interfaces";
import { ProcessStatus } from "../../core/enums/process-status";

export class StatisticsResponse {
    status: ProcessStatus;

    @Transform(params => plainToInstance(Statistics, JSON.parse(params.value)), {toClassOnly: true})
    statistics: Statistics;

    constructor(status?: ProcessStatus) {
        if (status != null) {
            this.status = status;
        }
    }
}

export class Statistics {
    @Type(() => OverviewStatistics)
    Overview: OverviewStatistics;

    @Type(() => ResemblanceStatistics)
    resemblance: ResemblanceStatistics;

    @Type(() => UtilityStatistics)
    utility: UtilityStatistics;
}

export class ResemblanceStatistics {
    display_name: string;
    description: string;
    @Type(() => AttributeStatistics)
    attributes: AttributeStatistics[];
}

export class AttributeStatistics {
    @Transform(transformStatisticsValuesRecord, { toClassOnly: true })
    important_metrics: Record<string, StatisticsValueTypes>;

    @Transform(transformStatisticsValuesRecord, { toClassOnly: true })
    details: Record<string, StatisticsValueTypes>;

    @Type(() => StatisticsDataOverview)
    overview?: StatisticsDataOverview;

    @Type(() => PlotData)
    plot: PlotData;

    @Type(() => ColumnConfiguration)
    attribute_information: ColumnConfiguration;
}

export class PlotData {
    score_heatmap?: ScoreHeatmapData;
    text_pair_summary?: TextPairSummary;

    @Type(() => StatisticsData<DensityPlotData>)
    density?: StatisticsData<DensityPlotData>;

    @Type(() => StatisticsData<HistogramPlotData>)
    histogram?: StatisticsData<HistogramPlotData>;

    @Type(() => StatisticsData<HistogramPlotData>)
    frequency_plot?: StatisticsData<HistogramPlotData>;

    @Type(() => StatisticsData<HistogramPlotData>)
    coverage_by_attribute?: StatisticsData<HistogramPlotData>;

    @Type(() => StatisticsData<CorrelationPlotData>)
    visualize_columnwise_correlations?: StatisticsData<CorrelationPlotData>;
}

export interface ScoreHeatmapData {
    xAxis: string[];
    yAxis: string[];
    seriesData: number[][];
}

export interface TextPairSummary {
    display_name: string;
    description: string;
    heatmap: ScoreHeatmapData;
    important_metrics: AttributeStatistics['important_metrics'];
}

export class StatisticsMetaData {
    unit?: string;
    display_name: string;
    description: string;
    interpretation: string;
}

export class StatisticsValues extends StatisticsMetaData {
    @Type(() => StatisticsData<number>)
    values: StatisticsData<number>;

    @Type(() => StatisticsDifference)
    difference: StatisticsDifference;
}

export class StatisticsValuesNominal<T> extends StatisticsMetaData {
    @Type(() => StatisticsData<T>)
    values: StatisticsData<T>;
}

export class StatisticsDataOverview {
    // Always present
    calculate_columnwise_correlations: number;
    calculate_columnwise_correlations_distance: number;
    missing_values_count: number;
    resemblance_score: { value: number, color_index: number };

    // For numerical attributes
    fifth_percentile?: number;
    kolmogorov_smirnov?: number;
    maximum?: number;
    mean?: number;
    median?: number;
    minimum?: number;
    ninety_fifth_percentile?: number;
    q1?: number;
    q3?: number;
    standard_deviation?: number;
    variance?: number;

    // For categorical values
    distinct_values?: number;
    hellinger_distance?: number;
    mode?: number;
}

export type StatisticsValueTypes = StatisticsValues | StatisticsValuesNominal<any>;

export class StatisticsDifference {
    absolute: number;
    percentage: number;
    color_index: number;
}

export class StatisticsData<T> {
    real: T;
    synthetic: T
}

export class DensityPlotData {
    x_values: number[] | string[];
    density: number[];
    x_axis: string;
    y_axis: string;
    color_index: number;
}

export class HistogramPlotData {
    unit?: string;
    series_label?: string;
    y_max?: number;
    @Type(() => HistogramData)
    frequencies: HistogramData[];

    x_axis: string;
    y_axis: string;
}

export class HistogramData {
    value: number | null;
    color_index: number;
    label: string;
}

export class CorrelationPlotData {
    correlation_values: number[];
    x_axis: string;
    x_values: string[];
    y_axis: string;
}

export class UtilityMetricData2 extends StatisticsMetaData {
    @Type(() => Predictions)
    real: Predictions;
    @Type(() => Predictions)
    synthetic: Predictions;
    @Type(() => Predictions)
    difference: Predictions;
}

export class UtilityMetricData3 extends StatisticsMetaData {
    @Type(() => UtilityData)
    predictions: UtilityData;
}

export class UtilityStatisticsData {
    classifier: string;
    score: number;
    color_index: number;
}

export class UtilityData {
    [key: string]: UtilityStatisticsData[]
}

export class Predictions {
    @Type(() => UtilityData)
    predictions: UtilityData;
}

export class UtilityStatistics {
    display_name: string;
    description: string;
    @Transform(transformUtilityMetricData, { toClassOnly: true })
    methods: UtilityMetricDataObject;
}

export class OverviewStatistics {
    display_name: string;
    description: string;

    @Type(() => AggregatedMetrics)
    aggregated_metrics: AggregatedMetrics;
}

export class AggregatedMetrics {
    @Type(() => AggregatedMetric)
    overall_resemblance: AggregatedMetric;

    @Type(() => AggregatedMetric)
    overall_utility: AggregatedMetric;

    @Type(() => AggregatedCorrelation)
    overall_correlation: AggregatedCorrelation;
}

export class AggregatedMetric {
    description: string;

    @Type(() => StatisticsData<number>)
    values: StatisticsData<number>;
}

export class AggregatedCorrelation {
    description: string;

    @Type(() => OverallCorrelation)
    values: OverallCorrelation;
}

export class OverallCorrelation extends StatisticsData<Array<Array<number>>> {
    distance: number;
    labels: string[];
    quality: string;
    range_high: number;
    range_label: string;
    range_low: number;
    similarity: number;
}

export type UtilityMetricDataObject = { [key: string]: UtilityMetricData2 | UtilityMetricData3 };

export type GraphType = 'correlation' | 'density' | 'frequency' | 'histogram' | 'heatmap';

function transformStatisticsValuesRecord(params: TransformFnParams): Record<string, StatisticsValueTypes> {
    if (!params.value) {
        return {};
    }

    return Object.fromEntries(
        Object.entries(params.value).map(([key, val]) => {
            if (val instanceof Object && Object.keys(val).includes('difference')) {
                return [key, plainToInstance(StatisticsValues, val)];
            } else {
                return [key, plainToInstance(StatisticsValuesNominal<any>, val)];
            }
        })
    );
}

function transformUtilityMetricData(params: TransformFnParams): UtilityMetricDataObject {
    if (!params.value) {
        return {};
    }

    const result: UtilityMetricDataObject = {};
    for (const obj of params.value) {
        for (const [key, value] of Object.entries(obj)) {
            const type = utilityMetricDataFactory2(value);
            if (type) {
                result[key] = type;
            }
        }

    }
    return result;
}

function utilityMetricDataFactory2(data: any): UtilityMetricData2 | UtilityMetricData3 | null {
    if (!data) {
        return null;
    }

    if ('real' in data && 'synthetic' in data && 'difference' in data) {
        return plainToInstance(UtilityMetricData2, data);
    } else if ('predictions' in data) {
        return plainToInstance(UtilityMetricData3, data);
    }

    return null;
}
