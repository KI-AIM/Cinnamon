import {Component, EventEmitter, Input, Output, ChangeDetectionStrategy} from '@angular/core';
import {MatSelectChange} from "@angular/material/select";
import { GraphType } from "src/app/shared/model/statistics";

@Component({
    selector: 'app-chart-select',
    templateUrl: './chart-select.component.html',
    styleUrls: ['./chart-select.component.less'],
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false
})
export class ChartSelectComponent {
    @Input() public comparison!: boolean;
    @Input() public continuous!: boolean;
    @Input() graph!: GraphType;
    @Output() graphChange: EventEmitter<string> = new EventEmitter<string>();

    protected update(v : MatSelectChange): void {
        this.graphChange.emit(v.value)
    }

}
