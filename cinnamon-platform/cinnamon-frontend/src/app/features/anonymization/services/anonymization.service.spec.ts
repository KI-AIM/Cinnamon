import { HttpClient } from '@angular/common/http';
import { FormBuilder } from '@angular/forms';
import { ProjectService } from "@shared/services/project.service";
import { AnonymizationAttributeConfigurationService } from './anonymization-attribute-configuration.service';
import { AnonymizationService } from './anonymization.service';
import { ConfigurationService } from 'src/app/shared/services/configuration.service';
import { TextAnonymizationConfigurationService } from './text-anonymization-configuration.service';
import { of } from 'rxjs';

describe('AnonymizationService', () => {
    let service: AnonymizationService;

    beforeEach(() => {
        const projectService = new ProjectService({} as HttpClient)
        const httpClient = {
            get: () => of({profiles: []}),
        } as unknown as HttpClient;

        service = new AnonymizationService(
            new AnonymizationAttributeConfigurationService(new FormBuilder()),
            new TextAnonymizationConfigurationService(new FormBuilder(), httpClient),
            httpClient,
            new ConfigurationService(httpClient, projectService),
            projectService
        );
    });

    it('should be created', () => {
        expect(service).toBeTruthy();
    });
});
