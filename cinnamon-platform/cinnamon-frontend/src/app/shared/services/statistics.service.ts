import { Injectable } from '@angular/core';
import { ColorDefinitions, getDefaultColorScheme } from "@shared/model/colors";
import { ProjectService } from "@shared/services/project.service";
import { environments } from "src/environments/environment";
import { finalize, map, Observable, of, share, switchMap, tap } from "rxjs";
import { HttpClient } from "@angular/common/http";
import { Statistics, StatisticsData, StatisticsResponse } from "../model/statistics";
import { plainToInstance } from "class-transformer";
import { DataType } from "../model/data-type";
import { RiskEvaluation } from '../model/risk-evaluation';
import { ProcessStatus } from "../../core/enums/process-status";

@Injectable({
  providedIn: 'root'
})
export class StatisticsService {
    private _statistics: StatisticsResponse | null = null;
    private _statistics$: Observable<StatisticsResponse> | null = null;

    private readonly labels: Record<string, string> = {
        "anonymization": "Anonymized",
        "synthetization": "Synthesized",
    }

    constructor(
        private readonly httpClient: HttpClient,
        private readonly projectService: ProjectService,
    ) {
    }

    /**
     * Returns the color definition for the color scheme with the given name.
     * If the name is null, the default color scheme is used.
     *
     * @param name The name of the color scheme.
     */
    public getColorDefinition(name: string | null): ColorSchemeDefinition {
        let colorDef = ColorDefinitions.find(value => value.name === name);
        if (colorDef == null)
            colorDef = getDefaultColorScheme();
        return colorDef;
    }

    /**
     * Returns the colors of a color scheme.
     * If the name is null, the default color scheme is used.
     *
     * @param name The name of the color scheme.
     */
    public getColorScheme(name: string | null): Color[] {
        return this.getColorDefinition(name).colors;
    }

    /**
     * Returns an array of colors from the color scheme with the given name optimized for color gradients.
     * If the name is null, the default color scheme is used.
     *
     * @param name The name of the color scheme.
     */
    public getColorSchemeGradient(name: string | null): Color[] {
        const def = this.getColorDefinition(name);
        const diverging = def.diverging;

        let colors: Color[] = [];
        def.colors.forEach(color => colors.push(color));

        if (diverging) {
            for (let i = 0; i < 5; i++) {
                colors[i] = colors[i + 1];
            }
            colors[5] = '#dddddd';
        } else {
            colors = colors.slice(1);
        }

        return colors;
    }

    public get statistics$(): Observable<StatisticsResponse> {
        if (this._statistics) {
            return of(this._statistics);
        }
        if (this._statistics$) {
            return this._statistics$;
        }

        return this.getStatistics("VALIDATION").pipe(
            tap(value => this._statistics = value),
            share(),
            finalize(() => {
                this._statistics$ = null;
            })
        );
    }

    // TODO use statistics endpoint
    public fetchResult(): Observable<StatisticsResponse> {
        return this.projectService.projectIdRequiredOnce$.pipe(
            switchMap(projectId => this.fetchResultFile(projectId, "TECHNICAL_EVALUATION", "metrics.json")),
            map(value => plainToInstance(Statistics, JSON.parse(value))),
            map(value => {
                const response = new StatisticsResponse();
                response.status = ProcessStatus.FINISHED;
                response.statistics = value;
                return response;
            }),
        );
    }

    public fetchRisks(process: 'RISK_EVALUATION' | 'RISK_EVALUATION_O'): Observable<RiskEvaluation> {
        return this.projectService.projectIdRequiredOnce$.pipe(
            switchMap(projectId => this.fetchResultFile(projectId, process, "risks.json")),
            map(value => plainToInstance(RiskEvaluation, JSON.parse(value)))
        );
    }

    public fetchRisks2(): Observable<any> {
        return this.projectService.projectIdRequiredOnce$.pipe(
            switchMap(projectId => this.fetchResultFile(projectId, "BASE_EVALUATION", "general_risks.json")),
        );
    }

    public invalidateCache() {
        this._statistics = null;
        this._statistics$ = null;
    }

    /**
     * Formats a number of milliseconds to a date.
     * @param value Number of milliseconds
     * @param type The date as a string.
     */
    public formatDate(value: number, type: DataType) {
        if (type === 'DATE') {
            return new Date(value).toLocaleDateString();
        } else {
            return new Date(value).toLocaleString();
        }
    }

    /**
     * Formats a number.
     * @param value The number to be formatted.
     * @param options Format options
     */
    public formatNumber(value: number | string | null | undefined, options?: FormatNumberOptions): string {
        options ??= {};
        const {dataType = null, min = null, max = null, maximumFractionDigits} = options;

        // If data type is date and value is string, pipe original data
        if (dataType && (dataType === 'DATE' || dataType === 'DATE_TIME') && typeof value === 'string') {
            return value;
        }

        if (value == null) {
            return 'N/A';
        }

        if (typeof value === "string") {
            const floatValue = parseFloat(value);
            if (isNaN(floatValue)) {
                return value;
            }
            value = floatValue;
        }

        // if (dataType) {
        //     if (dataType === 'DATE') {
        //         return new Date(value).toLocaleDateString();
        //     } else if (dataType === 'DATE_TIME') {
        //         return new Date(value).toLocaleString();
        //     }
        // }

        let numberValue: string;
        if (value === 0) {
            numberValue = '0';
        } else {
            const abs = Math.abs(value);
            if (max && abs > Math.pow(10, max)) {
                numberValue = value.toExponential(max)
            } else if (min && abs < Math.pow(10, -min)) {
                numberValue = value.toExponential(min)
            } else {
                numberValue = value.toLocaleString(undefined, {maximumFractionDigits});
            }
        }

        if (options.unit) {
            if (options.unitSpace) {
                numberValue += ' ';
            }

            return numberValue + options.unit;
        } else {
            return numberValue;
        }
    }

    public getStatistics(stepName: string): Observable<StatisticsResponse> {
        return this.projectService.projectIdRequiredOnce$.pipe(
            switchMap(projectId => this.fetchStatistics(projectId, stepName, 'start')),
        );
    }

    /**
     * Cancels the statistics calculation.
     * @param stepName The name of the job or 'validation' for the original data set.
     */
    public cancelStatistics(stepName: string): Observable<StatisticsResponse> {
        return this.projectService.projectIdRequiredOnce$.pipe(
            switchMap(projectId => this.fetchStatistics(projectId, stepName, 'cancel')),
        );
    }

    public getValue(data: StatisticsData<any>, which : 'real' | 'synthetic'): number | string {
        const type = typeof data[which];

        if (type === "number" || type === "string") {
            return data[which];
        } else {
            return this.getComplexValue(data[which]);
        }
    }

    /**
     * Creates the name of the dataset based on the source of the dataset.
     * @param sourceDataset
     */
    public getOriginalName(sourceDataset: string | null): string {
        if (sourceDataset && Object.hasOwn(this.labels, sourceDataset)) {
            return this.labels[sourceDataset];
        }
        return "Original";
    }

    /**
     * Creates the name of the dataset based on the steps applied to the dataset.
     * @protected
     */
    public getSyntheticName(processingSteps: string[]): string {
        return processingSteps.map(value => this.labels[value]).join(" and ");
    }

    protected getComplexValue(complex: any): number | string {
        for (const [key, value] of Object.entries(complex)) {
            if (key !== 'color_index') {
                return value as number | string;
            }
        }

        return "N/A";
    }

    private baseUrlResults(projectId: string): string {
        return `${environments.apiUrl}/api/project/${projectId}/resultFile`;
    }

    private baseUrl(projectId: string): string {
        return `${environments.apiUrl}/api/project/${projectId}/statistics`;
    }

    private fetchStatistics(projectId: string, stepName: string, action: 'cancel' | 'start') {
        const params = {
            selector: stepName.toLowerCase() === "validation" ? "ORIGINAL" : "JOB",
            jobName: stepName.toLowerCase(),
            action: action,
        }

        return this.httpClient.get<StatisticsResponse>(this.baseUrl(projectId), {params: params}).pipe(
            map(value => {
                return plainToInstance(StatisticsResponse, value);
            }),
        );
    }

    private fetchResultFile(projectId: string, step: string, file: string) {
        return this.httpClient.get<any>(this.baseUrlResults(projectId), {
            params: {
                executionStepName: 'EVALUATION',
                processStepName: step,
                name: file,
            }
        });
    }

}

export type Color = `#${string}`;

export interface ColorSchemeDefinition {
    name: string;
    label: string;
    colors: Color[];
    diverging: boolean;
}

export interface FormatNumberOptions {
    dataType?: DataType | null;
    min?: number | null;
    max?: number | null;
    maximumFractionDigits?: number;
    unit?: string;
    unitSpace?: boolean;
}
