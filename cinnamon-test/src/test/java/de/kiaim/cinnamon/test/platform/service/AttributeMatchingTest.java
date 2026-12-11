package de.kiaim.cinnamon.test.platform.service;

import java.util.HashSet;
import de.kiaim.cinnamon.platform.helper.AttributeMatcher;
import de.kiaim.cinnamon.platform.model.dto.DataAttribute;
import de.kiaim.cinnamon.model.configuration.data.ImportConfigurationDTO;
import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.model.data.DataSet;
import de.kiaim.cinnamon.platform.model.dto.DataSetSource;
import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import de.kiaim.cinnamon.model.enumeration.*;
import de.kiaim.cinnamon.platform.exception.ApiException;
import de.kiaim.cinnamon.platform.exception.BadConfigurationFileException;
import de.kiaim.cinnamon.platform.exception.BadDataConfigurationException;
import de.kiaim.cinnamon.platform.exception.BadDataSetIdException;
import de.kiaim.cinnamon.platform.model.dto.AttributeImportOverview;
import de.kiaim.cinnamon.platform.model.dto.AttributeMatchingRequest;
import de.kiaim.cinnamon.platform.model.entity.DataSetEntity;
import de.kiaim.cinnamon.platform.model.entity.ProjectEntity;
import de.kiaim.cinnamon.platform.model.enumeration.Mode;
import de.kiaim.cinnamon.model.dto.ConfigurationImportParameters;
import de.kiaim.cinnamon.model.dto.ConfigurationImportSummary;
import de.kiaim.cinnamon.platform.service.ConfigurationService;
import de.kiaim.cinnamon.platform.model.dto.ProjectExportParameter;
import de.kiaim.cinnamon.platform.model.enumeration.HoldOutSelector;
import de.kiaim.cinnamon.platform.service.DatabaseService;
import de.kiaim.cinnamon.platform.service.ExportService;
import de.kiaim.cinnamon.model.configuration.data.file.FileType;
import de.kiaim.cinnamon.platform.service.ProjectService;
import de.kiaim.cinnamon.test.platform.DatabaseTest;
import de.kiaim.cinnamon.test.util.DataConfigurationTestHelper;
import de.kiaim.cinnamon.test.util.FileConfigurationTestHelper;
import de.kiaim.cinnamon.test.util.ResourceHelper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests the matching of uploaded attribute configurations against the attributes in the data.
 * The test file contains the attributes column0_boolean to column5_string.
 */
class AttributeMatchingTest extends DatabaseTest {

	private static final List<String> ALL_COLUMNS = List.of("column0_boolean", "column1_date", "column2_date_time",
	                                                        "column3_decimal", "column4_integer", "column5_string");

	@Autowired
	DatabaseService databaseService;

	@Autowired
	ProjectService projectService;

	@Autowired
	ConfigurationService configurationService;

	@Autowired
	ExportService exportService;

	@BeforeEach
	public void setUp() throws IOException, ApiException {
		projectService.setMode(testProject, Mode.EXPERT);
		databaseService.storeFileConfiguration(testProject, FileConfigurationTestHelper.generateFileConfiguration());
		databaseService.storeFile(testProject, ResourceHelper.loadCsvFile());
	}

	@Test
	void matchByName() throws ApiException {
		// Shuffled order and wrong indices must be corrected
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.forEach(c -> c.setIndex(42));
		final ColumnConfiguration first = attributes.remove(0);
		attributes.add(first);

		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.ERROR));

		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(ALL_COLUMNS, names(overview.getMatchedAttributes()));
		assertEquals(List.of(0, 1, 2, 3, 4, 5), indices(overview.getMatchedAttributes()));
		assertTrue(overview.getUnmatchedAttributes().isEmpty());
		assertTrue(dataOnly(overview).isEmpty());

		// The import configuration is kept as entered
		final var stored = getTestProject().getOriginalData().getImportConfiguration().getAttributes();
		assertNotNull(stored);
		assertEquals(List.of(42, 42, 42, 42, 42, 42), indices(stored.getConfigurations()));
		assertEquals(ALL_COLUMNS.get(0), stored.getConfigurations().get(5).getName());
	}

	@Test
	void matchByIndex() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.forEach(c -> c.setName("wrong_" + c.getIndex()));

		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.INDEX, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.ERROR));

		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(ALL_COLUMNS, names(overview.getMatchedAttributes()));
	}

	@Test
	void fhirPathRequiresFhirFile() {
		final ColumnConfiguration attribute = new ColumnConfiguration(null, null, DataType.STRING, DataScale.NOMINAL,
		                                                              new ArrayList<>());
		attribute.setFhirPath("Patient.gender");

		final BadDataConfigurationException exception = assertThrows(
				BadDataConfigurationException.class,
				() -> databaseService.storeImportConfiguration(testProject, importConfiguration(
						List.of(attribute), AttributeMatchingStrategy.FHIR_PATH, HandleConfigOnlyStrategy.ERROR,
						HandleDataOnlyStrategy.ERROR)));
		assertTrue(exception.getErrorCode().endsWith("_" + BadDataConfigurationException.UNSUPPORTED_MATCHING_STRATEGY));
	}

	@Test
	void ignoreConfigOnlyAndKeepDataOnly() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.remove(5);
		attributes.add(new ColumnConfiguration(5, "extra", DataType.STRING, DataScale.NOMINAL, new ArrayList<>()));

		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.IGNORE,
				HandleDataOnlyStrategy.REMOVE_ATTRIBUTE));

		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(ALL_COLUMNS.subList(0, 5), names(overview.getMatchedAttributes()));
		assertEquals(List.of("extra"), names(overview.getUnmatchedAttributes()));
		assertEquals(1, dataOnly(overview).size());
		assertEquals(5, dataOnly(overview).get(0).getIndex());
		assertEquals("column5_string", dataOnly(overview).get(0).getName());
	}

	@Test
	void exportExcludesUnmatched() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.add(new ColumnConfiguration(6, "extra", DataType.STRING, DataScale.NOMINAL, new ArrayList<>()));

		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.IGNORE,
				HandleDataOnlyStrategy.ERROR));

		final ProjectEntity project = getTestProject();
		assertEquals(ALL_COLUMNS, databaseService.exportOriginalDataConfiguration(project).getColumnNames());
		assertEquals(ALL_COLUMNS, names(databaseService.exportImportConfiguration(project).getAttributes()));
	}

	@Test
	void configOnlyError() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.add(new ColumnConfiguration(6, "extra", DataType.STRING, DataScale.NOMINAL, new ArrayList<>()));

		// The mismatch is allowed during the import, so it can be resolved by the user
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.ERROR));
		assertEquals(List.of("extra"),
		             names(databaseService.getAttributeImportOverview(getTestProject()).getUnmatchedAttributes()));

		final var exception = assertThrows(BadDataConfigurationException.class,
		                                   () -> databaseService.storeOriginalDataset(getTestProject()));
		assertEquals(ApiException.assembleErrorCode(ApiException.BAD_REQUEST,
		                                            BadDataConfigurationException.DATA_CONFIGURATION,
		                                            BadDataConfigurationException.ATTRIBUTE_MISMATCH),
		             exception.getErrorCode());
	}

	@Test
	void dataOnlyError() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.remove(5);

		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.IGNORE,
				HandleDataOnlyStrategy.ERROR));
		assertEquals(1, dataOnly(databaseService.getAttributeImportOverview(getTestProject())).size());

		assertThrows(BadDataConfigurationException.class,
		             () -> databaseService.storeOriginalDataset(getTestProject()));
	}

	@Test
	void mismatchResolvedBeforeStoring() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.remove(5);
		attributes.add(new ColumnConfiguration(6, "extra", DataType.STRING, DataScale.NOMINAL, new ArrayList<>()));

		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.ERROR));

		// Resolve the mismatch: configure the missing attribute and drop the unmatched one
		final AttributeMatchingRequest request = new AttributeMatchingRequest();
		request.setAttributes(estimatedAttributes());
		request.setUnmatchedAttributes(List.of());
		databaseService.storeAttributeMatching(getTestProject(), request);

		assertNotNull(databaseService.storeOriginalDataset(getTestProject()));
	}

	@Test
	void ignoredConfigOnlyAllowsStoring() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.add(new ColumnConfiguration(6, "extra", DataType.STRING, DataScale.NOMINAL, new ArrayList<>()));

		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.IGNORE,
				HandleDataOnlyStrategy.ERROR));

		assertNotNull(databaseService.storeOriginalDataset(getTestProject()));
	}

	@Test
	void estimateDataOnly() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.remove(5);
		attributes.remove(2);

		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.ESTIMATE_CONFIG));

		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(ALL_COLUMNS, names(overview.getMatchedAttributes()));
		assertTrue(dataOnly(overview).isEmpty());
	}

	@Test
	void rematchAfterFileChange() throws ApiException, IOException {
		// Upload a file without the last attribute
		final String reducedCsv = """
				column0_boolean,column1_date,column2_date_time,column3_decimal,column4_integer
				true,2023-11-20,2023-11-20T12:50:27.123456,4.2,42
				""";
		databaseService.storeFile(testProject, new MockMultipartFile("file", "file.csv", null,
		                                                             reducedCsv.getBytes(StandardCharsets.UTF_8)));

		databaseService.storeImportConfiguration(getTestProject(), importConfiguration(
				estimatedAttributes(), AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.IGNORE,
				HandleDataOnlyStrategy.ERROR));

		AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(ALL_COLUMNS.subList(0, 5), names(overview.getMatchedAttributes()));
		assertEquals(List.of("column5_string"), names(overview.getUnmatchedAttributes()));

		// Upload the full file, the previously unmatched attribute must be matched again
		databaseService.storeFile(getTestProject(), ResourceHelper.loadCsvFile());

		overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(ALL_COLUMNS, names(overview.getMatchedAttributes()));
		assertTrue(overview.getUnmatchedAttributes().isEmpty());
		assertTrue(dataOnly(overview).isEmpty());
	}

	@Test
	void nameMatchingWithoutHeaderFallsBackToIndex() throws ApiException {
		databaseService.storeFileConfiguration(testProject, FileConfigurationTestHelper.generateFileConfiguration(false));

		databaseService.storeImportConfiguration(getTestProject(), importConfiguration(
				estimatedAttributes(), AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.ERROR));

		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(ALL_COLUMNS, names(overview.getMatchedAttributes()));
	}

	@Test
	void missingAttributesContainSuggestion() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.remove(3);

		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.REMOVE_ATTRIBUTE));

		final var missing = dataOnly(databaseService.getAttributeImportOverview(getTestProject()));
		assertEquals(1, missing.size());
		assertEquals(3, missing.get(0).getIndex());
		assertNotNull(missing.get(0).getEstimatedConfiguration());
		assertEquals(DataType.DECIMAL, missing.get(0).getEstimatedConfiguration().getType());
		assertNotNull(missing.get(0).getConfidence());
	}

	@Test
	void storeAttributeMatching() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		final ColumnConfiguration removed = attributes.remove(4);
		final ColumnConfiguration ignored = new ColumnConfiguration(9, "ignored", DataType.STRING, DataScale.NOMINAL,
		                                                            new ArrayList<>());
		// Order must not matter
		attributes.add(0, attributes.remove(2));

		final AttributeMatchingRequest request = new AttributeMatchingRequest();
		request.setAttributes(attributes);
		request.setUnmatchedAttributes(List.of(ignored));

		final AttributeImportOverview overview = databaseService.storeAttributeMatching(testProject, request);
		assertEquals(List.of(0, 1, 2, 3, 5), indices(overview.getMatchedAttributes()));
		assertEquals(List.of("ignored"), names(overview.getUnmatchedAttributes()));
		assertEquals(1, dataOnly(overview).size());
		assertEquals(removed.getIndex(), dataOnly(overview).get(0).getIndex());

		// Persisted
		final AttributeImportOverview reloaded = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(List.of(0, 1, 2, 3, 5), indices(reloaded.getMatchedAttributes()));
		assertEquals(List.of("ignored"), names(reloaded.getUnmatchedAttributes()));
	}

	@Test
	void storeAttributeMatchingUpdatesImportConfiguration() throws ApiException, IOException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.get(5).setType(DataType.INTEGER);
		final ColumnConfiguration ignored = new ColumnConfiguration(9, "ignored", DataType.STRING, DataScale.NOMINAL,
		                                                            new ArrayList<>());

		final AttributeMatchingRequest request = new AttributeMatchingRequest();
		request.setAttributes(attributes);
		request.setUnmatchedAttributes(List.of(ignored));
		databaseService.storeAttributeMatching(testProject, request);

		final var stored = getTestProject().getOriginalData().getImportConfiguration().getAttributes();
		assertNotNull(stored);
		final List<String> expected = new ArrayList<>(ALL_COLUMNS);
		expected.add("ignored");
		assertEquals(expected, names(stored.getConfigurations()));

		// Changes are kept when matching against a new file
		databaseService.storeFile(getTestProject(), ResourceHelper.loadCsvFile());
		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(DataType.INTEGER, overview.getMatchedAttributes().get(5).getType());
		assertEquals(List.of("ignored"), names(overview.getUnmatchedAttributes()));
	}

	@Test
	void deleteOriginalDataClearsImportAttributes() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.add(new ColumnConfiguration(6, "extra", DataType.STRING, DataScale.NOMINAL, new ArrayList<>()));
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.IGNORE,
				HandleDataOnlyStrategy.ERROR));

		databaseService.deleteOriginalData(getTestProject());

		final ProjectEntity project = getTestProject();
		assertNull(project.getOriginalData().getImportConfiguration().getAttributes());
		assertNull(project.getOriginalData().getImportResult().getDataConfiguration());
		assertNull(project.getOriginalData().getImportResult().getUnmatchedAttributes());
	}

	@Test
	void storeAttributeMatchingIndexOutOfRange() {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.add(new ColumnConfiguration(6, "extra", DataType.STRING, DataScale.NOMINAL, new ArrayList<>()));

		final AttributeMatchingRequest request = new AttributeMatchingRequest();
		request.setAttributes(attributes);

		final var exception = assertThrows(BadDataConfigurationException.class,
		                                   () -> databaseService.storeAttributeMatching(testProject, request));
		assertEquals(ApiException.assembleErrorCode(ApiException.BAD_REQUEST,
		                                            BadDataConfigurationException.DATA_CONFIGURATION,
		                                            BadDataConfigurationException.ATTRIBUTE_MISMATCH),
		             exception.getErrorCode());
	}

	@Test
	void storeAttributeMatchingConfirmed() throws ApiException {
		final ProjectEntity project = getTestProject();
		final var dataSet = new DataSetEntity(project.getOriginalData());
		dataSet.setConfirmedData(true);

		final AttributeMatchingRequest request = new AttributeMatchingRequest();
		request.setAttributes(estimatedAttributes());

		assertThrows(BadDataSetIdException.class, () -> databaseService.storeAttributeMatching(project, request));
	}

	@Test
	void importDataConfigurationFromFileMatchesAttributes() throws ApiException {
		// Same as the upload page: only the data configuration of the file is imported
		final String configuration = """
				configurations:
				- index: 0
				  name: "column0_boolean"
				  type: "BOOLEAN"
				  scale: "NOMINAL"
				  configurations: []
				- index: 1
				  name: "unknown_a"
				  type: "STRING"
				  scale: "NOMINAL"
				  configurations: []
				- index: 2
				  name: "unknown_b"
				  type: "INTEGER"
				  scale: "INTERVAL"
				  configurations: []
				""";
		final ConfigurationImportParameters parameters = new ConfigurationImportParameters();
		parameters.setConfigurationsToImport(Set.of("configurations"));

		configurationService.importConfigurations(getTestProject(), new MockMultipartFile(
				"configuration", "config.yaml", "text/yaml", configuration.getBytes(StandardCharsets.UTF_8)), parameters);

		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(List.of("column0_boolean"), names(overview.getMatchedAttributes()));
		assertEquals(List.of("unknown_a", "unknown_b"), names(overview.getUnmatchedAttributes()));
		assertEquals(5, dataOnly(overview).size());
	}

	@Test
	void importImportConfigurationFromFile() throws ApiException {
		final String configuration = """
				import:
				  attributeMatching: "NAME"
				  handleConfigOnly: "IGNORE"
				  handleDataOnly: "REMOVE_ATTRIBUTE"
				  attributes:
				  - index: 0
				    name: "column0_boolean"
				    type: "BOOLEAN"
				    scale: "NOMINAL"
				    configurations: []
				  - index: 1
				    name: "unknown_a"
				    type: "STRING"
				    scale: "NOMINAL"
				    configurations: []
				""";

		importConfigurationFile(configuration, "import");

		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(List.of("column0_boolean"), names(overview.getMatchedAttributes()));
		assertEquals(List.of("unknown_a"), names(overview.getUnmatchedAttributes()));
		assertEquals(5, dataOnly(overview).size());
	}

	@Test
	void importLegacyDataConfigurationWhenSelectingImport() throws ApiException {
		final String configuration = """
				configurations:
				- index: 0
				  name: "column0_boolean"
				  type: "BOOLEAN"
				  scale: "NOMINAL"
				  configurations: []
				""";

		final var summary = importConfigurationFile(configuration, "import");

		assertEquals(ConfigurationImportSummary.ConfigurationImportStatus.PARTIAL_ERROR, summary.getStatus());
	}

	@Test
	void importFileWithImportAndLegacyDataConfiguration() {
		final String configuration = """
				configurations:
				- index: 0
				  name: "column0_boolean"
				  type: "BOOLEAN"
				  scale: "NOMINAL"
				  configurations: []
				import:
				  attributes: []
				""";

		final var exception = assertThrows(BadConfigurationFileException.class,
		                                   () -> importConfigurationFile(configuration, "import"));
		assertEquals(ApiException.assembleErrorCode(ApiException.BAD_REQUEST,
		                                            BadConfigurationFileException.CONFIGURATION_FILE,
		                                            BadConfigurationFileException.DUPLICATE_DATA_CONFIGURATION),
		             exception.getErrorCode());
	}

	@Test
	void exportUsesImportConfiguration() throws Exception {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.add(new ColumnConfiguration(6, "extra", DataType.STRING, DataScale.NOMINAL, new ArrayList<>()));
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.INDEX, HandleConfigOnlyStrategy.IGNORE,
				HandleDataOnlyStrategy.ERROR));

		final List<String> availableResources = exportService.getAvailableExportResources(getTestProject());
		assertTrue(availableResources.contains("configuration.import"), availableResources.toString());
		assertFalse(availableResources.contains("configuration.configurations"), availableResources.toString());

		final var out = new ByteArrayOutputStream();
		exportService.createZipFile(getTestProject(), out, new ProjectExportParameter(
				false, FileType.CSV, HoldOutSelector.ALL, List.of("configuration.import")));

		final Map<String, String> entries = new HashMap<>();
		try (final var zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
			ZipEntry entry;
			while ((entry = zip.getNextEntry()) != null) {
				entries.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
			}
		}

		assertFalse(entries.containsKey("configurations.yaml"), "The legacy data configuration must not be exported!");
		assertTrue(entries.containsKey("import.yaml"), "The import configuration is missing!");
		final String exported = entries.get("import.yaml");
		assertTrue(exported.startsWith("import:"), exported);
		assertTrue(exported.contains("attributeMatching: \"INDEX\""), exported);
		assertFalse(exported.contains("extra"), "Unmatched attributes must not be exported!");

		// The exported configuration can be imported again
		importConfigurationFile(exported, "import");
		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(ALL_COLUMNS, names(overview.getMatchedAttributes()));
		assertTrue(overview.getUnmatchedAttributes().isEmpty());
	}

	@Test
	void ignoredAttributesAreNotImported() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.get(1).setPresence(AttributePresence.IGNORED);
		attributes.get(3).setPresence(AttributePresence.IGNORED);
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.ERROR));

		// The configuration of ignored attributes is kept
		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(ALL_COLUMNS, names(overview.getMatchedAttributes()));
		assertEquals(List.of(1, 3), overview.getIgnoredAttributes());
		assertTrue(dataOnly(overview).isEmpty());

		// The dataset only contains the remaining attributes, re-indexed
		assertNotNull(databaseService.storeOriginalDataset(getTestProject()));
		final DataConfiguration dataSetConfiguration = databaseService.exportOriginalDataConfiguration(getTestProject());
		assertEquals(List.of("column0_boolean", "column2_date_time", "column4_integer", "column5_string"),
		             dataSetConfiguration.getColumnNames());
		assertEquals(List.of(0, 1, 2, 3), indices(dataSetConfiguration.getConfigurations()));
		assertTrue(dataSetConfiguration.getConfigurations().stream().allMatch(a -> a.getPresence() == null),
		           "The dataset configuration must not contain the presence!");

		final DataSet dataSet = databaseService.exportDataSet(getTestProject(), HoldOutSelector.ALL,
		                                                      DataSetSource.Original());
		assertEquals(2, dataSet.getDataRows().size());
		assertEquals(List.of("true", "42", "Hello World!"),
		             List.of(String.valueOf(dataSet.getData().get(0).get(0)),
		                     String.valueOf(dataSet.getData().get(0).get(2)),
		                     String.valueOf(dataSet.getData().get(0).get(3))));
	}

	@Test
	void transformationErrorsAreReIndexed() throws ApiException, IOException {
		final String csv = """
				column0_boolean,column1_date,column2_date_time,column3_decimal,column4_integer,column5_string
				true,invalid,2023-11-20T12:50:27.123456,4.2,forty two,Hello World!
				""";
		databaseService.storeFile(testProject, new MockMultipartFile("file", "file.csv", null,
		                                                             csv.getBytes(StandardCharsets.UTF_8)));
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.get(1).setPresence(AttributePresence.IGNORED);
		databaseService.storeImportConfiguration(getTestProject(), importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.ERROR));

		databaseService.storeOriginalDataset(getTestProject());

		// The error of the ignored date is dropped, the error of the integer moves from column 4 to 3
		final var errors = databaseService.getTransformationErrors(
				getTestProject().getOriginalData().getDataSet());
		assertEquals(1, errors.size());
		assertEquals(3, errors.get(0).columnIndex());
		assertEquals("forty two", errors.get(0).originalValue());
	}

	@Test
	void removeAttributeIgnoresDataOnly() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.remove(5);
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.REMOVE_ATTRIBUTE));

		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(List.of(5), overview.getIgnoredAttributes());

		assertNotNull(databaseService.storeOriginalDataset(getTestProject()));
		assertEquals(ALL_COLUMNS.subList(0, 5),
		             databaseService.exportOriginalDataConfiguration(getTestProject()).getColumnNames());
	}

	@Test
	void ignoringResolvesDataOnlyError() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.remove(5);
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.ERROR));
		assertThrows(BadDataConfigurationException.class,
		             () -> databaseService.storeOriginalDataset(getTestProject()));

		final AttributeMatchingRequest request = new AttributeMatchingRequest();
		request.setAttributes(attributes);
		ignore(request, 5);
		final AttributeImportOverview overview = databaseService.storeAttributeMatching(getTestProject(), request);
		assertEquals(List.of(5), overview.getIgnoredAttributes());

		// The ignored attribute without configuration is kept in the import configuration and exported
		final ColumnConfiguration ignoreOnly = findByName(
				getTestProject().getOriginalData().getImportConfiguration().getAttributes().getConfigurations(),
				"column5_string");
		assertEquals(AttributePresence.IGNORED, ignoreOnly.getPresence());
		assertNull(ignoreOnly.getType());
		assertEquals(AttributePresence.IGNORED,
		             findByName(databaseService.exportImportConfiguration(getTestProject()).getAttributes(),
		                        "column5_string").getPresence());

		// It is still ignored after matching again
		databaseService.importOriginalDataConfiguration(
				getTestProject().getOriginalData().getImportConfiguration().getAttributes(), getTestProject());
		final AttributeImportOverview rematched = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(List.of(5), rematched.getIgnoredAttributes());
		assertEquals(List.of(5), dataOnly(rematched).stream().map(a -> a.getIndex()).toList());

		assertNotNull(databaseService.storeOriginalDataset(getTestProject()));
	}

	@Test
	void ignoredAttributeKeptAfterFileChange() throws ApiException, IOException {
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				estimatedAttributes(), AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.ERROR));

		final AttributeMatchingRequest request = new AttributeMatchingRequest();
		request.setAttributes(estimatedAttributes());
		ignore(request, 2);
		databaseService.storeAttributeMatching(getTestProject(), request);

		// Reordered columns, the ignored attribute is identified by its name
		final String csv = """
				column2_date_time,column0_boolean,column1_date,column3_decimal,column4_integer,column5_string
				2023-11-20T12:50:27.123456,true,2023-11-20,4.2,42,Hello World!
				""";
		databaseService.storeFile(getTestProject(), new MockMultipartFile("file", "file.csv", null,
		                                                                  csv.getBytes(StandardCharsets.UTF_8)));

		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(List.of(0), overview.getIgnoredAttributes());
		assertEquals("column2_date_time", overview.getMatchedAttributes().get(0).getName());
	}

	@Test
	void discardedConfigOnlyAllowsStoring() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		final ColumnConfiguration extra = new ColumnConfiguration(6, "extra", DataType.STRING, DataScale.NOMINAL,
		                                                          new ArrayList<>());
		attributes.add(extra);
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.ERROR));
		assertThrows(BadDataConfigurationException.class,
		             () -> databaseService.storeOriginalDataset(getTestProject()));

		extra.setPresence(AttributePresence.OPTIONAL);
		final AttributeMatchingRequest request = new AttributeMatchingRequest();
		request.setAttributes(estimatedAttributes());
		request.setUnmatchedAttributes(List.of(extra));
		final AttributeImportOverview overview = databaseService.storeAttributeMatching(getTestProject(), request);

		// The discarded attribute is still shown
		assertEquals(List.of("extra"), names(overview.getUnmatchedAttributes()));
		assertEquals(AttributePresence.OPTIONAL, overview.getUnmatchedAttributes().get(0).getPresence());

		assertNotNull(databaseService.storeOriginalDataset(getTestProject()));
	}

	@Test
	void changingDataOnlyStrategyMatchesAgain() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		attributes.remove(5);
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.ERROR));

		// Removing ignores the unresolved attribute
		final AttributeMatchingRequest remove = new AttributeMatchingRequest();
		remove.setAttributes(attributes);
		remove.setHandleDataOnly(HandleDataOnlyStrategy.REMOVE_ATTRIBUTE);
		AttributeImportOverview overview = databaseService.storeAttributeMatching(getTestProject(), remove);
		assertEquals(HandleDataOnlyStrategy.REMOVE_ATTRIBUTE, overview.getImportConfiguration().getHandleDataOnly());
		assertEquals(List.of(5), overview.getIgnoredAttributes());

		// Attributes ignored by the previous strategy become unresolved again
		final AttributeMatchingRequest error = new AttributeMatchingRequest();
		error.setAttributes(attributes);
		ignore(error, 5);
		error.setHandleDataOnly(HandleDataOnlyStrategy.ERROR);
		overview = databaseService.storeAttributeMatching(getTestProject(), error);
		assertTrue(overview.getIgnoredAttributes().isEmpty());
		assertEquals(List.of(5), dataOnly(overview).stream().map(a -> a.getIndex()).toList());

		// Estimating configures the unresolved attribute
		final AttributeMatchingRequest estimate = new AttributeMatchingRequest();
		estimate.setAttributes(attributes);
		estimate.setHandleDataOnly(HandleDataOnlyStrategy.ESTIMATE_CONFIG);
		overview = databaseService.storeAttributeMatching(getTestProject(), estimate);
		assertEquals(ALL_COLUMNS, names(overview.getMatchedAttributes()));
		assertTrue(dataOnly(overview).isEmpty());
	}

	@Test
	void changingConfigOnlyStrategy() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		final ColumnConfiguration extra = new ColumnConfiguration(6, "extra", DataType.STRING, DataScale.NOMINAL,
		                                                          new ArrayList<>());
		attributes.add(extra);
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.ERROR,
				HandleDataOnlyStrategy.ERROR));

		final AttributeMatchingRequest request = new AttributeMatchingRequest();
		request.setAttributes(estimatedAttributes());
		request.setUnmatchedAttributes(List.of(extra));
		request.setHandleConfigOnly(HandleConfigOnlyStrategy.IGNORE);
		final AttributeImportOverview overview = databaseService.storeAttributeMatching(getTestProject(), request);

		assertEquals(HandleConfigOnlyStrategy.IGNORE, overview.getImportConfiguration().getHandleConfigOnly());
		assertEquals(List.of("extra"), names(overview.getUnmatchedAttributes()));
		assertNotNull(databaseService.storeOriginalDataset(getTestProject()));
	}

	@Test
	void requiredOverridesConfigOnlyStrategy() throws ApiException {
		final List<ColumnConfiguration> attributes = estimatedAttributes();
		final ColumnConfiguration extra = new ColumnConfiguration(6, "extra", DataType.STRING, DataScale.NOMINAL,
		                                                          new ArrayList<>());
		extra.setPresence(AttributePresence.REQUIRED);
		attributes.add(extra);
		databaseService.storeImportConfiguration(testProject, importConfiguration(
				attributes, AttributeMatchingStrategy.NAME, HandleConfigOnlyStrategy.IGNORE,
				HandleDataOnlyStrategy.ERROR));

		assertThrows(BadDataConfigurationException.class,
		             () -> databaseService.storeOriginalDataset(getTestProject()));
	}

	@Test
	void importIgnoredAttributesFromFile() throws ApiException {
		final String configuration = """
				import:
				  attributeMatching: "NAME"
				  handleConfigOnly: "ERROR"
				  handleDataOnly: "ERROR"
				  attributes:
				  - index: 0
				    name: "column0_boolean"
				    type: "BOOLEAN"
				    scale: "NOMINAL"
				    configurations: []
				  - index: 1
				    name: "unknown_a"
				    type: "STRING"
				    scale: "NOMINAL"
				    presence: "OPTIONAL"
				    configurations: []
				  - name: "column5_string"
				    presence: "IGNORED"
				""";

		importConfigurationFile(configuration, "import");

		final AttributeImportOverview overview = databaseService.getAttributeImportOverview(getTestProject());
		assertEquals(List.of(5), overview.getIgnoredAttributes());
		assertEquals(List.of("column0_boolean"), names(overview.getMatchedAttributes()));
		assertEquals(List.of("unknown_a"), names(overview.getUnmatchedAttributes()));
		assertEquals(AttributePresence.OPTIONAL, overview.getUnmatchedAttributes().get(0).getPresence());
	}

	private ConfigurationImportSummary importConfigurationFile(final String configuration,
	                                                           final String configurationToImport)
			throws BadConfigurationFileException {
		final ConfigurationImportParameters parameters = new ConfigurationImportParameters();
		parameters.setConfigurationsToImport(Set.of(configurationToImport));
		return configurationService.importConfigurations(getTestProject(), new MockMultipartFile(
				"configuration", "config.yaml", "text/yaml", configuration.getBytes(StandardCharsets.UTF_8)), parameters);
	}

	private List<DataAttribute> dataOnly(final AttributeImportOverview overview) {
		final Set<Integer> matched = new HashSet<>();
		overview.getMatchedAttributes().forEach(a -> matched.add(a.getIndex()));
		return overview.getDataAttributes().stream().filter(a -> !matched.contains(a.getIndex())).toList();
	}

	/**
	 * Ignores the given attributes of the data in the request by setting their presence.
	 * Adds configurations without type for attributes without configuration.
	 */
	private void ignore(final AttributeMatchingRequest request, final Integer... indices) {
		final List<ColumnConfiguration> attributes = new ArrayList<>();
		request.getAttributes().forEach(a -> attributes.add(AttributeMatcher.copy(a)));
		for (final int index : indices) {
			final ColumnConfiguration attribute = attributes.stream().filter(a -> a.getIndex() == index).findFirst()
			                                                .orElseGet(() -> {
				                                                final var added = new ColumnConfiguration(
						                                                index, null, null, null, new ArrayList<>());
				                                                attributes.add(added);
				                                                return added;
			                                                });
			attribute.setPresence(AttributePresence.IGNORED);
		}
		request.setAttributes(attributes);
	}

	private ColumnConfiguration findByName(final List<ColumnConfiguration> attributes, final String name) {
		return attributes.stream().filter(a -> name.equals(a.getName())).findFirst().orElseThrow();
	}

	private List<ColumnConfiguration> estimatedAttributes() {
		return new ArrayList<>(DataConfigurationTestHelper.generateEstimatedConfiguration().getConfigurations());
	}

	private ImportConfigurationDTO importConfiguration(final List<ColumnConfiguration> attributes,
	                                                  final AttributeMatchingStrategy matching,
	                                                  final HandleConfigOnlyStrategy configOnly,
	                                                  final HandleDataOnlyStrategy dataOnly) {
		final ImportConfigurationDTO dto = new ImportConfigurationDTO();
		dto.setAttributes(attributes);
		dto.setAttributeMatching(matching);
		dto.setHandleConfigOnly(configOnly);
		dto.setHandleDataOnly(dataOnly);
		return dto;
	}

	private List<String> names(final List<ColumnConfiguration> attributes) {
		return attributes.stream().map(ColumnConfiguration::getName).toList();
	}

	private List<Integer> indices(final List<ColumnConfiguration> attributes) {
		return attributes.stream().map(ColumnConfiguration::getIndex).toList();
	}
}
