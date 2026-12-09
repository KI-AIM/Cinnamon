package de.kiaim.cinnamon.platform.model.dto;

import de.kiaim.cinnamon.model.configuration.data.file.FileType;
import de.kiaim.cinnamon.model.enumeration.DataSourceType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.Set;

@Schema(description = "General information about a file.")
@NoArgsConstructor @AllArgsConstructor
@Getter @Setter
public class FileInformation {

	@Schema(description = "Name of the file.", example = "data.csv")
	@Nullable
	private String name;

	@Schema(description = "File type of the file.", example = "CSV")
	@Nullable
	private FileType type;

	/**
	 * Type of the source where the file was obtained.
	 * Null if no data source was configured for the file.
	 */
	@Schema(description = "Type of the source where the file was obtained. Null if no data source was configured for the file.")
	@Nullable
	private DataSourceType dataSourceType;

	/**
	 * List the resource types contained in the FHIR bundle,
	 * if the estimated file configuration has type {@link FileType#FHIR_BUNDLE}
	 * Otherwise the value is null.
	 */
	@Schema(description = "Resource types of the FHIR bundle. Null if the file was not a FHIR bundle.",
	        example = "[Patient, Observation]")
	@Nullable
	private Set<String> fhirResourceTypes;

	/**
	 * For each resource type of the FHIR bundle that can be joined to the patient in the wide layout,
	 * the maximum number of resources referencing a single patient.
	 * Null if the file is not a FHIR bundle.
	 */
	@Schema(description = "For each resource type of the FHIR bundle that can be joined to the patient, " +
	                      "the maximum number of resources referencing a single patient. " +
	                      "Null if the file is not a FHIR bundle.",
	        example = "{\"Condition\": 1, \"Observation\": 3}")
	@Nullable
	private Map<String, Integer> fhirMaxResourcesPerPatient;

	/**
	 * For each resource type of the FHIR bundle that can be joined to the patient in the wide layout,
	 * the total number of resources referencing a patient of the bundle.
	 * Null if the file is not a FHIR bundle.
	 */
	@Schema(description = "For each resource type of the FHIR bundle that can be joined to the patient, " +
	                      "the total number of resources referencing a patient of the bundle. " +
	                      "Null if the file is not a FHIR bundle.",
	        example = "{\"Condition\": 1, \"Observation\": 4}")
	@Nullable
	private Map<String, Integer> fhirResourceCounts;

	/**
	 * For each resource type of the FHIR bundle that can be joined to the patient in the wide layout,
	 * the date and date-time elements usable as sort path, mapped to the number of resources containing them.
	 * The paths are in the order they were first found in the bundle.
	 * Null if the file is not a FHIR bundle.
	 */
	@Schema(description = "For each resource type of the FHIR bundle that can be joined to the patient, " +
	                      "the date and date-time elements usable as sort path, " +
	                      "mapped to the number of resources containing them. " +
	                      "Null if the file is not a FHIR bundle.",
	        example = "{\"Observation\": {\"effectiveDateTime\": 3, \"issued\": 1}}")
	@Nullable
	private Map<String, Map<String, Integer>> fhirSortPaths;

	@Schema(description = "Number of attributes in the file.", example = "CSV")
	private int numberOfAttributes;
}
