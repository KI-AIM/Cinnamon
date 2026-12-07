package de.kiaim.cinnamon.platform.helper.fhir;

import org.hl7.fhir.r4.model.Base;
import org.hl7.fhir.r4.model.Property;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Hard-coded references from resources to the patient they belong to,
 * used to join resources to the patient in the wide layout.
 * Only resource types whose patient reference is a single, direct reference are supported.
 *
 * @author Daniel Preciado-Marquez
 */
public final class FhirPatientReferences {

	/**
	 * Name of the element containing the patient reference, by resource type in alphabetical order.
	 */
	private static final Map<String, String> REFERENCE_ELEMENTS;

	static {
		final Map<String, String> elements = new LinkedHashMap<>();
		elements.put("AllergyIntolerance", "patient");
		elements.put("Condition", "subject");
		elements.put("DiagnosticReport", "subject");
		elements.put("Encounter", "subject");
		elements.put("Immunization", "patient");
		elements.put("MedicationRequest", "subject");
		elements.put("Observation", "subject");
		elements.put("Procedure", "subject");
		REFERENCE_ELEMENTS = Collections.unmodifiableMap(elements);
	}

	private FhirPatientReferences() {
	}

	/**
	 * @return The resource types that can be joined to the patient, in alphabetical order.
	 */
	public static Set<String> getSupportedResourceTypes() {
		return REFERENCE_ELEMENTS.keySet();
	}

	/**
	 * @param resourceType The resource type.
	 * @return If resources of the given type can be joined to the patient.
	 */
	public static boolean isSupported(final String resourceType) {
		return REFERENCE_ELEMENTS.containsKey(resourceType);
	}

	/**
	 * Returns the name of the element containing the patient reference, e.g. {@code subject}.
	 *
	 * @param resourceType The resource type.
	 * @return The element name.
	 * @throws IllegalArgumentException If the resource type is not supported.
	 */
	public static String getReferenceElement(final String resourceType) {
		final String element = REFERENCE_ELEMENTS.get(resourceType);
		if (element == null) {
			throw new IllegalArgumentException(
					"Resource type '" + resourceType + "' cannot be joined to the patient.");
		}
		return element;
	}

	/**
	 * Returns the literal reference to the patient of the given resource, e.g. {@code Patient/123}.
	 * References that only contain an identifier or a display are not returned, as they cannot be resolved.
	 *
	 * @param resource The resource.
	 * @return The reference, or empty if the type is not supported or the resource has no literal reference.
	 */
	public static Optional<String> getReference(final Resource resource) {
		final String element = REFERENCE_ELEMENTS.get(resource.fhirType());
		if (element == null) {
			return Optional.empty();
		}

		final Property property = resource.getNamedProperty(element);
		if (property == null || !property.hasValues()) {
			return Optional.empty();
		}

		final Base value = property.getValues().get(0);
		if (value instanceof Reference reference && reference.hasReference()) {
			return Optional.of(reference.getReference());
		}
		return Optional.empty();
	}

	/**
	 * Sets the patient reference of the given resource, replacing an existing one.
	 *
	 * @param resource  The resource.
	 * @param reference The literal reference to the patient, e.g. {@code Patient/123}.
	 * @throws IllegalArgumentException If the type of the resource is not supported.
	 */
	public static void setReference(final Resource resource, final String reference) {
		resource.setProperty(getReferenceElement(resource.fhirType()), new Reference(reference));
	}
}
