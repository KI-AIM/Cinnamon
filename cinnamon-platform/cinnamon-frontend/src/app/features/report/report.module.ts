import { NgModule } from '@angular/core';
import { AsyncPipe, CommonModule, DecimalPipe, KeyValuePipe, LowerCasePipe, NgOptimizedImage } from '@angular/common';
import { MatButton } from "@angular/material/button";
import { MatTableModule } from "@angular/material/table";
import { ReportRenderComponent } from "@features/report/pages/report-render/report-render.component";
import { ReportComponent } from "@features/report/pages/report/report.component";
import { SharedModule } from "@shared/shared.module";


@NgModule({
    declarations: [
        ReportComponent,
        ReportRenderComponent,
    ],
    imports: [
        AsyncPipe,
        CommonModule,
        DecimalPipe,
        KeyValuePipe,
        LowerCasePipe,
        MatButton,
        MatTableModule,
        NgOptimizedImage,
        SharedModule,
    ]
})
export class ReportModule {
}
