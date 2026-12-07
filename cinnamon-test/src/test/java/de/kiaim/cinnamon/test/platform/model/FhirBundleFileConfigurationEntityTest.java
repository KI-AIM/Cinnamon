package de.kiaim.cinnamon.test.platform.model;

import de.kiaim.cinnamon.model.configuration.data.file.FhirBundleFileConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FhirJoinedResource;
import de.kiaim.cinnamon.model.configuration.data.file.FhirTableLayout;
import de.kiaim.cinnamon.model.configuration.data.file.FhirWideConfiguration;
import de.kiaim.cinnamon.platform.model.entity.FhirBundleFileConfigurationEntity;
import de.kiaim.cinnamon.platform.model.mapper.FhirBundleFileConfigurationMapper;
import de.kiaim.cinnamon.test.platform.DatabaseTest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FhirBundleFileConfigurationEntityTest extends DatabaseTest {

	@PersistenceContext private EntityManager entityManager;
	@Autowired private FhirBundleFileConfigurationMapper mapper;

	@Test
	void persistWide() {
		var entity = new FhirBundleFileConfigurationEntity(wideDto());

		var loaded = persistAndReload(entity);

		assertEquals(FhirTableLayout.WIDE, loaded.getLayout());
		assertNull(loaded.getResourceType());
		assertWideConfiguration(loaded.getWideConfiguration());
		assertTrue(loaded.isConfigured());
	}

	@Test
	void persistSingle() {
		var entity = new FhirBundleFileConfigurationEntity(new FhirBundleFileConfiguration("Observation"));

		var loaded = persistAndReload(entity);

		assertEquals(FhirTableLayout.SINGLE, loaded.getLayout());
		assertEquals("Observation", loaded.getResourceType());
		assertNull(loaded.getWideConfiguration());
		assertTrue(loaded.isConfigured());
	}

	@Test
	void isConfigured() {
		assertFalse(new FhirBundleFileConfigurationEntity(new FhirBundleFileConfiguration()).isConfigured());

		var wideWithoutConfiguration = new FhirBundleFileConfigurationEntity();
		wideWithoutConfiguration.setLayout(FhirTableLayout.WIDE);
		assertFalse(wideWithoutConfiguration.isConfigured());

		var wideWithoutJoinedResources = new FhirBundleFileConfigurationEntity(
				new FhirBundleFileConfiguration(new FhirWideConfiguration()));
		assertFalse(wideWithoutJoinedResources.isConfigured());
	}

	@Test
	void mapperRoundTripWide() {
		var entity = mapper.toEntity(wideDto());

		assertEquals(FhirTableLayout.WIDE, entity.getLayout());
		assertWideConfiguration(entity.getWideConfiguration());
		assertNull(entity.getDerivedDataConfiguration());

		var dto = mapper.toDto(entity);

		assertEquals(FhirTableLayout.WIDE, dto.getLayout());
		assertNull(dto.getResourceType());
		assertWideConfiguration(dto.getWideConfiguration());
	}

	@Test
	void mapperRoundTripSingle() {
		var dto = mapper.toDto(mapper.toEntity(new FhirBundleFileConfiguration("Patient")));

		assertEquals(FhirTableLayout.SINGLE, dto.getLayout());
		assertEquals("Patient", dto.getResourceType());
		assertNull(dto.getWideConfiguration());
	}

	private FhirBundleFileConfigurationEntity persistAndReload(final FhirBundleFileConfigurationEntity entity) {
		entityManager.persist(entity);
		entityManager.flush();
		entityManager.clear();

		var loaded = entityManager.find(FhirBundleFileConfigurationEntity.class, getId(entity));
		assertNotNull(loaded);
		assertNotSame(entity, loaded, "Entity should have been loaded from the database");
		return loaded;
	}

	private Object getId(final FhirBundleFileConfigurationEntity entity) {
		return entityManager.getEntityManagerFactory().getPersistenceUnitUtil().getIdentifier(entity);
	}

	private static FhirBundleFileConfiguration wideDto() {
		return new FhirBundleFileConfiguration(new FhirWideConfiguration(new ArrayList<>(List.of(
				new FhirJoinedResource("Observation", 10, "effectiveDateTime"),
				new FhirJoinedResource("Condition", 3)))));
	}

	private static void assertWideConfiguration(final FhirWideConfiguration wideConfiguration) {
		assertNotNull(wideConfiguration);
		var joined = wideConfiguration.getJoinedResources();
		assertEquals(2, joined.size());
		assertEquals("Observation", joined.get(0).getResourceType());
		assertEquals(10, joined.get(0).getMaxCount());
		assertEquals("effectiveDateTime", joined.get(0).getSortPath());
		assertEquals("Condition", joined.get(1).getResourceType());
		assertEquals(3, joined.get(1).getMaxCount());
		assertNull(joined.get(1).getSortPath());
	}
}
