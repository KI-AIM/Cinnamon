import { Component, Input, OnChanges, OnDestroy, OnInit, SimpleChanges, ChangeDetectionStrategy } from '@angular/core';
import { AbstractControl, FormGroup, ValidationErrors, ValidatorFn, Validators } from '@angular/forms';
import { AdditionalConfigurationGroup } from '@shared/interfaces/AdditionalConfigurationGroup';
import { DataType } from '@shared/model/data-type';
import { DataConfigurationService } from '@shared/services/data-configuration.service';
import { Subscription } from 'rxjs';
import {
    isLlmProfileConfiguration,
    LlmProfileConfiguration,
    TextAnonymizationConfigurationService,
} from '../../services/text-anonymization-configuration.service';
import {
    AnonymizationMode,
    ModelType,
    TextAnonymizationType,
} from '@shared/model/text-anonymization.types';
import { ConfigurationInputDefinition } from '@shared/model/configuration-input-definition';
import { ConfigurationInputType } from '@shared/model/configuration-input-type';

@Component({
    selector: 'app-text-anonymization-configuration',
    templateUrl: './text-anonymization-configuration.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false,
})
export class TextAnonymizationConfigurationComponent implements AdditionalConfigurationGroup, OnChanges, OnInit, OnDestroy {
    @Input() public disabled!: boolean;
    @Input() public form!: FormGroup;
    @Input() public configurationGroupName = 'piiTextAnonymizationConfiguration';
    @Input() public textAnonymizationType: TextAnonymizationType = TextAnonymizationType.PII;
    @Input() public defaultEnabled = true;
    protected readonly AnonymizationMode = AnonymizationMode;
    protected readonly ModelType = ModelType;
    protected readonly TextAnonymizationType = TextAnonymizationType;
    protected readonly modelTypes: ModelType[] = Object.values(ModelType);
    protected readonly surrogationLocales = [
        {value: 'de_DE', label: 'German (Germany)'},
        {value: 'en_US', label: 'English (United States)'},
    ];

    protected readonly modelTypeInfo: ConfigurationInputDefinition = {
        name: 'modelType',
        type: ConfigurationInputType.STRING,
        label: 'Model',
        description: 'Select the text-anonymization model to use.',
        default_value: ModelType.XLM_ROBERTA,
        mandatory: true,
        invert: null,
        min_value: null,
        max_value: null,
        values: this.modelTypes,
        switch: null,
    };

    protected readonly textColumnsInfo: ConfigurationInputDefinition = {
        name: 'columns',
        type: ConfigurationInputType.ATTRIBUTE_LIST,
        label: 'Text columns',
        description: 'Select which TEXT columns should be anonymized. All TEXT columns are selected by default.',
        default_value: 'All available text columns',
        mandatory: false,
        invert: null,
        min_value: null,
        max_value: null,
        values: null,
        switch: null,
    };

    protected readonly llmProfileInfo: ConfigurationInputDefinition = {
        name: 'llmProfile',
        type: ConfigurationInputType.STRING,
        label: 'LLM profile',
        description: 'Select a configured LLM profile. Its non-secret settings are stored with this configuration; the API key remains service-side.',
        default_value: '',
        mandatory: false,
        invert: null,
        min_value: null,
        max_value: null,
        values: null,
        switch: null,
    };

    protected readonly confidenceThresholdInfo: ConfigurationInputDefinition = {
        name: 'confidenceThreshold',
        type: ConfigurationInputType.FLOAT,
        label: 'Detection confidence threshold',
        description: 'Only entities at or above this confidence threshold are transformed.',
        default_value: 0.9,
        mandatory: true,
        invert: null,
        min_value: 0,
        max_value: 1,
        values: null,
        switch: null,
    };

    protected readonly anonymizationModeInfo: ConfigurationInputDefinition = {
        name: 'anonymizationMode',
        type: ConfigurationInputType.STRING,
        label: 'Anonymization mode',
        description: 'Redaction replaces text with an entity label; pseudonymization uses a substitute.',
        default_value: AnonymizationMode.Redact,
        mandatory: true,
        invert: null,
        min_value: null,
        max_value: null,
        values: Object.values(AnonymizationMode),
        switch: null,
    };

    protected readonly surrogationLocaleInfo: ConfigurationInputDefinition = {
        name: 'surrogationLocale',
        type: ConfigurationInputType.STRING,
        label: 'Surrogate locale',
        description: 'Locale used for generated names when pseudonymization is selected.',
        default_value: 'de_DE',
        mandatory: false,
        invert: null,
        min_value: null,
        max_value: null,
        values: this.surrogationLocales.map(locale => locale.value),
        switch: null,
    };

    protected textColumns: Array<{name: string, index: number}> = [];
    private dataConfigurationSubscription?: Subscription;
    private modelTypeSubscription?: Subscription;
    private enabledSubscription?: Subscription;
    private llmProfileSubscription?: Subscription;
    private llmProfilesSubscription?: Subscription;
    private textColumnsInitialized = false;
    private availableLlmProfiles: LlmProfileConfiguration[] = [];
    private readonly llmProfileConfigurationValidator: ValidatorFn = (
        control: AbstractControl,
    ): ValidationErrors | null => isLlmProfileConfiguration(control.value) ? null : {required: true};

    constructor(
        private readonly dataConfigurationService: DataConfigurationService,
        protected readonly textAnonymizationConfigurationService: TextAnonymizationConfigurationService,
    ) {
    }

    public ngOnChanges(changes: SimpleChanges): void {
        if (changes['disabled']) {
            this.updateFormDisabledState();
        }
    }

    public ngOnInit(): void {
        const modelTypeControl = this.textConfigGroup.get('modelType');
        this.modelTypeSubscription = modelTypeControl?.valueChanges.subscribe(value => {
            this.updateLlmProfileValidation(value);
        });
        this.updateLlmProfileValidation(modelTypeControl?.value);

        this.llmProfileSubscription = this.textConfigGroup.get('llmProfile')?.valueChanges.subscribe(value => {
            this.updateLlmProfileConfiguration(value, false);
        });
        this.llmProfilesSubscription = this.textAnonymizationConfigurationService.llmProfiles$.subscribe(profiles => {
            this.availableLlmProfiles = profiles;
            this.updateLlmProfileConfiguration(this.textConfigGroup.get('llmProfile')?.value);
        });

        this.enabledSubscription = this.textConfigGroup.get('enabled')?.valueChanges.subscribe(() => {
            this.updateEnabledFieldState();
        });
        this.updateEnabledFieldState();

        this.dataConfigurationSubscription = this.dataConfigurationService.dataConfiguration$.subscribe(configuration => {
            this.textColumns = configuration.configurations
                .filter(column => column.type === DataType.TEXT)
                .map(column => ({name: column.name, index: column.index}));
            this.selectAllTextColumnsIfEmpty();
        });
    }

    public ngOnDestroy(): void {
        this.dataConfigurationSubscription?.unsubscribe();
        this.modelTypeSubscription?.unsubscribe();
        this.enabledSubscription?.unsubscribe();
        this.llmProfileSubscription?.unsubscribe();
        this.llmProfilesSubscription?.unsubscribe();
    }

    private updateFormDisabledState(): void {
        if (!this.form) {
            return;
        }

        const group = this.form.controls[this.configurationGroupName] as FormGroup | undefined;
        if (!group) {
            return;
        }

        if (this.disabled) {
            group.disable({emitEvent: false});
        } else {
            group.enable({emitEvent: false});
            this.updateEnabledFieldState();
        }
    }

    private updateEnabledFieldState(): void {
        if (!this.form || this.disabled) {
            return;
        }

        const group = this.textConfigGroup;
        const enabled = group.get('enabled')?.value !== false;
        for (const controlName of Object.keys(group.controls)) {
            if (controlName === 'enabled') {
                continue;
            }
            const control = group.get(controlName);
            if (enabled) {
                control?.enable({emitEvent: false});
            } else {
                control?.disable({emitEvent: false});
            }
        }
    }

    public patchValue(config: any): void {
        this.textConfigGroup.patchValue(
            this.textAnonymizationConfigurationService.createGroup(
                config,
                this.disabled,
                this.defaultEnabled,
            ).getRawValue(),
            {emitEvent: false},
        );
        this.updateLlmProfileValidation(this.textConfigGroup.get('modelType')?.value);
        this.updateLlmProfileConfiguration(this.textConfigGroup.get('llmProfile')?.value);
        this.updateEnabledFieldState();
        this.selectAllTextColumnsIfEmpty();
    }

    protected get textConfigGroup(): FormGroup {
        return this.form.controls[this.configurationGroupName] as FormGroup;
    }

    protected resetToDefault(
        field: 'modelType' | 'llmProfile' | 'columns' | 'confidenceThreshold' | 'anonymizationMode' | 'surrogationLocale',
    ): void {
        const defaults = {
            modelType: ModelType.XLM_ROBERTA,
            llmProfile: '',
            columns: this.textColumns.map(column => column.name),
            confidenceThreshold: 0.9,
            anonymizationMode: AnonymizationMode.Redact,
            surrogationLocale: 'de_DE',
        };

        this.textConfigGroup.get(field)?.setValue(defaults[field]);
    }

    protected getTextAnonymizationType(): string {
        switch (this.textAnonymizationType) {
            case TextAnonymizationType.PII:
                return 'PII';
            case TextAnonymizationType.SENSITIVE:
                return 'Sensitive data';
            default:
                return '';
        }
    }

    private updateLlmProfileValidation(modelType: ModelType | null | undefined): void {
        const control = this.textConfigGroup?.get('llmProfile');
        const configurationControl = this.textConfigGroup?.get('llmProfileConfiguration');
        if (!control || !configurationControl) {
            return;
        }

        if (modelType === ModelType.LLM) {
            control.setValidators([Validators.required]);
            configurationControl.setValidators([this.llmProfileConfigurationValidator]);
        } else {
            control.clearValidators();
            configurationControl.clearValidators();
        }
        control.updateValueAndValidity({emitEvent: false});
        configurationControl.updateValueAndValidity({emitEvent: false});
    }

    private updateLlmProfileConfiguration(
        selectedProfile: unknown,
        preserveExisting = true,
    ): void {
        const configurationControl = this.textConfigGroup?.get('llmProfileConfiguration');
        if (!configurationControl) {
            return;
        }

        const selected = typeof selectedProfile === 'string' ? selectedProfile.trim() : '';
        if (!selected) {
            configurationControl.setValue(null, {emitEvent: false});
            return;
        }

        const profile = this.availableLlmProfiles.find(candidate =>
            candidate.id.toLowerCase() === selected.toLowerCase()
            || candidate.name.toLowerCase() === selected.toLowerCase(),
        );
        if (profile != null) {
            configurationControl.setValue(profile, {emitEvent: false});
        } else if (!preserveExisting || !isLlmProfileConfiguration(configurationControl.value)) {
            configurationControl.setValue(null, {emitEvent: false});
        }
    }

    private selectAllTextColumnsIfEmpty(): void {
        if (this.textColumnsInitialized || !this.form || this.textColumns.length === 0) {
            return;
        }

        const columnsControl = this.textConfigGroup.get('columns');
        const selectedColumns = columnsControl?.value;
        if (!columnsControl) {
            return;
        }
        if (!Array.isArray(selectedColumns) || selectedColumns.length === 0) {
            columnsControl.setValue(this.textColumns.map(column => column.name), {emitEvent: false});
        }
        this.textColumnsInitialized = true;
    }
}
