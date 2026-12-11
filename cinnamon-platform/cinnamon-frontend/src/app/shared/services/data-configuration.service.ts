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
import { AttributeImportOverview, ImportConfiguration } from "@shared/model/attribute-import-overview";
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
                dataConfiguration.configurations = overview.matchedAttributes
                    .filter(attribute => !ignored.has(attribute.index))
                    .map((attribute, index) => {
                        const configuration = Object.assign(new ColumnConfiguration(), attribute, {index: index});
                        delete configuration.presence;
                        delete configuration.fhirPath;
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
        configReg.displayName = "Import Configuration";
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
        this.fetch();
    }

    /**
     * Replaces the import configuration stored on the server and matches its attributes against the data.
     * Discards local changes.
     * @param importConfiguration The import configuration.
     */
    public storeImportConfiguration(importConfiguration: ImportConfiguration): Observable<AttributeImportOverview> {
        return this.projectService.projectIdRequiredOnce$.pipe(
            switchMap(projectId => this.httpClient.put<AttributeImportOverview>(
                this.baseUrl(projectId) + "/import", importConfiguration)),
            map(value => plainToInstance(AttributeImportOverview, value)),
            tap(overview => this.setOverview(overview)),
        );
    }

    /**
     * Replaces the attribute matching stored on the server.
     * @param attributes The configurations of the attributes matched to the data.
     * Attributes with presence IGNORED are not imported and do not require a type.
     * Attributes in the data that are missing stay unresolved.
     * @param unmatchedAttributes The configurations that do not match any attribute in the data,
     * their presence defines whether they are required.
     * @param handling The new handling of unmatched attributes and the new matching strategy, not changed if omitted.
     * Changing the handling of attributes only present in the data matches the attributes again on the server.
     * Changing the matching strategy converts the configurations to the new strategy and matches them again.
     */
    public storeAttributeMatching(
        attributes: ColumnConfiguration[],
        unmatchedAttributes: ColumnConfiguration[],
        handling: Partial<Pick<ImportConfiguration, 'attributeMatching' | 'handleConfigOnly' | 'handleDataOnly'>> = {},
    ): Observable<AttributeImportOverview> {
        return this.projectService.projectIdRequiredOnce$.pipe(
            switchMap(projectId => this.httpClient.put<AttributeImportOverview>(
                this.baseUrl(projectId) + "/matching",
                {
                    attributes: attributes,
                    unmatchedAttributes: unmatchedAttributes,
                    attributeMatching: handling.attributeMatching ?? null,
                    handleConfigOnly: handling.handleConfigOnly ?? null,
                    handleDataOnly: handling.handleDataOnly ?? null,
                },
            )),
            map(value => plainToInstance(AttributeImportOverview, value)),
            tap(overview => this.setOverview(overview)),
        );
    }

    private setOverview(overview: AttributeImportOverview) {
        this.localAttributeMatching = null;
        this.fetched = true;
        this.attributeMatchingSubject.next(overview);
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
     * Configurations of all attributes in the data ordered by their index, including unconfigured ones.
     */
    attributes: ColumnConfiguration[] = [];
    /**
     * Attributes only present in the configuration.
     */
    unmatchedAttributes: ColumnConfiguration[] = [];
    /**
     * Handling of attributes only present in the configuration.
     */
    handleConfigOnly: ImportConfiguration['handleConfigOnly'] = 'ERROR';
}
