package de.kiaim.cinnamon.test.platform.controller;

import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.model.configuration.data.attributes.RangeConfiguration;
import de.kiaim.cinnamon.model.configuration.data.attributes.StringPatternConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FhirBundleFileConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FhirJoinedResource;
import de.kiaim.cinnamon.model.configuration.data.file.FhirWideConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FileType;
import de.kiaim.cinnamon.model.data.IntegerData;
import de.kiaim.cinnamon.model.enumeration.DataSourceType;
import de.kiaim.cinnamon.model.enumeration.DataType;
import de.kiaim.cinnamon.platform.exception.ApiException;
import de.kiaim.cinnamon.platform.model.dto.DataConfigurationEstimation;
import de.kiaim.cinnamon.platform.model.entity.DataSetEntity;
import de.kiaim.cinnamon.platform.model.entity.ProjectEntity;
import de.kiaim.cinnamon.platform.model.enumeration.HoldOutSelector;
import de.kiaim.cinnamon.platform.model.enumeration.Mode;
import de.kiaim.cinnamon.platform.model.enumeration.RowSelector;
import de.kiaim.cinnamon.model.configuration.data.file.FileConfiguration;
import de.kiaim.cinnamon.platform.repository.DataSetRepository;
import de.kiaim.cinnamon.platform.service.ProjectService;
import de.kiaim.cinnamon.test.util.*;
import de.kiaim.cinnamon.test.platform.ControllerTest;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WithUserDetails("test_user")
@WithMockWebServer
class DataControllerTest extends ControllerTest {

	@Autowired ProjectService projectService;

	@Autowired DataSetRepository dataSetRepository;

	private MockWebServer mockBackEnd;

	@BeforeEach
	public void setUp() {
		projectService.setMode(testProject, Mode.EXPERT);
	}

	//━━━━━━━━━━━━━━━━━━━━━━━━━━━━ getDataSourceConfiguration ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

	@Test
	void getDataSourceConfigurationNotAvailable() throws Exception {
		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/file/source"))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode(ApiException.assembleErrorCode("1", "8", "10")));
	}

	@Test
	void getDataSourceConfiguration() throws Exception {
		postDataSource(DataSourceType.LOCAL);

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/file/source"))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{dataSourceType: 'LOCAL'}"));
	}

	//━━━━━━━━━━━━━━━━━━━━━━━━━━━━ postDataSourceConfiguration ━━━━━━━━━━━━━━━━━━━━━━━━━━━━

	@Test
	void postDataSourceConfigurationNoConfig() throws Exception {
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/source"))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode(ApiException.assembleErrorCode("3", "2", "1")))
		       .andExpect(validationError("dataSourceConfiguration", "Data source configuration must be present."));
	}

	@Test
	void postDataSourceConfigurationInvalidConfig() throws Exception {
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/source")
				                .param("dataSourceConfiguration", "{\"dataSourceType\": \"Invalid\"}"))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode(ApiException.assembleErrorCode("3", "2", "1")))
		       .andExpect(validationError("dataSourceConfiguration.dataSourceType", "Invalid value 'Invalid'. Possible values are: [LOCAL, FHIR_SERVER]"));
	}

	@Test
	void postDataSourceConfigurationMissingServer() throws Exception {
		var configuration = FileConfigurationTestHelper.generateDataSourceConfiguration(DataSourceType.FHIR_SERVER);
		configuration.setServer(null);
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/source")
				                .param("dataSourceConfiguration", objectMapper.writeValueAsString(configuration)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode(ApiException.assembleErrorCode("3", "2", "1")))
		       .andExpect(validationError("dataSourceConfiguration.server",
		                                  "Server configuration is required for FHIR server data source!"));
	}

	@Test
	void postDataSourceConfigurationMissingServerUrl() throws Exception {
		var configuration = FileConfigurationTestHelper.generateDataSourceConfiguration(DataSourceType.FHIR_SERVER);
		configuration.getServer().setUrl(null);
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/source")
				                .param("dataSourceConfiguration", objectMapper.writeValueAsString(configuration)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode(ApiException.assembleErrorCode("3", "2", "1")))
		       .andExpect(validationError("dataSourceConfiguration.server.url", "must not be blank"));
	}

	@Test
	void postDataSourceConfigurationLocalMissingServer() throws Exception {
		var configuration = FileConfigurationTestHelper.generateDataSourceConfiguration(DataSourceType.FHIR_SERVER);
		configuration.setDataSourceType(DataSourceType.LOCAL);
		configuration.getServer().setUrl(null);

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/source")
				                .param("dataSourceConfiguration", objectMapper.writeValueAsString(configuration)))
		       .andExpect(status().isOk());

		var project = getTestProject();
		var storedConfiguration = project.getOriginalData().getFile().getDataSourceConfiguration();
		assertNotNull(storedConfiguration);
		assertEquals(DataSourceType.LOCAL, storedConfiguration.getDataSourceType());
	}

	@Test
	void postDataSourceConfiguration() throws Exception {
		var configuration = FileConfigurationTestHelper.generateDataSourceConfiguration(DataSourceType.LOCAL);
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/source")
				                .param("dataSourceConfiguration",
									   objectMapper.writeValueAsString(configuration)))
		       .andExpect(status().isOk());

		var project = getTestProject();
		var storedConfiguration = project.getOriginalData().getFile().getDataSourceConfiguration();
		assertNotNull(storedConfiguration);
		assertEquals(DataSourceType.LOCAL, storedConfiguration.getDataSourceType());
	}

	@Test
	void postDataSourceConfigurationStoredData() throws Exception {
		postFile(false, false);
		storeData();

		var configuration = FileConfigurationTestHelper.generateDataSourceConfiguration(DataSourceType.FHIR_SERVER);
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/source")
				                .param("dataSourceConfiguration", objectMapper.writeValueAsString(configuration)))
		       .andExpect(status().isOk());

		var project = getTestProject();
		var storedConfiguration = project.getOriginalData().getFile().getDataSourceConfiguration();
		assertNotNull(storedConfiguration);
		assertEquals(DataSourceType.FHIR_SERVER, storedConfiguration.getDataSourceType());

		assertNull(project.getOriginalData().getFile().getFile());
		assertNull(project.getOriginalData().getDataSet());
	}

	@Test
	void postDataSourceConfigurationConfirmedData() throws Exception {
		postFile(false, false);
		storeData();
		confirmData();

		var configuration = FileConfigurationTestHelper.generateDataSourceConfiguration(DataSourceType.FHIR_SERVER);
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/source")
				                .param("dataSourceConfiguration", objectMapper.writeValueAsString(configuration)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode(ApiException.assembleErrorCode("1", "3", "4")));

		var project = getTestProject();
		var storedConfiguration = project.getOriginalData().getFile().getDataSourceConfiguration();
		assertNotNull(storedConfiguration);
		assertEquals(DataSourceType.LOCAL, storedConfiguration.getDataSourceType());
	}

	//━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━ retrieveFile ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

	@Test
	void retrieveFile() throws Exception {
		// Prepare the data source
		var configuration = FileConfigurationTestHelper.generateDataSourceConfiguration(DataSourceType.FHIR_SERVER);
		var url = mockBackEnd.url("/fhir/Observation").toString();
		configuration.getServer().setUrl(url);
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/source")
				                .param("dataSourceConfiguration", objectMapper.writeValueAsString(configuration)))
		       .andExpect(status().isOk());

		// Start the test
		var bundle = ResourceHelper.loadFhirBundleAsString();
		mockBackEnd.enqueue(new MockResponse.Builder()
				                    .addHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
				                    .code(200)
				                    .body(bundle)
				                    .build());

		mockMvc.perform(post("/api/project/" + testProject.getExternalId() + "/data/file/retrieve"))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{name: 'fhir_bundle.json', type: null, numberOfAttributes: 0}"));

		RecordedRequest recordedRequest = mockBackEnd.takeRequest(1, TimeUnit.SECONDS);
		assertEquals("GET", recordedRequest.getMethod());
		assertEquals(url, recordedRequest.getUrl().toString());

		var project = getTestProject();
		var file = project.getOriginalData().getFile().getFile();
		assertNotNull(file);
		assertEquals(bundle, file.getLobString());
	}

	@Test
	void retrieveFileNoDataSource() throws Exception {
		mockMvc.perform(post("/api/project/" + testProject.getExternalId() + "/data/file/retrieve"))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode(ApiException.assembleErrorCode("1", "8", "10")))
		       .andExpect(errorMessage("Retrieving the file requires the data source configuration to be available!"));
	}

	@Test
	void retrieveFileLocalDataSource() throws Exception {
		postDataSource(DataSourceType.LOCAL);
		mockMvc.perform(post("/api/project/" + testProject.getExternalId() + "/data/file/retrieve"))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode(ApiException.assembleErrorCode("1", "8", "11")))
		       .andExpect(errorMessage("Failed to retrieve the file! The data source is set to be a local file."));
	}

	//━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━ getFile ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

	@Test
	void getFile() throws Exception {
		postFile(false, false);

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/file"))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{name: 'file.csv', type: 'CSV', numberOfAttributes: 6}"));
	}

	@Test
	void getFileNoFile() throws Exception {
		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/file"))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{name: null, type: null, numberOfAttributes: 0}"));
	}

	//━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━ uploadFile ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

	@Test
	void postFile() throws Exception {
		MockMultipartFile file = ResourceHelper.loadCsvFile();
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file")
				                .file(file))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{name: 'file.csv', type: null, numberOfAttributes: 0}"));

		var project = getTestProject();
		var dataSource = project.getOriginalData().getFile().getDataSourceConfiguration();
		assertNotNull(dataSource);
		assertEquals(DataSourceType.LOCAL, dataSource.getDataSourceType());

		assertNotNull(project.getOriginalData().getFile().getFile());
	}

	@Test
	void postFileConfiguration() throws Exception {
		FileConfiguration fileConfiguration = FileConfigurationTestHelper.generateFileConfiguration();
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/configuration")
				                .param("fileConfiguration", objectMapper.writeValueAsString(fileConfiguration)))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{name: null, type: 'CSV', numberOfAttributes: 0}"));
	}

	@Test
	void postFileAndFileConfiguration() throws Exception {
		postFile(false, false);
	}

	@Test
	void postFileMissingFile() throws Exception {
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file"))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Request validation failed"))
		       .andExpect(validationError("file", "Data must be present!"));
	}

	//━━━━━━━━━━━━━━━━━━━━━━━━━━━━━ estimateFileConfiguration ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

	@Test
	void estimateFileConfigurationCsv() throws Exception {
		postFile(false, false);

		mockMvc.perform(post("/api/project/" + testProject.getExternalId() + "/data/file/estimation"))
		       .andExpect(status().isOk());

		var project = getTestProject();
		assertNotNull(project.getOriginalData().getFile().getCompatibility());
		assertNotNull(project.getOriginalData().getFile().getFileConfiguration());
	}

	@Test
	void estimateFileConfigurationNoFile() throws Exception {
		mockMvc.perform(post("/api/project/" + testProject.getExternalId() + "/data/file/estimation"))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode(ApiException.assembleErrorCode("1", "8", "2")));
	}

	//━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━ uploadFileConfiguration ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

	@Test
	void postFileConfigurationMissingFileConfiguration() throws Exception {
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/configuration"))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Request validation failed"))
		       .andExpect(validationError("fileConfiguration", "File Configuration must be present!"));
	}

	@Test
	void postFileConfigurationWrongFileConfiguration() throws Exception {
		FileConfiguration fileConfiguration = FileConfigurationTestHelper.generateFileConfiguration();
		fileConfiguration.setCsvFileConfiguration(null);

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/configuration")
				                .param("fileConfiguration",
				                       objectMapper.writeValueAsString(fileConfiguration)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Request validation failed"))
		       .andExpect(validationError("fileConfiguration.csvFileConfiguration",
		                                  "CSV file configuration must be set for CSV files!"));
	}

	@Test
	void postFileConfigurationInvalidFileConfiguration() throws Exception {
		FileConfiguration fileConfiguration = FileConfigurationTestHelper.generateFileConfiguration();
		fileConfiguration.getCsvFileConfiguration().setColumnSeparator(null);

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/configuration")
				                .param("fileConfiguration",
				                       objectMapper.writeValueAsString(fileConfiguration)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Request validation failed"))
		       .andExpect(validationError("fileConfiguration.csvFileConfiguration.columnSeparator",
		                                  "Column separator must be present"));
	}

	@Test
	void postFileConfigurationInvalidFhirBundleConfiguration() throws Exception {
		FileConfiguration fileConfiguration = new FileConfiguration();
		fileConfiguration.setFileType(FileType.FHIR_BUNDLE);
		fileConfiguration.setFhirBundleFileConfiguration(new FhirBundleFileConfiguration());

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/configuration")
				                .param("fileConfiguration",
				                       objectMapper.writeValueAsString(fileConfiguration)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Request validation failed"))
		       .andExpect(validationError("fileConfiguration.fhirBundleFileConfiguration.resourceType",
		                                  "Resource type must be present"));
	}

	@Test
	void postFileConfigurationWideFhirBundle() throws Exception {
		FileConfiguration fileConfiguration = new FileConfiguration();
		fileConfiguration.setFileType(FileType.FHIR_BUNDLE);
		fileConfiguration.setFhirBundleFileConfiguration(new FhirBundleFileConfiguration(new FhirWideConfiguration(
				new ArrayList<>(List.of(new FhirJoinedResource("Observation", 5, "effectiveDateTime"))))));

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/configuration")
				                .param("fileConfiguration",
				                       objectMapper.writeValueAsString(fileConfiguration)))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{name: null, type: 'FHIR_BUNDLE', numberOfAttributes: 0}"));

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/file/configuration"))
		       .andExpect(status().isOk())
		       .andExpect(content().json("""
				                                 {fileType: 'FHIR_BUNDLE', fhirBundleFileConfiguration: {
				                                   layout: 'WIDE',
				                                   wideConfiguration: {joinedResources: [
				                                     {resourceType: 'Observation', maxCount: 5, sortPath: 'effectiveDateTime'}
				                                   ]}
				                                 }}"""));
	}

	@Test
	void postFileConfigurationWideFhirBundleUnsupportedResourceType() throws Exception {
		FileConfiguration fileConfiguration = new FileConfiguration();
		fileConfiguration.setFileType(FileType.FHIR_BUNDLE);
		fileConfiguration.setFhirBundleFileConfiguration(new FhirBundleFileConfiguration(new FhirWideConfiguration(
				new ArrayList<>(List.of(new FhirJoinedResource("Observation", 5),
				                        new FhirJoinedResource("Practitioner", 1))))));

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/configuration")
				                .param("fileConfiguration",
				                       objectMapper.writeValueAsString(fileConfiguration)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode("PLATFORM_1_22_1"));

		assertNull(getTestProject().getOriginalData().getFile().getFileConfiguration(),
		           "The rejected file configuration must not be stored");
	}

	@Test
	void postFileConfigurationOtherInvalidFileConfiguration() throws Exception {
		FileConfiguration fileConfiguration = FileConfigurationTestHelper.generateFileConfiguration();
		fileConfiguration.setFhirBundleFileConfiguration(new FhirBundleFileConfiguration());

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/configuration")
				                .param("fileConfiguration",
				                       objectMapper.writeValueAsString(fileConfiguration)))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{name: null, type: 'CSV', numberOfAttributes: 0}"));
	}

	@Test
	void estimateDatatypesMissingFileName() throws Exception {
		ClassLoader classLoader = getClass().getClassLoader();
		MockMultipartFile file = new MockMultipartFile("file", null, null,
		                                               classLoader.getResourceAsStream("test.csv"));
		FileConfiguration fileConfiguration = FileConfigurationTestHelper.generateFileConfiguration();

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file")
				                .file(file)
				                .param("fileConfiguration", objectMapper.writeValueAsString(fileConfiguration)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Missing filename"));
	}

	@Test
	void estimateDatatypesMissingFileExtension() throws Exception {
		ClassLoader classLoader = getClass().getClassLoader();
		MockMultipartFile file = new MockMultipartFile("file", "file", null,
		                                               classLoader.getResourceAsStream("test.csv"));
		FileConfiguration fileConfiguration = FileConfigurationTestHelper.generateFileConfiguration();

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file")
				                .file(file)
				                .param("fileConfiguration", objectMapper.writeValueAsString(fileConfiguration)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Missing file extension"));
	}

	@Test
	void estimateConfiguration() throws Exception {
		postFile(false, false);

		final String result = mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/estimation"))
		                             .andExpect(status().isOk())
		                             .andReturn().getResponse().getContentAsString();

		final DataConfigurationEstimation estimation = objectMapper.readValue(result, DataConfigurationEstimation.class);

		final DataConfiguration expectedConfiguration = DataConfigurationTestHelper.generateEstimatedConfiguration();
		assertEquals(expectedConfiguration, estimation.getDataConfiguration(), "Returned configuration is wrong!");

		float[] expectedConfidences = {1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f};
		assertArrayEquals(expectedConfidences, estimation.getConfidences());
	}

	@Test
	void estimateConfigurationNoFile() throws Exception {
		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/estimation"))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Estimating the data configuration requires the file for the dataset to be selected!"));
	}

	@Test
	void storeConfigJson() throws Exception {
		final String jsonConfiguration = DataConfigurationTestHelper.generateDataConfigurationAsJson();
		testStoreConfig(jsonConfiguration);
	}

	@Test
	void storeConfigYaml() throws Exception {
		final String yamlConfiguration = DataConfigurationTestHelper.generateDataConfigurationAsYaml();
		testStoreConfig(yamlConfiguration);
	}

	@Test
	void storeConfigUndefinedDataType() throws Exception {
		var configuration = DataConfigurationTestHelper.generateDataConfiguration();
		configuration.getConfigurations().get(0).setType(DataType.UNDEFINED);
		var string = jsonMapper.writeValueAsString(configuration);
		testStoreConfig(string);
	}

	@Test
	void storeConfigDuplicateName() throws Exception {
		postFile();

		var configuration = DataConfigurationTestHelper.generateDataConfiguration();
		var name = configuration.getConfigurations().get(0).getName();
		configuration.getConfigurations().get(1).setName(name);
		var string = jsonMapper.writeValueAsString(configuration);

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data")
				                .param("configuration", string))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Request validation failed"))
		       .andExpect(errorCode(ApiException.assembleErrorCode("3", "2", "1")))
		       .andExpect(validationError("configuration.configurations[0].name", "All column names must be unique!"))
		       .andExpect(validationError("configuration.configurations[1].name", "All column names must be unique!"));
	}

	@Test
	void storeConfigDuplicateIndex() throws Exception {
		postFile();

		var configuration = DataConfigurationTestHelper.generateDataConfiguration();
		var index = configuration.getConfigurations().get(0).getIndex();
		configuration.getConfigurations().get(1).setIndex(index);
		var string = jsonMapper.writeValueAsString(configuration);

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data")
				                .param("configuration", string))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Request validation failed"))
		       .andExpect(errorCode(ApiException.assembleErrorCode("3", "2", "1")))
		       .andExpect(validationError("configuration.configurations[0].index", "All column indices must be unique!"))
		       .andExpect(validationError("configuration.configurations[1].index", "All column indices must be unique!"));
	}

	@Test
	void storeConfigInvalidFhirColumns() throws Exception {
		postFhirFile();
		estimateDataConfiguration();

		var project = getTestProject();
		var configuration = project.getOriginalData().getDataSet().getDataConfiguration();
		configuration.getConfigurations().get(3).setName("invalid");
		var string = jsonMapper.writeValueAsString(configuration);

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data")
				                .param("configuration", string))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Attribute number 4 with name 'invalid' does not match the column name of the FHIR bundle 'Observation.meta.source'"))
		       .andExpect(errorCode(ApiException.assembleErrorCode("1", "9", "3")));
	}

	@Test
	void storeDataUndefinedDataType() throws Exception {
		var configuration = DataConfigurationTestHelper.generateDataConfiguration();
		configuration.getConfigurations().get(0).setType(DataType.UNDEFINED);
		var string = jsonMapper.writeValueAsString(configuration);

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data")
				                .param("configuration", string))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Request validation failed"))
		       .andExpect(errorCode(ApiException.assembleErrorCode("3", "2", "1")));
	}

	@Test
	void storeDataMissingDateFormat() throws Exception {
		var configuration = DataConfigurationTestHelper.generateDataConfiguration();
		configuration.getConfigurations().get(1).getConfigurations().clear();
		var string = jsonMapper.writeValueAsString(configuration);

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data").param("configuration", string))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Request validation failed"))
		       .andExpect(errorCode(ApiException.assembleErrorCode("3", "2", "1")))
		       .andExpect(validationError("configuration.configurations[1].configurations",
		                                  "The format must be provided for Date attributes!"));
	}

	@Test
	void storeDataRangeMismatch() throws Exception {
		var configuration = DataConfigurationTestHelper.generateDataConfiguration();
		var range = new RangeConfiguration(new IntegerData(1), new IntegerData(10));
		configuration.getConfigurations().get(1).getConfigurations().add(range);
		var string = jsonMapper.writeValueAsString(configuration);

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data").param("configuration", string))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Request validation failed"))
		       .andExpect(errorCode(ApiException.assembleErrorCode("3", "2", "1")))
		       .andExpect(validationError("configuration.configurations[1]",
		                                  "Could not convert 'minValue' and 'maxValue' of RangeConfiguration because of an invalid format!"));
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	@DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
	void storeDataAndDeleteData() throws Exception {
		postFileAndFileConfiguration();

		final DataConfiguration configuration = DataConfigurationTestHelper.generateDataConfiguration();

		String result = mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data")
				                                .param("configuration",
				                                       objectMapper.writeValueAsString(configuration)))
		                       .andExpect(status().isOk())
		                       .andReturn().getResponse().getContentAsString();

		final long dataSetId = assertDoesNotThrow(() -> Long.parseLong(result.trim()));
		final DataSetEntity dataSetEntity = dataSetRepository.findById(dataSetId).get();

		assertTrue(existsTable(dataSetId), "Table could not be found!");
		assertEquals(2, countEntries(dataSetId), "Number of entries wrong!");
		assertTrue(existsDataSet(dataSetId), "Configuration has not been persisted!");
		assertEquals(dataSetId, dataSetEntity.getId(), "User has been associated with the wrong dataset!");
		assertTrue(dataSetEntity.isStoredData(), "Flag that the data is stored should be true!");
		assertFalse(dataSetEntity.isConfirmedData(), "Flag that the data is confirmed should be false!");

		mockMvc.perform(MockMvcRequestBuilders.delete("/api/project/" + testProject.getExternalId() + "/reset")
		                                      .contentType(MediaType.APPLICATION_JSON_VALUE))
		       .andExpect(status().isOk());

		assertFalse(existsTable(dataSetId), "Table should be deleted!");

		final Optional<DataSetEntity> deletedDataSet = dataSetRepository.findById(dataSetId);
		assertFalse(deletedDataSet.isPresent(), "Dataset should have been deleted!");
	}

	@Test
	void storeDataAndUpdateConfig() throws Exception {
		postFileAndFileConfiguration();

		final DataConfiguration configuration = DataConfigurationTestHelper.generateDataConfiguration();
		var result = mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data")
				                             .param("configuration",
				                                    objectMapper.writeValueAsString(configuration)))
		                    .andExpect(status().isOk())
		                    .andReturn().getResponse().getContentAsString();
		final long dataSetId = assertDoesNotThrow(() -> Long.parseLong(result.trim()));
		final DataSetEntity dataset = dataSetRepository.findById(dataSetId).get();

		final DataConfiguration configurationUpdate = DataConfigurationTestHelper.generateDataConfiguration("[0-9]*");
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/configuration")
				                .param("configuration", objectMapper.writeValueAsString(configurationUpdate)))
		       .andExpect(status().isBadRequest());

		assertTrue(dataset.isStoredData(), "Dataset should have been deleted!");
	}

	@Test
	void storeDataNoFile() throws Exception {
		final DataConfiguration configuration = DataConfigurationTestHelper.generateDataConfiguration();
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data")
				                .param("configuration",
				                       objectMapper.writeValueAsString(configuration)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Storing the dataset requires the file for the dataset to be selected!"));
	}

	@Test
	void storeDataTooManyColumns() throws Exception {
		// Set up and upload the file
		final String fileContent = """
		                           column0_boolean,column1_date,column2_date_time,column3_decimal,column4_integer,column5_string
		                           true,2023-11-20,2023-11-20T12:50:27.123456,4.2,42,Hello World!,+1
		                           false,2023-11-20,2023-11-20T12:50:27.123456,2.4,24,Bye World!,+1,+2
		                           """;
		final MockMultipartFile file = new MockMultipartFile("file", "file.csv", "text/csv", fileContent.getBytes());
		final FileConfiguration fileConfiguration = FileConfigurationTestHelper.generateFileConfiguration();

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file")
				                .file(file))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{name: 'file.csv', type: null, numberOfAttributes: 0}"));
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/configuration")
				                .param("fileConfiguration", objectMapper.writeValueAsString(fileConfiguration)))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{name: 'file.csv', type: 'CSV', numberOfAttributes: 6}"));

		// Store the file
		final DataConfiguration configuration = DataConfigurationTestHelper.generateDataConfiguration();
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data")
				                .param("configuration",
				                       objectMapper.writeValueAsString(configuration)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode("PLATFORM_1_13_2"))
		       .andExpect(errorMessage("The row 1 contains too many values: expected 6, but got 7!"));
	}

	@Test
	void storeDataMissingColumns() throws Exception {
		// Set up and upload the file
		final String fileContent = """
		                           column0_boolean,column1_date,column2_date_time,column3_decimal,column4_integer,column5_string
		                           true,2023-11-20,2023-11-20T12:50:27.123456,4.2,42
		                           false,2023-11-20,2023-11-20T12:50:27.123456,2.4
		                           """;
		final MockMultipartFile file = new MockMultipartFile("file", "file.csv", "text/csv", fileContent.getBytes());
		final FileConfiguration fileConfiguration = FileConfigurationTestHelper.generateFileConfiguration();

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file")
				                .file(file))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{name: 'file.csv', type: null, numberOfAttributes: 0}"));
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/file/configuration")
				                .param("fileConfiguration", objectMapper.writeValueAsString(fileConfiguration)))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{name: 'file.csv', type: 'CSV', numberOfAttributes: 6}"));

		// Store the file
		final DataConfiguration configuration = DataConfigurationTestHelper.generateDataConfiguration();
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data")
				                .param("configuration",
				                       objectMapper.writeValueAsString(configuration)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode("PLATFORM_1_13_1"))
		       .andExpect(errorMessage("The row 1 contains too few values: expected 6, but got 5!"));
	}

	@Test
	void confirmDataAndDeleteData() throws Exception {
		final Long dataSetId = postData(false);

		mockMvc.perform(post("/api/project/" + testProject.getExternalId() + "/data/confirm"))
		       .andExpect(status().isOk());

		final DataSetEntity dataSetEntity = dataSetRepository.findById(dataSetId).get();
		assertTrue(dataSetEntity.isConfirmedData(), "Flag that the data is confirmed should be true!");

		mockMvc.perform(MockMvcRequestBuilders.delete("/api/project/" + testProject.getExternalId() + "/reset")
		                                      .contentType(MediaType.APPLICATION_JSON_VALUE))
		       .andExpect(status().isOk());

		final Optional<DataSetEntity> deletedDataSet = dataSetRepository.findById(dataSetId);
		assertFalse(deletedDataSet.isPresent(), "Dataset should have been deleted!");
	}

	@Test
	void confirmDataAndUpdateConfig() throws Exception {
		postFileAndFileConfiguration();

		final DataConfiguration configuration = DataConfigurationTestHelper.generateDataConfiguration();
		var result = mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data")
				                             .param("configuration",
				                                    objectMapper.writeValueAsString(configuration)))
		                    .andExpect(status().isOk())
		                    .andReturn().getResponse().getContentAsString();
		final long dataSetId = assertDoesNotThrow(() -> Long.parseLong(result.trim()));
		final DataSetEntity dataset = dataSetRepository.findById(dataSetId).get();

		mockMvc.perform(post("/api/project/" + testProject.getExternalId() + "/data/confirm"))
		       .andExpect(status().isOk());

		assertTrue(dataset.isConfirmedData(), "Dataset should have been confirmed!");

		final DataConfiguration configurationUpdate = DataConfigurationTestHelper.generateDataConfiguration("[0-9]*");
		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/configuration")
				                .param("configuration",
				                       objectMapper.writeValueAsString(
						                       configurationUpdate)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("The data has already been stored!"));
	}

	@Test
	void loadConfigYaml() throws Exception {
		postData();

		mockMvc.perform(MockMvcRequestBuilders.get("/api/project/" + testProject.getExternalId() + "/data/configuration")
		                                      .accept(MediaType.APPLICATION_YAML)
		                                      .param("selector", "original"))
		       .andExpect(status().isOk())
		       .andExpect(
				       content().string(DataConfigurationTestHelper.generateDataConfigurationAsYaml()));
	}

	@Test
	void loadConfigJson() throws Exception {
		postData();

		mockMvc.perform(MockMvcRequestBuilders.get("/api/project/" + testProject.getExternalId() + "/data/configuration")
		                                      .accept(MediaType.APPLICATION_JSON)
		                                      .param("selector", "original"))
		       .andExpect(status().isOk())
		       .andExpect(content().string(DataConfigurationTestHelper.generateDataConfigurationAsJson()));
	}

	@Test
	void getDataInfo() throws Exception {
		postData();

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/info")
				                .param("selector", "original"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{numberRows: 3, numberInvalidRows:  1, hasHoldOutSplit: false, numberHoldOutRows: 0, " +
				       "numberInvalidHoldOutRows: 0, numberRetainedRows: null, " +
				       "dataConfigurationInfo: {numberColumns:  6, numberNumericColumns: 2, numberCategoricalColumns: 2, numberDateColumns: 2}}"));
	}

	@Test
	void getDataInfoNoData() throws Exception {
		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/info")
				                .param("selector", "original"))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("The project '" + testProject.getId() + "' does not contain an original data set!"));
	}

	// ================================================================================================================
	// region generateHoldOutSplit()
	// ================================================================================================================

	@Test
	void generateHoldOutSplit() throws Exception {
		final float holdOutPercentage = 0.5f;

		postData(false);

		mockMvc.perform(post("/api/project/" + testProject.getExternalId() + "/data/hold-out")
				                .param("holdOutPercentage", String.valueOf(holdOutPercentage)))
		       .andExpect(status().isOk());

		final ProjectEntity project = getTestProject();
		assertTrue(project.getOriginalData().isHasHoldOut(), "Hold-out split should have been generated!");
		assertEquals(holdOutPercentage, project.getOriginalData().getDatasetConfiguration().getHoldOutSplitPercentage(),
		             "Hold-out percentage not set correctly!");

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data")
				                .param("selector", "original")
				                .param("holdOutSelector", HoldOutSelector.HOLD_OUT.name())
				                .accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk())
				.andExpect(content().json("{data: [[false,'2023-11-20','2023-11-20T12:50:27.123456',2.4,24,'Bye World!']]}"));

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data")
				                .param("selector", "original")
				                .param("holdOutSelector", HoldOutSelector.NOT_HOLD_OUT.name())
				                .accept(MediaType.APPLICATION_JSON))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{data: [[true,'2023-11-20','2023-11-20T12:50:27.123456',4.2,42,'Hello World!']]}"));

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data")
				                .param("selector", "original")
				                .param("holdOutSelector", HoldOutSelector.ALL.name())
				                .accept(MediaType.APPLICATION_JSON))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{data: [[false,'2023-11-20','2023-11-20T12:50:27.123456',2.4,24,'Bye World!'],[true,'2023-11-20','2023-11-20T12:50:27.123456',4.2,42,'Hello World!']]}"));
	}

	@Test
	void generateHoldOutSplitInvalidPercentageBig() throws Exception {
		postData(false);

		mockMvc.perform(post("/api/project/" + testProject.getExternalId() + "/data/hold-out")
				                .param("holdOutPercentage", String.valueOf(1.3)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode("PLATFORM_3_2_1"))
		       .andExpect(errorMessage("Request validation failed"))
		       .andExpect(validationError("holdOutPercentage", "Value must be between 0.0 and 1.0"));
	}

	@Test
	void generateHoldOutSplitInvalidPercentageNegative() throws Exception {
		postData(false);

		mockMvc.perform(post("/api/project/" + testProject.getExternalId() + "/data/hold-out")
				                .param("holdOutPercentage", String.valueOf(-0.01)))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorCode("PLATFORM_3_2_1"))
		       .andExpect(errorMessage("Request validation failed"))
		       .andExpect(validationError("holdOutPercentage", "Value must be between 0.0 and 1.0"));
	}

	// ================================================================================================================
	// endregion
	// ================================================================================================================

	// ================================================================================================================
	// region loadDataSet()
	// ================================================================================================================

	@Test
	void loadDataSet() throws Exception {
		postData();

		mockMvc.perform(MockMvcRequestBuilders.get("/api/project/" + testProject.getExternalId() + "/data")
		                                      .accept(MediaType.APPLICATION_YAML)
		                                      .param("selector", "original")
		                                      .param("includeErrors", "false"))
		       .andExpect(status().isOk())
		       .andExpect(content().string(DataSetTestHelper.generateDataSetAsYaml()));
	}

	@Test
	void loadDataSetJson() throws Exception {
		postData();

		mockMvc.perform(MockMvcRequestBuilders.get("/api/project/" + testProject.getExternalId() + "/data")
		                                      .accept(MediaType.APPLICATION_JSON)
		                                      .param("selector", "original")
		                                      .param("includeErrors", "false"))
		       .andExpect(status().isOk())
		       .andExpect(content().string(DataSetTestHelper.generateDataSetAsJson()));
	}

	@Test
	void loadDataSetNoDataSet() throws Exception {
		mockMvc.perform(MockMvcRequestBuilders.get("/api/project/" + testProject.getExternalId() + "/data")
		                                      .param("selector", "original"))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage(
				       "The project '" + testProject.getId() + "' does not contain an original data set!"));
	}

	@WithAnonymousUser
	@Test
	void loadDataSetNoPermissions() throws Exception {
		mockMvc.perform(MockMvcRequestBuilders.get("/api/project/" + testProject.getExternalId() + "/data")
		                                      .param("selector", "original"))
		       .andExpect(status().isUnauthorized());
	}

	@Test
	void loadDataSetColumns() throws Exception {
		postData();

		mockMvc.perform(MockMvcRequestBuilders.get("/api/project/" + testProject.getExternalId() + "/data")
		                                      .accept(MediaType.APPLICATION_YAML)
		                                      .param("selector", "original")
		                                      .param("includeErrors", "false")
		                                      .param("columns", "column4_integer,column0_boolean"))
		       .andExpect(status().isOk())
		       .andExpect(content().string(DataSetTestHelper.generateDataSetColumnsAsYaml()));
	}

	@Test
	void loadDataSetInvalidColumns() throws Exception {
		postData();

		mockMvc.perform(MockMvcRequestBuilders.get("/api/project/" + testProject.getExternalId() + "/data")
		                                      .param("selector", "original")
		                                      .param("columns", "invalid1,column4_integer,invalid2"))
		       .andExpect(status().isBadRequest())
		       .andExpect(errorMessage("Data set does not contain columns with names: 'invalid1', 'invalid2'"));
	}

	@Test
	void loadDataSetEncoding() throws Exception {
		postData(true);

		final String defaultNullEncoding = "N/A";
		final String formatErrorEncoding = ":(";

		mockMvc.perform(MockMvcRequestBuilders.get("/api/project/" + testProject.getExternalId() + "/data")
		                                      .accept(MediaType.APPLICATION_YAML)
		                                      .param("selector", "original")
		                                      .param("includeErrors", "false")
		                                      .param("defaultNullEncoding", defaultNullEncoding)
		                                      .param("formatErrorEncoding", formatErrorEncoding))
		       .andExpect(status().isOk())
		       .andExpect(
				       content().string(DataSetTestHelper.generateDataSetAsYaml(wrapInQuotes(defaultNullEncoding),
				                                                                wrapInQuotes(formatErrorEncoding))));
	}

	@Test
	void loadDataSetEncodingJson() throws Exception {
		postData(true);

		final String defaultNullEncoding = "N/A";
		final String formatErrorEncoding = ":(";

		mockMvc.perform(MockMvcRequestBuilders.get("/api/project/" + testProject.getExternalId() + "/data")
		                                      .accept(MediaType.APPLICATION_JSON)
		                                      .param("selector", "original")
		                                      .param("includeErrors", "false")
		                                      .param("defaultNullEncoding", defaultNullEncoding)
		                                      .param("formatErrorEncoding", formatErrorEncoding))
		       .andExpect(status().isOk())
		       .andExpect(content().string(DataSetTestHelper.generateDataSetAsJson(true,
		                                                                           wrapInQuotes(defaultNullEncoding),
		                                                                           wrapInQuotes(formatErrorEncoding))));
	}

	// ================================================================================================================
	// endregion loadDataSet()
	// ================================================================================================================

	@Test
	void loadDataSetEncodingNull() throws Exception {
		postData(true);

		final String defaultNullEncoding = "N/A";

		mockMvc.perform(MockMvcRequestBuilders.get("/api/project/" + testProject.getExternalId() + "/data")
		                                      .accept(MediaType.APPLICATION_YAML)
		                                      .param("selector", "original")
		                                      .param("includeErrors", "false")
		                                      .param("defaultNullEncoding", defaultNullEncoding)
		                                      .param("formatErrorEncoding", "$null"))
		       .andExpect(status().isOk())
		       .andExpect(content().string(DataSetTestHelper.generateDataSetAsYaml(wrapInQuotes(defaultNullEncoding),
		                                                                           "null")));
	}

	@Test
	void loadDataSetEncodingValue() throws Exception {
		postData(true);

		final String defaultNullEncoding = "N/A";

		mockMvc.perform(MockMvcRequestBuilders.get("/api/project/" + testProject.getExternalId() + "/data")
		                                      .accept(MediaType.APPLICATION_YAML)
		                                      .param("selector", "original")
		                                      .param("includeErrors", "false")
		                                      .param("defaultNullEncoding", defaultNullEncoding)
		                                      .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(content().string(DataSetTestHelper.generateDataSetAsYaml(wrapInQuotes(defaultNullEncoding),
		                                                                           wrapInQuotes("forty two"))));
	}

	@Test
	void loadDataSetTransformationErrors() throws Exception {
		postData(true);

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data")
				                .accept(MediaType.APPLICATION_JSON)
				                .param("selector", "original"))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.dataConfiguration").exists())
		       .andExpect(content().json(
				       "{data: [[true,'2023-11-20','2023-11-20T12:50:27.123456',4.2,42,'Hello World!'],[false,'2023-11-20','2023-11-20T12:50:27.123456',2.4,24,'Bye World!'],[true,'2023-11-20',null,4.2,null,'Hello World!']]," +
				       "transformationErrors: [{index: 2, dataTransformationErrors: [{index: 2, errorType: 'MISSING_VALUE', rawValue: ''},{index: 4, errorType: 'FORMAT_ERROR', rawValue: 'forty two'}]}]}"));
	}

	@Test
	void loadDataSetTransformationErrorsColumns() throws Exception {
		postData(true);

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data")
				                .accept(MediaType.APPLICATION_JSON)
				                .param("selector", "original")
				                .param("columns", "column4_integer,column0_boolean"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{data: [[42,true],[24,false],[null,true]]," +
				       "transformationErrors: [{index: 2, dataTransformationErrors: [{index: 0, errorType: 'FORMAT_ERROR', rawValue: 'forty two'}]}]}"))
		       .andExpect(jsonPath("$.transformationErrors[0].dataTransformationErrors.length()").value(1));
	}

	@Test
	void loadDataSetWithoutTransformationErrors() throws Exception {
		postData(true);

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data")
				                .accept(MediaType.APPLICATION_JSON)
				                .param("selector", "original")
				                .param("includeErrors", "false")
				                .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.data[2][4]").value("forty two"))
		       .andExpect(jsonPath("$.transformationErrors").doesNotExist());
	}

	@Test
	void loadTransformationResultPage() throws Exception {
		postData();

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/transformationResult/page")
				                .param("selector", "original")
				                .param("page", "2")
				                .param("perPage", "1"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{'data':[[false,'2023-11-20','2023-11-20T12:50:27.123456',2.4,24,'Bye World!']],'transformationErrors':[],'rowNumbers':[1],'page':2,'perPage':1,total:3,'totalPages':3}"));
	}

	@Test
	void loadTransformationResultPageAlternateDat() throws Exception {
		postDataAlternative();

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/transformationResult/page")
				                .param("selector", "original")
				                .param("page", "2")
				                .param("perPage", "1"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{'data':[[false,'20.11.2023','20.11.2023 12:50:27',2.4,24,'Bye World!']],'transformationErrors':[],'rowNumbers':[1],'page':2,'perPage':1,total:3,'totalPages':3}"));
	}

	@Test
	void loadTransformationResultPageWithErrors() throws Exception {
		postData();

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/transformationResult/page")
				                .param("selector", "original")
				                .param("page", "2")
				                .param("perPage", "2"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{'data':[[true,'2023-11-20',null,4.2,null,'Hello World!']],'transformationErrors':[{'index':0,'dataTransformationErrors':[{'index':2,'errorType':'MISSING_VALUE',rawValue:''},{'index':4,'errorType':'FORMAT_ERROR',rawValue:'forty two'}]}],'rowNumbers':[2],'page':2,'perPage':2,total:3,'totalPages':2}"));
	}

	@Test
	void loadTransformationResultPageEncodedErrors() throws Exception {
		postData();

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/transformationResult/page")
				                .param("selector", "original")
				                .param("page", "3")
				                .param("perPage", "1")
				                .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{'data':[[true,'2023-11-20',null,4.2,'forty two','Hello World!']],'transformationErrors':[{'index':0,'dataTransformationErrors':[{'index':2,'errorType':'MISSING_VALUE',rawValue:''},{'index':4,'errorType':'FORMAT_ERROR',rawValue:'forty two'}]}],'rowNumbers':[2],'page':3,'perPage':1,total:3,'totalPages':3}"));
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	@DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
	void loadTransformationResultPageSelectErrors() throws Exception {
		postData();

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/transformationResult/page")
				                .param("selector", "original")
				                .param("page", "1")
				                .param("perPage", "2")
				                .param("rowSelector", RowSelector.ERRORS.name())
				                .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{'data':[[true,'2023-11-20',null,4.2,'forty two','Hello World!']],'transformationErrors':[{'index':0,'dataTransformationErrors':[{'index':2,'errorType':'MISSING_VALUE',rawValue:''},{'index':4,'errorType':'FORMAT_ERROR',rawValue:'forty two'}]}],'rowNumbers':[2],'page':1,'perPage':2,total:1,'totalPages':1}"));
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	@DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
	void loadTransformationResultPageSelectValid() throws Exception {
		postData();

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/transformationResult/page")
				                .param("selector", "original")
				                .param("page", "1")
				                .param("perPage", "1")
				                .param("rowSelector", RowSelector.VALID.name())
				                .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{'data':[[true,'2023-11-20','2023-11-20T12:50:27.123456',4.2,42,'Hello World!']],'transformationErrors':[],'rowNumbers':[0],'page':1,'perPage':1,total:2,'totalPages':2}"));
	}

	@Test
	void loadTransformationResultPageSelectColumn() throws Exception {
		postData();

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/transformationResult/page")
				                .param("selector", "original")
				                .param("page", "1")
				                .param("perPage", "10")
				                .param("columns", "column4_integer")
				                .param("rowSelector", RowSelector.ALL.name())
				                .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{'data':[[42],[24],['forty two']],'transformationErrors':[{'index':2,'dataTransformationErrors':[{'index':0,'errorType':'FORMAT_ERROR',rawValue:'forty two'}]}],'rowNumbers':[0,1,2],'page':1,'perPage':10,total:3,'totalPages':1}"));
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	@DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
	void loadTransformationResultPageSelectColumnValid() throws Exception {
		postData();

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/transformationResult/page")
				                .param("selector", "original")
				                .param("page", "1")
				                .param("perPage", "10")
				                .param("columns", "column4_integer")
				                .param("rowSelector", RowSelector.VALID.name())
				                .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{'data':[[42],[24]],'transformationErrors':[],'rowNumbers':[0,1],'page':1,'perPage':10,total:2,'totalPages':1}"));
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	@DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
	void loadTransformationResultPageSelectColumnError() throws Exception {
		postData();

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/transformationResult/page")
				                .param("selector", "original")
				                .param("page", "1")
				                .param("perPage", "10")
				                .param("columns", "column4_integer")
				                .param("rowSelector", RowSelector.ERRORS.name())
				                .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{'data':[['forty two']],'transformationErrors':[{'index':0,'dataTransformationErrors':[{'index':0,'errorType':'FORMAT_ERROR',rawValue:'forty two'}]}],'rowNumbers':[2],'page':1,'perPage':10,total:1,'totalPages':1}"));
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	@DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
	void loadTransformationResultPageSelectColumnAllValid() throws Exception {
		postData();

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/transformationResult/page")
				                .param("selector", "original")
				                .param("page", "1")
				                .param("perPage", "10")
				                .param("columns", "column0_boolean")
				                .param("rowSelector", RowSelector.VALID.name())
				                .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{'data':[[true],[false],[true]],'transformationErrors':[],'rowNumbers':[0,1,2],'page':1,'perPage':10,total:3,'totalPages':1}"));
	}

	@Test
	void loadTransformationResultPageSelectHoldOut() throws Exception {
		postData();
		createHoldOut(0.2f);

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data/transformationResult/page")
				                .param("selector", "original")
				                .param("page", "1")
				                .param("perPage", "10")
				                .param("rowSelector", RowSelector.ALL.name())
				                .param("holdOutSelector", HoldOutSelector.NOT_HOLD_OUT.name())
				                .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{'data':[[true,'2023-11-20','2023-11-20T12:50:27.123456',4.2,42,'Hello World!'],[false,'2023-11-20','2023-11-20T12:50:27.123456',2.4,24,'Bye World!']],'transformationErrors':[],'rowNumbers':[0,1],'page':1,'perPage':10,total:2,'totalPages':1}"));
	}

	// The hold-out split of 20% contains the row with the transformation errors (row 2)

	@Test
	void loadDataSetSelectHoldOut() throws Exception {
		postData();
		createHoldOut(0.2f);

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data")
				                .accept(MediaType.APPLICATION_JSON)
				                .param("selector", "original")
				                .param("holdOutSelector", HoldOutSelector.HOLD_OUT.name())
				                .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{data: [[true,'2023-11-20',null,4.2,'forty two','Hello World!']]," +
				       "transformationErrors: [{index: 0, dataTransformationErrors: [{index: 2, errorType: 'MISSING_VALUE', rawValue: ''},{index: 4, errorType: 'FORMAT_ERROR', rawValue: 'forty two'}]}]}"));
	}

	@Test
	void loadDataSetSelectNotHoldOut() throws Exception {
		postData();
		createHoldOut(0.2f);

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data")
				                .accept(MediaType.APPLICATION_JSON)
				                .param("selector", "original")
				                .param("holdOutSelector", HoldOutSelector.NOT_HOLD_OUT.name())
				                .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{data: [[true,'2023-11-20','2023-11-20T12:50:27.123456',4.2,42,'Hello World!'],[false,'2023-11-20','2023-11-20T12:50:27.123456',2.4,24,'Bye World!']]," +
				       "transformationErrors: []}"));
	}

	@Test
	void loadDataSetSelectHoldOutColumns() throws Exception {
		postData();
		createHoldOut(0.2f);

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data")
				                .accept(MediaType.APPLICATION_JSON)
				                .param("selector", "original")
				                .param("columns", "column4_integer,column0_boolean")
				                .param("holdOutSelector", HoldOutSelector.HOLD_OUT.name())
				                .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(content().json(
				       "{data: [['forty two',true]]," +
				       "transformationErrors: [{index: 0, dataTransformationErrors: [{index: 0, errorType: 'FORMAT_ERROR', rawValue: 'forty two'}]}]}"))
		       .andExpect(jsonPath("$.transformationErrors[0].dataTransformationErrors.length()").value(1));
	}

	@Test
	void loadDataSetSelectHoldOutWithoutTransformationErrors() throws Exception {
		postData();
		createHoldOut(0.2f);

		mockMvc.perform(get("/api/project/" + testProject.getExternalId() + "/data")
				                .accept(MediaType.APPLICATION_JSON)
				                .param("selector", "original")
				                .param("holdOutSelector", HoldOutSelector.HOLD_OUT.name())
				                .param("includeErrors", "false")
				                .param("formatErrorEncoding", "$value"))
		       .andExpect(status().isOk())
		       .andExpect(content().json("{data: [[true,'2023-11-20',null,4.2,'forty two','Hello World!']]}"))
		       .andExpect(jsonPath("$.transformationErrors").doesNotExist());
	}

	private String wrapInQuotes(final String value) {
		return "\"" + value + "\"";
	}

	private void testStoreConfig(final String configuration) throws Exception {
		postFileAndFileConfiguration();

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/configuration")
				                .param("configuration", configuration))
		       .andExpect(status().isOk());
		final DataSetEntity dataSetEntity = getTestProject().getOriginalData().getDataSet();
		final var dataSetId = dataSetEntity.getId();

		assertFalse(existsTable(dataSetId), "Table should not exist!");
		assertTrue(existsDataSet(dataSetId), "Configuration has not been persisted!");
		assertEquals(".*",
		             ((StringPatternConfiguration) testProject.getOriginalData().getDataSet()
		                                                      .getDataConfiguration().getConfigurations().get(5)
		                                                      .getConfigurations().get(0))
				             .getPattern(),
		             "Type of first column does not match!");

		final DataConfiguration configurationUpdate = DataConfigurationTestHelper.generateDataConfiguration("[0-9]*");

		mockMvc.perform(multipart("/api/project/" + testProject.getExternalId() + "/data/configuration")
				                .param("configuration",
				                       objectMapper.writeValueAsString(
						                       configurationUpdate)))
		       .andExpect(status().isOk())
		       .andReturn().getResponse().getContentAsString();

		testUser = getTestUser();
		assertFalse(existsTable(dataSetId), "Table should not exist!");
		assertTrue(existsDataSet(dataSetId), "Configuration has not been persisted!");
		assertEquals("[0-9]*",
		             ((StringPatternConfiguration) testProject.getOriginalData().getDataSet()
		                                                      .getDataConfiguration().getConfigurations().get(5)
		                                                      .getConfigurations().get(0)).getPattern(),
		             "Type of first column does not match!");
	}

}
