import {
  Component,
  Input, OnInit,
  TemplateRef,
  ChangeDetectionStrategy
} from '@angular/core';
import { MatDialog } from "@angular/material/dialog";
import { areEnumValuesEqual } from "src/app/shared/helper/enum-helper";
import { DataScale } from "src/app/shared/model/data-scale";
import { AttributeStatistics, GraphType, StatisticsValueTypes } from "../../model/statistics";
import { StatisticsService } from "../../services/statistics.service";
import { DataType } from "../../model/data-type";
import { combineLatest, Observable } from "rxjs";
import { MetricImportance, ProjectSettings } from "../../model/project-settings";
import { ProjectConfigurationService } from "../../services/project-configuration.service";

@Component({
    selector: 'app-data-inspection-attribute',
    templateUrl: './data-inspection-attribute.component.html',
    styleUrls: ['./data-inspection-attribute.component.less'],
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false
})
export class DataInspectionAttributeComponent implements OnInit {
    @Input() public attributeStatistics!: AttributeStatistics;
    @Input() public sourceDataset: string | null = null;
    @Input() public sourceProcess: string | null = null;
    @Input() public mainData: 'real' | 'synthetic' = 'real';
    @Input() public processingSteps: string[] = [];
    @Input() public freeTextLabel = '';

    protected get freeTextMode(): boolean { return !!this.freeTextLabel; }

    protected metrics: Array<[string, StatisticsValueTypes]>;
    protected originalDisplayName: string;
    protected syntheticDisplayName: string;
    protected hasSynthetic: boolean = false;

    protected graphType: GraphType = 'histogram';

    protected pageData$: Observable<{
        projectSettings: ProjectSettings,
    }>;

    constructor(
        private matDialog: MatDialog,
        private readonly projectConfigService: ProjectConfigurationService,
        protected statisticsService: StatisticsService,
    ) {
    }

    ngOnInit() {
        this.graphType = this.isContinuous() ? 'histogram' : 'frequency';
        this.hasSynthetic = this.mainData == 'synthetic';
        this.metrics = this.projectConfigService.getAllMetrics(this.attributeStatistics);
        this.originalDisplayName = this.statisticsService.getOriginalName(this.sourceDataset);
        this.syntheticDisplayName = this.statisticsService.getSyntheticName(this.processingSteps);

        this.pageData$ = combineLatest({
            projectSettings: this.projectConfigService.projectSettings$,
        });
    }

    protected isContinuous(): boolean {
        return this.attributeStatistics.plot.density != null;
    }

    protected isTextAttribute(): boolean {
        return this.attributeStatistics.attribute_information.type === DataType.TEXT;
    }

    protected openDetailsDialog(templateRef: TemplateRef<any>) {
        this.matDialog.open(templateRef, {
            width: '80%',
        });
    }

    protected readonly areEnumValuesEqual = areEnumValuesEqual;
    protected readonly DataScale = DataScale;
    protected readonly DataType = DataType;
    protected readonly MetricImportance = MetricImportance;
}
