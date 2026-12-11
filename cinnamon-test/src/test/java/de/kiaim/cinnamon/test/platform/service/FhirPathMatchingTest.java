package de.kiaim.cinnamon.test.platform.service;

import de.kiaim.cinnamon.model.configuration.data.ImportConfigurationDTO;
import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FhirBundleFileConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FhirJoinedResource;
import de.kiaim.cinnamon.model.configuration.data.file.FhirWideConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FileConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FileType;
import de.kiaim.cinnamon.model.enumeration.AttributeMatchingStrategy;
import de.kiaim.cinnamon.model.enumeration.DataScale;
import de.kiaim.cinnamon.model.enumeration.DataType;
import de.kiaim.cinnamon.model.enumeration.HandleConfigOnlyStrategy;
import de.kiaim.cinnamon.model.enumeration.HandleDataOnlyStrategy;
import de.kiaim.cinnamon.platform.exception.ApiException;
import de.kiaim.cinnamon.platform.exception.BadDataConfigurationException;
import de.kiaim.cinnamon.platform.helper.AttributeMatcher;
import de.kiaim.cinnamon.platform.model.dto.AttributeImportOverview;
import de.kiaim.cinnamon.platform.model.dto.AttributeMatchingRequest;
import de.kiaim.cinnamon.platform.model.enumeration.Mode;
import de.kiaim.cinnamon.platform.service.DatabaseService;
import de.kiaim.cinnamon.test.platform.DatabaseTest;
import de.kiaim.cinnamon.test.util.ResourceHelper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests matching attributes by their FHIR path against a FHIR bundle in the wide layout,
 * which contains the columns of up to two Observations per patient.
 */
class FhirPathMatchingTest extends DatabaseTest {

	private static final String VALUE_PATH = "Observation.valueQuantity.value";

	private static final List<String> VALUE_COLUMNS = List.of("Observation[0].valueQuantity.value",
	                                                          "Observation[1].valueQuantity.value");

	@Autowired
	DatabaseService databaseService;

	@BeforeEach
	public void setUp() throws IOException, ApiException {
		projectService.setMode(testProject, Mode.EXPERT);

		final FileConfiguration fileConfiguration = new FileConfiguration();
		fileConfiguration.setFileType(FileType.FHIR_BUNDLE);
		fileConfiguration.setFhirBundleFileConfiguration(new FhirBundleFileConfiguration(new FhirWideConfiguration(
				new ArrayList<>(List.of(new FhirJoinedResource("Observation", 2, "effectiveDateTime"))))));
		databaseService.storeFileConfiguration(testProject, fileConfiguration);
		databaseService.storeFile(testProject, new MockMultipartFile(
				"file", "file.json", null, ResourceHelper.loadFhirBundleWideAsString().getBytes()));
	}

	@Test
	void matchByFhirPath() throws ApiException {
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				List.of(group(VALUE_PATH, DataType.DECIMAL)), AttributeMatchingStrategy.FHIR_PATH));

		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(VALUE_COLUMNS, names(overview.getMatchedAttributes()));
		assertTrue(overview.getMatchedAttributes().stream().allMatch(a -> VALUE_PATH.equals(a.getFhirPath())));

		// The import configuration is kept as entered
		assertEquals(List.of(VALUE_PATH), fhirPaths(storedImportAttributes()));

		// The dataset contains every attribute of the group, but not the FHIR path
		databaseService.storeOriginalDataset(getTestProject());
		final DataConfiguration dataSetConfiguration = getTestProject().getOriginalData().getImportResult()
		                                                               .getDataConfiguration();
		assertNotNull(dataSetConfiguration);
		assertEquals(VALUE_COLUMNS, names(dataSetConfiguration.getConfigurations()));
		assertTrue(dataSetConfiguration.getConfigurations().stream().allMatch(a -> a.getFhirPath() == null));
	}

	@Test
	void duplicateFhirPathsAreRejected() {
		final BadDataConfigurationException exception = assertThrows(
				BadDataConfigurationException.class,
				() -> databaseService.storeImportConfiguration(testProject, importConfiguration(
						List.of(group(VALUE_PATH, DataType.DECIMAL), group(VALUE_PATH, DataType.INTEGER)),
						AttributeMatchingStrategy.FHIR_PATH)));
		assertErrorCode(BadDataConfigurationException.INVALID_CONFIGURATION, exception);
	}

	@Test
	void storeAttributeMatchingKeepsGroups() throws ApiException {
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				List.of(group(VALUE_PATH, DataType.DECIMAL)), AttributeMatchingStrategy.FHIR_PATH));

		final List<ColumnConfiguration> rows = copies(
				databaseService.getAttributeImportOverview(getTestProject()).getMatchedAttributes());
		rows.forEach(row -> row.setScale(DataScale.INTERVAL));
		final AttributeMatchingRequest request = new AttributeMatchingRequest();
		request.setAttributes(rows);
		final AttributeImportOverview overview = databaseService.storeAttributeMatching(testProject, request);

		final List<ColumnConfiguration> stored = storedImportAttributes();
		assertEquals(List.of(VALUE_PATH), fhirPaths(stored));
		assertEquals(DataScale.INTERVAL, stored.get(0).getScale());
		assertEquals(VALUE_COLUMNS, names(overview.getMatchedAttributes()));
		assertTrue(overview.getMatchedAttributes().stream().allMatch(a -> a.getScale() == DataScale.INTERVAL));
	}

	@Test
	void storeAttributeMatchingRejectsDifferentSettingsInGroup() throws ApiException {
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				List.of(group(VALUE_PATH, DataType.DECIMAL)), AttributeMatchingStrategy.FHIR_PATH));

		final List<ColumnConfiguration> rows = copies(
				databaseService.getAttributeImportOverview(getTestProject()).getMatchedAttributes());
		rows.get(0).setScale(DataScale.INTERVAL);
		final AttributeMatchingRequest request = new AttributeMatchingRequest();
		request.setAttributes(rows);

		final BadDataConfigurationException exception = assertThrows(
				BadDataConfigurationException.class, () -> databaseService.storeAttributeMatching(testProject, request));
		assertErrorCode(BadDataConfigurationException.ATTRIBUTE_GROUP_CONFLICT, exception);

		// Nothing changed
		assertEquals(DataScale.RATIO, storedImportAttributes().get(0).getScale());
		assertTrue(databaseService.getAttributeImportOverview(getTestProject()).getMatchedAttributes().stream()
		                          .allMatch(a -> a.getScale() == DataScale.RATIO));
	}

	@Test
	void switchStrategyConvertsConfigurations() throws ApiException {
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				List.of(column(VALUE_COLUMNS.get(0), DataType.DECIMAL), column(VALUE_COLUMNS.get(1), DataType.DECIMAL)),
				AttributeMatchingStrategy.NAME));

		// Single columns to groups
		final AttributeMatchingRequest toFhirPath = new AttributeMatchingRequest();
		toFhirPath.setAttributes(copies(databaseService.getAttributeImportOverview(getTestProject())
		                                               .getMatchedAttributes()));
		toFhirPath.setAttributeMatching(AttributeMatchingStrategy.FHIR_PATH);
		AttributeImportOverview overview = databaseService.storeAttributeMatching(testProject, toFhirPath);

		assertEquals(AttributeMatchingStrategy.FHIR_PATH, overview.getImportConfiguration().getAttributeMatching());
		assertEquals(List.of(VALUE_PATH), fhirPaths(storedImportAttributes()));
		assertEquals(VALUE_COLUMNS, names(overview.getMatchedAttributes()));

		// Groups to single columns
		final AttributeMatchingRequest toName = new AttributeMatchingRequest();
		toName.setAttributes(copies(overview.getMatchedAttributes()));
		toName.setAttributeMatching(AttributeMatchingStrategy.NAME);
		overview = databaseService.storeAttributeMatching(testProject, toName);

		assertEquals(AttributeMatchingStrategy.NAME, overview.getImportConfiguration().getAttributeMatching());
		final List<ColumnConfiguration> stored = storedImportAttributes();
		assertEquals(VALUE_COLUMNS, names(stored));
		assertTrue(stored.stream().allMatch(a -> a.getFhirPath() == null));
		assertEquals(VALUE_COLUMNS, names(overview.getMatchedAttributes()));
		assertTrue(overview.getMatchedAttributes().stream().allMatch(a -> a.getFhirPath() == null));
	}

	@Test
	void switchStrategyRejectsDifferentSettingsInGroup() throws ApiException {
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				List.of(column(VALUE_COLUMNS.get(0), DataType.DECIMAL), column(VALUE_COLUMNS.get(1), DataType.INTEGER)),
				AttributeMatchingStrategy.NAME));

		final AttributeMatchingRequest request = new AttributeMatchingRequest();
		request.setAttributes(copies(databaseService.getAttributeImportOverview(getTestProject())
		                                            .getMatchedAttributes()));
		request.setAttributeMatching(AttributeMatchingStrategy.FHIR_PATH);

		final BadDataConfigurationException exception = assertThrows(
				BadDataConfigurationException.class, () -> databaseService.storeAttributeMatching(testProject, request));
		assertErrorCode(BadDataConfigurationException.ATTRIBUTE_GROUP_CONFLICT, exception);
		assertEquals(AttributeMatchingStrategy.NAME,
		             getTestProject().getOriginalData().getImportConfiguration().getAttributeMatching());
		assertEquals(VALUE_COLUMNS, names(storedImportAttributes()));
	}

	@Test
	void estimateWithoutConfigurationByFhirPath() throws ApiException {
		final ImportConfigurationDTO estimate = importConfiguration(List.of(), AttributeMatchingStrategy.FHIR_PATH);
		estimate.setHandleDataOnly(HandleDataOnlyStrategy.ESTIMATE_CONFIG);
		databaseService.storeImportConfiguration(testProject, estimate);

		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		final List<String> attributesInData = getTestProject().getOriginalData().getFile().getAttributeNames();
		assertNotNull(attributesInData);

		// Every attribute is configured, attributes with the same FHIR path have the same settings
		assertEquals(attributesInData.size(), overview.getMatchedAttributes().size());
		for (final ColumnConfiguration attribute : overview.getMatchedAttributes()) {
			assertEquals(AttributeMatcher.getFhirPath(attribute.getName()), attribute.getFhirPath());
			for (final ColumnConfiguration other : overview.getMatchedAttributes()) {
				if (Objects.equals(attribute.getFhirPath(), other.getFhirPath())) {
					assertTrue(AttributeMatcher.hasSameSettings(attribute, other),
					           attribute.getName() + " differs from " + other.getName());
				}
			}
		}
	}

	@Test
	void estimateWithoutConfigurationByName() throws ApiException {
		final ImportConfigurationDTO estimate = importConfiguration(List.of(), AttributeMatchingStrategy.NAME);
		estimate.setHandleDataOnly(HandleDataOnlyStrategy.ESTIMATE_CONFIG);
		databaseService.storeImportConfiguration(testProject, estimate);

		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertFalse(overview.getMatchedAttributes().isEmpty());
		assertTrue(overview.getMatchedAttributes().stream().allMatch(a -> a.getFhirPath() == null));
	}

	private void assertErrorCode(final String expected, final BadDataConfigurationException exception) {
		assertTrue(exception.getErrorCode().endsWith("_" + expected),
		           "Unexpected error code: " + exception.getErrorCode());
	}

	private List<ColumnConfiguration> storedImportAttributes() {
		final DataConfiguration attributes = getTestProject().getOriginalData().getImportConfiguration()
		                                                     .getAttributes();
		assertNotNull(attributes);
		return attributes.getConfigurations();
	}

	private ImportConfigurationDTO importConfiguration(final List<ColumnConfiguration> attributes,
	                                                  final AttributeMatchingStrategy matching) {
		final ImportConfigurationDTO dto = new ImportConfigurationDTO();
		dto.setAttributes(attributes);
		dto.setAttributeMatching(matching);
		dto.setHandleConfigOnly(HandleConfigOnlyStrategy.ERROR);
		dto.setHandleDataOnly(HandleDataOnlyStrategy.REMOVE_ATTRIBUTE);
		return dto;
	}

	private ColumnConfiguration group(final String fhirPath, final DataType type) {
		final ColumnConfiguration attribute = new ColumnConfiguration(null, null, type, DataScale.RATIO,
		                                                              new ArrayList<>());
		attribute.setFhirPath(fhirPath);
		return attribute;
	}

	private ColumnConfiguration column(final String name, final DataType type) {
		return new ColumnConfiguration(null, name, type, DataScale.RATIO, new ArrayList<>());
	}

	private List<ColumnConfiguration> copies(final List<ColumnConfiguration> attributes) {
		return new ArrayList<>(attributes.stream().map(AttributeMatcher::copy).toList());
	}

	private List<String> names(final List<ColumnConfiguration> attributes) {
		return attributes.stream().map(ColumnConfiguration::getName).toList();
	}

	private List<String> fhirPaths(final List<ColumnConfiguration> attributes) {
		return attributes.stream().map(ColumnConfiguration::getFhirPath).toList();
	}
}
