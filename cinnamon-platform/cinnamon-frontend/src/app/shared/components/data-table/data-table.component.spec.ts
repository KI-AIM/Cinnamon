import { CommonModule } from '@angular/common';
import { TestBed } from '@angular/core/testing';
import { HttpClient } from '@angular/common/http';
import { MatTableModule } from '@angular/material/table';
import { MatPaginatorModule } from '@angular/material/paginator';
import { MatSelectModule } from '@angular/material/select';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { DataSetInfoService } from '@features/data-upload/services/data-set-info.service';
import { DataConfigurationService } from '../../services/data-configuration.service';
import { ProjectService } from '../../services/project.service';
import { DataTableComponent } from './data-table.component';

describe('DataTableComponent text widths', () => {
    beforeEach(async () => {
        await TestBed.configureTestingModule({
            imports: [CommonModule, MatTableModule, MatPaginatorModule, MatSelectModule, MatProgressBarModule],
            declarations: [DataTableComponent],
            providers: [DataConfigurationService, DataSetInfoService, HttpClient, ProjectService].map(provide => ({provide, useValue: {}})),
        }).compileComponents();
    });

    it('keeps the Resemblance number-column width and fits long text inside its box', async () => {
        const fixture = TestBed.createComponent(DataTableComponent);
        const host = fixture.nativeElement as HTMLElement;
        host.style.width = '550px';
        fixture.componentRef.setInput('staticColumns', ['note']);
        fixture.componentRef.setInput('staticRows', [{note: 'short text'}]);
        fixture.detectChanges(false);
        fixture.detectChanges();
        await fixture.whenStable();
        const numberWidth = host.querySelector('td.mat-column-position')!.getBoundingClientRect().width;
        fixture.componentRef.setInput('wrapTextCells', true);
        fixture.componentInstance.dataSource.data = [{position: 0, errorsInRow: [], note: 'longword'.repeat(500) + '\nSecond paragraph'}];
        fixture.detectChanges();
        const indexCell = host.querySelector('td.mat-column-position')!;
        const textCell = host.querySelector('td.mat-column-note')!;
        expect(indexCell.getBoundingClientRect().width).toBeCloseTo(numberWidth, 0);
        expect(indexCell.getBoundingClientRect().width).toBeLessThan(90);
        expect(host.querySelector('table')!.getBoundingClientRect().width).toBeLessThanOrEqual(551);
        expect(getComputedStyle(textCell).whiteSpace).toBe('pre-wrap');
        expect(textCell.scrollWidth).toBeLessThanOrEqual(textCell.clientWidth + 1);
    });
});
