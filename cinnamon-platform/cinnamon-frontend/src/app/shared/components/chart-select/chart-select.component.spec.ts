import { CommonModule } from '@angular/common';
import { TestBed } from '@angular/core/testing';
import { MatSelectModule } from '@angular/material/select';
import { MatSelectHarness } from '@angular/material/select/testing';
import { TestbedHarnessEnvironment } from '@angular/cdk/testing/testbed';
import { ChartSelectComponent } from './chart-select.component';

describe('ChartSelectComponent available diagrams', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [CommonModule, MatSelectModule], declarations: [ChartSelectComponent],
    }).compileComponents();
  });

  it('offers no correlation without correlation data and keeps it for normal comparisons', async () => {
    const fixture = TestBed.createComponent(ChartSelectComponent);
    fixture.componentInstance.continuous = false;
    fixture.componentInstance.comparison = false;
    fixture.componentInstance.graph = 'frequency';
    fixture.detectChanges();
    const select = await TestbedHarnessEnvironment.loader(fixture).getHarness(MatSelectHarness);
    await select.open();
    expect(await Promise.all((await select.getOptions()).map(option => option.getText()))).toEqual(['Frequency']);
    await select.close();
    fixture.componentInstance.comparison = true;
    fixture.detectChanges();
    await select.open();
    expect(await Promise.all((await select.getOptions()).map(option => option.getText()))).toEqual(['Correlation', 'Frequency']);
  });

});
