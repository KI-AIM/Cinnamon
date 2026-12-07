import { DataSourceType, FileType } from "./file-configuration";

export class FileInformation {
    name: string | null;
    type: FileType | null;

    dataSourceType: DataSourceType | null;

    /**
     * If the file contains a FHIR bundle, contains all resource types in the bundle.
     * Otherwise, the value is null.
     */
    fhirResourceTypes: string[] | null;

    /**
     * If the file contains a FHIR bundle, contains for each resource type that can be joined to the patient
     * the maximum number of resources referencing a single patient.
     * Otherwise, the value is null.
     */
    fhirMaxResourcesPerPatient: Record<string, number> | null;
}
