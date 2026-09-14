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

    /**
     * If the file contains a FHIR bundle, contains for each resource type that can be joined to the patient
     * the total number of resources referencing a patient of the bundle.
     * Otherwise, the value is null.
     */
    fhirResourceCounts: Record<string, number> | null;

    /**
     * If the file contains a FHIR bundle, contains for each resource type that can be joined to the patient
     * the date and date-time elements usable as sort path, mapped to the number of resources containing them.
     * The paths are in the order they were first found in the bundle.
     * Otherwise, the value is null.
     */
    fhirSortPaths: Record<string, Record<string, number>> | null;

    /**
     * Number of attributes in the file.
     */
    numberOfAttributes: number;
}
