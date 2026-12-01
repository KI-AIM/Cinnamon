import { Platform } from "@angular/cdk/platform";
import { HttpClient } from "@angular/common/http";
import { Component, ElementRef, Input, OnInit, QueryList, ViewChildren, ChangeDetectionStrategy } from '@angular/core';
import { ProcessStatus } from "@core/enums/process-status";
import { StepConfiguration, Steps } from "@core/enums/steps";
import { StateManagementService } from "@core/services/state-management.service";
import {
    AnonymizationAlgorithmData,
    AnonymizationService
} from "@features/anonymization/services/anonymization.service";
import { DataSetInfoService } from "@features/data-upload/services/data-set-info.service";
import { ReportRenderService } from "@features/report/services/report-render.service";
import { SynthetizationService } from "@features/synthetization/services/synthetization.service";
import { ChartFrequencyComponent } from "@shared/components/chart-frequency/chart-frequency.component";
import {
    MetricTableType
} from "@shared/components/data-inspection-metric-table/data-inspection-metric-table.component";
import { AttributeProtectionMetadata } from "@shared/model/anonymization-attribute-config";
import { DataConfiguration } from "@shared/model/data-configuration";
import { DataScale } from "@shared/model/data-scale";
import { DataSetInfo } from "@shared/model/data-set-info";
import { DateFormatConfiguration } from "@shared/model/date-format-configuration";
import { DateTimeFormatConfiguration } from "@shared/model/date-time-format-configuration";
import { PipelineInformation } from "@shared/model/execution-step";
import { JobLabels } from "@shared/model/job-labels";
import { ProjectSettings } from "@shared/model/project-settings";
import { RangeConfiguration } from "@shared/model/range-configuration";
import { RiskEvaluation } from "@shared/model/risk-evaluation";
import { Statistics, StatisticsResponse, StatisticsValues } from "@shared/model/statistics";
import { StringPatternConfiguration } from "@shared/model/string-pattern-configuration";
import { AlgorithmData } from "@shared/services/algorithm.service";
import { DataConfigurationService } from "@shared/services/data-configuration.service";
import { ErrorHandlingService } from "@shared/services/error-handling.service";
import { ProjectConfigurationService } from "@shared/services/project-configuration.service";
import { ProjectService } from "@shared/services/project.service";
import { Color, StatisticsService } from "@shared/services/statistics.service";
import {
    catchError,
    combineLatest,
    distinctUntilChanged,
    firstValueFrom,
    map,
    Observable,
    of,
    switchMap,
    take,
    tap
} from "rxjs";
import { AppConfig, AppConfigService } from "src/app/shared/services/app-config.service";
import { environments } from "src/environments/environment";

/**
 * Jobs whose results are included in the report.
 * The report only requires the project, the data configuration and the confirmed dataset.
 * Sections based on jobs that did not finish are left out.
 */
const ReportJob = {
    ANONYMIZATION: 'anonymization',
    SYNTHETIZATION: 'synthetization',
    TECHNICAL_EVALUATION: 'technical_evaluation',
    RISK_EVALUATION: 'risk_evaluation',
    RISK_EVALUATION_ORIGINAL: 'risk_evaluation_o',
} as const;
type ReportJob = typeof ReportJob[keyof typeof ReportJob];

/**
 * Steps of the workflow in which the jobs of the report are executed.
 */
const ReportJobSteps: Record<ReportJob, Steps> = {
    anonymization: Steps.EXECUTION,
    synthetization: Steps.EXECUTION,
    technical_evaluation: Steps.EVALUATION,
    risk_evaluation: Steps.EVALUATION,
    risk_evaluation_o: Steps.EVALUATION,
};

/**
 * Component for generating and displaying the report.
 *
 * @author Daniel Preciado-Marquez
 */
@Component({
    selector: 'app-report',
    standalone: false,
    templateUrl: './report.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
})
export class ReportComponent implements OnInit {

    private readonly PAGE_HEIGHT = 1122;

    /**
     * Maximum time to wait for charts to finish rendering in render mode.
     */
    private readonly CHART_RENDER_TIMEOUT_MS = 10_000;

    protected readonly CHART_BAR = 740;
    protected readonly CHART_MARGIN = 25;

    /**
     * Columns of the table listing the jobs missing in the report.
     */
    protected readonly missingJobColumns = ['label', 'step', 'status'];

    protected readonly AttributeProtectionMetadata = AttributeProtectionMetadata;
    protected readonly DateFormatConfiguration = DateFormatConfiguration;
    protected readonly DateTimeFormatConfiguration = DateTimeFormatConfiguration;
    protected readonly MetricTableType = MetricTableType;
    protected readonly Object = Object;
    protected readonly ProcessStatus = ProcessStatus;
    protected readonly RangeConfiguration = RangeConfiguration;
    protected readonly StatisticsService = StatisticsService;
    protected readonly StringPatternConfiguration = StringPatternConfiguration;

    /**
     * If true, the report is rendered for the headless browser of the server side PDF generation.
     * Hides all controls and replaces the page with the printable report once everything is loaded.
     * Signals completion via `window.cinnamonReportStatus`.
     */
    @Input() public renderHeadless: boolean = false;
    private renderStarted = false;

    /**
     * Date of the report creation.
     * @protected
     */
    protected reportDate: string;

    /**
     * Asynchronous data for showing the page.
     * @protected
     */
    protected pageData$: Observable<{
        // Required
        appConfig: AppConfig,
        dataConfiguration: DataConfiguration,
        datasetInfoOriginal: DataSetInfo,
        mc: ProjectSettings,
        reportData: ReportData,

        // Optional, null if the corresponding job did not finish or loading the result failed
        anonymizationConfig: AnonymizationAlgorithmData | null,
        datasetInfoAnonymized: DataSetInfo | null,
        datasetInfoProtected: DataSetInfo | null,
        numericalAttributes: NumericAttributes | null,
        risks: RiskEvaluation | null,
        risksOriginal: RiskEvaluation | null,
        statistics: StatisticsResponse | null,
        synthetizationConfig: AlgorithmData | null,

        // Pipeline
        anonymized: boolean,
        synthesized: boolean,
        missingJobs: MissingJob[],
    } | null>;

    @ViewChildren('chart', {read: ElementRef}) protected chartDivs: QueryList<ElementRef<HTMLElement>>;
    @ViewChildren('chart') protected charts: QueryList<ChartFrequencyComponent>;

    constructor(
        private readonly anonymizationService: AnonymizationService,
        private readonly appConfigService: AppConfigService,
        private readonly dataConfigurationService: DataConfigurationService,
        private readonly datasetInfoService: DataSetInfoService,
        private readonly errorHanldingService: ErrorHandlingService,
        private readonly http: HttpClient,
        protected readonly platform: Platform,
        private projectConfigService: ProjectConfigurationService,
        private readonly projectService: ProjectService,
        private readonly reportRenderService: ReportRenderService,
        private readonly stateManagementService: StateManagementService,
        private statisticsService: StatisticsService,
        private readonly synthetizationService: SynthetizationService,
    ) {
        this.reportDate = new Date().toLocaleString();
    }

    ngOnInit() {
        // In render mode, the sources are tracked, so a stuck rendering reports which source never emitted
        const track = <T>(name: string, source: Observable<T>) => this.reportRenderService.track(name, source);

        // Data required for the report, the report cannot be created without it
        const required$ = combineLatest({
            appConfig: track("App config", this.appConfigService.appConfig$),
            dataConfiguration: track("Data Configuration: attribute configuration",
                this.dataConfigurationService.dataConfiguration$),
            datasetInfoOriginal: track("Data Validation: information about the dataset",
                this.datasetInfoService.getDataSetInfo("VALIDATION")),
            mc: track("Project settings", this.projectConfigService.projectSettings$),
        });

        // Status of the jobs, the pipeline emits periodically while running, so only react to status changes
        const jobStatus$ = track("Pipeline status", this.stateManagementService.pipelineInformation$).pipe(
            map(pipeline => this.getJobStatus(pipeline)),
            // Maps cannot be serialized directly, so compare the entries
            distinctUntilChanged((a, b) => JSON.stringify([...a]) === JSON.stringify([...b])),
        );

        this.pageData$ = combineLatest({required: required$, jobStatus: jobStatus$}).pipe(
            switchMap(({required, jobStatus}) => {
                const finished = (job: ReportJob) => jobStatus.get(job) === ProcessStatus.FINISHED;
                const anonymized = finished(ReportJob.ANONYMIZATION);
                const synthesized = finished(ReportJob.SYNTHETIZATION);

                return combineLatest({
                    // Contains null for jobs that did not finish, so it is fetched after the status is known
                    reportData: track("Report content of the modules", this.getReportData()),

                    anonymizationConfig: this.loadOptional(ReportJob.ANONYMIZATION, jobStatus, "configuration",
                        () => this.anonymizationService.getAlgorithmData$()),
                    datasetInfoAnonymized: this.loadOptional(ReportJob.ANONYMIZATION, jobStatus, "anonymized dataset",
                        () => this.datasetInfoService.getDataSetInfo(ReportJob.ANONYMIZATION)),
                    synthetizationConfig: this.loadOptional(ReportJob.SYNTHETIZATION, jobStatus, "configuration",
                        () => this.synthetizationService.getAlgorithmData$()),
                    // The protected dataset is the result of the last data processing job
                    datasetInfoProtected: this.loadOptional(
                        synthesized ? ReportJob.SYNTHETIZATION : ReportJob.ANONYMIZATION, jobStatus, "protected dataset",
                        () => this.datasetInfoService.getDataSetInfo("PROTECTED")),
                    statistics: this.loadOptional(ReportJob.TECHNICAL_EVALUATION, jobStatus, "results",
                        () => this.statisticsService.fetchResult()),
                    risks: this.loadOptional(ReportJob.RISK_EVALUATION, jobStatus, "results",
                        () => this.statisticsService.fetchRisks('RISK_EVALUATION')),
                    risksOriginal: this.loadOptional(ReportJob.RISK_EVALUATION_ORIGINAL, jobStatus, "results",
                        () => this.statisticsService.fetchRisks('RISK_EVALUATION_O')),
                }).pipe(
                    map(optional => ({
                        ...required,
                        ...optional,
                        anonymized: anonymized,
                        synthesized: synthesized,
                        missingJobs: this.getMissingJobs(jobStatus),
                        // Create the data for the table about the numerical attributes
                        numericalAttributes: optional.statistics != null
                            ? this.createNumericAttribute(optional.statistics.statistics)
                            : null,
                    })),
                );
            }),
            tap(() => {
                // pageData$ can emit multiple times, e.g. if the status of a job changes
                if (this.renderHeadless && !this.renderStarted) {
                    this.renderStarted = true;
                    // Wait for the view to be rendered with the data
                    setTimeout(() => this.renderForHeadlessBrowser());
                }
            }),
            catchError(error => {
                if (this.renderHeadless) {
                    this.reportRenderService.fail("Failed to load the report data.", error);
                } else {
                    this.errorHanldingService.addError(error, "Failed to load report data");
                }
                return of(null);
            }),
        );
    }

    /**
     * Loads data based on the results of the given job.
     * Emits null without loading anything if the job did not finish.
     * If loading fails, the error is shown and null is emitted, so the rest of the report can still be created.
     *
     * @param job The job producing the data.
     * @param jobStatus The status of all jobs of the report.
     * @param name Name of the data used in error messages.
     * @param source Creates the source loading the data, only called if the job finished.
     * @private
     */
    private loadOptional<T>(job: ReportJob, jobStatus: Map<string, ProcessStatus>, name: string,
                            source: () => Observable<T>): Observable<T | null> {
        if (jobStatus.get(job) !== ProcessStatus.FINISHED) {
            return of(null);
        }

        const label = `${JobLabels[job]}: ${name}`;
        return this.reportRenderService.track(label, source()).pipe(
            catchError(error => {
                // In render mode, the error is already recorded by the render service
                if (!this.renderHeadless) {
                    this.errorHanldingService.addError(error,
                        `Failed to load the ${name} of the step "${JobLabels[job]}". The section is left out of the report.`);
                }
                return of(null);
            }),
        );
    }

    /**
     * Collects the status of the jobs relevant for the report.
     * Jobs that are not part of the pipeline are not contained.
     *
     * @param pipeline The pipeline.
     * @private
     */
    private getJobStatus(pipeline: PipelineInformation): Map<string, ProcessStatus> {
        const reportJobs: string[] = Object.values(ReportJob);
        const status = new Map<string, ProcessStatus>();

        for (const stage of pipeline.stages) {
            for (const process of stage.processes) {
                if (reportJobs.includes(process.step)) {
                    status.set(process.step, process.externalProcessStatus);
                }
            }
        }

        return status;
    }

    /**
     * Returns the jobs of the pipeline that did not finish, so their sections are left out of the report.
     * This includes skipped jobs, e.g. jobs that were not selected or require a hold-out split.
     *
     * @param jobStatus The status of the jobs.
     * @private
     */
    private getMissingJobs(jobStatus: Map<string, ProcessStatus>): MissingJob[] {
        return Array.from(jobStatus.entries())
            .filter(([, status]) => status !== ProcessStatus.FINISHED)
            .map(([job, status]) => ({
                label: JobLabels[job],
                step: StepConfiguration[ReportJobSteps[job as ReportJob]].text,
                status: status,
            }));
    }

    /**
     * Calculates the utility score of the original dataset.
     *
     * @param statistics The statistics of the technical evaluation.
     * @protected
     */
    protected getUtilityScoreOriginal(statistics: Statistics): number {
        const resemblance = statistics.Overview.aggregated_metrics.overall_resemblance.values.real
        const utility = statistics.Overview.aggregated_metrics.overall_utility.values.real
        return (resemblance + utility) / 2;
    }

    /**
     * Calculates the utility score of the protected dataset.
     *
     * @param statistics The statistics of the technical evaluation.
     * @protected
     */
    protected getUtilityScoreProtected(statistics: Statistics): number {
        const resemblance = statistics.Overview.aggregated_metrics.overall_resemblance.values.synthetic
        const utility = statistics.Overview.aggregated_metrics.overall_utility.values.synthetic
        return (resemblance + utility) / 2;
    }

    /**
     * Replaces the current page with the printable report for the headless browser of the server side PDF generation.
     * Signals the result via the {@link ReportRenderService}, which Gotenberg waits for.
     */
    private async renderForHeadlessBrowser(): Promise<void> {
        const render = this.reportRenderService;

        try {
            // Charts must be rendered completely before converting them into images
            await render.step("charts", () => this.waitForCharts());
            const chartImages = this.collectChartImages();
            const value = await render.step("report style sheet", () => firstValueFrom(this.loadPrintStyle()));

            // Replace the Angular app with the printable report.
            // The report must be read beforehand, as opening the document clears it.
            const printableReport = this.getPrintableReport();
            document.open();
            this.writePrintDocument(document, printableReport, value.style, value.appConfig, chartImages, false);
            document.close();

            // Wait for the chart images so the page splitting uses the final heights
            await render.step("chart images", () => Promise.all(
                Array.from(document.images).map(image => image.decode().catch(() => {
                    render.recordProblem(`Failed to decode image ${image.src.substring(0, 50)}`);
                })),
            ));
            this.splitOversizedElements(document);

            render.markReady();
        } catch (error) {
            await render.fail("Failed to create the printable report.", error);
        }
    }

    /**
     * Waits until all charts are rendered.
     * Charts that do not report their completion in time are converted anyway,
     * as a missing completion event should not block the entire report.
     * @private
     */
    private async waitForCharts(): Promise<void> {
        const charts = this.charts.toArray();
        let finished = 0;

        const timeout = new Promise<'timeout'>(resolve =>
            setTimeout(() => resolve('timeout'), this.CHART_RENDER_TIMEOUT_MS));
        const allRendered = Promise.all(charts.map(chart => chart.whenRendered().then(() => finished++)));

        if (await Promise.race([allRendered, timeout]) === 'timeout') {
            this.reportRenderService.recordProblem(
                `Only ${finished} of ${charts.length} charts reported their completion within ` +
                `${this.CHART_RENDER_TIMEOUT_MS / 1000}s; converting the remaining ones as they are.`);
        }
    }

    /**
     * Loads the style sheet of the report and replaces the contained variables.
     * @private
     */
    private loadPrintStyle(): Observable<{ style: string, appConfig: AppConfig }> {
        return combineLatest({
            style: this.http.get("/app/assets/report.css", {responseType: 'text'}),
            appConfig: this.appConfigService.appConfig$,
            projectSettings: this.projectConfigService.projectSettings2$,
        }).pipe(
            take(1),
            map(value => ({
                style: this.preprocessStyle(value.style, value.appConfig, value.projectSettings),
                appConfig: value.appConfig,
            })),
        );
    }

    /**
     * Assigns IDs to all charts and converts them into images.
     * Must be called while the charts are still part of the DOM.
     * @private
     */
    private collectChartImages(): ChartImage[] {
        const images: ChartImage[] = [];

        for (let i = 0; i < this.chartDivs.length; i++) {
            const chart = this.charts.get(i);
            const chartDiv = this.chartDivs.get(i);

            if (chart == null || chartDiv == null || chart.dataUrl == null) {
                continue;
            }

            const id = "chart" + i;
            chartDiv.nativeElement.id = id;
            images.push({
                id: id,
                dataUrl: chart.dataUrl,
                width: chartDiv.nativeElement.getBoundingClientRect().width,
            });
        }

        return images;
    }

    /**
     * Returns the HTML of the rendered report, prepared for the printable document.
     * Must be called before writing the printable document, as writing into the current document removes the report.
     * <p>
     * The printable document has neither the `<base>` element nor the icons of the app,
     * so relative image URLs would resolve against the URL of the page (e.g. `/report-render/...`)
     * and the browser would request the non-existing `/favicon.ico`.
     * Therefore, image URLs are made absolute and the icon links are copied.
     * A `<base>` element is not used, as it would break the anchor links of the report.
     * @private
     */
    private getPrintableReport(): PrintableReport {
        const report = document.getElementById("report");
        if (report == null) {
            throw new Error("The report element is not rendered.");
        }

        // The clone belongs to the current document, so URLs are still resolved against its base
        const clone = report.cloneNode(true) as HTMLElement;
        clone.querySelectorAll("img").forEach(image => {
            image.setAttribute("src", image.src);
            image.removeAttribute("srcset");
        });

        const iconLinks = Array.from(document.querySelectorAll<HTMLLinkElement>("link[rel~='icon']"))
            .map(link => `<link rel="${link.rel}" href="${link.href}">`)
            .join("");

        return {html: clone.innerHTML, head: iconLinks};
    }

    /**
     * Writes the printable report into the given document.
     *
     * @param target The document to write into, e.g. the one of a new window.
     * @param report The prepared report, see {@link getPrintableReport}.
     * @param styleString The preprocessed style sheet.
     * @param appConfig The app config.
     * @param chartImages The charts converted into images.
     * @param splitElements If oversized elements should be split directly.
     *                      Should be false if the layout is not final yet, e.g. because images are still loading.
     * @private
     */
    private writePrintDocument(target: Document, report: PrintableReport, styleString: string, appConfig: AppConfig,
                               chartImages: ChartImage[], splitElements: boolean = true): void {
        target.write(`<html lang="en"><head><title>Privacy-Report by Cinnamon ${appConfig.version}</title>`);
        target.write(report.head);
        target.write(`<style>${styleString}</style>`);
        target.write('</head><body >');
        target.write(report.html);
        target.write('</body></html>');

        // Fix links for PDF
        target.querySelectorAll("a.report-anchor-link").forEach(a => {
            a.getAttributeNode("href")!.value = '#' + a.getAttributeNode("href")!.value.split("#")[1];
        });

        // Convert charts to images
        for (const chartImage of chartImages) {
            const newChart = target.getElementById(chartImage.id);
            if (newChart == null) {
                continue;
            }

            const image = target.createElement("img");
            image.src = chartImage.dataUrl;
            image.width = chartImage.width;

            newChart.style.display = 'none';

            // Center images again because of potential page margin changes
            const chartWrapper = target.createElement("div");
            chartWrapper.style.width = '100%';
            chartWrapper.style.display = 'flex'
            chartWrapper.style.justifyContent = 'center'
            chartWrapper.appendChild(image);

            newChart.parentElement!.insertBefore(chartWrapper, newChart);
        }

        if (splitElements) {
            this.splitOversizedElements(target);
        }
    }

    /**
     * Splits elements that do not fit on one page.
     * @param target The document containing the report.
     * @private
     */
    private splitOversizedElements(target: Document): void {
        target.querySelectorAll(".report-keep-together").forEach(e => {
            if (e.clientHeight > this.PAGE_HEIGHT) {
                // Allow page breaks in big elements to prevent bit gaps.
                // e.classList.remove("report-keep-together");

                // Split table into multiple tables
                this.breakTable(e as HTMLElement);
            }
        });
    }

    /**
     * Replaces variables in the CSS file.
     *
     * @param style The content of the style sheet.
     * @param appConfig The app config.
     * @param projectSettings The project settings.
     * @private
     */
    private preprocessStyle(style: string, appConfig: AppConfig, projectSettings: ProjectSettings): string {
        style = style.replaceAll("{{version}}", appConfig.version);
        style = style.replaceAll("{{now}}", this.reportDate);
        style = style.replaceAll("{{creator}}", projectSettings.reportCreator ?? "Unknown");
        style = style.replaceAll("{{project}}", projectSettings.projectName);
        return style;
    }

    /**
     * Splits the given table into multiple tables so that each new table fits on one page.
     * @param table The table to split.
     * @private
     */
    private breakTable(table : HTMLElement) {
        let tableStart = table.getBoundingClientRect().top;
        let newTable: HTMLElement | null = null;

        const oho = table.querySelectorAll(".report-table-row");

        for (let rowIndex = 0; rowIndex < oho.length; rowIndex++) {
            const row = oho[rowIndex];

            const rect = row.getBoundingClientRect();
            const pos = rect.top - tableStart;

            if (newTable != null) {
                // The row is in the new table, so remove it from the original table
                row.remove();
            } else if (pos > (this.PAGE_HEIGHT)) {
                row.id ="breakBefore";

                // Create a new table
                newTable = table.cloneNode(true) as HTMLElement;
                const description = newTable.querySelector(".report-table-description");
                if (description != null) {
                    description.classList.add("report-table-description-continued");
                    description.innerHTML = " Continued";
                }

                // Remove previous rows from the new table
                const newRows = newTable.querySelectorAll(".report-table-row");
                for (let i = 0; i < newRows.length; i++) {
                    const newRow = newRows[i];
                    if (newRow.id === "breakBefore") {
                        // Reset id for next split
                        newRow.id = "";
                        break;
                    }
                    newRow.remove();
                }

                // Insert table
                table.parentElement!.insertBefore(newTable, table.nextSibling);
                tableStart = newTable.getBoundingClientRect().top;

                // Remove row form original table
                row.remove();
            }
        }

        // Split the new table if it is still bigger than one page
        if (newTable != null && newTable.clientHeight > this.PAGE_HEIGHT) {
            this.breakTable(newTable);
        }
    }

    protected offsetText(value: number): number {
        return this.clamp(this.calculatePos(value) - 60, 10, 620);
    }

    protected calculatePos(percentage: number) {
        return (percentage * this.CHART_BAR) + this.CHART_MARGIN;
    }

    private clamp(value: number, min: number, max: number): number {
        return Math.min(Math.max(value, min), max);
    }

    protected getColors(value: string | null): Color[] {
        return this.statisticsService.getColorSchemeGradient(value);
    }

    private baseUrl(projectId: string): string {
        return `${environments.apiUrl}/api/project/${projectId}/report`;
    }

    private getReportData(): Observable<ReportData> {
        return this.projectService.projectIdRequiredOnce$.pipe(
            switchMap(projectId => this.fetchReportData(projectId)),
        );
    }

    private fetchReportData(projectId: string): Observable<ReportData> {
        return this.http.get<ReportData>(this.baseUrl(projectId));
    }

    /**
     * Creates data about the first 4 numerical attributes in the dataset.
     *
     * @param statistics Calculated statistics.
     * @private
     */
    private createNumericAttribute(statistics: Statistics): NumericAttributes {
        const firstNumericalAttributes = {
            first_attributes: [],
            prop_diff_mean: 0.0,

            number_all: 0,
            prop_diff_mean_all: 0.0,
        } as NumericAttributes;

        for (const attr of statistics.resemblance.attributes) {
            // Ignore non numerical attributes
            const type = attr.attribute_information?.scale;
            if (type !== DataScale.INTERVAL && type !== DataScale.RATIO) {
                continue;
            }

            // Ignore attributes with missing statistics
            const meanObj = attr.important_metrics['mean'];
            const stdObj = attr.important_metrics['standard_deviation'];

            if (!(meanObj instanceof StatisticsValues) || !(stdObj instanceof StatisticsValues)) {
                continue;
            }

            const mean = meanObj as StatisticsValues;
            const std = stdObj as StatisticsValues;

            // Add proportional difference for total calculation
            firstNumericalAttributes.number_all += 1;
            firstNumericalAttributes.prop_diff_mean_all += mean.difference.percentage;

            // Continue if 4 numerical attributes are found for the table
            if (firstNumericalAttributes.first_attributes.length == 4) {
                continue;
            }

            // Add the data of the attribute for the table
            firstNumericalAttributes.first_attributes.push({
                name: attr.attribute_information.name,
                original_mean: mean.values.real,
                original_std: std.values.real,
                protected_mean: mean.values.synthetic,
                protected_std: std.values.synthetic,
                abs_diff: mean.difference.absolute,
                prop_diff: mean.difference.percentage,
            });
        }

        // Calculate the mean proportional difference
        firstNumericalAttributes.prop_diff_mean_all /= firstNumericalAttributes.number_all;

        return firstNumericalAttributes;
    }
}

/**
 * The report prepared for writing it into the printable document.
 */
interface PrintableReport {
    /**
     * HTML of the report.
     */
    html: string;
    /**
     * Additional elements for the head of the printable document.
     */
    head: string;
}

/**
 * A chart of the report converted into an image.
 */
interface ChartImage {
    id: string;
    dataUrl: string;
    width: number;
}

/**
 * A job that did not finish, so its sections are left out of the report.
 */
interface MissingJob {
    /**
     * Display name of the job.
     */
    label: string;
    /**
     * Display name of the step in which the job is executed.
     */
    step: string;
    /**
     * Status of the job.
     */
    status: ProcessStatus;
}

interface ReportData {
    [key: string]: ModuleReportContent | null;
}

interface ModuleReportContent {
    configDescription: string;
    glossar: string | null;
}

/**
 * Data for one row in the table of numerical attributes.
 */
interface NumericAttribute {
    name: string;
    original_mean: number;
    original_std: number;
    protected_mean: number;
    protected_std: number;
    abs_diff: number;
    prop_diff: number;
}

/**
 * Data for the table of numerical attributes.
 */
interface NumericAttributes {
    first_attributes: NumericAttribute[],

    number_all: number,
    prop_diff_mean_all: number
}
