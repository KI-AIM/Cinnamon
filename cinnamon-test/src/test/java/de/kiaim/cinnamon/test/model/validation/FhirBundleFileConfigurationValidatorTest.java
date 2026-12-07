package de.kiaim.cinnamon.test.model.validation;

import de.kiaim.cinnamon.model.configuration.data.file.FhirBundleFileConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FhirJoinedResource;
import de.kiaim.cinnamon.model.configuration.data.file.FhirTableLayout;
import de.kiaim.cinnamon.model.configuration.data.file.FhirWideConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FileConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FileType;
import de.kiaim.cinnamon.model.serialization.mapper.CinnamonJsonMapper;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class FhirBundleFileConfigurationValidatorTest {

	private static ValidatorFactory validatorFactory;
	private static Validator validator;

	@BeforeAll
	static void beforeAll() {
		validatorFactory = Validation.buildDefaultValidatorFactory();
		validator = validatorFactory.getValidator();
	}

	@AfterAll
	static void afterAll() {
		validatorFactory.close();
	}

	@Test
	void validSingle() {
		assertTrue(validator.validate(new FhirBundleFileConfiguration("Patient")).isEmpty());
	}

	@Test
	void singleWithoutResourceType() {
		var violation = assertSingleViolation(validator.validate(new FhirBundleFileConfiguration()));
		assertEquals("Resource type must be present", violation.getMessage());
		assertEquals("resourceType", violation.getPropertyPath().toString());
	}

	@Test
	void singleWithBlankResourceType() {
		var violation = assertSingleViolation(validator.validate(new FhirBundleFileConfiguration(" ")));
		assertEquals("resourceType", violation.getPropertyPath().toString());
	}

	@Test
	void missingLayout() {
		var config = new FhirBundleFileConfiguration("Patient");
		config.setLayout(null);

		var violation = assertSingleViolation(validator.validate(config));
		assertEquals("Layout must be present", violation.getMessage());
		assertEquals("layout", violation.getPropertyPath().toString());
	}

	@Test
	void validWide() {
		var config = wide(new FhirJoinedResource("Observation", 10, "effectiveDateTime"),
		                  new FhirJoinedResource("Condition", 5));
		assertTrue(validator.validate(config).isEmpty());
	}

	@Test
	void wideWithoutWideConfiguration() {
		var config = new FhirBundleFileConfiguration();
		config.setLayout(FhirTableLayout.WIDE);

		var violation = assertSingleViolation(validator.validate(config));
		assertEquals("Wide configuration must be present for the WIDE layout", violation.getMessage());
		assertEquals("wideConfiguration", violation.getPropertyPath().toString());
	}

	@Test
	void wideIgnoresResourceType() {
		var config = wide(new FhirJoinedResource("Observation", 10));
		config.setResourceType(null);
		assertTrue(validator.validate(config).isEmpty());
	}

	@Test
	void wideWithoutJoinedResources() {
		var violation = assertSingleViolation(validator.validate(wide()));
		assertEquals("At least one resource type must be joined", violation.getMessage());
		assertEquals("wideConfiguration.joinedResources", violation.getPropertyPath().toString());
	}

	@Test
	void wideWithDuplicateResourceType() {
		var config = wide(new FhirJoinedResource("Observation", 10),
		                  new FhirJoinedResource("Condition", 5),
		                  new FhirJoinedResource("Observation", 3));

		var violation = assertSingleViolation(validator.validate(config));
		assertEquals("Resource type 'Observation' must only be joined once", violation.getMessage());
		assertEquals("wideConfiguration.joinedResources[2].resourceType", violation.getPropertyPath().toString());
	}

	@Test
	void wideJoiningPatient() {
		var config = wide(new FhirJoinedResource("Patient", 1));

		var violation = assertSingleViolation(validator.validate(config));
		assertEquals("Patient is the anchor of each row and cannot be joined", violation.getMessage());
		assertEquals("wideConfiguration.joinedResources[0].resourceType", violation.getPropertyPath().toString());
	}

	@Test
	void wideWithInvalidJoinedResource() {
		var config = wide(new FhirJoinedResource("", 0));

		var violations = validator.validate(config);
		assertEquals(2, violations.size());
		var paths = violations.stream().map(v -> v.getPropertyPath().toString()).toList();
		assertTrue(paths.contains("wideConfiguration.joinedResources[0].resourceType"));
		assertTrue(paths.contains("wideConfiguration.joinedResources[0].maxCount"));
	}

	@Test
	void wideWithMaxCountAboveLimit() {
		var config = wide(new FhirJoinedResource("Observation", FhirJoinedResource.MAX_COUNT_LIMIT + 1));

		var violation = assertSingleViolation(validator.validate(config));
		assertEquals("wideConfiguration.joinedResources[0].maxCount", violation.getPropertyPath().toString());
	}

	@Test
	void wideWithNullJoinedResource() {
		var joinedResources = new ArrayList<FhirJoinedResource>();
		joinedResources.add(null);
		var config = new FhirBundleFileConfiguration(new FhirWideConfiguration(joinedResources));

		var violation = assertSingleViolation(validator.validate(config));
		assertEquals("wideConfiguration.joinedResources[0].<list element>", violation.getPropertyPath().toString());
	}

	@Test
	void fileConfigurationValidatesWideConfiguration() {
		var fileConfiguration = new FileConfiguration();
		fileConfiguration.setFileType(FileType.FHIR_BUNDLE);
		fileConfiguration.setFhirBundleFileConfiguration(wide(new FhirJoinedResource("Patient", 1)));

		var violation = assertSingleViolation(validator.validate(fileConfiguration));
		assertEquals("Patient is the anchor of each row and cannot be joined", violation.getMessage());
	}

	@Test
	void deserializeWithoutLayoutDefaultsToSingle() {
		var config = CinnamonJsonMapper.jsonMapper()
		                               .readValue("{\"resourceType\":\"Observation\"}",
		                                          FhirBundleFileConfiguration.class);

		assertEquals(FhirTableLayout.SINGLE, config.getLayout());
		assertEquals("Observation", config.getResourceType());
		assertNull(config.getWideConfiguration());
		assertTrue(validator.validate(config).isEmpty());
	}

	@Test
	void serializationRoundTripWide() {
		var jsonMapper = CinnamonJsonMapper.jsonMapper();
		var config = wide(new FhirJoinedResource("Observation", 10, "effectiveDateTime"));

		var result = jsonMapper.readValue(jsonMapper.writeValueAsString(config), FhirBundleFileConfiguration.class);

		assertEquals(FhirTableLayout.WIDE, result.getLayout());
		assertNotNull(result.getWideConfiguration());
		var joined = result.getWideConfiguration().getJoinedResources();
		assertEquals(1, joined.size());
		assertEquals("Observation", joined.get(0).getResourceType());
		assertEquals(10, joined.get(0).getMaxCount());
		assertEquals("effectiveDateTime", joined.get(0).getSortPath());
	}

	private static FhirBundleFileConfiguration wide(final FhirJoinedResource... joinedResources) {
		return new FhirBundleFileConfiguration(new FhirWideConfiguration(new ArrayList<>(List.of(joinedResources))));
	}

	private static <T> ConstraintViolation<T> assertSingleViolation(final Set<ConstraintViolation<T>> violations) {
		assertEquals(1, violations.size(), () -> "Expected exactly one violation but got: " + violations);
		return violations.iterator().next();
	}
}
