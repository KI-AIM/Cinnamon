package de.kiaim.cinnamon.test.platform.helper.fhir;

import ca.uhn.fhir.context.BaseRuntimeChildDefinition;
import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.context.RuntimeChildResourceDefinition;
import de.kiaim.cinnamon.platform.helper.fhir.FhirPatientReferences;
import de.kiaim.cinnamon.test.util.ResourceHelper;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Condition;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for the {@link FhirPatientReferences} without a Spring context.
 */
public class FhirPatientReferencesTest {

	private static final FhirContext FHIR_CONTEXT = FhirContext.forR4();

	@Test
	public void supportedResourceTypes() {
		assertEquals(List.of("AllergyIntolerance", "Condition", "DiagnosticReport", "Encounter", "Immunization",
		                     "MedicationRequest", "Observation", "Procedure"),
		             List.copyOf(FhirPatientReferences.getSupportedResourceTypes()));
		assertTrue(FhirPatientReferences.isSupported("Observation"));
		assertFalse(FhirPatientReferences.isSupported("Patient"));
		assertFalse(FhirPatientReferences.isSupported("Practitioner"));
	}

	/**
	 * Guards the hard-coded table against the FHIR specification:
	 * each element must be a single reference that can point to a patient.
	 */
	@Test
	public void referenceElementsMatchSpecification() {
		for (final String resourceType : FhirPatientReferences.getSupportedResourceTypes()) {
			final String element = FhirPatientReferences.getReferenceElement(resourceType);
			final BaseRuntimeChildDefinition child =
					FHIR_CONTEXT.getResourceDefinition(resourceType).getChildByName(element);

			assertNotNull(child, resourceType + "." + element + " does not exist");
			assertEquals(1, child.getMax(), resourceType + "." + element + " must not repeat");
			final var referenceChild = assertInstanceOf(RuntimeChildResourceDefinition.class, child,
			                                            resourceType + "." + element + " is not a reference");
			assertTrue(referenceChild.getResourceTypes().contains(Patient.class),
			           resourceType + "." + element + " cannot reference a patient");
		}
	}

	@Test
	public void getReferenceElementOfUnsupportedType() {
		assertThrows(IllegalArgumentException.class, () -> FhirPatientReferences.getReferenceElement("Patient"));
	}

	@Test
	public void getReferenceFromBundle() throws IOException {
		final Map<String, Optional<String>> references = new HashMap<>();
		for (final Resource resource : parseWideBundle()) {
			references.put(resource.getIdPart(), FhirPatientReferences.getReference(resource));
		}

		assertEquals(Optional.of("Patient/p1"), references.get("o1"));
		assertEquals(Optional.of("https://example.org/fhir/Patient/p2"), references.get("o4"));
		assertEquals(Optional.of("urn:uuid:5d3f0c6e-2b0a-4c43-9a57-7f0e3e1b9a21"), references.get("c1"));
		assertEquals(Optional.of("Patient/p1"), references.get("a1"));
		assertEquals(Optional.of("Patient/p1"), references.get("e1"));
		assertEquals(Optional.of("Group/g1"), references.get("o-group"));
		assertEquals(Optional.empty(), references.get("p1"), "Patients are not supported");
	}

	@Test
	public void getReferenceWithoutLiteralReference() {
		assertEquals(Optional.empty(), FhirPatientReferences.getReference(new Observation()));

		final var observation = new Observation();
		observation.setSubject(new Reference().setIdentifier(new Identifier().setValue("MRN-001")));
		assertEquals(Optional.empty(), FhirPatientReferences.getReference(observation));
	}

	@Test
	public void setReference() {
		final var condition = new Condition();
		condition.setSubject(new Reference("Patient/old"));

		FhirPatientReferences.setReference(condition, "Patient/new");

		assertEquals("Patient/new", condition.getSubject().getReference());
		assertEquals(Optional.of("Patient/new"), FhirPatientReferences.getReference(condition));
	}

	@Test
	public void setReferenceOfUnsupportedType() {
		assertThrows(IllegalArgumentException.class,
		             () -> FhirPatientReferences.setReference(new Patient(), "Patient/p1"));
	}

	private static List<Resource> parseWideBundle() throws IOException {
		final Bundle bundle = FHIR_CONTEXT.newJsonParser()
		                                  .parseResource(Bundle.class, ResourceHelper.loadFhirBundleWideAsString());
		return bundle.getEntry().stream().map(Bundle.BundleEntryComponent::getResource).toList();
	}
}
