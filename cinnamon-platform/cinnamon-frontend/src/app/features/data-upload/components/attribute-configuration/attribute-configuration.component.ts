import { AfterViewInit, Component, EventEmitter, Input, Output, ChangeDetectionStrategy } from '@angular/core';
import { FormArray, FormGroup } from '@angular/forms';
import { MatDialog } from "@angular/material/dialog";
import { AttributePresence } from "@shared/model/column-configuration";
import { FileType } from "@shared/model/file-configuration";
import { DataScale, DataScaleMetadata } from 'src/app/shared/model/data-scale';
import { DataType, DataTypeMetadata } from 'src/app/shared/model/data-type';

@Component({
    selector: 'app-attribute-configuration',
    templateUrl: './attribute-configuration.component.html',
    styleUrls: ['./attribute-configuration.component.less'],
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false
})
export class AttributeConfigurationComponent implements AfterViewInit {
    @Input() attrNumber!: number;
    @Input() disabled: boolean = false;
    @Input() public columnConfigurationForm!: FormGroup;
    @Input() public confidence : number | null = null;
    @Input() public fileType!: FileType | null;
    /**
     * FHIR path of the group of attributes the attribute belongs to, null if the attribute is not grouped.
     */
    @Input() public fhirPath: string | null = null;
    /**
     * Number of attributes in the group including this one, changes to the settings apply to all of them.
     */
    @Input() public groupSize: number = 1;

    /**
     * The selected presence of the attribute, 'DEFAULT' if it follows the import configuration.
     * Null hides the presence selection.
     */
    @Input() public presence: AttributePresence | 'DEFAULT' | null = null;
    /**
     * The presence used if the attribute does not define one, derived from the import configuration.
     */
    @Input() public defaultPresence: AttributePresence = 'REQUIRED';

    @Output() onInput = new EventEmitter<any>();
    /**
     * Emits when the user selects a presence, null if the attribute should follow the import configuration.
     */
    @Output() presenceChange = new EventEmitter<AttributePresence | null>();

    protected readonly DataScale = DataScale;
    protected readonly DataType = DataType;
    protected readonly FileType = FileType;

    private oldName: string = "";

    protected readonly DataScaleMetadata = DataScaleMetadata;
    protected readonly DataTypeMetadata = DataTypeMetadata;

    constructor(
        protected dialog: MatDialog
    ) { }

    ngAfterViewInit(): void {
        this.columnConfigurationForm.controls['name'].valueChanges.subscribe((newValue) => {
            // Trigger validation when the model has been changed programmatically
            if (this.oldName !== newValue) {
                this.oldName = newValue;
                this.onInput.emit();
                this.columnConfigurationForm.controls['name'].markAsTouched();
            }
        });

        this.columnConfigurationForm.controls['type'].valueChanges.subscribe((newValue) => {
            // Clear values of RangeConfiguration when the data type changes
            const additionalConfigurations = this.columnConfigurationForm.controls['configurations'] as FormArray;
            for (const config of additionalConfigurations.controls) {
                const name = config.get('name')?.value;
                if (name === "RangeConfiguration") {
                    const oldMinValue = config.get('minValue')?.value;
                    if (((newValue === DataType.INTEGER || newValue === DataType.DECIMAL) && !this.isNumeric(oldMinValue)) ||
                        newValue === DataType.DATE || newValue === DataType.DATE_TIME) {
                        config.get('minValue')?.setValue(null);
                        config.get('minValue')?.markAsTouched();
                    }

                    const oldMaxValue = config.get('maxValue')?.value;
                    if (((newValue === DataType.INTEGER || newValue === DataType.DECIMAL) && !this.isNumeric(oldMaxValue)) ||
                        newValue === DataType.DATE || newValue === DataType.DATE_TIME) {
                        config.get('maxValue')?.setValue(null);
                        config.get('maxValue')?.markAsTouched();
                    }
                }
            }
        });
    }

    /**
     * Checks if the given value is numeric.
     * @param value The value to check.
     * @returns True if the value is numeric, false otherwise.
     */
    private isNumeric(value: unknown): boolean {
        if (typeof value !== 'string') {
            return false;
        }

        const trimmed = value.trim();
        return /^[+-]?(?:\d+\.?\d*|\.\d+)$/.test(trimmed);
    }

}
