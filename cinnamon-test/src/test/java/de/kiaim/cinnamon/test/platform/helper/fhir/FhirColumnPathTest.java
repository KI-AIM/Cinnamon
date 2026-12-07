package de.kiaim.cinnamon.test.platform.helper.fhir;

import de.kiaim.cinnamon.platform.helper.fhir.FhirColumnPath;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class FhirColumnPathTest {

	@Test
	public void parseWithoutIndex() {
		final FhirColumnPath path = FhirColumnPath.parse("Patient.name[0].given[1]");

		assertEquals("Patient", path.resourceType());
		assertEquals(-1, path.index());
		assertFalse(path.hasIndex());
		assertEquals("name[0].given[1]", path.elementPath());
		assertEquals("Patient", path.prefix());
		assertEquals("Patient.name[0].given[1]", path.resourcePath());
	}

	@Test
	public void parseWithIndex() {
		final FhirColumnPath path = FhirColumnPath.parse("Observation[12].code.coding[0].code");

		assertEquals("Observation", path.resourceType());
		assertEquals(12, path.index());
		assertTrue(path.hasIndex());
		assertEquals("code.coding[0].code", path.elementPath());
		assertEquals("Observation[12]", path.prefix());
		assertEquals("Observation.code.coding[0].code", path.resourcePath());
	}

	@Test
	public void prefix() {
		assertEquals("Patient", FhirColumnPath.prefix("Patient", -1));
		assertEquals("Condition[3]", FhirColumnPath.prefix("Condition", 3));
	}

	@Test
	public void parseInvalid() {
		for (final String invalid : new String[]{"", "Patient", "Patient.", "patient.gender", "Patient[x].gender",
		                                         "Patient[1]gender", ".gender"}) {
			assertThrows(IllegalArgumentException.class, () -> FhirColumnPath.parse(invalid), invalid);
		}
	}
}
