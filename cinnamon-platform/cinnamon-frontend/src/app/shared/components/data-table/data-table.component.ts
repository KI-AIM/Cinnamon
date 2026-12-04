import { HttpClient } from "@angular/common/http";
import { AfterViewInit, Component, Input, OnInit, ViewChild, ChangeDetectionStrategy } from "@angular/core";
import { MatPaginator } from "@angular/material/paginator";
import { MatTableDataSource } from "@angular/material/table";
import { HoldOutSelector } from "@core/enums/hold-out-selector";
import { DataSetInfoService } from "@features/data-upload/services/data-set-info.service";
import { DataConfiguration } from "@shared/model/data-configuration";
import { DataRowTransformationError } from "@shared/model/data-row-transformation-error";
import { DataSet } from "@shared/model/data-set";
import { DataSetInfo } from "@shared/model/data-set-info";
import { DataConfigurationService } from "@shared/services/data-configuration.service";
import { ProjectService } from "@shared/services/project.service";
import { catchError, map, Observable, of, startWith, switchMap } from "rxjs";
import { environments } from "src/environments/environment";

@Component({
    selector: "app-data-table",
    templateUrl: "./data-table.component.html",
    styleUrls: ["./data-table.component.less"],
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false
})
export class DataTableComponent implements OnInit, AfterViewInit {
    @Input() public sourceDataset: string | null = null;
    @Input() public sourceProcess: string | null = null;
    @Input() public columnIndex: number | null = null;
    @Input() public hideHoldOutSplit: boolean = false;
    @Input() public staticColumns: string[] | null = null;
    @Input() public staticRows: Array<Record<string, unknown>> | null = null;
    @Input() public wrapTextCells = false;

    protected readonly HoldOutSelector = HoldOutSelector;

    dataSource = new MatTableDataSource<TableElement>();
    @ViewChild(MatPaginator) paginator: MatPaginator;
    displayedColumns: string[] = ['position'];
    protected errorFilter = "ALL";
    protected holdOutFilter: HoldOutSelector = HoldOutSelector.NOT_HOLD_OUT;

    protected isLoading: boolean = false;
    protected total: number;

    protected dataSetInfo$: Observable<DataSetInfo>;

    constructor(
        private readonly dataConfigurationService: DataConfigurationService,
        private readonly dataSetInfoService: DataSetInfoService,
        private readonly http: HttpClient,
        private readonly projectService: ProjectService,
    ) {
    }

    ngOnInit() {
        if (this.staticRows === null) {
            this.dataSetInfo$ = this.dataSetInfoService.getDataSetInfo(this.getSource());
        }
    }

    ngAfterViewInit() {
        if (this.staticRows !== null) {
            this.displayedColumns = ['position', ...(this.staticColumns ?? []).filter(column => column !== 'row_index')];
            this.total = this.staticRows.length;
            this.dataSource = new MatTableDataSource<TableElement>(this.staticRows.map((row, index) => ({
                ...row,
                position: Number(row['row_index'] ?? index),
                errorsInRow: [],
            })));
            this.dataSource.paginator = this.paginator;
            return;
        }

        this.dataSource.paginator = this.paginator;

        this.dataConfigurationService.downloadDataConfigurationAsJson().subscribe(
            {
                next: (dataConfiguration: DataConfiguration) => {
                    let columnName = '';
                    if (this.columnIndex !== null) {
                        const columnConfiguration = dataConfiguration.configurations[this.columnIndex];
                        dataConfiguration = new DataConfiguration();
                        dataConfiguration.addColumnConfiguration(columnConfiguration);
                        columnName = columnConfiguration.name;
                    }

                    this.displayedColumns = this.displayedColumns.concat(this.getColumnNames(dataConfiguration));

                    this.paginator.page.pipe(
                        startWith({}),
                        switchMap(() => this.projectService.projectIdRequiredOnce$),
                        switchMap(projectId => {
                            this.isLoading = true;
                            return this.fetchDataSetPage(projectId, columnName).pipe(
                                catchError(() => of(null)),
                            );
                        }),
                        map(value => {
                            if (value == null) {
                                return null;
                            }
                            this.isLoading = false;
                            this.total = value.total;
                            return value;
                        }),
                    ).subscribe({
                        next: value => {
                            const dataSet = new DataSet()
                            dataSet.data = value!.data;
                            dataSet.dataConfiguration = dataConfiguration;
                            this.dataSource = new MatTableDataSource<TableElement>(this.addColumnErrorsToTableData(this.transformDataSet(dataSet, value!.rowNumbers), value!.transformationErrors));
                        }
                    });
                }
            }
        );
    }

    /**
     * Function that transforms a dataSet object
     * into a format that is usable by the angular
     * material data tables
     * @param dataSet to be transformed
     * @param rowNumbers Mapping of row numbers
     * @returns Array<TableElement>
     */
    transformDataSet(dataSet: DataSet, rowNumbers: number[]): TableElement[] {
        const transformedData: TableElement[] = [];

        dataSet.data.forEach((dataRow, index) => {
            const transformedRow: TableElement = {position: rowNumbers[index], errorsInRow: []};
            dataRow.forEach((dataItem, index) => {
                const columnName =
                    dataSet.dataConfiguration.configurations[index].name;
                transformedRow[columnName as string] = dataItem?.toString();
            });
            transformedData.push(transformedRow);
        });

        return transformedData;
    }

    /**
     * Adds a new entry to the transformed TableElement Array
     * that contains the indices of the faulty columns of each row
     * so they can be highlighted in the frontend
     * @param data transformed Array<TableElement>
     * @param transformationErrors Array<DataRowTransformationError>
     * @returns adjusted Array<TableElement>
     */
    addColumnErrorsToTableData(data: TableElement[], transformationErrors: DataRowTransformationError[]): TableElement[] {
        data.forEach((dataRow, index) => {
            dataRow.errorsInRow = this.getErrorColumnIndicesForRowIndex(index, transformationErrors);
        })
        return data;
    }

    /**
     * Processes the DataRowTransformationErrors and returns
     * a list of indices if a column in a row has any errors.
     * Returns an empty Array if no error is present
     * @param index of the row
     * @param transformationErrors Array of transformation Errors
     * @returns Array with Indices
     */
    getErrorColumnIndicesForRowIndex(index: number, transformationErrors: DataRowTransformationError[]): Array<number> {
        const resultIndices: Array<number> = [];

        transformationErrors.forEach(transformationError => {
            if (transformationError.index === index) {
                transformationError.dataTransformationErrors.forEach(errors => {
                    resultIndices.push(errors.index)
                });
            }
        });

        return resultIndices;
    }

    /**
     * Returns the column names of a DataConfiguration in a String Array
     * @param dataConfiguration to be processed
     * @returns Array<string>
     */
    getColumnNames(dataConfiguration: DataConfiguration): string[] {
        const result: string[] = [];

        dataConfiguration.configurations.forEach((column) => {
            result.push(column.name as string);
        });

        return result;
    }

    /**
     * Returns true if the input error array has any entries.
     * Returns false if the array is empty
     * @param errorArray the Array stored in TableElement.errorsInRow
     * @returns boolean
     */
    rowHasErrors(errorArray: Array<any>): boolean {
        return errorArray.length > 0;
    }

    /**
     * Applies a filter to the table based on the select menu in the frontend.
     * Goes to the first page of the table.
     * Shows different data depending on the number of errors in a row.
     * It triggers the table to fetch the data from the backend.
     *
     * @param $event the selectionChange event
     */
    applyErrorFilter($event: any) {
        this.errorFilter = $event.value;
        this.paginator.firstPage()
        this.paginator.page.emit();
    }

    /**
     * Applies the hold-out split filter of the event.
     * Goes to the first page of the table.
     * It triggers the table to fetch the data from the backend.
     *
     * @param $event Event
     */
    applyHoldOutFilter($event: any) {
        this.holdOutFilter = $event.value;
        this.paginator.firstPage()
        this.paginator.page.emit();
    }

    private getSource(): string {
        if (this.sourceProcess) {
            return this.sourceProcess;
        }
        if (this.sourceDataset) {
            return this.sourceDataset;
        }

        return 'VALIDATION';
    }

    private baseUrl(projectId: string): string {
        return `${environments.apiUrl}/api/project/${projectId}/data/transformationResult/page`;
    }

    private fetchDataSetPage(projectId: string, columnName: string): Observable<DataSetPage> {
        return this.http.get<DataSetPage>(this.baseUrl(projectId), {
            params: {
                selector: this.getSource().toLowerCase() === "validation" ? "ORIGINAL" : "JOB",
                jobName: this.getSource(),
                defaultNullEncoding: "$value",
                columns: columnName,
                holdOutSelector: this.holdOutFilter,
                page: this.paginator.pageIndex + 1,
                perPage: this.paginator.pageSize,
                rowSelector: this.errorFilter,
            }
        });
    }
}

/**
 * Interface that dynamically stores the Value of a
 * row of a DataSet and assigns them to the column name.
 * This format is needed by the Material Table
 */
interface TableElement {
	position: number;
	[key: string]: any;
	errorsInRow: Array<any>;
}

interface DataSetPage {
    data: Array<Array<any>>;
    transformationErrors: DataRowTransformationError[];
    rowNumbers: number[];

    page: number;
    perPage: number;
    total: number;
    totalPages: number;
}
