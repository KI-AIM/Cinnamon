import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, QueryList, ViewChildren, ChangeDetectionStrategy } from '@angular/core';
import {
    AbstractControl,
    FormArray,
    FormBuilder,
    FormGroup,
    ValidationErrors,
    ValidatorFn,
    Validators
} from "@angular/forms";
import { Mode } from "@core/enums/mode";
import { LockedInformation, StateManagementService } from "@core/services/state-management.service";
import { noSpaceValidator } from "@shared/directives/no-space-validator.directive";
import { ConfigurationInputDefinition } from "@shared/model/configuration-input-definition";
import { ConfigurationInputType } from "@shared/model/configuration-input-type";
import {
    AttributeImportOverview,
    ImportConfiguration,
    MissingAttribute
} from "@shared/model/attribute-import-overview";
import { AttributePresence, ColumnConfiguration } from "@shared/model/column-configuration";
import { DataScale, DataScaleMetadata } from "@shared/model/data-scale";
import { DataType } from "@shared/model/data-type";
import { DateFormatConfiguration } from "@shared/model/date-format-configuration";
import { DateTimeFormatConfiguration } from "@shared/model/date-time-format-configuration";
import { FileInformation } from "@shared/model/file-information";
import { RangeConfiguration } from "@shared/model/range-configuration";
import { Status } from "@shared/model/status";
import { StringPatternConfiguration } from "@shared/model/string-pattern-configuration";
import { TextLanguageConfiguration } from "@shared/model/text-language-configuration";
import { ErrorHandlingService } from "@shared/services/error-handling.service";
import { StatusService } from "@shared/services/status.service";
import { plainToInstance } from 'class-transformer';
import { combineLatest, debounceTime, distinctUntilChanged, map, merge, Observable, of, switchMap, tap } from "rxjs";
import { Steps } from 'src/app/core/enums/steps';
import { DataConfiguration } from 'src/app/shared/model/data-configuration';
import { FileType } from 'src/app/shared/model/file-configuration';
import {
    DataConfigurationService,
    DataSetConfiguration,
    LocalAttributeMatching
} from 'src/app/shared/services/data-configuration.service';
import { DataService } from 'src/app/shared/services/data.service';
import { LoadingService } from 'src/app/shared/services/loading.service';
import {
    AttributeConfigurationComponent
} from "../../components/attribute-configuration/attribute-configuration.component";
import { DataSetInfoService } from "../../services/data-set-info.service";
import { FileService } from '../../services/file.service';

@Component({
    selector: 'app-data-configuration',
    templateUrl: './data-configuration.component.html',
    styleUrls: ['./data-configuration.component.less'],
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false
})
export class DataConfigurationComponent implements OnInit {
    protected attributeConfigurationForm: FormGroup;
    protected dataSetConfigurationForm: FormGroup | null;

    protected isAdvanceConfigurationExpanded: boolean = false;

    /**
     * Form for the attributes only present in the data, aligned with {@link dataOnlyAttributes}.
     */
    protected dataOnlyForm: FormGroup;

    /**
     * Attributes only present in the configuration.
     * Must be assigned or discarded if they are required, see {@link isRequired}.
     */
    protected configOnlyAttributes: ColumnConfiguration[] = [];
    /**
     * Attributes only present in the data, they must be configured or ignored before confirming.
     */
    protected dataOnlyAttributes: MissingAttribute[] = [];
    /**
     * Indices of the attributes in the data that are not imported.
     */
    protected ignoredAttributes = new Set<number>();
    /**
     * Handling of attributes only present in the configuration.
     */
    protected handleConfigOnly: ImportConfiguration['handleConfigOnly'] = 'ERROR';
    /**
     * Handling of attributes only present in the data.
     * Changes are stored immediately, because the attributes are matched again.
     */
    protected handleDataOnly: ImportConfiguration['handleDataOnly'] = 'ERROR';

    protected readonly handleConfigOnlyOptions: { value: ImportConfiguration['handleConfigOnly'], label: string }[] = [
        {value: 'ERROR', label: 'Required'},
        {value: 'IGNORE', label: 'Optional'},
    ];
    protected readonly handleDataOnlyOptions: { value: ImportConfiguration['handleDataOnly'], label: string }[] = [
        {value: 'ERROR', label: 'Configure manually'},
        {value: 'ESTIMATE_CONFIG', label: 'Estimate configuration'},
        {value: 'REMOVE_ATTRIBUTE', label: 'Ignore'},
    ];

    protected pageData$: Observable<{
        dataConfiguration: DataConfiguration,
        fileInformation: FileInformation,
        fileType: FileType | null,
        locked: LockedInformation,
        status: Status,
    }>

    /**
     * Confidences of the estimated configurations of added attributes indexed by the attribute index.
     */
    private suggestionConfidences = new Map<number, number>();
    private fileType: FileType | null = null;

    @ViewChildren('attributeConfiguration') attributeConfigurations: QueryList<AttributeConfigurationComponent>;

    constructor(
        public configuration: DataConfigurationService,
        public dataService: DataService,
        private dataSetInfoService: DataSetInfoService,
        private readonly errorHandlingService: ErrorHandlingService,
        public fileService: FileService,
        private readonly formBuilder: FormBuilder,
        private readonly statusService: StatusService,
        public loadingService: LoadingService,
        private readonly stateManagementService: StateManagementService,
    ) {
    }

    private get locked(): boolean {
        return this.statusService.isStepCompleted(Steps.VALIDATION)
    }

    ngOnInit(): void {

        this.pageData$ = combineLatest({
            fileInformation: this.fileService.fileInfo$,
            fileType: this.fileService.fileInfo$.pipe(
                map(fileInformation => fileInformation.type),
            ),
            locked: this.stateManagementService.currentStepLocked$,
            status: this.statusService.statusNonNull$,
        }).pipe(
            switchMap(value => {
                // Create the form for the dataset configuration
                if (this.configuration.localDataSetConfiguration !== null) {
                    this.createDataSetConfigurationForm(this.configuration.localDataSetConfiguration);
                    return of(value);
                } else {
                    return this.configuration.datasetConfiguration$.pipe(
                        tap(datasetConfiguration => {
                            this.createDataSetConfigurationForm(datasetConfiguration);
                        }),
                        map(() => value),
                    );
                }
            }),
            switchMap(value => {
                return this.configuration.attributeMatching$.pipe(
                    map(overview => {
                        this.fileType = value.fileType;
                        this.initAttributeMatching(overview, value.fileType);

                        // Show errors on page load
                        this.markIgnoredUntouched();

                        merge(this.attributeConfigurationForm.valueChanges, this.dataOnlyForm.valueChanges).pipe(
                            debounceTime(300),
                        ).subscribe(() => this.saveLocalState());

                        const dataConfiguration = new DataConfiguration();
                        dataConfiguration.configurations = overview.importConfiguration.attributes;
                        return dataConfiguration;
                    }),
                    map(dataConfiguration => {
                        return {
                            ...value,
                            dataConfiguration: dataConfiguration,
                        }
                    }),
                );
            }),
        );
    }

    protected get createHoldOutSplit(): boolean {
        return this.dataSetConfigurationForm?.controls['createHoldOutSplit'].value;
    }

    protected get holdOutSplitPercentage(): number {
        return this.dataSetConfigurationForm?.controls['holdOutSplitPercentage'].value;
    }

    protected get isDataSetConfigurationFormInvalid(): boolean {
        return this.dataSetConfigurationForm ? this.dataSetConfigurationForm.invalid : true;
    }

    protected get isAttributeConfigurationInvalid(): boolean {
        return this.hasInvalidIncludedAttribute(this.attributeConfigurationForm) ||
            this.hasInvalidIncludedAttribute(this.dataOnlyForm) ||
            this.hasBlockingConfigOnlyAttributes;
    }

    /**
     * If there are configurations only present in the configuration that must be assigned or discarded.
     */
    protected get hasBlockingConfigOnlyAttributes(): boolean {
        return this.configOnlyAttributes.some(attribute => this.isRequired(attribute));
    }

    /**
     * Checks if the configuration must match an attribute in the data.
     * The presence of the configuration takes precedence over {@link handleConfigOnly}.
     */
    protected isRequired(attribute: ColumnConfiguration): boolean {
        return attribute.presence == null ? this.handleConfigOnly === 'ERROR' : attribute.presence === 'REQUIRED';
    }

    protected get isInvalid(): boolean {
        return this.isAttributeConfigurationInvalid || this.isDataSetConfigurationFormInvalid;
    }

    /**
     * Returns the confidence of the estimation for the attribute with the given index.
     * @param attributeIndex The index of the attribute in the data.
     * @return The confidence.
     * @protected
     */
    protected getConfidence(attributeIndex: number): number | null {
        if (this.configuration.confidence && attributeIndex < this.configuration.confidence.length) {
            return this.configuration.confidence[attributeIndex];
        }
        return this.suggestionConfidences.get(attributeIndex) ?? null;
    }

    /**
     * Checks if the attribute with the given index in the data is ignored.
     * @param attributeIndex The index of the attribute in the data.
     */
    protected isIgnored(attributeIndex: number): boolean {
        return this.ignoredAttributes.has(attributeIndex);
    }

    /**
     * Ignores or includes the attribute with the given index in the data.
     * Errors of ignored attributes are hidden, because they do not prevent the import.
     * @param attributeIndex The index of the attribute in the data.
     * @param ignored If the attribute should be ignored.
     */
    protected setIgnored(attributeIndex: number, ignored: boolean): void {
        if (ignored) {
            this.ignoredAttributes.add(attributeIndex);
        } else {
            this.ignoredAttributes.delete(attributeIndex);
        }
        this.ignoredAttributes = new Set(this.ignoredAttributes);

        this.findForm(attributeIndex)?.markAllAsTouched();
        this.markIgnoredUntouched();
        this.checkUniqueColumnNames();
        this.saveLocalState();
    }

    /**
     * Changes the handling of attributes only present in the configuration.
     * Only affects the configurations that do not define a presence.
     */
    protected setHandleConfigOnly(handleConfigOnly: ImportConfiguration['handleConfigOnly']): void {
        this.handleConfigOnly = handleConfigOnly;
        this.saveLocalState();
    }

    /**
     * Changes the handling of attributes only present in the data.
     * Stores the current matching and matches the attributes again on the server,
     * so attributes without configuration are handled by the new strategy.
     */
    protected setHandleDataOnly(handleDataOnly: ImportConfiguration['handleDataOnly']): void {
        this.loadingService.setLoadingStatus(true);
        this.configuration.storeAttributeMatching(
            this.collectAttributes(), this.configOnlyAttributes, [...this.ignoredAttributes].sort((x, y) => x - y),
            {handleConfigOnly: this.handleConfigOnly, handleDataOnly: handleDataOnly},
        ).subscribe({
            next: () => this.loadingService.setLoadingStatus(false),
            error: (e) => {
                this.loadingService.setLoadingStatus(false);
                this.errorHandlingService.addError(e, "Failed to change the handling of attributes without configuration.");
            },
        });
    }

    /**
     * Returns the selected presence of the attribute of the given form.
     * 'DEFAULT' if the configuration does not define one and follows {@link handleConfigOnly}.
     * @param group The form of the attribute.
     */
    protected getPresence(group: FormGroup): AttributePresence | 'DEFAULT' {
        if (this.isIgnored(group.controls['index'].value)) {
            return 'IGNORED';
        }
        const presence = group.controls['presence'].value as AttributePresence | null;
        return presence === null || presence === 'IGNORED' ? 'DEFAULT' : presence;
    }

    /**
     * Sets the presence of the attribute of the given form and ignores or includes it accordingly.
     * @param group The form of the attribute.
     * @param presence The selected presence, null to follow {@link handleConfigOnly}.
     */
    protected setPresence(group: FormGroup, presence: AttributePresence | null): void {
        group.controls['presence'].setValue(presence);
        this.setIgnored(group.controls['index'].value, presence === 'IGNORED');
    }

    /**
     * The presence of configurations that do not define one, see {@link handleConfigOnly}.
     */
    protected get defaultPresence(): AttributePresence {
        return this.handleConfigOnly === 'ERROR' ? 'REQUIRED' : 'OPTIONAL';
    }

    /**
     * Replaces the configuration of an attribute only present in the data with the estimated configuration
     * and includes the attribute.
     * @param position The position of the attribute in {@link dataOnlyAttributes}.
     */
    protected applyEstimation(position: number): void {
        const attribute = this.dataOnlyAttributes[position];
        if (attribute.suggestedConfiguration === null) {
            return;
        }

        const columnConfiguration = plainToInstance(ColumnConfiguration, structuredClone(attribute.suggestedConfiguration));
        if (attribute.confidence !== null) {
            this.suggestionConfidences.set(attribute.index, attribute.confidence);
        }
        this.replaceDataOnlyForm(position, columnConfiguration);
        this.setIgnored(attribute.index, false);
    }

    /**
     * Uses the configuration of an unmatched attribute for an attribute only present in the data
     * and includes the attribute.
     * @param configOnly The unmatched attribute configuration.
     * @param dataOnly The attribute in the data.
     */
    protected assignConfigOnlyAttribute(configOnly: ColumnConfiguration, dataOnly: MissingAttribute): void {
        const position = this.dataOnlyAttributes.indexOf(dataOnly);
        if (position === -1) {
            return;
        }

        const columnConfiguration = plainToInstance(ColumnConfiguration, structuredClone(configOnly));
        columnConfiguration.presence = null;
        if (dataOnly.name !== "") {
            columnConfiguration.name = dataOnly.name;
        }

        this.configOnlyAttributes = this.configOnlyAttributes.filter(a => a !== configOnly);
        this.replaceDataOnlyForm(position, columnConfiguration);
        this.setIgnored(dataOnly.index, false);
    }

    /**
     * Sets the presence of an unmatched attribute configuration.
     * Unmatched configurations are still shown if they are not required, but do not prevent confirming.
     * @param attribute The unmatched attribute configuration.
     * @param presence The selected presence, null to follow {@link handleConfigOnly}.
     */
    protected setConfigOnlyPresence(attribute: ColumnConfiguration, presence: AttributePresence | null): void {
        this.configOnlyAttributes = this.configOnlyAttributes.map(a => a === attribute
            ? Object.assign(new ColumnConfiguration(), a, {presence: presence})
            : a);
        this.saveLocalState();
    }

    /**
     * Returns the display name of an attribute in the data.
     */
    protected getAttributeName(attribute: MissingAttribute): string {
        return attribute.name !== "" ? attribute.name : 'column_' + attribute.index;
    }

    /**
     * Returns the confidence of the estimation of an attribute only present in the data in percent.
     */
    protected getSuggestionConfidence(attribute: MissingAttribute): string {
        return attribute.confidence === null ? '' : Math.round(attribute.confidence * 100) + '%';
    }

    confirmConfiguration() {
        this.loadingService.setLoadingStatus(true);
        this.configuration.storeAttributeMatching(
            this.collectAttributes(), this.configOnlyAttributes,
            [...this.ignoredAttributes].sort((x, y) => x - y),
            {handleConfigOnly: this.handleConfigOnly},
        ).pipe(
            switchMap(() => this.dataService.storeData()),
            switchMap(id => {
                if (this.createHoldOutSplit) {
                    return this.dataService.createHoldOutSplit(this.holdOutSplitPercentage);
                } else {
                    return of(id);
                }
            }),
            switchMap(() => {
                return this.statusService.updateNextStep(Steps.VALIDATION);
            }),
        ).subscribe({
            next: () => this.handleUpload(),
            error: (e) => this.handleError(e),
        });
    }

    private setEmptyColumnNames(dataConfiguration: DataConfiguration) {
        dataConfiguration.configurations.forEach(column => {
            if (column.name === undefined || column.name === null || column.name == "") {
                column.name = 'column_' + column.index;
            }
        });
    }

    /**
     * Initializes the forms and the lists of unmatched attributes from the local state or the given overview.
     */
    private initAttributeMatching(overview: AttributeImportOverview, fileType: FileType | null): void {
        this.handleConfigOnly = overview.importConfiguration.handleConfigOnly;
        this.handleDataOnly = overview.importConfiguration.handleDataOnly;

        const local = this.configuration.localAttributeMatching;
        if (local !== null) {
            this.configOnlyAttributes = local.configOnlyAttributes;
            this.dataOnlyAttributes = local.dataOnlyAttributes;
            this.ignoredAttributes = new Set(local.ignoredAttributes);
            this.handleConfigOnly = local.handleConfigOnly;
            this.attributeConfigurationForm = this.createConfigurationArrayForm(local.attributes, fileType);
            this.dataOnlyForm = this.createConfigurationArrayForm(local.dataOnlyConfigurations, fileType);
            return;
        }

        this.configOnlyAttributes = overview.configOnlyAttributes;
        this.dataOnlyAttributes = overview.dataOnlyAttributes;
        this.ignoredAttributes = new Set(overview.ignoredAttributes);

        const dataConfiguration = new DataConfiguration();
        dataConfiguration.configurations = overview.importConfiguration.attributes;
        this.setEmptyColumnNames(dataConfiguration);
        this.attributeConfigurationForm = this.createConfigurationArrayForm(dataConfiguration.configurations, fileType);
        this.dataOnlyForm = this.createConfigurationArrayForm(
            this.dataOnlyAttributes.map(attribute => this.createEmptyConfiguration(attribute)), fileType);
    }

    /**
     * Creates an empty configuration for an attribute only present in the data.
     * The type must be selected by the user.
     */
    private createEmptyConfiguration(attribute: MissingAttribute): ColumnConfiguration {
        return Object.assign(new ColumnConfiguration(), {
            index: attribute.index,
            name: this.getAttributeName(attribute),
            type: DataType.UNDEFINED,
            scale: null,
            configurations: [],
        });
    }

    /**
     * Replaces the form of the attribute only present in the data at the given position.
     */
    private replaceDataOnlyForm(position: number, columnConfiguration: ColumnConfiguration): void {
        const attribute = this.dataOnlyAttributes[position];
        columnConfiguration.index = attribute.index;
        if (!columnConfiguration.name) {
            columnConfiguration.name = this.getAttributeName(attribute);
        }

        const group = this.createColumnConfigurationForm(columnConfiguration, this.fileType);
        group.markAllAsTouched();
        (this.dataOnlyForm.controls['configurations'] as FormArray).setControl(position, group);
    }

    /**
     * Collects the configurations of all attributes in the data for storing the matching.
     * Attributes only present in the data are only contained if they have a type,
     * so unconfigured attributes stay without configuration.
     */
    private collectAttributes(): ColumnConfiguration[] {
        const matched = plainToInstance(DataConfiguration, this.attributeConfigurationForm.getRawValue()).configurations;
        const dataOnly = plainToInstance(DataConfiguration, this.dataOnlyForm.getRawValue()).configurations
            .filter(c => c.type !== null && c.type !== DataType.UNDEFINED);
        return [...matched, ...dataOnly].sort((x, y) => x.index - y.index);
    }

    /**
     * Stores the current state locally, so it is kept when leaving the page.
     */
    private saveLocalState(): void {
        const local = new LocalAttributeMatching();
        local.attributes = plainToInstance(DataConfiguration, this.attributeConfigurationForm.getRawValue()).configurations;
        local.dataOnlyConfigurations = plainToInstance(DataConfiguration, this.dataOnlyForm.getRawValue()).configurations;
        local.dataOnlyAttributes = this.dataOnlyAttributes;
        local.configOnlyAttributes = this.configOnlyAttributes;
        local.ignoredAttributes = [...this.ignoredAttributes];
        local.handleConfigOnly = this.handleConfigOnly;
        this.configuration.localAttributeMatching = local;
    }

    /**
     * Checks if any attribute in the given form that is not ignored is invalid.
     */
    private hasInvalidIncludedAttribute(form: FormGroup | undefined): boolean {
        if (!form) {
            return false;
        }
        return this.getColumnConfigurationForms(form)
            .some(group => group.invalid && !this.isIgnored(group.controls['index'].value));
    }

    /**
     * Shows the errors of all attributes except the ignored ones.
     */
    private markIgnoredUntouched(): void {
        for (const form of [this.attributeConfigurationForm, this.dataOnlyForm]) {
            for (const group of this.getColumnConfigurationForms(form)) {
                if (this.isIgnored(group.controls['index'].value)) {
                    group.markAsUntouched();
                    for (const control of Object.values(group.controls)) {
                        control.markAsUntouched();
                    }
                } else {
                    group.markAllAsTouched();
                }
            }
        }
    }

    /**
     * Returns the form of the attribute with the given index in the data.
     */
    private findForm(attributeIndex: number): FormGroup | undefined {
        return [...this.getColumnConfigurationForms(this.attributeConfigurationForm),
            ...this.getColumnConfigurationForms(this.dataOnlyForm)]
            .find(group => group.controls['index'].value === attributeIndex);
    }

    private handleUpload() {
        this.loadingService.setLoadingStatus(false);
        this.dataSetInfoService.invalidateCache();

        this.stateManagementService.setAndRouteToStep(Steps.VALIDATION).subscribe();
    }

    private handleError(error: HttpErrorResponse) {
        this.loadingService.setLoadingStatus(false);
        this.errorHandlingService.addError(error);

        window.scroll(0, 0);
    }

    /**
     * Validates if all column names are unique.
     */
    protected checkUniqueColumnNames() {
        const names: string[] = [];
        const duplicates: string[] = [];

        const configurationsFrom = [
            ...this.getColumnConfigurationForms(this.attributeConfigurationForm),
            ...(this.dataOnlyForm ? this.getColumnConfigurationForms(this.dataOnlyForm) : []),
        ];
        // Find duplicate column names
        for (const f of Object.values(configurationsFrom)) {
            const fg = (f as FormGroup).controls['name'];

            const name = fg.value;
            if (name !== "") {
                if (names.includes(name)) {
                    duplicates.push(name);
                } else {
                    names.push(name);
                }
            }
        }

        // Add errors to inputs with duplicate column names
        for (const f of Object.values(configurationsFrom)) {
            const fg = (f as FormGroup).controls['name'];

            const name = fg.value;
            if (duplicates.includes(name)) {
                fg.setErrors({unique: true});
            } else {
                if (fg.errors && fg.errors['unique']) {
                    fg.setErrors(null);
                    fg.updateValueAndValidity();
                }
            }
        }
    }

    protected getColumnConfigurationForms(form: FormGroup): FormGroup[] {
        return (form.controls['configurations'] as FormArray).controls as FormGroup[];
    }

    private createConfigurationArrayForm(configurations: ColumnConfiguration[], fileType: FileType | null): FormGroup {
        const formArray = configurations.map(
            columnConfiguration => this.createColumnConfigurationForm(columnConfiguration, fileType));
        return this.formBuilder.group({configurations: this.formBuilder.array(formArray)});
    }

    private createColumnConfigurationForm(columnConfiguration: ColumnConfiguration, fileType: FileType | null): FormGroup {
        const addConfigs = [];

        for (const addConfig of columnConfiguration.configurations) {
            if (addConfig.getName() === DateFormatConfiguration.NAME) {
                const dateFormatConfiguration = addConfig as DateFormatConfiguration;
                addConfigs.push(
                    this.formBuilder.group({
                        name: [DateFormatConfiguration.NAME],
                        dateFormatter: [{
                            value: dateFormatConfiguration.dateFormatter,
                            disabled: this.locked
                        }, {validators: [Validators.required]}],
                    })
                );
            } else if (addConfig.getName() === DateTimeFormatConfiguration.NAME) {
                const dateTimeFormatConfiguration = addConfig as DateTimeFormatConfiguration;
                addConfigs.push(
                    this.formBuilder.group({
                        name: [DateTimeFormatConfiguration.NAME],
                        dateTimeFormatter: [{
                            value: dateTimeFormatConfiguration.dateTimeFormatter,
                            disabled: this.locked
                        }, {
                            validators: [Validators.required]
                        }],
                    })
                );
            } else if (addConfig.getName() === RangeConfiguration.NAME) {
                const rangeConfiguration = addConfig as RangeConfiguration;
                addConfigs.push(
                    this.formBuilder.group({
                        name: [RangeConfiguration.NAME],
                        minValue: [{value: rangeConfiguration.minValue, disabled: this.locked}, {
                            validators: [Validators.required]
                        }],
                        maxValue: [{value: rangeConfiguration.maxValue, disabled: this.locked}, {
                            validators: [Validators.required]
                        }],
                    })
                );
            } else if (addConfig.getName() === StringPatternConfiguration.NAME) {
                const stringPatternConfiguration = addConfig as StringPatternConfiguration;
                addConfigs.push(
                    this.formBuilder.group({
                        name: [StringPatternConfiguration.NAME],
                        pattern: [{value: stringPatternConfiguration.pattern, disabled: this.locked}, {
                            validators: [Validators.required]
                        }],
                    })
                );
            } else if (addConfig.getName() === TextLanguageConfiguration.NAME) {
                const textLanguageConfiguration = addConfig as TextLanguageConfiguration;
                addConfigs.push(
                    this.formBuilder.group({
                        name: [TextLanguageConfiguration.NAME],
                        language: [{
                            value: textLanguageConfiguration.language,
                            disabled: this.locked
                        }, {
                            validators: [Validators.required]
                        }],
                    })
                );
            }
        }

        const columnGroup = this.formBuilder.group({
            index: [columnConfiguration.index],
            presence: [columnConfiguration.presence ?? null],
            name: [{value: columnConfiguration.name, disabled: this.locked || fileType === FileType.FHIR_BUNDLE || fileType === FileType.FHIR_NDJSON}, {
                validators: [Validators.required, noSpaceValidator()]
            }],
            type: [{
                value: columnConfiguration.type, disabled: this.locked
            }, {
                validators: [Validators.required, this.dataTypeNotUndefined]
            }],
            scale: [{value: columnConfiguration.scale, disabled: this.locked}, {
                disabled: this.locked,
                validators: [Validators.required]
            }],
            configurations: this.formBuilder.array(addConfigs),
        }, {validators: [this.validateScale(), this.validateDateFormat()]});

        return columnGroup;
    }

    /**
     * Creates the form for the data set configuration.
     * Initializes the form based on the given parameters.
     *
     * @param initialValues The initial DatasetConfiguration to initialize the form with.
     * @private
     */
    private createDataSetConfigurationForm(initialValues: DataSetConfiguration): void {
        this.dataSetConfigurationForm = this.formBuilder.group({
            createHoldOutSplit: [{value: initialValues.createHoldOutSplit, disabled: this.locked}],
            holdOutSplitPercentage: [{
                value: initialValues.holdOutSplitPercentage,
                disabled: !initialValues.createHoldOutSplit || this.locked
            }, {
                validators: [Validators.required, Validators.min(0), Validators.max(1)],
            }],
        });

        this.dataSetConfigurationForm.controls['createHoldOutSplit'].valueChanges.subscribe(value => {
            if (!value) {
                this.dataSetConfigurationForm!.controls['holdOutSplitPercentage'].disable();
                this.isAdvanceConfigurationExpanded = false;
            } else {
                this.dataSetConfigurationForm!.controls['holdOutSplitPercentage'].enable();
            }
        });

        this.dataSetConfigurationForm.valueChanges.pipe(debounceTime(300), distinctUntilChanged()).subscribe(_ => {
            this.configuration.localDataSetConfiguration = this.dataSetConfigurationForm!.getRawValue();
        });
    }

    /**
     * Custom validator to check if the data type is not {@link DataType#UNDEFINED}.
     * @param control The form control to validate.
     * @return Validation errors if the data type is UNDEFINED, null otherwise.
     * @private
     */
    private dataTypeNotUndefined(control: AbstractControl): ValidationErrors | null {
        return (typeof control.value === 'string') && control.value === 'UNDEFINED'
            ? {undefined: {value: control.value}}
            : null
    }

    protected get holdOutPercentageDefinition(): ConfigurationInputDefinition {
        const def = new ConfigurationInputDefinition();
        def.name = "holdOutSplitPercentage";
        def.type = ConfigurationInputType.FLOAT;
        def.label = "Percentage of rows to hold out"
        def.description = "Percentage of rows to hold out for the hold-out split. These rows will not be available in the protected dataset.";
        def.min_value = 0;
        def.max_value = 1;
        def.default_value = 0.2;
        return def;
    }

    /**
     * Enables or disabled the given form based on the value of `locked`.
     *
     * @param form The form.
     * @param locked If the form should be disabled.
     * @private
     */
    private setFormEnabled(form: FormGroup | null, locked: boolean) {
        if (form) {
            if (locked) {
                form.disable();
            } else {
                form.enable();
            }
        }
    }

    /**
     * Validates that the data scale is applicable to the selected data type.
     * Has to be applied to the parent form group.
     *
     * @return The validator function.
     */
    private validateScale(): ValidatorFn {
        return (control: AbstractControl): ValidationErrors | null => {
            const typeControl = control.get('type')!;
            const scaleControl = control.get('scale')!;

            const dataType = typeControl.value as DataType;
            const dataScale = scaleControl.value as DataScale;

            if (dataType == null || dataScale == null) {
                return null;
            }

            const error = DataScaleMetadata[dataScale].applicableTo.includes(dataType)
                ? null
                : {scale: {scale: dataScale, type: dataType}};

            scaleControl.setErrors(error);
            scaleControl.markAsTouched();

            return error;
        }
    }

    private validateDateFormat(): ValidatorFn {
        return (control: AbstractControl): ValidationErrors | null => {
            const dataType = control.get('type')!.value as DataType;

            if (dataType == null || dataType === DataType.UNDEFINED) {
                return null;
            }

            if (dataType === DataType.DATE) {
                const additionalConfigurations = control.get('configurations') as FormArray;

                let hasFormat = false;
                for (const additionalConfiguration of additionalConfigurations.controls) {
                    const nameControl = additionalConfiguration.get('name')!;
                    if (nameControl.value === DateFormatConfiguration.NAME) {
                        hasFormat = true;
                        break;
                    }
                }

                if (!hasFormat) {
                    const error = {missingDateFormat: true};
                    additionalConfigurations.setErrors(error)
                    return error;
                }
            } else if (dataType === DataType.DATE_TIME) {
                const additionalConfigurations = control.get('configurations') as FormArray;

                let hasFormat = false;
                for (const additionalConfiguration of additionalConfigurations.controls) {
                    const nameControl = additionalConfiguration.get('name')!;
                    if (nameControl.value === DateTimeFormatConfiguration.NAME) {
                        hasFormat = true;
                        break;
                    }
                }

                if (!hasFormat) {
                    const error = {missingDateTimeFormat: true};
                    additionalConfigurations.setErrors(error)
                    return error;
                }
            }

            return null;
        }
    }

    protected readonly FileType = FileType;
    protected readonly Mode = Mode;
    protected readonly Steps = Steps;
}
