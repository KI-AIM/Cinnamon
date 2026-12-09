package de.kiaim.cinnamon.platform.helper.fhir;

import java.util.Map;

/**
 * Statistics about the resources of a bundle that can be joined to the patient in the wide layout,
 * see {@link FhirFlattener#analyzePatientResources}.
 * Only resources referencing a patient of the bundle are considered.
 * All maps contain the same resource types, sorted by resource type.
 *
 * @param maxResourcesPerPatient For each resource type, the maximum number of resources referencing a single patient.
 * @param resourceCounts         For each resource type, the total number of resources referencing a patient.
 * @param sortPaths              For each resource type, the date and date-time elements usable as sort path,
 *                               mapped to the number of resources containing them.
 *                               The paths are in the order they were first found in the bundle.
 * @author Daniel Preciado-Marquez
 */
public record FhirPatientResourceStatistics(Map<String, Integer> maxResourcesPerPatient,
                                            Map<String, Integer> resourceCounts,
                                            Map<String, Map<String, Integer>> sortPaths) {
}
