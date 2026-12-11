import { Type } from "class-transformer";
import { ColumnConfiguration } from "./column-configuration";

/**
 * Attribute in the data.
 */
export class DataAttribute {
    index: number;
    /**
     * Name of the attribute in the data. Empty if the data has no header.
     */
    name: string;
    /**
     * Estimated configuration of the attribute, null if no estimation is available.
     */
    @Type(() => ColumnConfiguration)
    estimatedConfiguration: ColumnConfiguration | null;
    /**
     * Confidence of the {@link estimatedConfiguration} between 0 and 1, null if no estimation is available.
     */
    confidence: number | null;
}

/**
 * Strategy for matching the attribute configurations against the attributes in the data.
 * FHIR_PATH is only available for FHIR files, each configuration matches all attributes with its FHIR path.
 */
export type AttributeMatchingStrategy = "NAME" | "INDEX" | "FHIR_PATH";

export class ImportConfiguration {
    attributeMatching: AttributeMatchingStrategy = "NAME";
    handleConfigOnly: "ERROR" | "IGNORE" = "ERROR";
    handleDataOnly: "ERROR" | "ESTIMATE_CONFIG" | "REMOVE_ATTRIBUTE" = "ERROR";
    /**
     * Configurations of the attributes.
     */
    @Type(() => ColumnConfiguration)
    attributes: ColumnConfiguration[] = [];
}

/**
 * Overview of the matching between the attribute configurations and the attributes in the data.
 */
export class AttributeImportOverview {
    /**
     * The import configuration as stored, the attributes are not matched to the data.
     */
    @Type(() => ImportConfiguration)
    importConfiguration: ImportConfiguration;
    /**
     * Configurations of the attributes matched to the data, the index refers to the attribute in the data.
     * Contains configured attributes that are ignored.
     */
    @Type(() => ColumnConfiguration)
    matchedAttributes: ColumnConfiguration[] = [];
    /**
     * Configurations that do not match any attribute in the data.
     * Must be assigned or discarded if they are required, see {@link ColumnConfiguration#presence}.
     */
    @Type(() => ColumnConfiguration)
    unmatchedAttributes: ColumnConfiguration[] = [];
    /**
     * Indices of the attributes in the data that are not imported.
     */
    ignoredAttributes: number[] = [];
    /**
     * All attributes in the data ordered by their index.
     */
    @Type(() => DataAttribute)
    dataAttributes: DataAttribute[] = [];
}
