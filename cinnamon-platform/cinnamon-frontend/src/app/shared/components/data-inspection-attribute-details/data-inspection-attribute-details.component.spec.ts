import { CommonModule } from '@angular/common';
import { ApplicationRef, Component, Input, NO_ERRORS_SCHEMA } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { MatMenuModule } from '@angular/material/menu';
import { of } from 'rxjs';
import { FormsModule } from '@angular/forms';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { ChartSelectComponent } from '../chart-select/chart-select.component';
import { MatDialog, MatDialogModule } from '@angular/material/dialog';
import { DataInspectionMetricTableComponent } from '../data-inspection-metric-table/data-inspection-metric-table.component';
import { MetricInfoTableComponent } from '../metric-info-table/metric-info-table.component';
import { InjectMetricImportancePipe } from '../../pipes/inject-metric-importance.pipe';
import { MetricFilterPipe } from '../../pipes/metric-filter.pipe';
import { MetricSorterPipe } from '../../pipes/metric-sorter.pipe';
import { InstanceOfPipe } from '../../pipes/instance-of.pipe';
import { StatisticsValues } from '../../model/statistics';

import { DataInspectionAttributeDetailsComponent } from './data-inspection-attribute-details.component';
import { StatisticsService } from '../../services/statistics.service';
import { ProjectConfigurationService } from '../../services/project-configuration.service';
import { ColumnConfiguration } from '../../model/column-configuration';
import { DataType } from '../../model/data-type';
import { DataScale } from '../../model/data-scale';

@Component({selector: 'app-data-table', template: '', standalone: false})
class TextRowsStub {
    @Input() sourceDataset: string | null = null;
    @Input() sourceProcess: string | null = null;
    @Input() columnIndex = -1;
    @Input() wrapTextCells = false;
    @Input() hideHoldOutSplit = false;
}

describe('Free Text detail layout', () => {
    beforeEach(async () => {
        await TestBed.configureTestingModule({
            imports: [CommonModule, MatMenuModule, FormsModule, MatFormFieldModule, MatInputModule, MatDialogModule, MatSelectModule],
            declarations: [DataInspectionAttributeDetailsComponent, ChartSelectComponent, TextRowsStub, DataInspectionMetricTableComponent,
                MetricInfoTableComponent, InjectMetricImportancePipe, MetricFilterPipe, MetricSorterPipe, InstanceOfPipe],
            schemas: [NO_ERRORS_SCHEMA],
            providers: [
                {provide: StatisticsService, useValue: {
                    getOriginalName: () => 'Original', getSyntheticName: () => '',
                    getValue: StatisticsService.prototype.getValue,
                    getComplexValue: (value: {value: number | string}) => value.value,
                    formatNumber: StatisticsService.prototype.formatNumber,
                    getColorScheme: () => Array(11).fill('#007700'),
                }},
                {provide: ProjectConfigurationService, useValue: {
                    projectSettings$: of({metricConfiguration: {colorScheme: 'Default', userDefinedImportance: {}}}),
                    getAllMetrics: ProjectConfigurationService.prototype.getAllMetrics,
                }},
            ],
        }).compileComponents();
    });

    it('shows paired measurements, attribute coverage and both source text tables', () => {
        const fixture = TestBed.createComponent(DataInspectionAttributeDetailsComponent);
        const metric = (display_name: string, values: {real: number; synthetic: number}, difference: object) =>
            Object.assign(new StatisticsValues(), {display_name, description: 'Measured from corresponding texts', values, difference});
        fixture.componentRef.setInput('attributeStatistics', {
            attribute_information: Object.assign(new ColumnConfiguration(), {
                index: 7, name: 'note', type: DataType.TEXT, scale: DataScale.NOMINAL,
            }),
            important_metrics: {
                mean: metric('Mean', {real: 100, synthetic: 70}, {absolute: 30, percentage: 30, color_index: 4}),
                minimum: metric('Minimum', {real: 0, synthetic: 1}, {absolute: 1, color_index: 0}),
            },
            details: {}, plot: {
                coverage_by_attribute: {
                    real: {frequencies: [{label: 'Age', value: 100, color_index: 0}]},
                    synthetic: {frequencies: [{label: 'Age', value: 70, color_index: 4}]},
                },
            },
        });
        fixture.componentRef.setInput('mainData', 'synthetic');
        fixture.componentRef.setInput('sourceProcess', 'TECHNICAL_EVALUATION');
        fixture.componentRef.setInput('freeTextLabel', 'Attribute Coverage (Paired)');
        fixture.detectChanges();

        const rows = fixture.debugElement.queryAll(By.directive(TextRowsStub)).map(element => element.componentInstance as TextRowsStub);
        expect(rows.length).toBe(2);
        expect(rows[0].sourceDataset).toBe('VALIDATION');
        expect(rows[1].sourceProcess).toBe('TECHNICAL_EVALUATION');
        expect(rows.every(row => row.columnIndex === 7 && row.wrapTextCells)).toBeTrue();
        const table = fixture.nativeElement.querySelector('.metric-table-comparison') as HTMLTableElement;
        expect(Array.from(table.querySelectorAll('th')).map(cell => cell.textContent?.trim()))
            .toContain('Diff (%)');
        const comparisonCells = (row: number) => Array.from(table.rows[row].cells).slice(2, 6).map(cell => cell.textContent?.trim());
        expect(comparisonCells(1)).toEqual(['100', '70', '30', '30 %']);
        expect(comparisonCells(2)).toEqual(['0', '1', '1', 'N/A']);
        expect(fixture.nativeElement.textContent).not.toContain('Additional Metrics');
        const coverageChart = fixture.nativeElement.querySelector('app-chart-frequency');
        expect(coverageChart?.closest('.box')?.textContent).toContain('Coverage by Attribute (%)');

        const info = fixture.debugElement.query(By.directive(MetricInfoTableComponent)).componentInstance as MetricInfoTableComponent;
        const open = spyOn(info, 'open').and.callThrough();
        table.querySelector<HTMLElement>('a[title="Show information"]')!.click();
        TestBed.inject(ApplicationRef).tick();
        expect(open).toHaveBeenCalled();
        expect(document.querySelector('mat-dialog-content')?.textContent).toContain('Measured from corresponding texts');
        TestBed.inject(MatDialog).closeAll();
    });
});
