import { Injectable } from '@angular/core';
import { ProjectService } from "@shared/services/project.service";
import { DataConfiguration } from '../model/data-configuration';
import { HttpClient } from '@angular/common/http';
import { filter, map, Observable, ReplaySubject, switchMap, take, tap } from 'rxjs';
import { plainToInstance } from 'class-transformer';
import { ConfigurationService } from './configuration.service';
import { ConfigurationRegisterData } from '../model/configuration-register-data';
import { Steps } from 'src/app/core/enums/steps';
import { environments } from "src/environments/environment";
import { ErrorHandlingService } from './error-handling.service';
import { AttributeImportOverview, ImportConfiguration, MissingAttribute } from "@shared/model/attribute-import-overview";
import { ColumnConfiguration } from "@shared/model/column-configuration";

@Injectable({
    providedIn: 'root',
})
export class DataConfigurationService {
    /**
     * Name of the legacy data configuration, replaced by {@link IMPORT_CONFIGURATION_NAME}.
     * Still supported for importing older configuration files.
     */
    public readonly CONFIGURATION_NAME = "configurations";
    public readonly IMPORT_CONFIGURATION_NAME = "import";

    private readonly _attributeMatching$: Observable<AttributeImportOverview>;
    private attributeMatchingSubject: ReplaySubject<AttributeImportOverview>;
    private fetched: boolean = false;

    public localDataSetConfiguration: DataSetConfiguration | null = null;
    /**
     * Local state of the attribute matching, null if not modified.
     */
    public localAttributeMatching: LocalAttributeMatching | null = null;
    /**
     * Confidences of the estimation indexed by the attribute index.
     */
    public confidence: number[] | null = null;

    constructor(
        private httpClient: HttpClient,
        private configurationService: ConfigurationService,
        private readonly errorHandlingService: ErrorHandlingService,
        private readonly projectService: ProjectService,
    ) {
        this.attributeMatchingSubject = new ReplaySubject(1);
        this._attributeMatching$ = this.attributeMatchingSubject.asObservable();

        configurationService.configImport$.pipe(
            filter(value => value.configurationName === this.CONFIGURATION_NAME ||
                value.configurationName === this.IMPORT_CONFIGURATION_NAME),
            filter(value => value.configuration !== null),
        ).subscribe({
            next: () => this.reset(),
        });
    }

    /**
     * Overview of the attribute matching stored on the server.
     */
    public get attributeMatching$(): Observable<AttributeImportOverview> {
        if (!this.fetched) {
            this.fetch();
        }
        return this._attributeMatching$;
    }

    /**
     * Configuration of the imported dataset stored on the server.
     * Only contains the attributes that are not ignored, the index refers to the column in the dataset.
     */
    public get dataConfiguration$(): Observable<DataConfiguration> {
        return this.attributeMatching$.pipe(
            map(overview => {
                const ignored = new Set(overview.ignoredAttributes);
                const dataConfiguration = new DataConfiguration();
                dataConfiguration.configurations = overview.importConfiguration.attributes
                    .filter(attribute => !ignored.has(attribute.index))
                    .map((attribute, index) => {
                        const configuration = Object.assign(new ColumnConfiguration(), attribute, {index: index});
                        delete configuration.presence;
                        return configuration;
                    });
                return dataConfiguration;
            }),
        );
    }

    /**
     * Fetches the current dataset configuration from the backend.
     */
    public get datasetConfiguration$(): Observable<DataSetConfiguration> {
        return this.configurationService.loadConfig("dataset").pipe(
            map(value => {
                return plainToInstance(DataSetConfiguration, value);
            }),
        );
    }

    public registerConfig() {
        const configReg = new ConfigurationRegisterData();
        configReg.availableAfterStep = Steps.UPLOAD;
        configReg.lockedAfterStep = Steps.VALIDATION;
        configReg.displayName = "Data Configuration";
        configReg.name = this.IMPORT_CONFIGURATION_NAME;
        configReg.orderNumber = 0;

        this.configurationService.registerConfiguration(configReg);
    }

    /**
     * Discards all local changes and fetches the attribute matching from the server.
     * Must be called after the configuration on the server has changed, e.g., after an estimation or an import.
     */
    public reset() {
        this.localAttributeMatching = null;
        this.confidence = null;
        this.fetch();
    }

    /**
     * Replaces the attribute matching stored on the server.
     * @param attributes The configurations of the attributes matched to the data, including ignored attributes.
     * @param unmatchedAttributes The configurations that do not match any attribute in the data,
     * their presence defines whether they are required.
     * @param ignoredAttributes The indices of the attributes in the data that are not imported.
     * @param handling The new handling of unmatched attributes, not changed if omitted.
     * Changing the handling of attributes only present in the data matches the attributes again on the server.
     */
    public storeAttributeMatching(
        attributes: ColumnConfiguration[],
        unmatchedAttributes: ColumnConfiguration[],
        ignoredAttributes: number[],
        handling: Partial<Pick<ImportConfiguration, 'handleConfigOnly' | 'handleDataOnly'>> = {},
    ): Observable<AttributeImportOverview> {
        return this.projectService.projectIdRequiredOnce$.pipe(
            switchMap(projectId => this.httpClient.put<AttributeImportOverview>(
                this.baseUrl(projectId) + "/matching",
                {
                    attributes: attributes,
                    unmatchedAttributes: unmatchedAttributes,
                    ignoredAttributes: ignoredAttributes,
                    handleConfigOnly: handling.handleConfigOnly ?? null,
                    handleDataOnly: handling.handleDataOnly ?? null,
                },
            )),
            map(value => plainToInstance(AttributeImportOverview, value)),
            tap(overview => {
                this.localAttributeMatching = null;
                this.fetched = true;
                this.attributeMatchingSubject.next(overview);
            }),
        );
    }

    public downloadDataConfigurationAsJson(): Observable<DataConfiguration> {
        return this.projectService.projectIdRequiredOnce$.pipe(
            switchMap(projectId => this.getDataConfiguration(projectId)),
        );
    }

    private fetch() {
        this.fetched = true;
        this.projectService.projectIdRequiredOnce$.pipe(
            switchMap(projectId => this.httpClient.get<AttributeImportOverview>(this.baseUrl(projectId) + "/matching")),
            map(value => plainToInstance(AttributeImportOverview, value)),
            take(1),
        ).subscribe({
            next: value => {
                this.attributeMatchingSubject.next(value);
            },
            error: err => {
                this.fetched = false;
                this.errorHandlingService.addError(err, "Failed to fetch the data configuration.");
            }
        });
    }

    private baseUrl(projectId: string): string {
        return `${environments.apiUrl}/api/project/${projectId}/data/configuration`;
    }

    private getDataConfiguration(projectId: string): Observable<DataConfiguration> {
        const params = {
            selector: "ORIGINAL",
        }
        return this.httpClient.get<DataConfiguration>(this.baseUrl(projectId) + "?format=json", {params: params}).pipe(
            map(value => plainToInstance(DataConfiguration, value)),
        );
    }
}

export class DataSetConfiguration {
    holdOutSplitPercentage: number;
    createHoldOutSplit: boolean;
}

/**
 * Local, not yet stored state of the attribute matching.
 */
export class LocalAttributeMatching {
    /**
     * Configurations of the attributes matched to the data.
     */
    attributes: ColumnConfiguration[] = [];
    /**
     * Attributes only present in the data.
     */
    dataOnlyAttributes: MissingAttribute[] = [];
    /**
     * Configurations of the attributes only present in the data, aligned with {@link dataOnlyAttributes}.
     */
    dataOnlyConfigurations: ColumnConfiguration[] = [];
    /**
     * Attributes only present in the configuration.
     */
    configOnlyAttributes: ColumnConfiguration[] = [];
    /**
     * Indices of the ignored attributes in the data.
     */
    ignoredAttributes: number[] = [];
    /**
     * Handling of attributes only present in the configuration.
     */
    handleConfigOnly: ImportConfiguration['handleConfigOnly'] = 'ERROR';
}
