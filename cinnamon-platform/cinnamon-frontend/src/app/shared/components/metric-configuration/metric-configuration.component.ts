import { Component, Input, ChangeDetectionStrategy } from '@angular/core';
import { FormGroup } from "@angular/forms";
import { ColorDefinitions } from "@shared/model/colors";
import { AlgorithmDefinition } from "../../model/algorithm-definition";
import { MetricImportance, MetricImportanceData } from "../../model/project-settings";

@Component({
    selector: 'app-metric-configuration',
    templateUrl: './metric-configuration.component.html',
    styleUrls: ['./metric-configuration.component.less'],
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false
})
export class MetricConfigurationComponent {

    @Input() public algorithmDefinition!: AlgorithmDefinition
    @Input() public projectSettingsForm!: FormGroup;

    protected readonly ColorDefinitions = ColorDefinitions;
    protected readonly MetricImportance = MetricImportance;
    protected readonly MetricImportanceData = MetricImportanceData;
    protected readonly Object = Object;

    protected get metricSettingsForm(): FormGroup {
        return this.projectSettingsForm.get('metricConfiguration') as FormGroup;
    }
}
