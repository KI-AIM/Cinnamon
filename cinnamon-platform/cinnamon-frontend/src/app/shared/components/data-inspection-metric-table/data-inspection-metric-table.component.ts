import { Component, Input, OnInit, ChangeDetectionStrategy } from '@angular/core';
import { MetricTableData, MetricTableFilterData, MetricTableSortData, SortType } from "@shared/model/metric-table-data";
import { ProjectSettings } from "@shared/model/project-settings";
import { AttributeStatistics, StatisticsData, StatisticsValues, StatisticsValueTypes } from "@shared/model/statistics";
import { ProjectConfigurationService } from "@shared/services/project-configuration.service";
import { StatisticsService } from "@shared/services/statistics.service";
import { combineLatest, Observable } from "rxjs";

/**
 * Table showing metrics for a specific attribute.
 *
 * @author Daniel Preciado-Marquez
 */
@Component({
  selector: 'app-data-inspection-metric-table',
  standalone: false,
  templateUrl: './data-inspection-metric-table.component.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrl: './data-inspection-metric-table.component.less'
})
export class DataInspectionMetricTableComponent implements OnInit {
    /**
     * Resemblance statistics for the attribute.
     */
    @Input() public attributeStatistics!: AttributeStatistics;

    /**
     * Name of the protected dataset.
     */
    @Input() public datasetDisplayName!: string;
    @Input() public referenceDisplayName = 'Original';
    @Input() public freeTextComparison = false;

    /**
     * Which data should be shown if the {@link #tableType} is {@link MetricTableType#SINGLE}
     */
    @Input() public mainData: 'real' | 'synthetic' = 'real';

    /**
     * If info elements like info icons or legend buttons should be shown.
     */
    @Input() public showInfo: boolean = true;

    /**
     * The context data of the search and filter.
     * If null, the table has no filter nor sort function.
     */
    @Input() public tableData: MetricTableData | null = null;

    /**
     * Type of the table to be displayed.
     * See {@link MetricTableType}.
     */
    @Input() public tableType!: MetricTableType;

    protected metrics: Array<[string, StatisticsValueTypes]>;

    protected pageData$: Observable<{
        projectSettings: ProjectSettings,
    }>;

    protected readonly MetricTableFilterData = MetricTableFilterData;
    protected readonly MetricTableType = MetricTableType;

    public constructor(
        protected readonly projectConfigService: ProjectConfigurationService,
        protected readonly statisticsService: StatisticsService,
    ) {
    }

    public ngOnInit(): void {
        this.metrics = this.projectConfigService.getAllMetrics(this.attributeStatistics);
        this.pageData$ = combineLatest({
            projectSettings: this.projectConfigService.projectSettings$,
        });
    }

    /**
     * Updates the sort context of the table based on the given type, i.e., the column that was clicked.
     *
     * @param sortData The sort context of the table.
     * @param type The type of the columns which has been clicked.
     * @protected
     */
    protected sort(sortData: MetricTableSortData | null | undefined, type: SortType): void {
        if (!sortData) {
            return;
        }

        if (sortData.column === type) {
            if (sortData.direction === 'asc') {
                sortData.direction = 'desc';
            } else if (sortData.direction === 'desc') {
                sortData.column = null;
                sortData.direction = null;
            }
        } else {
            sortData.column = type;
            sortData.direction = 'asc';
        }
    }

    /**
     * Gets the absolute or proportional difference of the give metric.
     *
     * @param data The metric data.
     * @param which The difference to be returned.
     * @protected
     */
    protected getDifference(data: StatisticsValueTypes, which: 'absolute' | 'percentage'): number | string  {
        if (data instanceof StatisticsValues) {
            return data.difference?.[which] ?? "N/A";
        } else {
            return "N/A";
        }
    }

    protected formatComparisonValue(metric: StatisticsValueTypes, column: 'real' | 'synthetic' | 'absolute' | 'percentage'): string {
        const absoluteOrPercent = column === 'absolute' || column === 'percentage';
        const value = absoluteOrPercent ? this.getDifference(metric, column) : this.getValue(metric.values, column);
        if (this.freeTextComparison) {
            return this.statisticsService.formatNumber(value, {
                maximumFractionDigits: column === 'percentage' ? 2 : 3,
                min: column === 'percentage' ? undefined : 3,
                unit: column === 'percentage' ? '%' : column === 'absolute' && metric.unit === '%' ? 'pp' : metric.unit,
                unitSpace: true,
            });
        }
        const dataType = this.attributeStatistics.attribute_information.type;
        return this.statisticsService.formatNumber(value, column === 'absolute' ? {dataType}
            : column === 'percentage' ? {max: 3, min: 3} : {dataType, max: 3, min: 3});
    }

    /**
     * Gets the value of the real or protected datasets of the given metric
     *
     * @param data The metric data.
     * @param which The value to be returned.
     * @protected
     */
    protected getValue(data: StatisticsData<any>, which : 'real' | 'synthetic'): number | string {
        return this.statisticsService.getValue(data, which);
    }
}

/**
 * Type of the table to be displayed.
 */
export enum MetricTableType {
    /**
     * Shows metrics for the original and protected data as well as the difference.
     */
    COMPARISON = "COMPARISON",
    /**
     * Shows only metrics for a specific dataset.
     */
    SINGLE = "SINGLE",
}
