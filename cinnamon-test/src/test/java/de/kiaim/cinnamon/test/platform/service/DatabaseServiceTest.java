package de.kiaim.cinnamon.test.platform.service;

import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.model.data.DataRow;
import de.kiaim.cinnamon.model.data.DataSet;
import de.kiaim.cinnamon.model.data.StringData;
import de.kiaim.cinnamon.model.enumeration.DataType;
import de.kiaim.cinnamon.model.enumeration.ProcessStatus;
import de.kiaim.cinnamon.model.enumeration.StageStatus;
import de.kiaim.cinnamon.platform.exception.ApiException;
import de.kiaim.cinnamon.platform.exception.BadConfigurationNameException;
import de.kiaim.cinnamon.platform.model.TransformationResult;
import de.kiaim.cinnamon.platform.model.dto.LoadDataRequest;
import de.kiaim.cinnamon.platform.model.StoredTransformationError;
import de.kiaim.cinnamon.test.util.DataSetTestHelper;
import de.kiaim.cinnamon.platform.model.enumeration.RowSelector;
import de.kiaim.cinnamon.platform.model.DataTransformationError;
import de.kiaim.cinnamon.platform.model.DataRowTransformationError;
import de.kiaim.cinnamon.model.enumeration.TransformationErrorType;
import de.kiaim.cinnamon.platform.model.dto.DataSetSource;
import de.kiaim.cinnamon.platform.model.entity.*;
import de.kiaim.cinnamon.platform.model.enumeration.HoldOutSelector;
import de.kiaim.cinnamon.platform.model.enumeration.Mode;
import de.kiaim.cinnamon.platform.service.DatabaseService;
import de.kiaim.cinnamon.platform.service.ProjectService;
import de.kiaim.cinnamon.test.platform.DatabaseTest;
import de.kiaim.cinnamon.test.util.FileConfigurationTestHelper;
import de.kiaim.cinnamon.test.util.ResourceHelper;
import de.kiaim.cinnamon.test.util.TransformationResultTestHelper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseServiceTest extends DatabaseTest {

	@Autowired
	DatabaseService databaseService;

	@Autowired
	ProjectService projectService;

	@BeforeEach
	public void setUp() throws IOException, ApiException {
		projectService.setMode(testProject, Mode.EXPERT);
		databaseService.storeFileConfiguration(testProject, FileConfigurationTestHelper.generateFileConfiguration());
		databaseService.storeFile(testProject, ResourceHelper.loadCsvFile());
	}

	@Test
	@DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
	void storeOriginalTransformationResultTooManyRows() {
		final TransformationResult transformationResult = TransformationResultTestHelper.generateTransformationResult(false);
		transformationResult.getDataSet().getDataRows().get(0).getData().add(new StringData("+1"));
		transformationResult.getDataSet().getDataRows().get(1).getData().add(new StringData("+1"));
		transformationResult.getDataSet().getDataRows().get(1).getData().add(new StringData("+2"));
		final ProjectEntity project = getTestProject();

		long datasetId = assertDoesNotThrow(
				() -> databaseService.storeOriginalTransformationResult(transformationResult, project));
		assertTrue(existsTable(datasetId), "Table could not be found!");
	}

	@Test
	@DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
	void storeOriginalTransformationResultTooFewRows() {
		final TransformationResult transformationResult = TransformationResultTestHelper.generateTransformationResult(false);
		transformationResult.getDataSet().getDataRows().get(0).getData().remove(5);
		transformationResult.getDataSet().getDataRows().get(1).getData().remove(5);
		transformationResult.getDataSet().getDataRows().get(1).getData().remove(4);
		final ProjectEntity project = getTestProject();

		long datasetId = assertDoesNotThrow(
				() -> databaseService.storeOriginalTransformationResult(transformationResult, project));
		assertTrue(existsTable(datasetId), "Table could not be found!");
	}

	@Test
	@DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
	void storeAndDelete() {
		final TransformationResult transformationResult = TransformationResultTestHelper.generateTransformationResult(false);

		long dataSetId = assertDoesNotThrow(() -> databaseService.storeOriginalTransformationResult(transformationResult, testProject));

		final DataSetEntity dataSetEntity = testProject.getOriginalData().getDataSet();
		assertNotNull(dataSetEntity, "Data set has not been created!");

		assertTrue(existsTable(dataSetId), "Table could not be found!");
		assertEquals(2, countEntries(dataSetId), "Number of entries wrong!");
		assertTrue(existsDataSet(dataSetId), "Configuration has not been persisted!");
		assertEquals(dataSetId, dataSetEntity.getId(), "Project has been associated with the wrong dataset!");
		assertTrue(dataSetEntity.isStoredData(), "Flag that the data is stored should be true!");
		assertEquals(0, dataTransformationErrorRepository.countByDataSetId((testProject).getId()),
		             "No transformation errors should have been persisted!");

		assertDoesNotThrow(() -> databaseService.deleteOriginalData(testProject));

		assertFalse(existsTable(dataSetId), "Table should be deleted!");
		assertFalse(dataSetEntity.isStoredData(), "Flag that the data is stored should be false!");
	}

	@Test
	@DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
	void storeAndDeleteWithErrors() {
		final TransformationResult transformationResult = TransformationResultTestHelper.generateTransformationResult(true);

		long dataSetId = assertDoesNotThrow(() -> databaseService.storeOriginalTransformationResult(transformationResult, testProject));
		final DataSetEntity dataSetEntity = testProject.getOriginalData().getDataSet();

		assertTrue(existsTable(dataSetId), "Table could not be found!");
		assertEquals(3, countEntries(dataSetId), "Number of entries wrong!");
		assertTrue(existsDataSet(dataSetId), "Configuration has not been persisted!");
		assertNotNull(testProject, "User has not been associated with the dataset!");
		assertEquals(dataSetId, dataSetEntity.getId(), "User has been associated with the wrong dataset!");
		assertTrue(dataSetEntity.isStoredData(), "Flag that the data is stored should be true!");
		assertEquals(2, dataTransformationErrorRepository.countByDataSetId(dataSetId),
		             "Transformation errors have not been persisted!");

		assertDoesNotThrow(() -> databaseService.deleteOriginalData(testProject));

		assertFalse(existsTable(dataSetId), "Table should be deleted!");
		assertFalse(dataSetEntity.isStoredData(), "Flag that the data is stored should be false!");
		assertEquals(0, dataTransformationErrorRepository.countByDataSetId(dataSetId),
		             "Transformation errors have not been removed!");
	}

	@Test
	void storeConfiguration() {
		final String config = """
				configurations:
				- index: 0
				  name: "column0_boolean"
				  type: "BOOLEAN"
				  scale: "NOMINAL"
				  configurations: []
				""";

		final ProjectEntity project = getTestProject();

		assertDoesNotThrow(() -> databaseService.storeConfiguration(CONFIGURATION_NAME, config, project),
		                   "The configuration could not be stored!");

		final ProjectEntity updatedProject = getTestProject();
		assertNotNull(updatedProject, "The configuration has not been created!");
		testConfiguration(updatedProject, config);
	}

	@Test
	void storeConfigurationOverwrite() {
		final String config = "Test config";

		storeConfiguration(config);

		final ProjectEntity project = getTestProject();
		final String updatedConfig = "Updated test config";
		assertDoesNotThrow(() -> databaseService.storeConfiguration(CONFIGURATION_NAME, updatedConfig, project),
		                   "The configuration could not be updated!");

		final ProjectEntity updatedProject = getTestProject();
		assertNotNull(updatedProject, "The configuration has not been created!");
		testConfiguration(updatedProject, updatedConfig);
	}

	@Test
	void exportDataSet() {
		final TransformationResult transformationResult = TransformationResultTestHelper.generateTransformationResult(false);
		final ProjectEntity project = getTestProject();

		assertDoesNotThrow(() -> databaseService.storeOriginalTransformationResult(transformationResult, project));

		final DataSet export = assertDoesNotThrow(
				() -> databaseService.exportDataSet(project, new ArrayList<>(), HoldOutSelector.ALL, DataSetSource.Original()));
		assertEquals(transformationResult.getDataSet(), export, "Data sets do not match!");
	}

	@Test
	void exportDataSetLongColumnNames() {
		// Names sharing the first 63 bytes would collide in PostgreSQL, like flattened FHIR paths
		final String prefix = "Observation[1].code.extension[0].valueCodeableConcept.coding[0]";
		final TransformationResult transformationResult = TransformationResultTestHelper.generateTransformationResult(false);
		for (final ColumnConfiguration column : transformationResult.getDataSet().getDataConfiguration().getConfigurations()) {
			column.setName(prefix + "." + column.getName());
		}
		final ProjectEntity project = getTestProject();

		assertDoesNotThrow(() -> databaseService.storeOriginalTransformationResult(transformationResult, project));

		final DataSet export = assertDoesNotThrow(
				() -> databaseService.exportDataSet(project, new ArrayList<>(), HoldOutSelector.ALL, DataSetSource.Original()));
		assertEquals(transformationResult.getDataSet(), export, "Data sets do not match!");

		final DataSet exportColumns = assertDoesNotThrow(
				() -> databaseService.exportDataSet(project, List.of(prefix + ".column4_integer"),
				                                    HoldOutSelector.ALL, DataSetSource.Original()));
		assertEquals(DataType.INTEGER, exportColumns.getDataRows().get(0).getData().get(0).getDataType(),
		             "Type of the exported column does not match!");
	}

	@Test
	void exportDataSetColumns() {
		final TransformationResult transformationResult = TransformationResultTestHelper.generateTransformationResult(false);
		final ProjectEntity project = getTestProject();

		assertDoesNotThrow(() -> databaseService.storeOriginalTransformationResult(transformationResult, project));

		final DataSet export = assertDoesNotThrow(
				() -> databaseService.exportDataSet(project, List.of("column4_integer", "column0_boolean"),
				                                    HoldOutSelector.ALL, DataSetSource.Original()));

		// Test the data configuration
		final DataConfiguration config = export.getDataConfiguration();
		assertEquals(2, config.getConfigurations().size(), "Number of columns does not match!");

		final ColumnConfiguration firstColumnConfig = config.getConfigurations().get(0);
		assertEquals(0, firstColumnConfig.getIndex(), "Index of first column does not match!");
		assertEquals("column4_integer", firstColumnConfig.getName(), "Name of first column does not match!");
		assertEquals(DataType.INTEGER, firstColumnConfig.getType(), "Type of first column does not match!");

		final ColumnConfiguration secondColumnConfig = config.getConfigurations().get(1);
		assertEquals(1, secondColumnConfig.getIndex(), "Index of second column does not match!");
		assertEquals("column0_boolean", secondColumnConfig.getName(), "Name of second column does not match!");
		assertEquals(DataType.BOOLEAN, secondColumnConfig.getType(), "Type of second column does not match!");

		// Test the data set
		assertEquals(2, export.getDataRows().size(), "Number of rows does not match!");

		final DataRow firstRow = export.getDataRows().get(0);
		assertEquals(2, firstRow.getData().size(), "Number of columns does not match!");
		assertEquals(DataType.INTEGER, firstRow.getData().get(0).getDataType(), "Type of first value does not match!");
		assertEquals(DataType.BOOLEAN, firstRow.getData().get(1).getDataType(), "Type of second value does not match!");
	}

	@Test
	void exportConfiguration() {
		final String config = """
				configurations:
				- index: 0
				  name: "column0_boolean"
				  type: "BOOLEAN"
				  scale: "NOMINAL"
				  configurations: []
				""";

		storeConfiguration(config);

		final ProjectEntity project = getTestProject();

		final String exportedConfig = assertDoesNotThrow(() -> databaseService.exportConfiguration(CONFIGURATION_NAME, project),
		                                                 "The configuration could not be exported!");
		assertEquals(config, exportedConfig, "The exported config does not match the original config!");
	}

	@Test
	void exportConfigurationNoConfiguration() {
		final ProjectEntity project = getTestProject();
		final var error = assertThrows(BadConfigurationNameException.class,
		                               () -> databaseService.exportConfiguration(CONFIGURATION_NAME, project),
		                               "Configuration should not be present!");
		assertEquals(ApiException.assembleErrorCode("1", "2", "2"), error.getErrorCode());
	}

	@Test
	void exportConfigurationInvalidName() {
		final String invalidConfigName = "invalidConfigName";
		final String config = "Test config";
		final ProjectEntity project = getTestProject();

		storeConfiguration(config);

		assertThrows(BadConfigurationNameException.class,
		             () -> databaseService.exportConfiguration(invalidConfigName, project),
		             "Configuration should not be present!");
	}

	@Test
	void countEntries() {
		final TransformationResult transformationResult = TransformationResultTestHelper.generateTransformationResult(false);
		final UserEntity user = getTestUser();
		final ProjectEntity project = getTestProject();

		assertDoesNotThrow(() -> databaseService.storeOriginalTransformationResult(transformationResult, project));
		final DataSetEntity dataSet = project.getOriginalData().getDataSet();

		final int numberRows = assertDoesNotThrow(() -> databaseService.countEntries(dataSet.getId()));
		assertEquals(2, numberRows, "Number of entries does not match!");
	}

	@Test
	void countInvalidRows() {
		final TransformationResult transformationResult = TransformationResultTestHelper.generateTransformationResult(true);
		final ProjectEntity project = getTestProject();

		assertDoesNotThrow(() -> databaseService.storeOriginalTransformationResult(transformationResult, project));
		final DataSetEntity dataSet = project.getOriginalData().getDataSet();

		final int numberInvalidRows = assertDoesNotThrow(() -> databaseService.countInvalidRows(dataSet.getId()));
		assertEquals(1, numberInvalidRows, "Number of invalid rows does not match!");
	}

	@Test
	void countInvalidRowsIgnoresNullValuesWithoutError() {
		// Row 2 contains null values, but no transformation errors
		final TransformationResult transformationResult = new TransformationResult(
				DataSetTestHelper.generateDataSet(true), List.of());
		final ProjectEntity project = getTestProject();

		assertDoesNotThrow(() -> databaseService.storeOriginalTransformationResult(transformationResult, project));
		final long dataSetId = project.getOriginalData().getDataSet().getId();

		assertEquals(0, assertDoesNotThrow(() -> databaseService.countInvalidRows(dataSetId)),
		             "Null values without an error must not count as invalid!");
		assertEquals(3, assertDoesNotThrow(
				             () -> databaseService.countEntries(dataSetId, HoldOutSelector.ALL, RowSelector.VALID, null)),
		             "Rows with null values without an error must be selected as valid!");
		assertEquals(0, assertDoesNotThrow(
				             () -> databaseService.countEntries(dataSetId, HoldOutSelector.ALL, RowSelector.ERRORS, null)),
		             "Rows with null values without an error must not be selected as erroneous!");
	}

	@Test
	void countInvalidRowsWithMissingValueErrors() {
		// Row 2 contains an empty string with a missing value error and a null value without an error
		final DataRowTransformationError rowError = new DataRowTransformationError(2);
		rowError.addError(new DataTransformationError(2, TransformationErrorType.MISSING_VALUE, ""));
		final TransformationResult transformationResult = new TransformationResult(
				DataSetTestHelper.generateDataSet(true), List.of(rowError));
		final ProjectEntity project = getTestProject();

		assertDoesNotThrow(() -> databaseService.storeOriginalTransformationResult(transformationResult, project));
		final long dataSetId = project.getOriginalData().getDataSet().getId();

		assertEquals(1, assertDoesNotThrow(() -> databaseService.countInvalidRows(dataSetId)),
		             "Missing value errors must count as invalid!");
	}

	@Test
	void getTransformationErrorsForEncoding() {
		// Row 2 contains a missing value error in column 2 and a format error in column 4
		final TransformationResult transformationResult =
				TransformationResultTestHelper.generateTransformationResult(true);
		final ProjectEntity project = getTestProject();

		assertDoesNotThrow(() -> databaseService.storeOriginalTransformationResult(transformationResult, project));
		final DataSetEntity dataSet = project.getOriginalData().getDataSet();
		final Map<Integer, Integer> allColumns = Map.of();
		final Map<Integer, Integer> column4 = Map.of(4, 0);

		final LoadDataRequest nullEncoding = new LoadDataRequest();
		assertEquals(List.of(), databaseService.getTransformationErrorsForEncoding(dataSet, allColumns, nullEncoding),
		             "Errors must not be loaded if all encodings are '$null'!");

		final LoadDataRequest valueEncoding = new LoadDataRequest();
		valueEncoding.setDefaultNullEncoding("$value");
		assertEquals(2, databaseService.getTransformationErrorsForEncoding(dataSet, allColumns, valueEncoding).size());
		assertEquals(List.of(new StoredTransformationError(2, 4, TransformationErrorType.FORMAT_ERROR, "forty two")),
		             databaseService.getTransformationErrorsForEncoding(dataSet, column4, valueEncoding),
		             "Only errors of the requested columns must be loaded!");
	}

	@Test
	void existsTableTest() {
		final TransformationResult transformationResult = TransformationResultTestHelper.generateTransformationResult(false);
		final ProjectEntity project = getTestProject();

		assertDoesNotThrow(() -> databaseService.storeOriginalTransformationResult(transformationResult, project));
		final DataSetEntity dataSet = project.getOriginalData().getDataSet();

		final boolean exists = assertDoesNotThrow(() -> databaseService.existsTable(dataSet.getId()));
		assertTrue(exists, "Table does not exist!");
	}

	@Test
	void existsTableNot() {
		final boolean exists = assertDoesNotThrow(() -> databaseService.existsTable(0));
		assertFalse(exists, "Table does exist!");
	}

	@Test
	void markProcessOutdated() {
		ProjectEntity project = assertDoesNotThrow(() -> projectService.createProject(123L, null));

		ExecutionStepEntity stage1 = project.getPipelines().get(0).getStageByIndex(0);
		stage1.setStatus(StageStatus.FINISHED);
		var process11 = stage1.getProcess(0);
		process11.setExternalProcessStatus(ProcessStatus.FINISHED);
		var process12 = stage1.getProcess(1);
		process12.setExternalProcessStatus(ProcessStatus.FINISHED);
		var process13 = stage1.getProcess(2);
		process13.setExternalProcessStatus(ProcessStatus.FINISHED);

		ExecutionStepEntity stage2 = project.getPipelines().get(0).getStageByIndex(1);
		stage2.setStatus(StageStatus.FINISHED);
		var process21 = stage2.getProcess(0);
		process21.setExternalProcessStatus(ProcessStatus.SKIPPED);
		var process22 = stage2.getProcess(1);
		process22.setExternalProcessStatus(ProcessStatus.FINISHED);
		var process23 = stage2.getProcess(2);
		process23.setExternalProcessStatus(ProcessStatus.FINISHED);

		assertDoesNotThrow(() -> databaseService.markProcessOutdated(process12));

		assertEquals(StageStatus.OUTDATED, stage1.getStatus());
		assertEquals(ProcessStatus.FINISHED, process11.getExternalProcessStatus());
		assertEquals(ProcessStatus.OUTDATED, process12.getExternalProcessStatus());
		assertEquals(ProcessStatus.OUTDATED, process13.getExternalProcessStatus());
		assertEquals(StageStatus.OUTDATED, stage2.getStatus());
		assertEquals(ProcessStatus.SKIPPED, process21.getExternalProcessStatus());
		assertEquals(ProcessStatus.OUTDATED, process22.getExternalProcessStatus());
	}
}
