import { CsvFileConfiguration } from "./csv-file-configuration";
import { XlsxFileConfiguration } from "./xlsx-file-configuration";

export enum DataSourceType {
    LOCAL = "LOCAL",
    FHIR_SERVER = "FHIR_SERVER",
}

export class DataSourceConfiguration {
    constructor(
        public dataSourceType: DataSourceType,
        public server: DataSourceServerConfiguration | null,
    ) {}
}

export enum FileType {
	CSV = "CSV",
    FHIR_BUNDLE = "FHIR_BUNDLE",
    FHIR_NDJSON = "FHIR_NDJSON",
    XLSX = "XLSX",
}

export class FileConfiguration {
    constructor(
        public fileType: FileType | null,
        public csvFileConfiguration: CsvFileConfiguration | null,
        public xlsxFileConfiguration: XlsxFileConfiguration | null,
        public fhirBundleFileConfiguration: FhirBundleFileConfiguration | null,
    ) {}
}

/**
 * How the resources of a FHIR bundle are arranged into a table.
 */
export enum FhirTableLayout {
    /**
     * One row per resource of a single resource type.
     */
    SINGLE = "SINGLE",
    /**
     * One row per patient containing the resources joined to the patient.
     */
    WIDE = "WIDE",
}

/**
 * Maximum number of resources of one type that can be joined to a patient.
 */
export const FHIR_MAX_COUNT_LIMIT = 100;

/**
 * Resource type that is the anchor of each row in the wide layout.
 */
export const FHIR_ANCHOR_RESOURCE_TYPE = "Patient";

/**
 * File configuration for FHIR bundles.
 */
export class FhirBundleFileConfiguration {
    constructor(
        /**
         * The resource type to export from the bundle. Required for the {@link FhirTableLayout.SINGLE} layout.
         */
        public resourceType: string | null,
        /**
         * How the resources are arranged into a table.
         */
        public layout: FhirTableLayout = FhirTableLayout.SINGLE,
        /**
         * Configuration of the resources joined to the patient. Required for the {@link FhirTableLayout.WIDE} layout.
         */
        public wideConfiguration: FhirWideConfiguration | null = null,
    ) {
    }
}

/**
 * Configuration of the {@link FhirTableLayout.WIDE} layout.
 */
export class FhirWideConfiguration {
    constructor(
        /**
         * The resource types joined to the patient, in the order of their columns.
         */
        public joinedResources: FhirJoinedResource[],
    ) {
    }
}

/**
 * A resource type joined to the patient in the {@link FhirTableLayout.WIDE} layout.
 */
export class FhirJoinedResource {
    constructor(
        /**
         * The type of the resources to join.
         */
        public resourceType: string,
        /**
         * Maximum number of resources joined per patient. Further resources are skipped.
         */
        public maxCount: number,
        /**
         * Date element the resources are sorted by before applying the maximum count, most recent first.
         * If null, the order of the bundle is kept.
         */
        public sortPath: string | null,
    ) {
    }
}

/**
 * Result of the file configuration estimation.
 */
export class FileConfigurationEstimation {
    /**
     * The estimated file configuration.
     */
    estimation: FileConfiguration;
}

export class DataSourceServerConfiguration {
    constructor(
        public url: string,
    ) {
    }
}
