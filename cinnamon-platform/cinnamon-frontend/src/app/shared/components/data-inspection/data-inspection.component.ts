import { Component, Input, OnDestroy, OnInit, ChangeDetectionStrategy } from '@angular/core';
import { ProcessStatus } from "@core/enums/process-status";
import {
    catchError,
    distinctUntilKeyChanged,
    filter,
    Observable,
    of, ReplaySubject, Subject,
    switchMap,
    take,
    takeUntil,
    tap,
    timer
} from "rxjs";
import { SortDirection } from "src/app/shared/model/metric-table-data";
import { StatisticsSortType } from "src/app/shared/pipes/statistics-sorter.pipe";
import { AttributeStatistics, StatisticsResponse } from "../../model/statistics";
import { DataType } from "../../model/data-type";
import { ErrorHandlingService } from "../../services/error-handling.service";
import { StatisticsService } from "../../services/statistics.service";

@Component({
    selector: 'app-data-inspection',
    templateUrl: './data-inspection.component.html',
    styleUrls: ['./data-inspection.component.less'],
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false
})
export class DataInspectionComponent implements OnInit, OnDestroy {
    @Input() public sourceDataset: string | null = null;
    @Input() public sourceProcess: string | null = null;
    @Input() public lazy: boolean = false;
    @Input() public mainData: 'real' | 'synthetic' = 'real';
    @Input() public processingSteps: string[] = [];
    @Input() public hideTextAttributes = false;

    protected readonly ProcessStatus = ProcessStatus;

    protected filterText: string;
    protected statisticsSortDirection: SortDirection = 'asc';
    protected statisticsSortType: StatisticsSortType = 'index';

    protected startedCalculation: boolean = false;
    protected statistics$: Observable<StatisticsResponse | null>;

    protected resemblanceAttributes(attributes: AttributeStatistics[]): AttributeStatistics[] {
        return this.hideTextAttributes
            ? attributes.filter(attribute => attribute.attribute_information.type !== DataType.TEXT)
            : attributes;
    }

    private statisticsSubject = new Subject<StatisticsResponse>();

    private cancelSubject = new Subject<void>();
    private reloadSubject = new ReplaySubject<void>();

    constructor(
        private readonly  errorHandlingService: ErrorHandlingService,
        private readonly statisticsService: StatisticsService,
    ) {
    }

    ngOnInit(): void {
        // Create the statistics observer
        if (this.sourceDataset !==  null)
        {
            this.reloadSubject.pipe(
                switchMap(() => {
                    return timer(0, 2000).pipe(
                        takeUntil(this.cancelSubject),
                        switchMap(() => this.statisticsService.getStatistics(this.sourceDataset!)),
                        distinctUntilKeyChanged('status'),
                        tap(value => this.statisticsSubject.next(value)),
                        filter(data => data.status !== ProcessStatus.RUNNING && data.status !== ProcessStatus.SCHEDULED),
                        take(1),
                        catchError((e) => {
                            console.error(e);
                            this.errorHandlingService.addError("Failed to calculate statistics!");
                            this.statisticsSubject.next(new StatisticsResponse(ProcessStatus.ERROR));
                            return of(new StatisticsResponse(ProcessStatus.ERROR));
                        }),
                    );
                }),
            ).subscribe({
                next: () => {
                    this.startedCalculation = false;
                }
            });
            this.statistics$ = this.statisticsSubject.asObservable();

            // Start pipeline
            if (!this.lazy) {
                this.reload();
            }
        } else {
            this.statistics$ = timer(0, 2000).pipe(
                switchMap(() => this.statisticsService.fetchResult()),
                filter(data => data.status === ProcessStatus.FINISHED),
                take(1),
                catchError(() => {
                    this.errorHandlingService.addError("Failed to calculate statistics!");
                    return of(null);
                }),
            );
        }
    }

    ngOnDestroy(): void {
        this.cancel();
    }

    /**
     * Cancels the statistics calculation.
     * @protected
     */
    protected cancel() {
        if (this.sourceDataset !== null && this.startedCalculation) {
            this.statisticsService.cancelStatistics(this.sourceDataset).subscribe({
                next: () => {
                    this.cancelSubject.next();
                    this.startedCalculation = false;
                    this.statisticsSubject.next(new StatisticsResponse(ProcessStatus.CANCELED));
                },
                error: () => {
                    this.startedCalculation = false;
                    this.errorHandlingService.addError("Failed to cancel statistics calculation!");
                }
            });
        }
    }

    /**
     * Reloads the statistics.
     * @protected
     */
    protected reload() {
        this.startedCalculation = true;
        this.reloadSubject.next();
        this.statisticsSubject.next(new StatisticsResponse(ProcessStatus.RUNNING));
    }
}
