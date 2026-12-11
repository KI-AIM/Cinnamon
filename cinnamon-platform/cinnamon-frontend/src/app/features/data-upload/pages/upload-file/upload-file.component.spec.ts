import { ComponentFixture, TestBed } from '@angular/core/testing';

import {
    FhirBundleFileConfiguration,
    FhirJoinedResource,
    FhirTableLayout,
    FhirWideConfiguration,
    FileConfiguration,
    FileType
} from '@shared/model/file-configuration';
import { getEstimationMatching, UploadFileComponent } from './upload-file.component';

describe('UploadFileComponent', () => {
    let component: UploadFileComponent;
    let fixture: ComponentFixture<UploadFileComponent>;

    beforeEach(async () => {
        await TestBed.configureTestingModule({
            declarations: [ UploadFileComponent ]
        })
        .compileComponents();

        fixture = TestBed.createComponent(UploadFileComponent);
        component = fixture.componentInstance;
        fixture.detectChanges();
    });

    it('should create', () => {
        expect(component).toBeTruthy();
    });
});

describe('getEstimationMatching', () => {
    const wide = (...counts: number[]) => new FileConfiguration(FileType.FHIR_BUNDLE, null, null,
        new FhirBundleFileConfiguration(null, FhirTableLayout.WIDE, new FhirWideConfiguration(
            counts.map((count, i) => new FhirJoinedResource("Type" + i, count, null)))));

    it('should match by FHIR path if a resource type is joined more than once', () => {
        expect(getEstimationMatching(wide(1, 3), null)).toEqual("FHIR_PATH");
        expect(getEstimationMatching(wide(1, 1), null)).toEqual("NAME");
    });

    it('should use the selected strategy for the wide layout', () => {
        expect(getEstimationMatching(wide(3), "NAME")).toEqual("NAME");
        expect(getEstimationMatching(wide(1), "FHIR_PATH")).toEqual("FHIR_PATH");
    });

    it('should match by name for other files and layouts', () => {
        const single = new FileConfiguration(FileType.FHIR_BUNDLE, null, null,
            new FhirBundleFileConfiguration("Observation", FhirTableLayout.SINGLE, null));
        expect(getEstimationMatching(single, "FHIR_PATH")).toEqual("NAME");

        const csv = new FileConfiguration(FileType.CSV, null, null, null);
        expect(getEstimationMatching(csv, "FHIR_PATH")).toEqual("NAME");
    });
});
