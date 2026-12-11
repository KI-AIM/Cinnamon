import { Platform } from "@angular/cdk/platform";
import { Component, OnDestroy, OnInit, TemplateRef, ViewChild, ChangeDetectionStrategy } from "@angular/core";
import { AbstractControl, FormBuilder, FormGroup, ValidationErrors, ValidatorFn, Validators } from "@angular/forms";
import { MatDialog } from "@angular/material/dialog";
import { Router } from "@angular/router";
import { Mode } from "@core/enums/mode";
import { Steps } from "@core/enums/steps";
import { LockedInformation, StateManagementService } from "@core/services/state-management.service";
import { FileService } from "@features/data-upload/services/file.service";
import { Delimiter, LineEnding, QuoteChar } from "@shared/model/csv-file-configuration";
import { AttributeMatchingStrategy, ImportConfiguration } from "@shared/model/attribute-import-overview";
import {
    DataSourceConfiguration,
    DataSourceType,
    FHIR_ANCHOR_RESOURCE_TYPE,
    FHIR_MAX_COUNT_LIMIT,
    FhirBundleFileConfiguration,
    FhirJoinedResource,
    FhirTableLayout,
    FhirWideConfiguration,
    FileConfiguration,
    FileConfigurationEstimation,
    FileType
} from "@shared/model/file-configuration";
import { FileInformation } from "@shared/model/file-information";
import { Status } from "@shared/model/status";
import { AppConfig, AppConfigService } from "@shared/services/app-config.service";
import { ConfigurationService } from "@shared/services/configuration.service";
import { DataConfigurationService } from "@shared/services/data-configuration.service";
import { ErrorHandlingService } from "@shared/services/error-handling.service";
import { LoadingService } from "@shared/services/loading.service";
import { StatusService } from "@shared/services/status.service";
import { combineLatest, Observable, switchMap, take, tap } from "rxjs";

/**
 * UI state of a resource type that can be joined to the patient in the wide layout of FHIR bundles.
 */
interface FhirJoinOption {
    resourceType: string;
    /**
     * If the resource type is joined.
     */
    selected: boolean;
    maxCount: number;
    /**
     * Path of the date element to sort by, null to keep the order of the bundle.
     */
    sortPath: string | null;
    /**
     * Maximum number of resources of this type referencing a single patient in the uploaded bundle.
     */
    maxPerPatient: number;
    /**
     * Total number of resources of this type referencing a patient in the uploaded bundle.
     */
    resourceCount: number;
    /**
     * Date elements present in the uploaded bundle that can be used for sorting.
     */
    sortPaths: FhirSortPathOption[];
}

/**
 * A date element offered for sorting the joined resources.
 */
interface FhirSortPathOption {
    path: string;
    /**
     * Number of resources in the uploaded bundle containing the element.
     */
    count: number;
}

/**
 * Returns the strategy for matching the configurations estimated if no configuration file is uploaded.
 * Only FHIR bundles in the wide layout can be matched by FHIR path,
 * which is the default if a resource type is joined more than once per patient.
 * @param fileConfiguration The configuration of the uploaded file.
 * @param selected The strategy selected by the user, null for the default.
 */
export function getEstimationMatching(
    fileConfiguration: FileConfiguration,
    selected: AttributeMatchingStrategy | null,
): AttributeMatchingStrategy {
    const fhirConfiguration = fileConfiguration.fhirBundleFileConfiguration;
    if (fileConfiguration.fileType !== FileType.FHIR_BUNDLE || fhirConfiguration?.layout !== FhirTableLayout.WIDE) {
        return "NAME";
    }
    if (selected !== null) {
        return selected;
    }
    const joinedResources = fhirConfiguration.wideConfiguration?.joinedResources ?? [];
    return joinedResources.some(joined => joined.maxCount > 1) ? "FHIR_PATH" : "NAME";
}

@Component({
    selector: "app-upload-file",
    templateUrl: "./upload-file.component.html",
    styleUrls: ["./upload-file.component.less"],
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false,
})
export class UploadFileComponent implements OnInit, OnDestroy {
    protected readonly FileType = FileType;
    protected readonly FhirTableLayout = FhirTableLayout;
    protected readonly FHIR_MAX_COUNT_LIMIT = FHIR_MAX_COUNT_LIMIT;
    protected readonly Mode = Mode;
    protected readonly Steps = Steps;

    protected dataSourceConfigurationForm: FormGroup;

    protected isDataFileStored: boolean = false;

    protected configurationFile: File | null = null;
    protected dataFile: File | null = null;
    public fileConfiguration: FileConfiguration;
    protected fhirResourceTypes: string[] = [];
    protected fhirMaxResourcesPerPatient: Record<string, number> = {};
    protected fhirResourceCounts: Record<string, number> = {};
    protected fhirSortPaths: Record<string, Record<string, number>> = {};
    protected fhirJoinOptions: FhirJoinOption[] = [];
    protected loadingEstimation: boolean = false;
    /**
     * Strategy for matching the estimated configurations selected by the user, null for the default.
     * Only used if no configuration file is uploaded, see {@link estimationMatching}.
     */
    protected selectedEstimationMatching: AttributeMatchingStrategy | null = null;
    protected readonly estimationMatchingOptions: { value: AttributeMatchingStrategy, label: string }[] = [
        {value: "NAME", label: "Name"},
        {value: "FHIR_PATH", label: "FHIR path"},
    ];

    protected pageData$: Observable<{
        appConfig: AppConfig;
        dataSourceConfig: DataSourceConfiguration;
        fileConfiguration: FileConfiguration;
        fileInfo: FileInformation;
        locked: LockedInformation;
        status: Status;
    }>;

    @ViewChild("fileConfigurationDialog") private fileConfigurationDialog!: TemplateRef<MatDialog>;

    public lineEndings = Object.values(LineEnding);
    public lineEndingLabels: Record<LineEnding, string> = {
        [LineEnding.CR]: "CR (\\r)",
        [LineEnding.CRLF]: "CRLF (\\r\\n)",
        [LineEnding.LF]: "LF (\\n)",
    };
    public lineEndingOs: Record<LineEnding, string> = {
        [LineEnding.CR]: "Older macOS",
        [LineEnding.CRLF]: "Windows",
        [LineEnding.LF]: "Unix (Linux, macOS)",
    }

    public delimiters = Object.values(Delimiter);
    public delimiterLabels: Record<Delimiter, string> = {
        [Delimiter.COMMA]: "Comma (,)",
        [Delimiter.SEMICOLON]: "Semicolon (;)",
    };
    public delimiterExamples: Record<Delimiter, string> = {
        [Delimiter.COMMA]: "PID,name,age\n123656,John,36",
        [Delimiter.SEMICOLON]: "PID;name;age\n123656;John;36",
    };

    public quoteChars = Object.values(QuoteChar);
    public quoteCharLabels: Record<QuoteChar, string> = {
        [QuoteChar.DOUBLE_QUOTE]: "Double Quote (\")",
        [QuoteChar.SINGLE_QUOTE]: "Single Quote (')",
    };
    public quoteCharExamples: Record<QuoteChar, string> = {
        [QuoteChar.DOUBLE_QUOTE]: "\"PID\",\"name\",\"age\"\n\"123456\",\"John\",36",
        [QuoteChar.SINGLE_QUOTE]: "'PID','name','age'\n'123456','John',36",
    };

    constructor(
        private readonly appConfigService: AppConfigService,
        private statusService: StatusService,
        public dataConfigurationService: DataConfigurationService,
        private router: Router,
        protected fileService: FileService,
        public dialog: MatDialog,
        public loadingService: LoadingService,
        private configurationService: ConfigurationService,
        private readonly errorHandlingService: ErrorHandlingService,
        private readonly stateManagementService: StateManagementService,
        private readonly formBuilder: FormBuilder,
        protected readonly platform: Platform,
    ) {
        this.fileConfiguration = fileService.getFileConfiguration();
    }

    public ngOnDestroy(): void {
        this.fileService.setFileConfiguration(this.fileConfiguration)
    }

    public ngOnInit(): void {
        this.pageData$ = combineLatest({
            appConfig: this.appConfigService.appConfig$,
            dataSourceConfig: this.fileService.dataSourceConfiguration$,
            fileConfiguration: this.fileService.fileConfiguration$,
            fileInfo: this.fileService.fileInfo$,
            locked: this.stateManagementService.currentStepLocked$,
            status: this.statusService.statusNonNull$,
        }).pipe(
            tap((data) => {
                this.isDataFileStored = data.fileInfo.name != null;

                this.createDataSourceConfigurationForm(data.dataSourceConfig);

                if (data.fileConfiguration != null) {
                    this.fileConfiguration = data.fileConfiguration;
                }

                if (data.fileInfo.fhirResourceTypes != null) {
                    this.fhirResourceTypes = data.fileInfo.fhirResourceTypes;
                }
                this.fhirMaxResourcesPerPatient = data.fileInfo.fhirMaxResourcesPerPatient ?? {};
                this.fhirResourceCounts = data.fileInfo.fhirResourceCounts ?? {};
                this.fhirSortPaths = data.fileInfo.fhirSortPaths ?? {};
                this.initFhirJoinOptions();
            }),
        );
    }

    /**
     * Checks if the wide layout can be used for the current FHIR bundle,
     * i.e. it contains patients and resources that can be joined to them.
     * @protected
     */
    protected get isFhirWideLayoutAvailable(): boolean {
        return this.fhirResourceTypes.includes(FHIR_ANCHOR_RESOURCE_TYPE) && this.fhirJoinOptions.length > 0;
    }

    /**
     * Strategy for matching the configurations estimated if no configuration file is uploaded.
     * @protected
     */
    protected get estimationMatching(): AttributeMatchingStrategy {
        return getEstimationMatching(this.fileConfiguration, this.selectedEstimationMatching);
    }

    /**
     * Checks if at least one resource type is joined in the wide layout.
     * @protected
     */
    protected get hasFhirJoinedResources(): boolean {
        return this.fhirJoinOptions.some(option => option.selected);
    }

    /**
     * Creates the options for the resource types that can be joined to the patient.
     * Keeps the settings of the current file configuration and of the previous options.
     * Unconfigured types default to the maximum number of resources per patient in the bundle
     * and keep the order of the bundle.
     * @private
     */
    private initFhirJoinOptions(): void {
        const joinedResources = this.fileConfiguration.fhirBundleFileConfiguration?.wideConfiguration?.joinedResources ?? [];
        const resourceTypes = new Set([
            ...Object.keys(this.fhirMaxResourcesPerPatient),
            ...joinedResources.map(joined => joined.resourceType),
        ]);

        this.fhirJoinOptions = [...resourceTypes].sort().map(resourceType => {
            const maxPerPatient = this.fhirMaxResourcesPerPatient[resourceType] ?? 0;
            const resourceCount = this.fhirResourceCounts[resourceType] ?? 0;
            const sortPaths = Object.entries(this.fhirSortPaths[resourceType] ?? {})
                .map(([path, count]) => ({path, count}));
            const joined = joinedResources.find(joined => joined.resourceType === resourceType);
            if (joined != null) {
                // Keep a configured sort path selectable even if the bundle does not contain it
                if (joined.sortPath != null && !sortPaths.some(option => option.path === joined.sortPath)) {
                    sortPaths.push({path: joined.sortPath, count: 0});
                }
                return {
                    resourceType,
                    selected: true,
                    maxCount: joined.maxCount,
                    sortPath: joined.sortPath,
                    maxPerPatient,
                    resourceCount,
                    sortPaths,
                };
            }

            const previous = this.fhirJoinOptions.find(option => option.resourceType === resourceType);
            if (previous != null) {
                const sortPath = sortPaths.some(option => option.path === previous.sortPath) ? previous.sortPath : null;
                return {...previous, selected: false, sortPath, maxPerPatient, resourceCount, sortPaths};
            }

            return {
                resourceType,
                selected: false,
                maxCount: Math.min(Math.max(maxPerPatient, 1), FHIR_MAX_COUNT_LIMIT),
                sortPath: null,
                maxPerPatient,
                resourceCount,
                sortPaths,
            };
        });
    }

    /**
     * Writes the selected join options into the file configuration.
     * @protected
     */
    protected updateFhirWideConfiguration(): void {
        const fhirConfiguration = this.fileConfiguration.fhirBundleFileConfiguration;
        if (fhirConfiguration == null) {
            return;
        }

        fhirConfiguration.wideConfiguration = new FhirWideConfiguration(
            this.fhirJoinOptions
                .filter(option => option.selected)
                .map(option => new FhirJoinedResource(option.resourceType, option.maxCount, option.sortPath)));
    }

    /**
     * Checks if the data source configuration form is invalid.
     * @return If the data source configuration form is invalid.
     * @protected
     */
    protected get isDataSourceInvalid(): boolean {
        return this.dataSourceConfigurationForm.invalid;
    }

    protected get isDataSourceTypeInvalid(): boolean {
        return this.dataSourceConfigurationForm.get('dataSourceType')?.invalid ?? false;
    }

    /**
     * Checks if the data file input is invalid.
     * @return If the data file input is invalid.
     * @protected
     */
    protected get isDataFileInvalid(): boolean {
        return !this.isDataFileStored && this.dataFile == null;
    }

    /**
     * Checks if the current file configuration {@link #fileConfiguration} is invalid.
     * @return true if the file configuration is invalid.
     * @private
     */
    protected isFileConfigurationInvalid(): boolean {
        if (this.fileConfiguration.fileType === FileType.FHIR_BUNDLE) {
            const fhirConfiguration = this.fileConfiguration.fhirBundleFileConfiguration;
            if (fhirConfiguration == null) {
                return true;
            }

            if (fhirConfiguration.layout === FhirTableLayout.WIDE) {
                const joinedResources = fhirConfiguration.wideConfiguration?.joinedResources ?? [];
                return joinedResources.length === 0 || joinedResources.some(joined =>
                    !Number.isInteger(joined.maxCount) || joined.maxCount < 1 || joined.maxCount > FHIR_MAX_COUNT_LIMIT);
            }

            return !fhirConfiguration.resourceType;
        }

        return false;
    }

    /**
     * Creates the file configuration sent to the backend.
     * Only the settings of the selected FHIR layout are included.
     * @private
     */
    private getFileConfigurationToUpload(): FileConfiguration {
        const fhirConfiguration = this.fileConfiguration.fhirBundleFileConfiguration;
        if (fhirConfiguration == null) {
            return this.fileConfiguration;
        }

        const cleaned = fhirConfiguration.layout === FhirTableLayout.WIDE
            ? new FhirBundleFileConfiguration(null, FhirTableLayout.WIDE, fhirConfiguration.wideConfiguration)
            : new FhirBundleFileConfiguration(fhirConfiguration.resourceType, FhirTableLayout.SINGLE, null);
        return new FileConfiguration(this.fileConfiguration.fileType, this.fileConfiguration.csvFileConfiguration,
            this.fileConfiguration.xlsxFileConfiguration, cleaned);
    }

    /**
     * Checks if the configuration file input is invalid.
     * @return If the configuration file input is invalid.
     * @protected
     */
    protected get isConfigFileInvalid(): boolean {
        return this.configurationFile == null;
    }

    /**
     * Checks if any file input is invalid.
     * @return If any file input is invalid.
     * @protected
     */
    protected get isInvalid(): boolean {
        const stepCompleted = this.statusService.isStepCompleted(Steps.UPLOAD);
        if (stepCompleted) {
            return this.isFileConfigurationInvalid() && this.isConfigFileInvalid;
        } else {
            return this.isFileConfigurationInvalid();
        }
    }

    /**
     * Callback for file inputs.
     * Estimates the file configuration for the new file.
     *
     * @param files File list from the input event.
     * @param showFileConfig Whether to show the file configuration dialog after the estimation finished.
     * @protected
     */
    protected onFileInput(files: FileList | null, showFileConfig: boolean): void {
        if (files) {
            const file = files[0];
            this.dataFile = file;

            this.loadingEstimation = true;

            const config = this.dataSourceConfigurationForm.getRawValue();
            this.fileService.uploadDataSourceConfiguration(config).pipe(
                switchMap(() => this.fileService.uploadFile(file)),
                switchMap(() => this.statusService.updateNextStep(Steps.UPLOAD)),
                switchMap(() => this.fileService.refreshDataSourceConfiguration()),
                take(1),
                switchMap(() => this.fileService.estimateFileConfiguration()),
            ).subscribe({
                next: (value) => {
                    this.handleFileConfigurationEstimation(value, showFileConfig);
                },
                error: (e) => {
                    this.handleFileConfigurationEstimationError(e, file)
                },
            });
        }
    }

    protected fetchDataFile(showFileConfig: boolean): void {
        this.loadingEstimation = true;

        const config = this.dataSourceConfigurationForm.getRawValue();
        this.fileService.uploadDataSourceConfiguration(config).pipe(
            switchMap(() => this.statusService.updateNextStep(Steps.UPLOAD)),
            switchMap(() => this.fileService.retrieveFile()),
            switchMap(() => this.fileService.estimateFileConfiguration()),
        ).subscribe({
            next: (value) => {
                this.handleFileConfigurationEstimation(value, showFileConfig);
            },
            error: (e) => {
                this.handleFileConfigurationEstimationError(e, null)
            },
        });
    }

    private createDataSourceConfigurationForm(initialValue: DataSourceConfiguration): void {
        this.dataSourceConfigurationForm = this.formBuilder.group({
            dataSourceType: [
                {value: initialValue.dataSourceType, disabled: this.locked},
                {validators: [Validators.required]}
            ],
            server: this.formBuilder.group({
                url: [
                    {value: initialValue.server?.url, disabled: this.locked},
                    {validators: [Validators.required]}
                ],
            }, {validators: [this.validateDataSourceUrl()]}),
        });
    }

    /**
     * Returns a validator function that validates the data source URL.
     * @return A validator function that validates the data source URL.
     * @private
     */
    private validateDataSourceUrl(): ValidatorFn {
        return (control: AbstractControl): ValidationErrors | null => {
            const dataSourceTypeControl = control.get('dataSourceType');

            const dataSourceType = dataSourceTypeControl?.value as DataSourceType | null;

            if (dataSourceType == null || dataSourceType === DataSourceType.LOCAL) {
                // No further constraints apply
                return null;
            }

            if (dataSourceType == DataSourceType.FHIR_SERVER) {
                const serverUrlControl = control.get('server')!.get('url')!;
                const serverUrl = serverUrlControl.value as string;

                const error = (serverUrl == null || serverUrl.trim().length === 0)
                    ? {serverUrl: true}
                    : null;

                serverUrlControl.setErrors(error);
                serverUrlControl.markAsTouched();
            }

            return null;
        }
    }

    protected get dataSourceType(): DataSourceType {
        return this.dataSourceConfigurationForm.get("dataSourceType")?.value;
    }

    private getFileExtension(file: File): string | null {
        const fileExtension = file.name.split(".").pop();
        if (fileExtension != undefined) {
            return fileExtension;
        } else {
            return null;
        }
    }

    /**
     * Checks if the user's OS uses the given line ending.
     * @param lineEnding
     */
    protected isUserOs(lineEnding: LineEnding): boolean {
        const platform = window.navigator.platform;
        const crlf = ["Win32"];
        const cr = ["darwin"];
        const lf = ["linux"];

        switch (lineEnding) {
            case LineEnding.CRLF:
                return crlf.includes(platform);
            case LineEnding.LF:
                return lf.includes(platform);
            case LineEnding.CR:
                return cr.includes(platform);
            default:
                return false;
        }
    }

    protected hasCurrentFileHeader(): boolean {
        if (this.fileConfiguration.fileType === FileType.CSV && this.fileConfiguration.csvFileConfiguration != null) {
            return this.fileConfiguration.csvFileConfiguration.hasHeader;
        } else if (this.fileConfiguration.fileType === FileType.XLSX && this.fileConfiguration.xlsxFileConfiguration != null) {
            return this.fileConfiguration.xlsxFileConfiguration.hasHeader;
        }
        return false;
    }

    protected onDataConfigurationFileInput(files: FileList | null) {
        if (files) {
            this.configurationFile = files[0];
        }
    }

    protected uploadFile() {
        this.loadingService.setLoadingStatus(true);

        this.fileService.uploadFileConfiguration(this.getFileConfigurationToUpload()).subscribe({
            next: () => {
                this.fileService.invalidateCache();
                if (this.configurationFile == null) {
                    // Estimate the configuration of all attributes on the server
                    const importConfiguration = new ImportConfiguration();
                    importConfiguration.handleDataOnly = "ESTIMATE_CONFIG";
                    importConfiguration.attributeMatching = this.estimationMatching;
                    this.dataConfigurationService.storeImportConfiguration(importConfiguration).subscribe({
                        next: () => this.navigateToNextStep(),
                        error: (e) => this.handleError(e, "Failed to estimate the data configuration"),
                    });
                } else {
                    // Use data configuration from the selected file
                    // Also imports the legacy data configuration if the file does not contain the import configuration
                    this.configurationService.uploadAllConfigurations(this.configurationFile, [this.dataConfigurationService.IMPORT_CONFIGURATION_NAME]).subscribe(
                        {
                            next: () => {
                                this.handleConfigurationUpload();
                            },
                            error: err => {
                                this.handleError(err, "Failed to import data configuration");
                            },
                        });
                }
            },
            error: err => {
                this.handleError(err, "Failed to upload file");
            },
        });
    }

    /**
     * Handles the result of the configuration upload.
     * Redirects to the next step if the upload was successful, handles the errors otherwise.
     */
    private handleConfigurationUpload() {
        this.navigateToNextStep();
    }

    private setFileType(fileExtension: string) {
        switch (fileExtension) {
            case "csv":
                this.fileConfiguration.fileType = FileType.CSV;
                break;
            case "json":
                this.fileConfiguration.fileType = FileType.FHIR_BUNDLE;
                break;
            case "ndjson":
                this.fileConfiguration.fileType = FileType.FHIR_NDJSON;
                break;
            case "xlsx":
                this.fileConfiguration.fileType = FileType.XLSX;
                break;
        }
    }

    protected formatMaxFileSize(maxFileSize: number): string {
        if (maxFileSize < 1024) {
            return maxFileSize + " byte";
        } else if (maxFileSize < 1024 * 1024) {
            return (maxFileSize / 1024).toFixed(2) + " kilobyte";
        } else if (maxFileSize < 1024 * 1024 * 1024) {
            return (maxFileSize / (1024 * 1024)).toFixed(2) + " megabyte";
        } else {
            return (maxFileSize / (1024 * 1024 * 1024)).toFixed(2) + " gigabyte";
        }
    }

    protected openDialog(templateRef: TemplateRef<any>) {
        this.dialog.open(templateRef, {
            width: '60%'
        });
    }

    private handleFileConfigurationEstimation(value: FileConfigurationEstimation, openDialog: boolean) {
        this.fileConfiguration = value.estimation;
        this.initFhirJoinOptions();

        this.loadingEstimation = false;

        if (openDialog && value.estimation.fileType === FileType.FHIR_BUNDLE) {
            // Wait until the pageData$ was updated so the resource types are present when opening the dialog
            setTimeout(() => {
                this.openDialog(this.fileConfigurationDialog);
            });
        }
    }

    private handleFileConfigurationEstimationError(err: any, file: File | null) {
        this.handleError(err, "Failed to estimate the file configuration");

        if (file != null) {
            const fileExtension = this.getFileExtension(file);
            if (fileExtension != null) {
                this.setFileType(fileExtension);
            }
        }

        this.loadingEstimation = false;
    }

    private navigateToNextStep() {
        this.loadingService.setLoadingStatus(false);
        this.stateManagementService.setAndRouteToStep(Steps.DATA_CONFIG).subscribe();
    }

    private handleError(err: any, message?: string) {
        this.loadingService.setLoadingStatus(false);
        this.errorHandlingService.addError(err, message);
    }

    protected get locked(): boolean {
        return this.statusService.isStepCompleted(Steps.VALIDATION)
    }

    protected readonly DataSourceType = DataSourceType;
}
