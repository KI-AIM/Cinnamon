package de.kiaim.cinnamon.platform.helper.fhir;

import java.util.Map;

/**
 * Result of flattening a bundle in the wide layout.
 *
 * @param table     The table with one row per patient.
 * @param orphans   Number of resources per joined type that could not be resolved to a patient of the bundle.
 *                  Only types with orphans are contained.
 * @param truncated Number of resources per joined type that were skipped because a patient had more resources
 *                  than the configured maximum. Only types with skipped resources are contained.
 * @author Daniel Preciado-Marquez
 */
public record FhirWideTable(FhirTable table, Map<String, Integer> orphans, Map<String, Integer> truncated) {
}
