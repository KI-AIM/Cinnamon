import { Component, Input, OnInit, TemplateRef, ViewChild, ChangeDetectionStrategy } from "@angular/core";
import { MatSelect } from "@angular/material/select";
import {
    ConfigurationType, ConfigurationTypeMetadata,
    getConfigurationForConfigurationType,
    getConfigurationTypeForConfigurationName
} from "src/app/shared/model/configuration-types";
import { List } from "src/app/core/utils/list";
import { DateformatComponent } from "../configurationSettings/dateformat/dateformat.component";
import { DatetimeformatComponent } from "../configurationSettings/datetimeformat/datetimeformat.component";
import { StringpatternComponent } from "../configurationSettings/stringpattern/stringpattern.component";
import { MatDialog } from "@angular/material/dialog";
import { RangeComponent } from "../configurationSettings/range/range.component";
import { FormArray, FormBuilder, FormGroup, Validators } from "@angular/forms";
import { DataType, dataTypeFromString, DataTypeMetadata } from "../../../../shared/model/data-type";

@Component({
    selector: "app-additional-configuration",
    templateUrl: "./additional-configuration.component.html",
    styleUrls: ["./additional-configuration.component.less"],
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false
})
export class AdditionalConfigurationComponent implements OnInit {
    @Input() attrNumber: Number;
    @Input() disabled: boolean = false;
    @Input() form!: FormGroup;
    /**
     * FHIR path of the group of attributes the attribute belongs to, null if the attribute is not grouped.
     */
    @Input() fhirPath: string | null = null;
    /**
     * Number of attributes in the group including this one, changes to the settings apply to all of them.
     */
    @Input() groupSize: number = 1;

    @ViewChild("dateFormat") dateFormatComponent: DateformatComponent;
    @ViewChild("dateTimeFormat") dateTimeFormatComponent: DatetimeformatComponent;
    @ViewChild("range") rangeComponent: RangeComponent;
    @ViewChild("select") selectComponent: MatSelect;
    @ViewChild("stringPattern") stringPatternComponent: StringpatternComponent;

    selected = "standardSelection";
    protected dataType: DataType;
    protected isInvalid: boolean = false;

    protected readonly ConfigurationTypeMetadata = ConfigurationTypeMetadata;
    protected readonly DataType = DataType;
    protected readonly textLanguages = [
        "ENGLISH",
        "GERMAN",
        "FRENCH",
        "SPANISH",
        "ITALIAN",
        "PORTUGUESE",
    ];

    private cache: Array<{ name: string }> = [];

    constructor(
        public dialog: MatDialog,
        private readonly formBuilder: FormBuilder,
    ) {
    }

    public ngOnInit(): void {
        this.dataType = this.getType();
        this.form.controls['type'].valueChanges.subscribe(() => {
            this.dataType = this.getType();
        });

        this.isInvalid = this.getConfigurations().status === "INVALID";
        this.getConfigurations().statusChanges.subscribe((status) => {
            this.isInvalid = status === "INVALID";
        });
    }

    protected getType(): DataType {
        return dataTypeFromString(this.form.controls['type'].value);
    }

    protected getConfigurations(): FormArray<FormGroup> {
        return this.form.controls['configurations'] as FormArray<FormGroup>;
    }

    protected getConfigurationGroups(): FormGroup[] {
        return (this.form.controls['configurations'] as FormArray<FormGroup>).controls;
    }

    openDialog(templateRef: TemplateRef<any>) {
        this.cache = this.getConfigurations().value;
        const dialogRef = this.dialog.open(templateRef, {
            width: '60%'
        });

        dialogRef.keydownEvents().subscribe(event => {
            if (event.key === "Escape") {
                this.cancel();
            }
        });

        dialogRef.backdropClick().subscribe(event => {
            this.cancel();
        });
    }

    changeConfigurationSelection(event: any) {
        this.addConfiguration(event.value);
        this.selectComponent.value = "standardSelection";
    }

    areConfigurationAvailable(): boolean {
        return this.getConfigurationsForDatatype().length > 0;
    }

    getConfigurationsForDatatype(): ConfigurationType[] {
        const result = new List<ConfigurationType>
        const configurationTypes = DataTypeMetadata[this.dataType].availableConfigurationTypes;

        configurationTypes.forEach(configurationType => {
            if (!this.isConfigurationAlreadyAdded(configurationType)) {
                result.add(configurationType);
            }
        });

        return result.getAll();
    }

    isConfigurationAlreadyAdded(configurationType: ConfigurationType): boolean {
        for (const group of Object.values(this.getConfigurations().controls)) {
            const name = group.controls['name'].value;
            if (name === getConfigurationForConfigurationType(configurationType)) {
                return true;
            }
        }

        return false;
    }

    addConfiguration(configurationType: ConfigurationType) {
        switch (configurationType) {
            case ConfigurationType.DATEFORMAT: {
                this.getConfigurations().push(
                    this.formBuilder.group({
                        name: ["DateFormatConfiguration"],
                        dateFormatter: ["", {validators: [Validators.required]}],
                    })
                );

                this.selected = "standardSelection";
                break;
            }
            case ConfigurationType.DATETIMEFORMAT: {
                this.getConfigurations().push(
                    this.formBuilder.group({
                        name: ["DateTimeFormatConfiguration"],
                        dateTimeFormatter: ["", {validators: [Validators.required]}],
                    })
                );
                this.selected = "standardSelection";
                break;
            }
            case ConfigurationType.RANGE: {
                this.getConfigurations().push(
                    this.formBuilder.group({
                        name: ["RangeConfiguration"],
                        minValue: ["", {validators: [Validators.required]}],
                        maxValue: ["", {validators: [Validators.required]}],
                    })
                );
                this.selected = "standardSelection";
                break;
            }
            case ConfigurationType.STRINGPATTERN: {
                this.getConfigurations().push(
                    this.formBuilder.group({
                        name: ["StringPatternConfiguration"],
                        pattern: ["", {validators: [Validators.required]}],
                    })
                );
                this.selected = "standardSelection";
                break;
            }
            case ConfigurationType.TEXTLANGUAGE: {
                this.getConfigurations().push(
                    this.formBuilder.group({
                        name: ["TextLanguageConfiguration"],
                        language: ["ENGLISH", {validators: [Validators.required]}],
                    })
                );
                this.selected = "standardSelection";
                break;
            }
        }
    }

    protected removeConfiguration(index: number) {
        this.getConfigurations().removeAt(index);
    }

    protected cancel() {
        if (this.disabled) {
            return;
        }

        this.getConfigurations().clear();

        this.cache.forEach(config => {
            const configurationType = getConfigurationTypeForConfigurationName(config.name);
            if (configurationType !== null) {
                this.addConfiguration(configurationType);
            }
        });

        this.getConfigurations().patchValue(this.cache);
    }
}
