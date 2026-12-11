package de.kiaim.cinnamon.platform.service;

import de.kiaim.cinnamon.model.configuration.data.DataSourceConfiguration;
import de.kiaim.cinnamon.model.configuration.data.DatasetConfiguration;
import de.kiaim.cinnamon.model.configuration.data.ImportConfigurationDTO;
import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.model.data.*;
import de.kiaim.cinnamon.model.dto.AttributeMatchingResult;
import de.kiaim.cinnamon.model.dto.ErrorDetails;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import de.kiaim.cinnamon.model.enumeration.*;
import de.kiaim.cinnamon.platform.exception.*;
import de.kiaim.cinnamon.platform.helper.AttributeMatcher;
import de.kiaim.cinnamon.platform.helper.DataSetCopyReader;
import de.kiaim.cinnamon.platform.model.configuration.Job;
import de.kiaim.cinnamon.platform.config.SerializationConfig;
import de.kiaim.cinnamon.platform.model.dto.*;
import de.kiaim.cinnamon.platform.model.entity.*;
import de.kiaim.cinnamon.platform.model.entity.admin.ImportConfigurationEntity;
import de.kiaim.cinnamon.model.configuration.data.file.FileType;
import de.kiaim.cinnamon.platform.model.enumeration.DatatypeEstimationAlgorithm;
import de.kiaim.cinnamon.platform.model.mapper.DataSourceConfigurationMapper;
import de.kiaim.cinnamon.platform.model.mapper.DatasetConfigurationMapper;
import de.kiaim.cinnamon.platform.model.mapper.FileConfigurationMapper;
import de.kiaim.cinnamon.platform.model.mapper.ImportConfigurationMapper;
import de.kiaim.cinnamon.platform.repository.DataProcessingRepository;
import de.kiaim.cinnamon.platform.repository.DataSetRepository;
import de.kiaim.cinnamon.platform.repository.DataTransformationErrorRepository;
import de.kiaim.cinnamon.platform.repository.ProjectRepository;
import de.kiaim.cinnamon.platform.helper.DataschemeGenerator;
import de.kiaim.cinnamon.platform.model.DataRowTransformationError;
import de.kiaim.cinnamon.platform.model.DataTransformationError;
import de.kiaim.cinnamon.platform.model.StoredTransformationError;
import de.kiaim.cinnamon.platform.model.TransformationResult;
import de.kiaim.cinnamon.platform.model.enumeration.HoldOutSelector;
import de.kiaim.cinnamon.platform.model.enumeration.RowSelector;
import de.kiaim.cinnamon.model.configuration.data.file.FileConfiguration;
import de.kiaim.cinnamon.platform.processor.DataProcessor;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.log4j.Log4j2;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.util.Pair;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.jspecify.annotations.Nullable;
import org.postgresql.PGConnection;
import org.postgresql.copy.CopyManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.io.IOException;
import java.math.BigDecimal;
import java.sql.*;
import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@Service
@Log4j2
public class DatabaseService {

	private final static Set<ProcessStatus> targetStatus = Set.of(ProcessStatus.SKIPPED, ProcessStatus.FINISHED,
	                                                              ProcessStatus.ERROR, ProcessStatus.CANCELED);
	private final static Set<StageStatus> targetStageStatus = Set.of(StageStatus.FINISHED, StageStatus.ERROR,
	                                                                 StageStatus.CANCELED);

	private final Logger LOGGER = LoggerFactory.getLogger(DatabaseService.class);

	/**
	 * Name of the sequence for the IDs of the transformation errors.
	 * The errors are inserted with plain SQL, so the sequence is not used by Hibernate.
	 */
	private static final String TRANSFORMATION_ERROR_SEQUENCE = "data_transformation_error_entity_seq";

	/**
	 * Maximum number of transformation errors inserted with a single statement.
	 */
	private static final int TRANSFORMATION_ERROR_CHUNK_SIZE = 50_000;

	/**
	 * Connection that is not bound to a transaction.
	 */
	private final Connection connection;
	private final DataSource dataSource;

	@PersistenceContext
	private EntityManager entityManager;

	private final DataProcessingRepository dataProcessingRepository;
	private final DataSetRepository dataSetRepository;
	private final DataTransformationErrorRepository errorRepository;
	private final ProjectRepository projectRepository;

	private final DatasetConfigurationMapper datasetConfigurationMapper;
	private final DataSourceConfigurationMapper dataSourceConfigurationMapper;
	private final FileConfigurationMapper fileConfigurationMapper;
	private final ImportConfigurationMapper importConfigurationMapper;

	private final DataschemeGenerator dataschemeGenerator;
	private final JsonMapper jsonMapper;

	private final DataSetService dataSetService;
	private final DataProcessorService dataProcessorService;
	private final DataSourceProcessorService dataSourceProcessorService;
	private final StepService stepService;
	private final Validator validator;

	@Autowired
	public DatabaseService(final DataSource dataSource, final DataProcessingRepository dataProcessingRepository,
	                       final DataTransformationErrorRepository errorRepository,
	                       final SerializationConfig serializationConfig, final DataSetRepository dataSetRepository,
	                       final ProjectRepository projectRepository,
	                       final DatasetConfigurationMapper datasetConfigurationMapper,
	                       final DataSourceConfigurationMapper dataSourceConfigurationMapper,
	                       final FileConfigurationMapper fileConfigurationMapper,
	                       final ImportConfigurationMapper importConfigurationMapper,
	                       final DataschemeGenerator dataschemeGenerator,
	                       final DataSetService dataSetService,
	                       final DataProcessorService dataProcessorService,
	                       final DataSourceProcessorService dataSourceProcessorService,
	                       final StepService stepService, final Validator validator) {
		this.connection = DataSourceUtils.getConnection(dataSource);
		this.dataSource = dataSource;
		this.dataProcessingRepository = dataProcessingRepository;
		this.errorRepository = errorRepository;
		jsonMapper = serializationConfig.jsonMapper();
		this.dataSetRepository = dataSetRepository;
		this.projectRepository = projectRepository;
		this.datasetConfigurationMapper = datasetConfigurationMapper;
		this.dataSourceConfigurationMapper = dataSourceConfigurationMapper;
		this.fileConfigurationMapper = fileConfigurationMapper;
		this.importConfigurationMapper = importConfigurationMapper;
		this.dataschemeGenerator = dataschemeGenerator;
		this.dataSetService = dataSetService;
		this.dataProcessorService = dataProcessorService;
		this.dataSourceProcessorService = dataSourceProcessorService;
		this.stepService = stepService;
		this.validator = validator;
	}

	/**
	 * Returns the table name for a corresponding DataSet with the given id.
	 *
	 * @param dataSetId ID of the DataSet.
	 * @return Name of the corresponding table.
	 */
	public String getTableName(final long dataSetId) {
		return "dataset_" + String.format("%08d", dataSetId);
	}

	/**
	 * Stores the give data source configuration and associates it with the file of the original data of the given project.
	 *
	 * @param project                 The project of which the data source configuration should be stored.
	 * @param dataSourceConfiguration The data source configuration to be stored.
	 * @throws BadDataSetIdException               If the dataset is already stored.
	 * @throws InternalDataSetPersistenceException If the original data was stored and could not be deleted.
	 */
	@Transactional
	public void storeDataSourceConfiguration(
			final ProjectEntity project,
			final DataSourceConfiguration dataSourceConfiguration
	) throws BadDataSetIdException, InternalDataSetPersistenceException {
		deleteOriginalDataIfNotConfirmed(project);

		final DataSourceConfigurationEntity entity;
		if (project.getOriginalData().getFile().getDataSourceConfiguration() != null) {
			entity = project.getOriginalData().getFile().getDataSourceConfiguration();
		} else {
			entity = new DataSourceConfigurationEntity();
			project.getOriginalData().getFile().setDataSourceConfiguration(entity);
		}
		dataSourceConfigurationMapper.updateEntity(entity, dataSourceConfiguration);

		log.debug("Stored data source configuration");
	}

	@Transactional(readOnly = true)
	public DataSourceConfiguration exportDataSourceConfiguration(final ProjectEntity project) throws BadStateException {
		final DataSourceConfigurationEntity entity = project.getOriginalData().getFile().getDataSourceConfiguration();
		if (entity == null) {
			throw new BadStateException(BadStateException.NO_DATA_SOURCE_CONFIGURATION,
			                            "The project does not contain a data source configuration!");
		}
		return dataSourceConfigurationMapper.toDto(entity);
	}

	/**
	 * Stores the given file configuration and associates it with the file of the original data of the given project.
	 * Update the file entity if the file is already stored.
	 *
	 * @param project           The project of which the file configuration should be stored.
	 * @param fileConfiguration The file configuration to be stored.
	 * @throws BadDataSetIdException            If the dataset is already stored.
	 * @throws BadFileConfigurationException    If the file configuration cannot be applied.
	 * @throws InternalIOException              If reading the dataset file failed.
	 * @throws InternalMissingHandlingException If no processor for the file type of the file could be found.
	 */
	@Transactional
	public void storeFileConfiguration(final ProjectEntity project, final FileConfiguration fileConfiguration)
			throws BadDataSetIdException, BadFileConfigurationException, InternalDataSetPersistenceException,
					       InternalIOException, InternalMissingHandlingException {
		// Validate before modifying anything, checked exceptions do not roll back the transaction
		final FileConfigurationEntity entity = fileConfigurationMapper.toEntity(fileConfiguration);
		dataProcessorService.getDataProcessor(entity.getFileType()).validateFileConfiguration(entity);

		deleteDataSetIfNotConfirmedOrThrow(project.getOriginalData().getDataSet());

		project.getOriginalData().getFile().setFileConfiguration(entity);
		updateFileEntity(project);

		log.debug("Stored file configuration");
	}

	/**
	 * Exports the file configuration of the original data of the given project.
	 *
	 * @param project The project of which the file configuration should be exported.
	 * @return The file configuration of the original data of the given project.
	 */
	public FileConfiguration exportFileConfiguration(final ProjectEntity project) {
		final FileConfigurationEntity entity = project.getOriginalData().getFile().getFileConfiguration();
		return fileConfigurationMapper.toDto(entity);
	}

	/**
	 * Stores the given import configuration and associates it with the original data of the given project.
	 * <p>
	 * If the file is already available, the attributes are matched against the data,
	 * see {@link #matchAttributes(ProjectEntity)}.
	 * Mismatches do not cause an error, so they can be resolved by the user.
	 * The {@link HandleConfigOnlyStrategy#ERROR} and {@link HandleDataOnlyStrategy#ERROR} strategies are enforced
	 * when storing the dataset, see {@link #storeOriginalDataset(ProjectEntity)}.
	 *
	 * @param project                The project of which the import configuration should be stored.
	 * @param importConfigurationDTO The import configuration to be stored.
	 * @throws BadDataConfigurationException    If the matching strategy cannot be applied to the file or
	 *                                          the attributes do not define the values required by the strategy.
	 * @throws BadDataSetIdException            If the dataset is already stored.
	 * @throws InternalIOException              If reading the file failed.
	 * @throws InternalMissingHandlingException If no processor for the file type of the file could be found.
	 */
	@Transactional
	public void storeImportConfiguration(
			final ProjectEntity project,
			final ImportConfigurationDTO importConfigurationDTO
	) throws BadDataConfigurationException, BadDataSetIdException, InternalIOException,
			         InternalMissingHandlingException {
		throwIfStored(project.getOriginalData().getDataSet());
		throwIfStrategyUnsupported(project, importConfigurationDTO.getAttributeMatching());
		if (importConfigurationDTO.getAttributeMatching() == AttributeMatchingStrategy.FHIR_PATH) {
			throwIfFhirPathsInvalid(importConfigurationDTO.getAttributes());
		}

		final var entity = project.getOriginalData().getImportConfiguration();
		importConfigurationMapper.updateEntity(entity, importConfigurationDTO);
		entity.setAttributes(createDataConfiguration(importConfigurationDTO.getAttributes()));

		matchAttributes(project);

		projectRepository.save(project);
		log.debug("Stored import configuration");
	}

	/**
	 * Imports the given data configuration, e.g., from a configuration file, for the original data of the given project.
	 * The attributes are matched against the data using the stored import configuration,
	 * see {@link #matchAttributes(ProjectEntity)}.
	 * Mismatches do not cause an error, so they can be resolved by the user.
	 * Replaces previously unmatched attributes.
	 *
	 * @param dataConfiguration The data configuration to import.
	 * @param project           The project.
	 * @throws BadDataSetIdException            If the dataset is already stored.
	 * @throws InternalIOException              If reading the file failed.
	 * @throws InternalMissingHandlingException If no processor for the file type of the file could be found.
	 */
	@Transactional
	public void importOriginalDataConfiguration(final DataConfiguration dataConfiguration, final ProjectEntity project)
			throws BadDataSetIdException, InternalIOException, InternalMissingHandlingException {
		throwIfStored(project.getOriginalData().getDataSet());

		project.getOriginalData().getImportConfiguration()
		       .setAttributes(createDataConfiguration(dataConfiguration.getConfigurations()));

		matchAttributes(project);

		projectRepository.save(project);
		log.debug("Imported original data configuration");
	}

	/**
	 * Exports a DTO of the import configuration of the original data of the given project.
	 *
	 * @param project The project of which the import configuration should be exported.
	 * @return The exported DTO.
	 *
	 * @throws BadStateException             If the import configuration is not available.
	 * @throws InternalInvalidStateException If the matched attributes cannot be grouped by their FHIR path.
	 * @throws InternalIOException           If writing the configuration failed.
	 */
	@Transactional(readOnly = true)
	public ImportConfigurationDTO exportImportConfiguration(final ProjectEntity project)
			throws BadStateException, InternalInvalidStateException, InternalIOException {
		final ImportResultEntity importResult = project.getOriginalData().getImportResult();
		final DataConfiguration matchedAttributes = importResult.getMatchedAttributes();
		final List<String> attributesInData = project.getOriginalData().getFile().getAttributeNames();
		if (matchedAttributes == null || attributesInData == null) {
			throw new BadStateException(BadStateException.NO_ORIGINAL_DATA_CONFIGURATION,
			                            "The project does not contain a data configuration for the original data!");
		}

		final ImportConfigurationEntity importConfiguration = project.getOriginalData().getImportConfiguration();
		final List<ColumnConfiguration> attributes;
		try {
			attributes = AttributeMatcher.toImportAttributes(
					matchedAttributes.getConfigurations(),
					createIgnoreOnlyAttributes(matchedAttributes.getConfigurations(),
					                           importResult.getIgnoredAttributes(), attributesInData,
					                           importConfiguration.getHandleDataOnly()),
					List.of(), attributesInData, importConfiguration.getAttributeMatching());
		} catch (final BadDataConfigurationException e) {
			throw new InternalInvalidStateException(InternalInvalidStateException.INVALID_CONFIGURATION,
			                                        "The matched attributes are inconsistent!", e);
		}

		final var dto = importConfigurationMapper.toDto(importConfiguration);
		dto.setAttributes(attributes);
		return dto;
	}

	/**
	 * Creates an overview of the attribute matching of the original data of the given project.
	 * Contains estimated configurations for attributes only present in the data.
	 *
	 * @param project The project.
	 * @return The overview.
	 * @throws BadStateException                If the data configuration is not available.
	 * @throws InternalIOException              If reading the file or writing the configuration failed.
	 * @throws InternalMissingHandlingException If no processor for the file type of the file could be found.
	 */
	@Transactional(readOnly = true)
	public AttributeImportOverview getAttributeImportOverview(final ProjectEntity project)
			throws BadStateException {
		final ImportResultEntity importResult = project.getOriginalData().getImportResult();
		final DataConfiguration matchedAttributes = importResult.getMatchedAttributes();
		if (matchedAttributes == null) {
			throw new BadStateException(BadStateException.NO_ORIGINAL_DATA_CONFIGURATION,
			                            "The project does not contain a data configuration for the original data!");
		}

		final ImportConfigurationEntity importConfiguration = project.getOriginalData().getImportConfiguration();
		final var importConfigurationDTO = importConfigurationMapper.toDto(importConfiguration);
		importConfigurationDTO.setAttributes(importConfiguration.getAttributes() == null
		                                     ? new ArrayList<>()
		                                     : importConfiguration.getAttributes().getConfigurations());

		final List<ColumnConfiguration> unmatched = importResult.getUnmatchedAttributes() == null
		                                            ? List.of()
		                                            : importResult.getUnmatchedAttributes().getConfigurations();

		return new AttributeImportOverview(importConfigurationDTO, matchedAttributes.getConfigurations(), unmatched,
		                                   importResult.getIgnoredAttributes(), getDataAttributes(project));
	}

	/**
	 * Replaces the attribute matching of the original data with the given attributes.
	 * The matched attributes are not required to cover all attributes in the data, so drafts can be stored.
	 * Updates the handling of unmatched attributes and the matching strategy if given.
	 * If the handling of attributes only present in the data changes, the attributes are matched again,
	 * so attributes without configuration are handled by the new strategy.
	 * <p>
	 * The import configuration is updated, so the given attributes are kept when matching again,
	 * see {@link AttributeMatcher#toImportAttributes}.
	 * For {@link AttributeMatchingStrategy#FHIR_PATH}, the attributes with the same FHIR path form one configuration,
	 * so they must have the same settings, and the attributes are matched again.
	 * Changing the matching strategy converts the configurations of the import configuration to the new strategy
	 * and matches the attributes again.
	 * Deletes the stored dataset if it is not confirmed.
	 *
	 * @param project The project.
	 * @param request The matched and unmatched attributes.
	 * @return The new overview.
	 * @throws BadDataConfigurationException       If a matched attribute does not refer to an attribute in the data,
	 *                                             the matching strategy cannot be applied to the file,
	 *                                             or the attributes cannot be grouped by their FHIR path.
	 * @throws BadDataSetIdException               If the dataset is already confirmed.
	 * @throws BadStateException                   If the file is not available.
	 * @throws InternalDataSetPersistenceException If deleting the stored dataset failed.
	 * @throws InternalIOException                 If reading the file failed.
	 * @throws InternalMissingHandlingException    If no processor for the file type of the file could be found.
	 */
	@Transactional
	public AttributeImportOverview storeAttributeMatching(final ProjectEntity project,
	                                                      final AttributeMatchingRequest request)
			throws BadDataConfigurationException, BadDataSetIdException, BadStateException,
					       InternalDataSetPersistenceException, InternalIOException, InternalMissingHandlingException {
		throwIfConfirmed(project.getOriginalData().getDataSet());

		final List<String> attributesInData = project.getOriginalData().getFile().getAttributeNames();
		if (attributesInData == null) {
			throw new BadStateException(BadStateException.NO_DATASET_FILE,
			                            "Matching attributes requires the file for the dataset to be selected!");
		}

		final ImportConfigurationEntity importConfiguration = project.getOriginalData().getImportConfiguration();
		final AttributeMatchingStrategy previousStrategy = importConfiguration.getAttributeMatching();
		final AttributeMatchingStrategy strategy = request.getAttributeMatching() != null
		                                           ? request.getAttributeMatching()
		                                           : previousStrategy;
		throwIfStrategyUnsupported(project, strategy);

		for (final ColumnConfiguration attribute : request.getAttributes()) {
			final Integer index = attribute.getIndex();
			if (index == null || index < 0 || index >= attributesInData.size()) {
				throw new BadDataConfigurationException(BadDataConfigurationException.ATTRIBUTE_MISMATCH,
				                                        "Attribute '" + attribute.getName() +
				                                        "' does not refer to an attribute in the data!");
			}
		}

		// Ignored attributes without type only ignore the attribute,
		// other attributes without type are not configured and stay unresolved
		final List<Integer> ignored = new ArrayList<>();
		final List<ColumnConfiguration> matched = new ArrayList<>();
		for (final ColumnConfiguration attribute : request.getAttributes()) {
			if (attribute.getPresence() == AttributePresence.IGNORED) {
				ignored.add(attribute.getIndex());
			}
			if (AttributeMatcher.isConfigured(attribute)) {
				matched.add(AttributeMatcher.copy(attribute));
			}
		}
		ignored.sort(Comparator.naturalOrder());
		matched.sort(Comparator.comparing(ColumnConfiguration::getIndex));

		// Created before anything is modified, so nothing is stored if the attributes cannot be converted.
		// Uses the previous handling, so attributes ignored by it are not stored as explicitly ignored.
		final List<ColumnConfiguration> importAttributes = AttributeMatcher.toImportAttributes(
				matched,
				createIgnoreOnlyAttributes(matched, ignored, attributesInData, importConfiguration.getHandleDataOnly()),
				request.getUnmatchedAttributes(), attributesInData, strategy);

		deleteDataSetIfNotConfirmedOrThrow(project.getOriginalData().getDataSet());

		// The matching is set by the user and might rename attributes, so the result is stored as is
		final ImportResultEntity importResult = project.getOriginalData().getImportResult();
		importResult.setMatchedAttributes(createDataConfiguration(matched));
		importResult.setIgnoredAttributes(ignored);
		importResult.setUnmatchedAttributes(createDataConfiguration(request.getUnmatchedAttributes()));
		updateDataSetConfiguration(importResult);
		importConfiguration.setAttributes(createDataConfiguration(importAttributes));
		importConfiguration.setAttributeMatching(strategy);

		if (request.getHandleConfigOnly() != null) {
			importConfiguration.setHandleConfigOnly(request.getHandleConfigOnly());
		}
		boolean matchAgain = strategy != previousStrategy || strategy == AttributeMatchingStrategy.FHIR_PATH;
		if (request.getHandleDataOnly() != null && request.getHandleDataOnly() != importConfiguration.getHandleDataOnly()) {
			importConfiguration.setHandleDataOnly(request.getHandleDataOnly());
			matchAgain = true;
		}
		// Groups are matched again, so the result contains the configuration of the group for all its attributes
		if (matchAgain) {
			matchAttributes(project);
		}

		projectRepository.save(project);
		log.debug("Stored attribute matching");

		return getAttributeImportOverview(project);
	}

	/**
	 * Lists all attributes in the data including their estimated configuration if available.
	 *
	 * @param project The project.
	 * @return The attributes ordered by their index, empty if the file is not available.
	 */
	private List<DataAttribute> getDataAttributes(final ProjectEntity project) {
		final List<String> attributesInData = project.getOriginalData().getFile().getAttributeNames();
		if (attributesInData == null) {
			return List.of();
		}

		final ImportResultEntity importResult = project.getOriginalData().getImportResult();
		final DataConfiguration estimated = importResult.getEstimatedAttributes();
		final List<Float> confidences = importResult.getEstimatedConfidences();

		final List<DataAttribute> dataAttributes = new ArrayList<>();
		for (int index = 0; index < attributesInData.size(); index++) {
			ColumnConfiguration estimation = null;
			Float confidence = null;
			if (estimated != null && index < estimated.getConfigurations().size()) {
				estimation = estimated.getConfigurations().get(index);
			}
			if (confidences != null && index < confidences.size()) {
				confidence = confidences.get(index);
			}
			dataAttributes.add(new DataAttribute(index, attributesInData.get(index), estimation, confidence));
		}
		return dataAttributes;
	}

	/**
	 * Stores the given dataset configuration and associates it with the dataset of the original data of the given project.
	 * This is only allowed if no dataset is stored.
	 *
	 * @param project              The project of which the dataset configuration should be stored.
	 * @param datasetConfiguration The dataset configuration to be stored.
	 * @throws BadDataSetIdException If the dataset is already stored.
	 */
	@Transactional
	public void storeDatasetConfiguration(final ProjectEntity project, final DatasetConfiguration datasetConfiguration)
			throws BadDataSetIdException {
		throwIfStored(project.getOriginalData().getDataSet());
		doUpdateDatasetConfiguration(project, datasetConfiguration);
	}

	/**
	 * Updates the dataset configuration of the original data of the given project.
	 * If the original data is already stored, the hold-out split will be updated according to the new configuration.
	 *
	 * @param project              The project of which the dataset configuration should be updated.
	 * @param datasetConfiguration The dataset configuration to be updated.
	 * @throws BadArgumentException                If the given dataset configuration is invalid.
	 * @throws BadDataSetIdException               If the dataset is already confirmed.
	 * @throws BadStateException                   If the state of the data forbids to create the hold-out split.
	 * @throws InternalDataSetPersistenceException If updating the hold-out split failed.
	 */
	@Transactional
	public void updateDatasetConfiguration(final ProjectEntity project, final DatasetConfiguration datasetConfiguration)
			throws BadArgumentException, BadDataSetIdException, BadStateException, InternalDataSetPersistenceException {
		throwIfConfirmed(project.getOriginalData().getDataSet());
		doUpdateDatasetConfiguration(project, datasetConfiguration);
		updateHoldOutSplit(project);
	}

	/**
	 * Creates a DTO for the dataset configuration of the original data of the given project.
	 *
	 * @param project The project of which the dataset configuration should be returned.
	 * @return The dataset configuration of the original data of the given project.
	 */
	@Transactional
	public DatasetConfiguration getDatasetConfiguration(final ProjectEntity project) {
		final DatasetConfigurationEntity datasetConfigurationEntity = project.getOriginalData().getDatasetConfiguration();
		return datasetConfigurationMapper.toDto(datasetConfigurationEntity);
	}

	/**
	 * Updates the file.
	 * If the file is or the file configuration is not stored, nothing will be done.
	 * It does not check if the dataset is confirmed, this has to be done by the caller.
	 *
	 * @param project The project to update.
	 * @throws InternalIOException              If reading the dataset file failed.
	 * @throws InternalMissingHandlingException If no processor for the file type of the file could be found.
	 */
	@Transactional
	protected void updateFileEntity(final ProjectEntity project)
			throws InternalIOException, InternalMissingHandlingException {
		// Check if the file and the file configuration are available
		final FileEntity fileEntity = project.getOriginalData().getFile();
		final LobWrapperEntity file = fileEntity.getFile();
		if (file == null) {
			return;
		}
		final FileConfigurationEntity fileConfiguration = fileEntity.getFileConfiguration();
		if (fileConfiguration == null) {
			return;
		}

		// Update the file-related properties
		final DataProcessor dataProcessor = dataProcessorService.getDataProcessor(fileConfiguration.getFileType());
		dataProcessor.analyzeFile(file.getLobStream(), fileConfiguration);
		final var attributeNames = dataProcessor.getAttributeNames(file.getLobStream(), fileConfiguration);
		fileEntity.setAttributeNames(attributeNames);

		// Re-match the attributes against the new file, mismatches are shown to the user instead of failing
		matchAttributes(project);
	}

	/**
	 * Retrieves the file for the original data and stores it in the database.
	 *
	 * @param project The project to retrieve the file for.
	 * @return General information about the retrieved file.
	 * @throws BadDataSetIdException            If the dataset is already stored.
	 * @throws BadFileException                 If the file could not be read.
	 * @throws BadStateException                If no file configuration is available for the project.
	 * @throws InternalIOException              If reading the data failed.
	 * @throws InternalMissingHandlingException If no processor exists for the selected data source type.
	 * @throws InternalRequestException         If the request retrieving the file from the server failed.
	 */
	@Transactional
	public FileInformation retrieveAndStoreFile(final ProjectEntity project)
			throws BadDataSetIdException, BadFileException, BadStateException, InternalDataSetPersistenceException,
					       InternalIOException, InternalMissingHandlingException, InternalRequestException {
		final Pair<FileType, MultipartFile> result = retrieveFile(project);
		if (result == null) {
			throw new BadStateException(BadStateException.NO_EXTERNAL_DATA_SOURCE,
			                            "Failed to retrieve the file! The data source is set to be a local file.");
		}
		storeFile(project, result.getSecond());

		return getFileInformation(project);
	}

	/**
	 * Estimates the file configuration for the data file of the given project.
	 * Stores the estimation in the database.
	 *
	 * @param project  The project to estimate the file configuration for.
	 * @return The estimation result.
	 * @throws BadDataSetIdException            If the project does not have a data set.
	 * @throws BadFileException                 If the file could not be processed.
	 * @throws BadFileConfigurationException    If the estimated file configuration cannot be applied.
	 * @throws BadStateException                If no file is available for the project.
	 * @throws InternalIOException              If an internal I/O error occurred.
	 * @throws InternalMissingHandlingException If no processor for the file type of the file could be found.
	 */
	@Transactional
	public FileConfigurationEstimation estimateAndStoreFileConfiguration(
			final ProjectEntity project
	) throws BadDataSetIdException, BadFileException, BadFileConfigurationException, BadStateException,
			         InternalDataSetPersistenceException, InternalIOException, InternalMissingHandlingException {
		final FileEntity file = project.getOriginalData().getFile();

		if (file.getFile() == null) {
			throw new BadStateException(BadStateException.NO_DATASET_FILE,
			                            "Failed to estimate the file configuration! No file is available!");
		}

		final FileType fileType = dataProcessorService.getFileTypeByFileName(file.getName());
		final DataProcessor dataProcessor = dataProcessorService.getDataProcessor(fileType);
		final FileConfigurationEstimation estimation = dataProcessor.estimateFileConfiguration(file.getFile(),
		                                                                                       file.getCompatibility());

		storeFileConfiguration(project, estimation.getEstimation());
		return estimation;
	}

	/**
	 * Retrieves the file for the original data of the given project.
	 * If the configuration is not available or the local file should be used, the local given file is returned.
	 *
	 * @param project The project to retrieve the file for.
	 * @return The file type and the file.
	 * @throws BadStateException If no file configuration is available for the project.
	 * @throws InternalMissingHandlingException If no processor exists for the selected data source type.
	 * @throws InternalRequestException If the request retrieving the file from the server failed.
	 */
	@Nullable
	public Pair<FileType, MultipartFile> retrieveFile(final ProjectEntity project)
			throws BadStateException, InternalMissingHandlingException, InternalRequestException {
		var config = project.getOriginalData().getFile().getDataSourceConfiguration();

		if (config == null) {
			throw new BadStateException(BadStateException.NO_DATA_SOURCE_CONFIGURATION,
			                            "Retrieving the file requires the data source configuration to be available!");
		}

		if (config.getDataSourceType() == DataSourceType.LOCAL || config.getServer() == null) {
			return null;
		}

		final var processor = dataSourceProcessorService.getProcessor(config.getDataSourceType());
		return processor.retrieveFile(config.getServer());
	}

	/**
	 * Stores the given file.
	 * If a dataset is already stored for the original data, an exception will be thrown.
	 *
	 * @param project The project where the file should be stored.
	 * @param file    The file to be stored.
	 * @return General information about the file.
	 * @throws BadDataSetIdException            If the data set has already been confirmed.
	 * @throws BadFileException                 If the file could not be read.
	 * @throws InternalIOException              If reading the data failed.
	 * @throws InternalMissingHandlingException If no processor for the file type of the file could be found.
	 */
	@Transactional
	public FileInformation storeFile(final ProjectEntity project, @Nullable final MultipartFile file)
			throws BadDataSetIdException, BadFileException, InternalDataSetPersistenceException, InternalIOException,
					       InternalMissingHandlingException {
		deleteDataSetIfNotConfirmedOrThrow(project.getOriginalData().getDataSet());

		dataProcessorService.validateFileOrThrow(file);

		final FileEntity fileEntity = project.getOriginalData().getFile();
		fileEntity.setName(file.getOriginalFilename());

		try {
			fileEntity.setFile(new LobWrapperEntity(file.getBytes()));
		} catch (final IOException e) {
			throw new BadFileException(BadFileException.NOT_READABLE, "Could not read file");
		}

		determineCompatibleFileTypes(project, fileEntity.getFile());
		updateFileEntity(project);

		log.debug("Stored file containing original data '{}'", file.getOriginalFilename());

		return getFileInformation(project);
	}

	/**
	 * Determines which processors can read the given file.
	 *
	 * @param project The project of which the file information should be returned.
	 * @param file The file to be checked. Must be part of the given project.
	 */
	@Transactional
	protected void determineCompatibleFileTypes(final ProjectEntity project, final LobWrapperEntity file) {
		final FileEntity fileEntity = project.getOriginalData().getFile();

		final FileCompatibilityEntity compatibility = new FileCompatibilityEntity();

		for (final DataProcessor processor : dataProcessorService.getProcessors()) {
			processor.checkFileCompatibility(file, compatibility);
		}

		fileEntity.setCompatibility(compatibility);
	}

	/**
	 * Creates a DTO for the file information of the original data of the given project.
	 * If no file is available, the fields will be null or 0.
	 *
	 * @param project The project of which the file information should be returned.
	 * @return The file information of the original data of the given project.
	 */
	@Transactional
	public FileInformation getFileInformation(final ProjectEntity project) {
		final var fileInformation = new FileInformation();

		final FileEntity file = project.getOriginalData().getFile();
		fileInformation.setName(file.getName());
		fileInformation.setNumberOfAttributes(file.getNumberOfAttributes());

		if (file.getCompatibility() != null) {
			fileInformation.setFhirResourceTypes(file.getCompatibility().getFhirResourceTypes());
			fileInformation.setFhirMaxResourcesPerPatient(file.getCompatibility().getFhirMaxResourcesPerPatient());
			fileInformation.setFhirResourceCounts(file.getCompatibility().getFhirResourceCounts());
			fileInformation.setFhirSortPaths(file.getCompatibility().getFhirSortPaths());
		}

		if (file.getDataSourceConfiguration() != null) {
			fileInformation.setDataSourceType(file.getDataSourceConfiguration().getDataSourceType());
		}

		if (file.getFileConfiguration() != null) {
			fileInformation.setType(file.getFileConfiguration().getFileType());
		} else if (file.getName() != null) {
			try {
				dataProcessorService.getFileTypeByFileName(file.getName());
			} catch (final BadFileException ignored) {
			}
		}

		return fileInformation;
	}

	/**
	 * Matches the attribute configurations of the import configuration against the attributes in the currently
	 * stored file and stores the outcome in the {@link ImportResultEntity}, see {@link AttributeMatcher}.
	 * The attribute configurations of the import configuration are not modified,
	 * so attributes that were previously unmatched can be matched again,
	 * e.g., after the file or the matching strategy has changed.
	 * <p>
	 * Attributes matched by a configuration with {@link AttributePresence#IGNORED} are ignored.
	 * Attributes only present in the configuration are stored in {@link ImportResultEntity#getUnmatchedAttributes()}.
	 * Attributes only present in the data are estimated for {@link HandleDataOnlyStrategy#ESTIMATE_CONFIG},
	 * ignored for {@link HandleDataOnlyStrategy#REMOVE_ATTRIBUTE}, and stay unresolved otherwise.
	 * <p>
	 * Does not enforce the {@link HandleConfigOnlyStrategy#ERROR} and {@link HandleDataOnlyStrategy#ERROR} strategies,
	 * see {@link #throwOnAttributeMismatch(ProjectEntity)}.
	 * Does nothing if the file, the file configuration, or the attribute configurations are not available.
	 *
	 * @param project The project of which the attributes should be matched.
	 * @throws InternalIOException              If reading the file failed.
	 * @throws InternalMissingHandlingException If no processor for the file type of the file could be found.
	 */
	@Transactional
	protected void matchAttributes(final ProjectEntity project)
			throws InternalIOException, InternalMissingHandlingException {
		final FileEntity fileEntity = project.getOriginalData().getFile();
		final LobWrapperEntity file = fileEntity.getFile();
		final FileConfigurationEntity fileConfiguration = fileEntity.getFileConfiguration();
		final List<String> attributesInData = fileEntity.getAttributeNames();
		final ImportConfigurationEntity importConfiguration = project.getOriginalData().getImportConfiguration();
		final DataConfiguration attributes = importConfiguration.getAttributes();
		final ImportResultEntity importResult = project.getOriginalData().getImportResult();
		if (file == null || fileConfiguration == null || attributesInData == null || attributes == null) {
			importResult.setEstimatedAttributes(null);
			importResult.setEstimatedConfidences(null);
			return;
		}

		final AttributeMatcher.DataOnlyHandling dataOnly = switch (importConfiguration.getHandleDataOnly()) {
			case ERROR -> AttributeMatcher.DataOnlyHandling.KEEP;
			case ESTIMATE_CONFIG -> AttributeMatcher.DataOnlyHandling.ESTIMATE;
			case REMOVE_ATTRIBUTE -> AttributeMatcher.DataOnlyHandling.IGNORE;
		};
		// The estimation reads the whole file, so it is only done once and only if required
		final DataConfigurationEstimation[] estimation = new DataConfigurationEstimation[1];
		final AttributeMatcher.EstimationSupplier estimationSupplier = () -> {
			if (estimation[0] == null) {
				estimation[0] = dataProcessorService.getDataProcessor(fileConfiguration.getFileType())
				                                    .estimateDataConfiguration(file.getLobStream(), fileConfiguration,
				                                                               DatatypeEstimationAlgorithm.MOST_ESTIMATED,
				                                                               importConfiguration.getAttributeMatching());
			}
			return estimation[0].getDataConfiguration();
		};
		final AttributeMatcher.Result result = AttributeMatcher.match(attributes.getConfigurations(),
		                                                              importConfiguration.getAttributeMatching(),
		                                                              attributesInData, dataOnly, estimationSupplier);

		importResult.setMatchedAttributes(createDataConfiguration(result.matched()));
		importResult.setIgnoredAttributes(result.ignored());
		importResult.setUnmatchedAttributes(createDataConfiguration(result.configOnly()));
		updateDataSetConfiguration(importResult);

		// Keeps the estimation, so the confidence of estimated attributes can be shown,
		// and estimates attributes without configuration, so a configuration can be suggested to the user
		if (estimation[0] == null &&
		    AttributeMatcher.getUnresolved(result.matched(), List.of(), attributesInData.size()).isEmpty()) {
			importResult.setEstimatedAttributes(null);
			importResult.setEstimatedConfidences(null);
		} else {
			estimationSupplier.estimate();
			importResult.setEstimatedAttributes(createDataConfiguration(
					estimation[0].getDataConfiguration().getConfigurations()));
			final List<Float> confidences = new ArrayList<>();
			for (final float confidence : estimation[0].getConfidences()) {
				confidences.add(confidence);
			}
			importResult.setEstimatedConfidences(confidences);
		}
	}

	/**
	 * Derives the configuration of the dataset from the matched and ignored attributes of the given result.
	 *
	 * @param importResult The import result to update.
	 */
	private void updateDataSetConfiguration(final ImportResultEntity importResult) {
		final DataConfiguration matched = importResult.getMatchedAttributes();
		importResult.setDataConfiguration(matched == null
		                                  ? null
		                                  : AttributeMatcher.toDataSetConfiguration(matched.getConfigurations(),
		                                                                            importResult.getIgnoredAttributes()));
	}

	/**
	 * Creates configurations for the ignored attributes in the data without a matched configuration.
	 * They only contain the index, the name if the data has a header, and {@link AttributePresence#IGNORED}.
	 * Not created for {@link HandleDataOnlyStrategy#REMOVE_ATTRIBUTE}, because these attributes are ignored anyway.
	 *
	 * @param matched          Configurations of the attributes in the data.
	 * @param ignored          Indices of the ignored attributes.
	 * @param attributesInData The names of the attributes in the data.
	 * @param handleDataOnly   The handling of attributes only present in the data.
	 * @return The configurations ordered by their index.
	 */
	private List<ColumnConfiguration> createIgnoreOnlyAttributes(final List<ColumnConfiguration> matched,
	                                                             final List<Integer> ignored,
	                                                             final List<String> attributesInData,
	                                                             final HandleDataOnlyStrategy handleDataOnly) {
		if (handleDataOnly == HandleDataOnlyStrategy.REMOVE_ATTRIBUTE) {
			return List.of();
		}

		final Set<Integer> configured = new HashSet<>();
		matched.forEach(a -> configured.add(a.getIndex()));

		final List<ColumnConfiguration> attributes = new ArrayList<>();
		for (final int index : ignored) {
			if (configured.contains(index) || index >= attributesInData.size()) {
				continue;
			}

			final String name = attributesInData.get(index);
			final ColumnConfiguration attribute = new ColumnConfiguration(index, name.isEmpty() ? null : name, null,
			                                                              null, new ArrayList<>());
			attribute.setPresence(AttributePresence.IGNORED);
			attributes.add(attribute);
		}
		return attributes;
	}

	/**
	 * Throws an exception if the given matching strategy cannot be applied to the file of the given project.
	 * {@link AttributeMatchingStrategy#FHIR_PATH} requires a FHIR file.
	 * Does nothing if the file configuration is not available.
	 *
	 * @param project  The project.
	 * @param strategy The matching strategy.
	 * @throws BadDataConfigurationException If the strategy cannot be applied.
	 */
	private void throwIfStrategyUnsupported(final ProjectEntity project, final AttributeMatchingStrategy strategy)
			throws BadDataConfigurationException {
		final FileConfigurationEntity fileConfiguration = project.getOriginalData().getFile().getFileConfiguration();
		if (strategy != AttributeMatchingStrategy.FHIR_PATH || fileConfiguration == null) {
			return;
		}

		final FileType fileType = fileConfiguration.getFileType();
		if (fileType != FileType.FHIR_BUNDLE && fileType != FileType.FHIR_NDJSON) {
			throw new BadDataConfigurationException(BadDataConfigurationException.UNSUPPORTED_MATCHING_STRATEGY,
			                                        "Matching attributes by their FHIR path requires a FHIR file!");
		}
	}

	/**
	 * Throws an exception if the given attribute configurations cannot be matched by their FHIR path,
	 * i.e., a configuration has no FHIR path or multiple configurations have the same path.
	 *
	 * @param attributes The attribute configurations.
	 * @throws BadDataConfigurationException If the configurations are invalid, contains the validation errors.
	 */
	private void throwIfFhirPathsInvalid(@Nullable final List<ColumnConfiguration> attributes)
			throws BadDataConfigurationException {
		if (attributes == null) {
			return;
		}

		final Map<String, Set<String>> errors = new LinkedHashMap<>();
		final Set<String> fhirPaths = new HashSet<>();
		for (int i = 0; i < attributes.size(); i++) {
			final String fhirPath = attributes.get(i).getFhirPath();
			if (fhirPath == null || fhirPath.isBlank()) {
				errors.computeIfAbsent("attributes[" + i + "].fhirPath", key -> new HashSet<>())
				      .add("The FHIR path must not be empty!");
			} else if (!fhirPaths.add(fhirPath)) {
				errors.computeIfAbsent("attributes[" + i + "].fhirPath", key -> new HashSet<>())
				      .add("The FHIR path must be unique!");
			}
		}

		if (!errors.isEmpty()) {
			throw new BadDataConfigurationException(BadDataConfigurationException.INVALID_CONFIGURATION,
			                                        "The attributes cannot be matched by their FHIR path.",
			                                        new ErrorDetails().withValidationErrors(errors));
		}
	}

	/**
	 * Creates a data configuration containing a copy of the given list.
	 *
	 * @param attributes The attribute configurations, null for an empty configuration.
	 * @return The new data configuration.
	 */
	private DataConfiguration createDataConfiguration(@Nullable final List<ColumnConfiguration> attributes) {
		final DataConfiguration dataConfiguration = new DataConfiguration();
		dataConfiguration.setConfigurations(attributes == null ? new ArrayList<>() : new ArrayList<>(attributes));
		return dataConfiguration;
	}

	/**
	 * Determines the attributes in the data that are neither configured nor ignored.
	 *
	 * @param project The project.
	 * @return The unresolved attributes, empty if the file or the attribute matching is not available.
	 */
	@Transactional(readOnly = true)
	public List<AttributeMatchingResult> getUnresolvedAttributes(final ProjectEntity project) {
		final List<Integer> ignored = project.getOriginalData().getImportResult().getIgnoredAttributes();
		return getAttributesWithoutConfiguration(project).stream()
		                                                 .filter(a -> !ignored.contains(a.getIndex()))
		                                                 .toList();
	}

	/**
	 * Determines the attributes in the data without a configuration, including ignored attributes.
	 *
	 * @param project The project.
	 * @return The attributes, empty if the file or the attribute matching is not available.
	 */
	private List<AttributeMatchingResult> getAttributesWithoutConfiguration(final ProjectEntity project) {
		final List<String> attributesInData = project.getOriginalData().getFile().getAttributeNames();
		final DataConfiguration matched = project.getOriginalData().getImportResult().getMatchedAttributes();
		if (attributesInData == null || matched == null) {
			return List.of();
		}

		final List<AttributeMatchingResult> result = new ArrayList<>();
		for (final int index : AttributeMatcher.getUnresolved(matched.getConfigurations(), List.of(),
		                                                      attributesInData.size())) {
			result.add(new AttributeMatchingResult(index, attributesInData.get(index),
			                                       AttributeMatchOutcome.DATA_ONLY));
		}
		return result;
	}

	/**
	 * Validates the given configuration of a dataset.
	 *
	 * @param dataSetConfiguration The configuration to validate.
	 * @throws BadDataConfigurationException If the configuration is invalid, contains the validation errors.
	 */
	private void throwIfInvalid(final DataConfiguration dataSetConfiguration) throws BadDataConfigurationException {
		final Set<ConstraintViolation<DataConfiguration>> violations = validator.validate(dataSetConfiguration);
		if (violations.isEmpty()) {
			return;
		}

		final Map<String, Set<String>> errors = new HashMap<>();
		for (final ConstraintViolation<DataConfiguration> violation : violations) {
			errors.computeIfAbsent(violation.getPropertyPath().toString(), key -> new HashSet<>())
			      .add(violation.getMessage());
		}
		throw new BadDataConfigurationException(BadDataConfigurationException.INVALID_CONFIGURATION,
		                                        "The data configuration is invalid.",
		                                        new ErrorDetails().withValidationErrors(errors));
	}

	/**
	 * Throws an exception if the current attribute matching of the original data contains mismatches
	 * that are not allowed by the import configuration.
	 * Attributes only present in the configuration are the unmatched attributes of the import result that are
	 * required, see {@link AttributeMatcher#isRequired}.
	 * Attributes only present in the data are determined by {@link #getUnresolvedAttributes(ProjectEntity)}.
	 *
	 * @param project The project containing the import configuration.
	 * @throws BadDataConfigurationException If the mismatches are not allowed.
	 */
	private void throwOnAttributeMismatch(final ProjectEntity project) throws BadDataConfigurationException {
		final ImportConfigurationEntity importConfiguration = project.getOriginalData().getImportConfiguration();
		final DataConfiguration unmatchedAttributes = project.getOriginalData().getImportResult()
		                                                     .getUnmatchedAttributes();
		final Set<AttributeMatchingResult> errors = new HashSet<>();

		if (unmatchedAttributes != null) {
			for (final ColumnConfiguration attribute : unmatchedAttributes.getConfigurations()) {
				if (!AttributeMatcher.isRequired(attribute, importConfiguration.getHandleConfigOnly())) {
					continue;
				}
				errors.add(new AttributeMatchingResult(attribute.getIndex(),
				                                       attribute.getName() != null
				                                       ? attribute.getName()
				                                       : attribute.getFhirPath(),
				                                       AttributeMatchOutcome.CONFIG_ONLY));
			}
		}

		if (importConfiguration.getHandleDataOnly() == HandleDataOnlyStrategy.ERROR) {
			errors.addAll(getUnresolvedAttributes(project));
		}

		if (!errors.isEmpty()) {
			throw new BadDataConfigurationException(BadDataConfigurationException.ATTRIBUTE_MISMATCH,
			                                        "Attribute matching between the data and the configuration failed.",
			                                        new ErrorDetails().withAttributeMismatches(errors));
		}
	}

	/**
	 * Update the dataset of the original data with the currently stored configurations and file.
	 * This is only allowed if the dataset is not confirmed yet.
	 *
	 * @param project The project to update.
	 * @throws BadArgumentException                If the given configurations are invalid.
	 * @throws BadDataConfigurationException       If the number of attributes does not match with the stored data configuration.
	 *                                             If the attributes do not match and the import configuration forbids it.
	 * @throws BadDatasetException                 If the data file could not be converted into a table.
	 * @throws BadDataSetIdException               If the dataset is already confirmed.
	 * @throws BadStateException                   If the file or any configuration are not available.
	 * @throws InternalDataSetPersistenceException If the dataset could not be stored due to an internal error.
	 * @throws InternalIOException                 If reading the file failed.
	 * @throws InternalMissingHandlingException    If no processor for the file type of the file could be found.
	 */
	@Transactional
	public Long storeOriginalDataset(final ProjectEntity project)
			throws BadArgumentException, BadDataConfigurationException, BadDatasetException, BadDataSetIdException,
					       BadStateException, InternalDataSetPersistenceException, InternalIOException,
					       InternalMissingHandlingException {
		// Check if the file and the file configuration are available
		final FileEntity fileEntity = project.getOriginalData().getFile();
		final LobWrapperEntity file = fileEntity.getFile();
		if (file == null) {
			throw new BadStateException(BadStateException.NO_DATASET_FILE,
			                            "Storing the dataset requires the file for the dataset to be selected!");
		}
		final FileConfigurationEntity fileConfiguration = fileEntity.getFileConfiguration();
		if (fileConfiguration == null) {
			throw new BadStateException(BadStateException.NO_DATASET_FILE_CONFIGURATION,
			                            "Storing the dataset requires the file configuration!");
		}
		// Check if the attributes are configured
		final ImportResultEntity importResult = project.getOriginalData().getImportResult();
		final DataConfiguration matchedAttributes = importResult.getMatchedAttributes();
		final List<String> attributesInData = fileEntity.getAttributeNames();
		if (matchedAttributes == null || attributesInData == null) {
			throw new BadStateException(BadStateException.NO_ORIGINAL_DATA_CONFIGURATION,
			                            "Storing the dataset requires the attributes to be configured!");
		}
		throwOnAttributeMismatch(project);

		// Unresolved attributes that are allowed are not imported, like ignored attributes
		final Set<Integer> excluded = new HashSet<>(importResult.getIgnoredAttributes());
		excluded.addAll(AttributeMatcher.getUnresolved(matchedAttributes.getConfigurations(), excluded,
		                                               attributesInData.size()));
		final DataConfiguration dataSetConfiguration = AttributeMatcher.toDataSetConfiguration(
				matchedAttributes.getConfigurations(), excluded);
		throwIfInvalid(dataSetConfiguration);
		final DataConfiguration readConfiguration = AttributeMatcher.toReadConfiguration(
				matchedAttributes.getConfigurations(), excluded, attributesInData);
		checkFile(project, readConfiguration);

		// Read all attributes and remove the excluded ones afterward
		final DataProcessor dataProcessor = dataProcessorService.getDataProcessor(fileConfiguration.getFileType());
		final TransformationResult transformationResult = AttributeMatcher.project(
				dataProcessor.read(file.getLobStream(), fileConfiguration, readConfiguration),
				AttributeMatcher.getSourceIndices(matchedAttributes.getConfigurations(), excluded),
				dataSetConfiguration);
		final Long id = doStoreOriginalTransformationResult(transformationResult, project);
		updateHoldOutSplit(project);

		return id;
	}

	/**
	 * Deletes the original dataset table associated with the given project.
	 * If the dataset is confirmed, an exception will be thrown.
	 * If no dataset is stored, nothing will be done.
	 *
	 * @param projectEntity   The project of which the dataset should be deleted.
	 * @throws BadDataSetIdException               If the dataset is confirmed.
	 * @throws InternalDataSetPersistenceException If there is an issue with the dataset persistence.
	 */
	@Transactional
	public void deleteOriginalDataset(final ProjectEntity projectEntity)
			throws BadDataSetIdException, InternalDataSetPersistenceException {
		deleteDataSetIfNotConfirmedOrThrow(projectEntity.getOriginalData().getDataSet());
	}

	/**
	 * Similar to {@link #deleteOriginalDataset(ProjectEntity)}, but does not throw an exception if the dataset is confirmed.
	 */
	@Transactional
	public void deleteOriginalDatasetIgnoreConfirmed(final ProjectEntity projectEntity)
			throws InternalDataSetPersistenceException {
		deleteDataSet(projectEntity.getOriginalData().getDataSet());
	}

	/**
	 * Stores the given TransformationResult as the original data by storing the DataSet,
	 * the DataConfiguration, and the transformation errors into the database
	 * and associates them with the given step in the given project.
	 * The table for the DataSet will be generated automatically.
	 * Returns an ID to access the data.
	 *
	 * @param transformationResult The transformation result to be stored.
	 * @param project              The project.
	 * @return The ID of the data set.
	 * @throws BadDataConfigurationException       If the number of attributes does not match with the stored data configuration.
	 * @throws BadDataSetIdException               If the data set is already stored.
	 * @throws BadStateException                   If no file for the original data has been selected.
	 * @throws InternalDataSetPersistenceException If the data set could not be stored.
	 * @throws InternalIOException                 If reading the FHIR bundle file from the database failed.
	 * @throws InternalMissingHandlingException    If no processor is available for the currently stored file.
	 */
	@Transactional
	public Long storeOriginalTransformationResult(final TransformationResult transformationResult,
	                                              final ProjectEntity project)
			throws BadDataConfigurationException, BadDataSetIdException, BadStateException,
					       InternalDataSetPersistenceException, InternalIOException, InternalMissingHandlingException {
		// Test configuration
		checkFile(project, transformationResult.getDataSet().getDataConfiguration());

		return doStoreOriginalTransformationResult(transformationResult, project);
	}

	/**
	 * Stores the given transformation result as the original data without validating it against the file,
	 * see {@link #storeOriginalTransformationResult(TransformationResult, ProjectEntity)}.
	 *
	 * @param transformationResult The transformation result to be stored.
	 * @param project              The project.
	 * @return The ID of the data set.
	 * @throws BadDataConfigurationException       If the dataset could not be stored with its configuration.
	 * @throws BadDataSetIdException               If the data set is already confirmed.
	 * @throws InternalDataSetPersistenceException If the data set could not be stored.
	 */
	private Long doStoreOriginalTransformationResult(final TransformationResult transformationResult,
	                                                 final ProjectEntity project)
			throws BadDataConfigurationException, BadDataSetIdException, InternalDataSetPersistenceException {
		final DataSet dataSet = transformationResult.getDataSet();

		// Delete the existing data set
		deleteDataSetIfNotConfirmedOrThrow(project.getOriginalData().getDataSet());

		// Store configuration
		DataSetEntity dataSetEntity = doStoreOriginalDataSet(project, dataSet.getDataConfiguration());

		// Store transformation errors
		storeTransformationErrors(transformationResult, dataSetEntity);

		dataSetEntity = storeDataSet(dataSet, dataSetEntity);

		log.debug("Stored transformation result for original data");

		return dataSetEntity.getId();
	}

	/**
	 * Stores the given TransformationResult by storing the DataSet,
	 * the DataConfiguration, and the transformation errors into the database
	 * and associates them with the given process.
	 * The table for the DataSet will be generated automatically.
	 *
	 * @param transformationResult TransformationResult to store.
	 * @param dataProcessingEntity The job that created the data set.
	 * @param processed            The steps that created the data set.
	 * @throws BadDataConfigurationException       If the data configuration is not valid.
	 * @throws BadDataSetIdException               If the data has already been confirmed.
	 * @throws BadStateException                   If the file for the dataset has not been selected.
	 * @throws InternalDataSetPersistenceException If the data set could not be stored due to an internal error.
	 * @throws InternalIOException                 If reading the FHIR bundle file from the database failed.
	 * @throws InternalMissingHandlingException    If no processor is available for the currently stored file.
	 */
	@Transactional
	public void storeTransformationResult(final TransformationResult transformationResult,
	                                      final DataProcessingEntity dataProcessingEntity,
	                                      final List<Job> processed)
			throws BadDataConfigurationException, BadDataSetIdException, BadStateException, InternalDataSetPersistenceException, InternalIOException, InternalMissingHandlingException {
		final ProjectEntity project = dataProcessingEntity.getExecutionStep().getPipeline().getProject();
		final DataSet dataSet = transformationResult.getDataSet();
		final DataConfiguration dataConfiguration = dataSet.getDataConfiguration();

		// Test configuration
		checkFile(project, dataConfiguration);

		// Delete the existing data set
		deleteDataSetIfNotConfirmedOrThrow(dataProcessingEntity.getDataSet());

		// Create the dataset
		final DataSetEntity dataSetEntity = doStoreDataSet(dataProcessingEntity, processed);

		dataProcessingRepository.save(dataProcessingEntity);

		// Store transformation errors
		storeTransformationErrors(transformationResult, dataSetEntity);

		storeDataSet(dataSet, dataSetEntity);

		log.debug("Stored transformation result for job {}", dataProcessingEntity.getJob().getName());
	}

	/**
	 * Updates the hold-out split of the original data set according to the current dataset configuration.
	 *
	 * @param project The project to update.
	 * @throws BadStateException                   If the state of the data forbids to create the hold-out split.
	 * @throws BadArgumentException                If the given percentage is invalid.
	 * @throws InternalDataSetPersistenceException If executing the queries failed.
	 */
	@Transactional
	protected void updateHoldOutSplit(final ProjectEntity project)
			throws BadArgumentException, BadStateException, InternalDataSetPersistenceException {
		// Check if the dataset is available and if the data was stored before
		final DataSetEntity originalDataSet = project.getOriginalData().getDataSet();
		if (originalDataSet == null || !originalDataSet.isStoredData()) {
			return;
		}

		final DatasetConfigurationEntity datasetConfiguration = project.getOriginalData().getDatasetConfiguration();
		if (!datasetConfiguration.isCreateHoldOutSplit() || datasetConfiguration.getHoldOutSplitPercentage() == 0) {
			removeHoldOutSplit(originalDataSet);
		} else {
			createHoldOutSplit(project, datasetConfiguration.getHoldOutSplitPercentage());
		}
	}

	/**
	 * Removes the hold-out split from the given data set.
	 *
	 * @param dataSet The data set to remove the hold-out split from.
	 * @throws InternalDataSetPersistenceException If executing the queries failed.
	 */
	@Transactional
	protected void removeHoldOutSplit(final DataSetEntity dataSet) throws InternalDataSetPersistenceException {
		if (!dataSet.isHasHoldOut()) {
			return;
		}

		final String tableName = getTableName(dataSet.getId());

		try {
			setAllHoldOutRows(tableName, false);
		} catch (final SQLException e) {
			throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.HOLD_OUT,
			                                              "Failed to reset the hold-out split!", e);
		}

		dataSet.setHasHoldOut(false);
		dataSet.setHoldOutSeed(0);

		log.debug("Removed hold-out split for dataset {}", dataSet.getId());
	}

	/**
	 * Creates the hold-out split for the original data set.
	 * This is only possible if the data is stored and not confirmed.
	 *
	 * @param project           The project.
	 * @param holdOutPercentage The percentage of rows that should be added to the hol-out split. Must be between 0 and 1.
	 * @throws BadStateException                   If the state of the data forbids to create the hold-out split.
	 * @throws BadArgumentException                If the given percentage is invalid.
	 * @throws InternalDataSetPersistenceException If executing the queries failed.
	 */
	@Transactional
	protected void createHoldOutSplit(final ProjectEntity project, final float holdOutPercentage)
			throws BadStateException, BadArgumentException, InternalDataSetPersistenceException {
		final DataSetEntity dataset = project.getOriginalData().getDataSet();
		if (dataset == null || !dataset.isStoredData()) {
			throw new BadStateException(BadStateException.NO_DATA_SET,
			                            "Creating the hold-out split requires the original date set to be stored!");
		}

		if (dataset.isConfirmedData()) {
			throw new BadStateException(BadStateException.DATE_CONFIRMED,
			                            "Creating the hold-out split cannot be done after the data has been confirmed!");
		}

		if (holdOutPercentage < 0 || holdOutPercentage > 1) {
			throw new BadArgumentException(BadArgumentException.HOLD_OUT_PERCENTAGE,
			                               "Hold out percentage must be between 0 and 1!");
		}

		// Reset existing hold-out split
		removeHoldOutSplit(project.getOriginalData().getDataSet());
		projectRepository.save(project);

		// Set the seed
		final int seed = project.randomInt();
		dataset.setHoldOutSeed(seed);

		// Create new hold-out split
		try {
			createHoldOutSplit(dataset, holdOutPercentage, seed);
		} catch (final SQLException e) {
			throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.HOLD_OUT,
			                                              "Failed to create the hold-out split!", e);
		}

		dataset.setHasHoldOut(true);
		projectRepository.save(project);

		log.debug("Created hold-out split with percentage {} for dataset {}", holdOutPercentage, dataset.getId());
	}

	/**
	 * Creates the hold-out split for the given dataset.
	 *
	 * @param dataset           The dataset for which the hold-out split should be created.
	 * @param holdOutPercentage The percentage of rows that should be added to the hold-out split. Must be between 0 and 1.
	 * @param seed              The seed for the random number generator used to create the hold-out split.
	 * @throws InternalDataSetPersistenceException If the number of rows could not be retrieved.
	 * @throws SQLException                        If an error occurs while interacting with the database.
	 */
	private void createHoldOutSplit(final DataSetEntity dataset, final float holdOutPercentage, final int seed)
			throws InternalDataSetPersistenceException, SQLException {
		final String tableName = getTableName(dataset.getId());

		final int rowCount = countEntries(dataset.getId());
		final int holdOutRows = Math.round(rowCount * holdOutPercentage);

		if (holdOutRows <= 0) {
			return;
		}

		if (holdOutRows >= rowCount) {
			setAllHoldOutRows(tableName, true);
			return;
		}

		/*
		 * For large percentages, it is cheaper to mark all rows as hold-out
		 * and then mark only the smaller non-hold-out sample back to false.
		 */
		if (holdOutRows <= rowCount / 2) {
			final Set<Integer> selectedRows = sampleRowNumbers(rowCount, holdOutRows, seed);
			updateHoldOutRowsChunked(tableName, selectedRows, true);
		} else {
			setAllHoldOutRows(tableName, true);

			final int nonHoldOutRows = rowCount - holdOutRows;
			final Set<Integer> selectedRows = sampleRowNumbers(rowCount, nonHoldOutRows, seed);
			updateHoldOutRowsChunked(tableName, selectedRows, false);
		}
	}

	/**
	 * Samples the given number of row numbers from the given row count.
	 *
	 * @param rowCount   The total number of rows.
	 * @param sampleSize The number of rows that should be sampled.
	 * @param seed       The seed for the random number generator.
	 * @return Set of row numbers that were sampled.
	 */
	private Set<Integer> sampleRowNumbers(final int rowCount, final int sampleSize, final int seed) {
		final Random random = new Random(seed);
		final Set<Integer> selectedRows = new HashSet<>(sampleSize);

		for (int i = rowCount - sampleSize; i < rowCount; i++) {
			final int candidate = random.nextInt(i + 1);

			if (!selectedRows.add(candidate)) {
				selectedRows.add(i);
			}
		}

		return selectedRows;
	}

	/**
	 * Sets the hold-out flag for all rows in the given table to the given value.
	 *
	 * @param tableName The name of the table.
	 * @param holdOut   Flag value.
	 * @throws SQLException If setting the hold-out flag failed.
	 */
	private void setAllHoldOutRows(final String tableName, final boolean holdOut) throws SQLException {
		final String query =
				"UPDATE " + tableName +
				" SET " + DataschemeGenerator.HOLD_OUT_FLAG_NAME + " = ?";

		try (final PreparedStatement statement = connection.prepareStatement(query)) {
			statement.setQueryTimeout(20);
			statement.setBoolean(1, holdOut);
			statement.executeUpdate();
		}
	}

	/**
	 * Sets the hold-out flag for the given row numbers in the given table to the given value.
	 * Uses chunking to avoid issues with too many parameters in the query for large data sets.
	 *
	 * @param tableName  The name of the table.
	 * @param rowNumbers The row numbers to update.
	 * @param holdOut    Flag value.
	 * @throws SQLException If updating the hold-out flag failed.
	 */
	private void updateHoldOutRowsChunked(final String tableName, final Collection<Integer> rowNumbers,
	                                      final boolean holdOut)
			throws SQLException {
		final int chunkSize = 500;
		final List<Integer> rowNumberList = new ArrayList<>(rowNumbers);

		for (int start = 0; start < rowNumberList.size(); start += chunkSize) {
			final int end = Math.min(start + chunkSize, rowNumberList.size());
			updateHoldOutRows(tableName, rowNumberList.subList(start, end), holdOut);
		}
	}

	/**
	 * Updates the hold-out flag for the given row numbers in the given table.
	 * Prefer using {@link #updateHoldOutRowsChunked(String, Collection, boolean)} for better performance with large datasets.
	 *
	 * @param tableName  The name of the table.
	 * @param rowNumbers The row numbers to update.
	 * @param holdOut    Flag value.
	 * @throws SQLException If updating the hold-out flag failed.
	 */
	private void updateHoldOutRows(final String tableName, final List<Integer> rowNumbers, final boolean holdOut)
			throws SQLException {
		if (rowNumbers.isEmpty()) {
			return;
		}

		final String placeholders = String.join(",", Collections.nCopies(rowNumbers.size(), "?"));
		final String query =
				"UPDATE " + tableName +
				" SET " + DataschemeGenerator.HOLD_OUT_FLAG_NAME + " = ?" +
				" WHERE " + DataschemeGenerator.ROW_INDEX_NAME + " IN (" + placeholders + ")";

		try (final PreparedStatement statement = connection.prepareStatement(query)) {
			statement.setQueryTimeout(20);
			statement.setBoolean(1, holdOut);

			for (int i = 0; i < rowNumbers.size(); i++) {
				statement.setInt(i + 2, rowNumbers.get(i));
			}

			statement.executeUpdate();
		}
	}

	/**
	 * Stores an arbitrary configuration under the given identifier.
	 * If a configuration with the given name is already present, it will be overwritten.
	 * If the configuration has changed and is used by processes, marks them as outdated.
	 *
	 * @param configName    Identifier for the configuration.
	 * @param configuration Configuration to store.
	 * @param project       The project the configuration should be associated with.
	 * @throws BadConfigurationNameException If the configuration name is not defined.
	 * @throws BadStateException             If the process is running or scheduled.
	 */
	@Transactional
	public void storeConfiguration(final String configName, @Nullable final String configuration,
	                               final ProjectEntity project
	) throws BadStateException, BadConfigurationNameException {
		final var configDefinition = stepService.getExternalConfiguration(configName);
		ConfigurationListEntity configurationList = project.addConfigurationList(configDefinition);

		BackgroundProcessConfiguration config;
		if (configurationList.getConfigurations().isEmpty()) {
			config = new BackgroundProcessConfiguration();
			configurationList.getConfigurations().add(config);
			config.setConfigurationIndex(configurationList.getConfigurations().size() - 1);
		} else {
			config = configurationList.getConfigurations().get(0);

			for (final var usage : config.getUsages()) {

				if (usage.getExternalProcessStatus() == ProcessStatus.SCHEDULED ||
				    usage.getExternalProcessStatus() == ProcessStatus.RUNNING) {
					throw new BadStateException(BadStateException.PROCESS_STARTED,
					                            "Process cannot be configured if the it is scheduled or started!");
				}
			}
		}

		if (!Objects.equals(configuration, config.getConfiguration())) {
			config.setConfiguration(configuration);

			for (final BackgroundProcessEntity usage: config.getUsages()) {
				markProcessOutdated(usage);
			}
		}

		log.debug("Stored configuration for {}", configName);

		projectRepository.save(project);
	}

	/**
	 * Returns the info objects of the data set associated with the given source in the given project.
	 *
	 * @param project       The project
	 * @param dataSetSource Source of the data set.
	 * @return The info object.
	 * @throws BadDataSetIdException                     If no dataset exists.
	 * @throws BadStateException                         If the data set does not exist.
	 *                                                   If the given dataset is not the original one and the project does not have one.
	 * @throws BadStepNameException                      If the source is a job and the job does not exist or does not have a data set.
	 * @throws InternalApplicationConfigurationException If the process is not configured correctly
	 * @throws InternalDataSetPersistenceException       If the internal queries failed.
	 * @throws InternalInvalidStateException             If the application is in an invalid state.
	 * @throws InternalMissingHandlingException          If no handling exists for the selector of the process.
	 */
	public DataSetInfo getInfo(final ProjectEntity project, final DataSetSource dataSetSource)
			throws BadDataSetIdException, InternalDataSetPersistenceException, BadStepNameException, InternalApplicationConfigurationException, BadStateException, InternalInvalidStateException, InternalMissingHandlingException {
		final DataSetEntity dataSetEntity = dataSetService.getDataSetEntityOrThrow(project, dataSetSource);
		return getInfo(dataSetEntity);
	}

	/**
	 * Returns the info objects of the given dataset.
	 *
	 * @param dataSetEntity The dataset.
	 * @return The info object.
	 * @throws BadStateException                   If the given dataset is not the original one and the project does not have one.
	 * @throws InternalDataSetPersistenceException If the internal queries failed.
	 */
	public DataSetInfo getInfo(final DataSetEntity dataSetEntity)
			throws BadStateException, InternalDataSetPersistenceException {
		final OriginalDataEntity originalData = dataSetEntity.getOriginalData();
		final DataConfigurationInfo dataConfigurationInfo = getDataConfigurationInfo(
				dataSetEntity.getProject().getOriginalData().getImportResult().getDataConfiguration());

		if (!dataSetEntity.isStoredData()) {
			final Integer numberRetainedRows = originalData == null ? 0 : null;
			return new DataSetInfo(0, 0, false, 0.0f, 0, 0, numberRetainedRows, dataConfigurationInfo);
		}

		final int rows = getNumberRows(dataSetEntity);
		final int invalidRows = countInvalidRows(dataSetEntity.getId());

		boolean hasHoldOutSplit = dataSetEntity.isHasHoldOut();
		float holdOutPercentage = 0.0f;

		int numberHoldOutRows = 0;
		int numberInvalidHoldOutRows = 0;

		Integer numberRetainedRows = null;

		if (originalData != null) {
			holdOutPercentage = originalData.getDatasetConfiguration().getHoldOutSplitPercentage();

			if (hasHoldOutSplit) {
				numberHoldOutRows = getNumberHoldOutRows(dataSetEntity);
				numberInvalidHoldOutRows = countEntries(dataSetEntity.getId(), HoldOutSelector.HOLD_OUT, RowSelector.ERRORS, null);
			}
		} else {
			numberRetainedRows = getNumberOfRetainedRows(dataSetEntity);
		}

		return new DataSetInfo(rows, invalidRows, hasHoldOutSplit, holdOutPercentage, numberHoldOutRows,
		                       numberInvalidHoldOutRows, numberRetainedRows, dataConfigurationInfo);
	}

	/**
	 * Exports the configuration of the data set associated with the given project and source.
	 *
	 * @param project       The project of which the configuration should be exported.
	 * @param dataSetSource Source of the data set.
	 * @return The configuration.
	 * @throws BadDataSetIdException                     If no DataConfiguration is associated with the given project.
	 * @throws BadStateException                         If the data set does not exist.
	 * @throws BadStepNameException                      If the source is a job and the job does not exist or does not have a data set.
	 * @throws InternalApplicationConfigurationException If the process is not configured correctly
	 * @throws InternalInvalidStateException             If the application is in an invalid state.
	 * @throws InternalIOException                       If the DataConfiguration could not be deserialized from the stored JSON.
	 * @throws InternalMissingHandlingException          If no handling exists for the selector of the process.
	 */
	@Transactional
	public DataConfiguration exportDataConfiguration(final ProjectEntity project, final DataSetSource dataSetSource)
			throws BadDataSetIdException, InternalIOException, BadStepNameException, InternalApplicationConfigurationException, BadStateException, InternalInvalidStateException, InternalMissingHandlingException {
		dataSetService.getDataSetEntityOrThrow(project, dataSetSource);
		return exportOriginalDataConfiguration(project);
	}

	/**
	 * Exports the configuration of the original dataset of the given project.
	 *
	 * @param project The project of which the configuration should be exported.
	 * @return The data configuration.
	 * @throws BadStateException   If the data configuration does not exist.
	 * @throws InternalIOException If the DataConfiguration could not be deserialized from the stored JSON.
	 */
	@Transactional
	public DataConfiguration exportOriginalDataConfiguration(final ProjectEntity project)
			throws BadStateException, InternalIOException {
		final DataConfiguration dataConfiguration = project.getOriginalData().getImportResult()
		                                                  .getDataConfiguration();
		if (dataConfiguration == null) {
			throw new BadStateException(BadStateException.NO_ORIGINAL_DATA_CONFIGURATION,
			                            "No original data configuration available!");
		}

		return getDetachedDataConfiguration(dataConfiguration);
	}

	/**
	 * Exports the data set associated with the given project.
	 *
	 * @param project         The project of which the data set should be exported.
	 * @param holdOutSelector Which hold-out rows should be selected.
	 * @param dataSetSource   Source of the data set.
	 * @return The DataSet.
	 * @throws BadDataSetIdException                     If no DataConfiguration is associated with the given project.
	 * @throws BadStateException                         If the data set does not exist.
	 * @throws BadStepNameException                      If the source is a job and the job does not exist or does not have a data set.
	 * @throws InternalApplicationConfigurationException If the process is not configured correctly
	 * @throws InternalDataSetPersistenceException       If the data set could not be exported due to an internal error.
	 * @throws InternalInvalidStateException             If the application is in an invalid state.
	 * @throws InternalIOException                       If the DataConfiguration could not be deserialized from the stored JSON.
	 * @throws InternalMissingHandlingException          If no handling exists for the selector of the process.
	 */
	@Transactional
	public DataSet exportDataSet(final ProjectEntity project, final HoldOutSelector holdOutSelector,
	                             final DataSetSource dataSetSource)
			throws InternalDataSetPersistenceException, BadDataSetIdException, InternalIOException, BadStepNameException, InternalApplicationConfigurationException, BadStateException, InternalInvalidStateException, InternalMissingHandlingException {
		try {
			return exportDataSet(project, new ArrayList<>(), holdOutSelector, dataSetSource);
		} catch (final BadColumnNameException e) {
			throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.DATA_SET_EXPORT,
			                                              "Failed to export the dataset due to an error in the column selection!",
			                                              e);
		}
	}

	/**
	 * Exports the data of the given DataSetEntity.
	 *
	 * @param dataSetEntity   The data set entity.
	 * @param holdOutSelector Which hold-out rows should be selected.
	 * @return The data of the data set.
	 * @throws InternalDataSetPersistenceException If the data could not be exported.
	 * @throws InternalIOException                 If the data configuration could not be loaded.
	 */
	@Transactional
	public DataSet exportDataSet(final DataSetEntity dataSetEntity, final HoldOutSelector holdOutSelector)
			throws InternalDataSetPersistenceException, InternalIOException {
		try {
			return exportDataSet(dataSetEntity, new ArrayList<>(), holdOutSelector);
		} catch (final BadColumnNameException e) {
			throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.DATA_SET_EXPORT,
			                                              "Failed to export the dataset due to an error in the column selection!",
			                                              e);
		}
	}

	/**
	 * Exports the data set associated with the given project and selector.
	 * Returns the columns with the given names in the given order.
	 * If no column names are provided, all columns are exported.
	 *
	 * @param project         The project of which the data set should be exported.
	 * @param columnNames     Names of the columns to export. If empty, all columns will be exported.
	 * @param holdOutSelector Which hold-out rows should be selected.
	 * @param dataSetSource   Source of the data set.
	 * @return The DataSet.
	 * @throws BadColumnNameException                    If the data set does not contain a column with the given names.
	 * @throws BadDataSetIdException                     If no DataConfiguration is associated with the given project.
	 * @throws BadStateException                         If the data set does not exist.
	 * @throws BadStepNameException                      If the source is a job and the job does not exist or does not have a data set.
	 * @throws InternalApplicationConfigurationException If the process is not configured correctly
	 * @throws InternalDataSetPersistenceException       If the data set could not be exported due to an internal error.
	 * @throws InternalIOException                       If the DataConfiguration could not be deserialized from the stored JSON.
	 * @throws InternalInvalidStateException             If the application is in an invalid state.
	 * @throws InternalMissingHandlingException          If no handling exists for the selector of the process.
	 */
	@Transactional
	public DataSet exportDataSet(final ProjectEntity project, final List<String> columnNames,
	                             final HoldOutSelector holdOutSelector, final DataSetSource dataSetSource)
			throws BadColumnNameException, BadDataSetIdException, InternalDataSetPersistenceException, InternalIOException, BadStepNameException, InternalApplicationConfigurationException, BadStateException, InternalInvalidStateException, InternalMissingHandlingException {
		final DataSetEntity dataSetEntity = dataSetService.getDataSetEntityOrThrow(project, dataSetSource);
		return exportDataSet(dataSetEntity, columnNames, holdOutSelector);
	}

	/**
	 * Exports the data of the given DataSetEntity.
	 * Returns the columns with the given names in the given order.
	 * If no column names are provided, all columns are exported.
	 *
	 * @param dataSetEntity   The data set entity.
	 * @param columnNames     Names of the columns to export. If empty, all columns will be exported.
	 * @param holdOutSelector Which hold-out rows should be selected.
	 * @return The DataSet.
	 * @throws BadColumnNameException              If the data set does not contain a column with the given names.
	 * @throws InternalDataSetPersistenceException If the data set could not be exported due to an internal error.
	 * @throws InternalIOException                 If the DataConfiguration could not be deserialized from the stored JSON.
	 */
	@Transactional
	public DataSet exportDataSet(final DataSetEntity dataSetEntity, final List<String> columnNames,
	                             final HoldOutSelector holdOutSelector)
			throws BadColumnNameException, InternalDataSetPersistenceException, InternalIOException {
		return exportDataSet(dataSetEntity, RowSelector.ALL, columnNames, holdOutSelector, false, 0, 0, false);
	}

	/**
	 * Confirms the original data of the given project.
	 * After confirming, the data cannot be overwritten, only be deleted.
	 *
	 * @param project The project.
	 * @throws BadDataSetIdException If no data set exists for the original data.
	 */
	@Transactional
	public void confirmDataSet(final ProjectEntity project) throws BadDataSetIdException {
		final var dataSet = getOriginalDataSetEntity(project);
		if (dataSet.isEmpty() || !dataSet.get().isStoredData()) {
			throw new BadDataSetIdException(BadDataSetIdException.NO_DATA_SET, "The data has not been stored!");
		}
		dataSet.get().setConfirmedData(true);

		log.debug("Confirmed original dataset");

		projectRepository.save(project);
	}

	/**
	 * Exports the data of the given data set and encodes it as specified in the given request.
	 * Returns the columns with the names given in the request in the given order.
	 * If no column names are provided, all columns are exported.
	 * If includeErrors is true, the transformation errors of the exported rows and columns are included.
	 * The indices of the errors are the positions of the row and column in the export.
	 *
	 * @param dataSetEntity   The data set to be exported.
	 * @param loadDataRequest Export settings.
	 * @param includeErrors   If the transformation errors should be included.
	 * @return The data configuration of the exported columns, the encoded data and the transformation errors.
	 * @throws BadColumnNameException              If the data set does not contain a column with the given names.
	 * @throws InternalDataSetPersistenceException If the data set could not be exported due to an internal error.
	 * @throws InternalIOException                 If the DataConfiguration could not be deserialized from the stored JSON.
	 */
	@Transactional
	public DataSetEncoded exportEncodedDataSet(final DataSetEntity dataSetEntity,
	                                           final LoadDataRequest loadDataRequest,
	                                           final boolean includeErrors)
			throws BadColumnNameException, InternalDataSetPersistenceException, InternalIOException {
		final List<String> columnNames = loadDataRequest.getColumnNames();
		final HoldOutSelector holdOutSelector = loadDataRequest.getHoldOutSelector();

		final DataConfiguration dataConfiguration = dataSetEntity.getProject().getOriginalData()
		                                                         .getImportResult().getDataConfiguration();
		existColumnsOrThrow(dataConfiguration, columnNames);
		final Map<Integer, Integer> columnIndexMapping = dataSetService.getColumnIndexMapping(
				dataConfiguration, columnNames);
		final List<StoredTransformationError> errors =
				includeErrors || dataSetService.requiresTransformationErrors(loadDataRequest)
				? getTransformationErrors(dataSetEntity, columnIndexMapping)
				: List.of();

		// If hold-out rows are filtered, the row index of an error does not match the position of the row
		final boolean exportRowIndices = !errors.isEmpty() && isFilteredByHoldOut(dataSetEntity, holdOutSelector);
		final DataSet dataSet = exportDataSet(dataSetEntity, RowSelector.ALL, columnNames, holdOutSelector, false, 0,
		                                      0, exportRowIndices);

		Map<Integer, Integer> rowPositions = null;
		if (exportRowIndices) {
			rowPositions = dataSetService.getRowPositions(removeRowIndexColumn(dataSet));
		}

		final List<List<@Nullable Object>> data = dataSetService.encodeDataRows(dataSet, errors, rowPositions,
		                                                                        columnIndexMapping, loadDataRequest);
		final List<DataRowTransformationError> transformationErrors =
				includeErrors ? groupTransformationErrors(errors, rowPositions, columnIndexMapping) : null;
		return new DataSetEncoded(dataSet.getDataConfiguration(), data, transformationErrors);
	}

	/**
	 * Groups the given transformation errors by row and converts their indices to the positions in an export.
	 * Skips errors of rows and columns that are not exported.
	 *
	 * @param errors             The transformation errors.
	 * @param rowPositions       Mapping from the row index to the position of the row in the export.
	 *                           If null, the row index is used as the position.
	 * @param columnIndexMapping Mapping from the original column index to the index in the export.
	 * @return The errors grouped by row, ordered by the position of the row.
	 */
	private List<DataRowTransformationError> groupTransformationErrors(
			final Collection<StoredTransformationError> errors, @Nullable final Map<Integer, Integer> rowPositions,
			final Map<Integer, Integer> columnIndexMapping) {
		final Map<Integer, DataRowTransformationError> rowErrors = new TreeMap<>();
		for (final StoredTransformationError error : errors) {
			final Integer columnIndex = columnIndexMapping.get(error.columnIndex());
			final Integer position = rowPositions != null
			                         ? rowPositions.get(error.rowIndex())
			                         : Integer.valueOf(error.rowIndex());
			if (columnIndex == null || position == null) {
				// Row or column is not exported
				continue;
			}

			rowErrors.computeIfAbsent(position, DataRowTransformationError::new)
			         .addError(new DataTransformationError(columnIndex, error.errorType(), error.originalValue()));
		}
		return new ArrayList<>(rowErrors.values());
	}

	/**
	 * Checks if exporting the given data set with the given selector leaves out hold-out rows.
	 * In this case, the position of a row in the export does not match its row index.
	 *
	 * @param dataSetEntity   The data set.
	 * @param holdOutSelector Which hold-out rows should be selected.
	 * @return True if rows are left out.
	 */
	private boolean isFilteredByHoldOut(final DataSetEntity dataSetEntity, final HoldOutSelector holdOutSelector) {
		return dataSetEntity.isHasHoldOut() && holdOutSelector != HoldOutSelector.ALL;
	}

	/**
	 * Removes the row index column from a data set exported with the row index column.
	 *
	 * @param dataSet The data set containing the row index as the last value of each row.
	 * @return The row indices in the order of the rows.
	 */
	private List<Integer> removeRowIndexColumn(final DataSet dataSet) {
		final List<Integer> rowNumbers = new ArrayList<>(dataSet.getDataRows().size());
		for (final DataRow dataRow : dataSet.getDataRows()) {
			final List<Data> data = dataRow.getData();
			rowNumbers.add(data.remove(data.size() - 1).asInteger());
		}
		return rowNumbers;
	}

	/**
	 * Exports a page of the transformation result associated with the given step in the given project.
	 * Starts at the given page number taking the given page size into account.
	 * Returns the columns with the given names in the given order.
	 * If no column names are provided, all columns are exported.
	 * Includes only the rows that macht the given row selector.
	 * Encodes the data as specified in the given LoadDataRequest.
	 *
	 * @param dataSetEntity   The data set to be exported form.
	 * @param rowSelector     Selector specifying which rows should be included.
	 * @param pageNumber      The number of the page to be exported.
	 * @param pageSize        The number of items per page.
	 * @param loadDataRequest Export settings.
	 * @return The page containing the data and meta-data about the page.
	 * @throws BadColumnNameException              If the data set does not contain a column with the given names.
	 * @throws InternalDataSetPersistenceException If the data set could not be exported due to an internal error.
	 * @throws InternalIOException                 If the DataConfiguration could not be deserialized from the stored JSON.
	 */
	@Transactional
	public TransformationResultPage exportTransformationResultPage(final DataSetEntity dataSetEntity,
	                                                               final RowSelector rowSelector,
	                                                               final int pageNumber,
	                                                               final int pageSize,
	                                                               final LoadDataRequest loadDataRequest)
			throws InternalDataSetPersistenceException, BadColumnNameException, InternalIOException {
		final List<String> columnNames = loadDataRequest != null ? loadDataRequest.getColumnNames() : new ArrayList<>();

		var hasHoldOut = dataSetEntity.isHasHoldOut();
		var calcRowNumbers = rowSelector != RowSelector.ALL ||
		                     (hasHoldOut && loadDataRequest.getHoldOutSelector() != HoldOutSelector.ALL);

		final var startRow = (pageNumber - 1) * pageSize;

		final Map<Integer, Integer> columnIndexMapping = dataSetService.getColumnIndexMapping(
				dataSetEntity.getProject().getOriginalData().getImportResult().getDataConfiguration(),
				columnNames);
		final DataSet dataSet = exportDataSet(dataSetEntity, rowSelector, columnNames,
		                                      loadDataRequest.getHoldOutSelector(), true, startRow, pageSize,
		                                      calcRowNumbers);

		final List<Integer> rowNumbers;

		final List<StoredTransformationError> errors;
		if (calcRowNumbers) {
			rowNumbers = dataSet.getData().stream().map(a -> (Integer) a.get(a.size() - 1)).toList();
			errors = errorRepository.findByDataSetIdAndRowIndexIn(dataSetEntity.getId(), rowNumbers);
		} else {
			var endRow = startRow + dataSet.getDataRows().size();
			errors = errorRepository.findByDataSetIdAndRowIndexBetween(dataSetEntity.getId(), startRow, endRow - 1);
			rowNumbers = IntStream.range(startRow, endRow)
			                      .boxed()
			                      .collect(java.util.stream.Collectors.toList());
		}

		final Map<Integer, Integer> rowPositions = dataSetService.getRowPositions(rowNumbers);
		List<List<@Nullable Object>> data = dataSetService.encodeDataRows(dataSet, errors, rowPositions,
		                                                                  columnIndexMapping, loadDataRequest);

		if (calcRowNumbers) {
			data = data.stream().map(a -> a.subList(0, a.size() - 1)).toList();
		}

		final int numberRows = countEntries(dataSetEntity.getId(), loadDataRequest.getHoldOutSelector(), rowSelector,
		                                    columnIndexMapping.keySet());
		final int numberPages = (int) Math.ceil((float) numberRows / pageSize);

		final List<DataRowTransformationError> transformationErrors = groupTransformationErrors(
				errors, rowPositions, columnIndexMapping);

		return new TransformationResultPage(data, transformationErrors, rowNumbers, pageNumber, pageSize, numberRows,
		                                    numberPages);
	}

	/**
	 * Exports the configuration with the given name
	 *
	 * @param configurationName Name of the configuration to export.
	 * @param project           The project of which the configuration should be exported.
	 * @return The configuration.
	 * @throws BadConfigurationNameException If the project does not have a configuration with the given name.
	 */
	@Transactional
	@Nullable
	public String exportConfiguration(final String configurationName, final ProjectEntity project)
			throws BadConfigurationNameException {
		final var config = stepService.getExternalConfiguration(configurationName);
		final var configList = project.getConfigurationList(config);

		if (configList == null || configList.getConfigurations().isEmpty()) {
			throw new BadConfigurationNameException(BadConfigurationNameException.NO_CONFIGURATION,
			                                        "No configuration in project '" + project.getId() +
			                                        "' for name '" + configurationName + "' found!");
		}

		return configList.getConfigurations().get(0).getConfiguration();
	}

	/**
	 * Removes the file, dataset and transformation errors of the original data associated with the given project
	 * from the database and deletes the corresponding table.
	 *
	 * @param project The project of which the original data set should be deleted.
	 * @throws InternalDataSetPersistenceException If the data set could not be deleted due to an internal error.
	 */
	@Transactional
	public void deleteOriginalData(final ProjectEntity project) throws InternalDataSetPersistenceException {
		project.getOriginalData().getFile().setName(null);
		project.getOriginalData().getFile().setAttributeNames(null);
		project.getOriginalData().getFile().setFileConfiguration(null);
		project.getOriginalData().getFile().setCompatibility(null);
		project.getOriginalData().getFile().setFile(null);
		project.getOriginalData().getImportConfiguration().setAttributes(null);
		project.getOriginalData().getImportResult().setMatchedAttributes(null);
		project.getOriginalData().getImportResult().setIgnoredAttributes(new ArrayList<>());
		project.getOriginalData().getImportResult().setDataConfiguration(null);
		project.getOriginalData().getImportResult().setUnmatchedAttributes(null);
		project.getOriginalData().getImportResult().setEstimatedAttributes(null);
		project.getOriginalData().getImportResult().setEstimatedConfidences(null);

		project.getOriginalData().getDatasetConfiguration().setCreateHoldOutSplit(false);
		project.getOriginalData().getDatasetConfiguration().setHoldOutSplitPercentage(0.0f);

		final DataSetEntity dataSet = project.getOriginalData().getDataSet();
		if (dataSet != null) {
			project.getOriginalData().setDataSet(null);
			deleteDataSet(dataSet);
			dataSetRepository.delete(dataSet);
		}
	}

	@Transactional
	public void deleteOriginalDataIfNotConfirmed(final ProjectEntity project)
			throws BadDataSetIdException, InternalDataSetPersistenceException {
		throwIfConfirmed(project.getOriginalData().getDataSet());
		deleteOriginalData(project);
	}

	/**
	 * Deletes the data, transformation errors and statistics for the given dataset.
	 *
	 * @param dataSet The dataset to delete.
	 * @throws InternalDataSetPersistenceException If the table could not be deleted.
	 */
	@Transactional
	public void deleteDataSet(@Nullable final DataSetEntity dataSet) throws InternalDataSetPersistenceException {
		if (dataSet == null) {
			return;
		}

		// Delete the table and its data
		if (existsTable(dataSet.getId())) {
			try {
				executeStatement("DROP TABLE IF EXISTS " + getTableName(dataSet.getId()) + ";");
			} catch (SQLException e) {
				LOGGER.error("The DataSet could not be deleted!", e);
				throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.DATA_SET_DELETE,
				                                              "The DataSet could not be deleted!", e);
			}
		}

		deleteTransformationErrors(dataSet);
		dataSet.setStoredData(false);
		dataSet.setHasHoldOut(false);
		dataSet.setHoldOutSeed(0);
		dataSet.setConfirmedData(false);
		dataSet.getStatisticsProcess().reset();

		log.debug("Deleted dataset with ID {}", dataSet.getId());
	}

	/**
	 * Returns all transformation errors of the given data set.
	 *
	 * @param dataSetEntity The data set.
	 * @return The transformation errors.
	 */
	public List<StoredTransformationError> getTransformationErrors(final DataSetEntity dataSetEntity) {
		final Long dataSetId = dataSetEntity.getId();
		return dataSetId == null ? List.of() : errorRepository.findByDataSetId(dataSetId);
	}

	/**
	 * Returns the transformation errors of the given data set that are required for encoding the data
	 * as specified in the given request.
	 * Returns no errors if the encoding does not require them, and only the errors of the requested columns otherwise.
	 *
	 * @param dataSetEntity      The data set.
	 * @param columnIndexMapping Mapping from the original column index to the index in the export.
	 *                           If empty, errors of all columns are returned.
	 * @param loadDataRequest    Export settings.
	 * @return The transformation errors.
	 */
	public List<StoredTransformationError> getTransformationErrorsForEncoding(
			final DataSetEntity dataSetEntity, final Map<Integer, Integer> columnIndexMapping,
			final LoadDataRequest loadDataRequest) {
		if (!dataSetService.requiresTransformationErrors(loadDataRequest)) {
			return List.of();
		}
		return getTransformationErrors(dataSetEntity, columnIndexMapping);
	}

	/**
	 * Returns the transformation errors of the given data set in the given columns.
	 *
	 * @param dataSetEntity      The data set.
	 * @param columnIndexMapping Mapping from the original column index to the index in the export.
	 *                           If empty, errors of all columns are returned.
	 * @return The transformation errors.
	 */
	public List<StoredTransformationError> getTransformationErrors(final DataSetEntity dataSetEntity,
	                                                               final Map<Integer, Integer> columnIndexMapping) {
		final Long dataSetId = dataSetEntity.getId();
		if (dataSetId == null) {
			return List.of();
		}

		// Filtering by the columns is not necessary if all columns are requested
		final DataConfiguration dataConfiguration = dataSetEntity.getProject().getOriginalData()
		                                                         .getImportResult().getDataConfiguration();
		if (columnIndexMapping.isEmpty() ||
		    (dataConfiguration != null && columnIndexMapping.size() >= dataConfiguration.getConfigurations().size())) {
			return errorRepository.findByDataSetId(dataSetId);
		}
		return errorRepository.findByDataSetIdAndColumnIndexIn(dataSetId, columnIndexMapping.keySet());
	}

	/**
	 * Returns the number of rows in the given dataset.
	 *
	 * @param dataSetEntity The dataset.
	 * @return The number of rows in the dataset.
	 * @throws InternalDataSetPersistenceException If the number could not be retrieved.
	 */
	public int getNumberRows(final DataSetEntity dataSetEntity) throws InternalDataSetPersistenceException {
		return countEntries(dataSetEntity.getId());
	}

	/**
	 * Returns the number of hold-out rows in the given dataset.
	 *
	 * @param dataSetEntity The dataset.
	 * @return The number of hold-out rows in the dataset.
	 * @throws InternalDataSetPersistenceException If the number could not be retrieved.
	 */
	public int getNumberHoldOutRows(final DataSetEntity dataSetEntity) throws InternalDataSetPersistenceException {
		return dataSetEntity.isHasHoldOut()
		       ? countEntries(dataSetEntity.getId(), HoldOutSelector.HOLD_OUT, RowSelector.ALL, null)
		       : 0;
	}

	/**
	 * Counts the number of rows in the dataset with the given ID.
	 *
	 * @param dataSetId The ID of the dataset.
	 * @return The number of rows in the dataset.
	 * @throws InternalDataSetPersistenceException If the Number could not be retrieved.
	 */
	public int countEntries(final long dataSetId) throws InternalDataSetPersistenceException {
		return countEntries(dataSetId, HoldOutSelector.ALL, RowSelector.ALL, null);
	}

	/**
	 * Counts the number of entries in the dataset that comply with the given selectors.
	 *
	 * @param dataSetId       The ID of the data set.
	 * @param holdOutSelector If hold-out rows should be selected.
	 * @param rowSelector     Selector specifying which rows should be included regarding on the hold-out split.
	 * @param columnIndices   Columns the row selector condition should be applied to.
	 *                        If null, the condition is applied to all columns.
	 * @return The number of entries.
	 * @throws InternalDataSetPersistenceException If the number could not be retrieved.
	 */
	public int countEntries(final long dataSetId, final HoldOutSelector holdOutSelector, final RowSelector rowSelector,
	                        @Nullable final Collection<Integer> columnIndices) throws InternalDataSetPersistenceException {
		String countQuery = "SELECT count(*) FROM " + getTableName(dataSetId) + " as d ";
		countQuery = appendHoldOutCondition(countQuery, holdOutSelector);
		countQuery = appendRowSelectorCondition(countQuery, rowSelector, columnIndices, dataSetId);
		countQuery += ";";

		try (final Statement countStatement = connection.createStatement()) {
			countStatement.setQueryTimeout(20);

			try (final ResultSet resultSet = countStatement.executeQuery(countQuery)) {
				resultSet.next();
				return resultSet.getInt(1);
			}
		} catch (SQLException e) {
			throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.DATA_SET_COUNT,
			                                              "Failed to count rows for dataset with ID '" + dataSetId +
			                                              "'!", e);
		}
	}

	/**
	 * Counts the number of rows with at least one transformation error in the data set with the given ID.
	 *
	 * @param dataSetId The ID of the dataset.
	 * @return The number of invalid rows.
	 */
	public int countInvalidRows(final long dataSetId) {
		return (int) errorRepository.countDistinctRowIndexByDataSetId(dataSetId);
	}

	/**
	 * Checks if a table for the data set with the given ID exists.
	 *
	 * @param dataSetId ID to be checked.
	 * @return True if the table exists, false if not.
	 * @throws InternalDataSetPersistenceException If the SQL statement could not be executed.
	 */
	public boolean existsTable(final long dataSetId) throws InternalDataSetPersistenceException {
		final String tableName = getTableName(dataSetId);

		try {
			return existsTable(tableName);
		} catch (final SQLException e) {
			LOGGER.error("The table could not be checked!", e);
			throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.TABLE_CHECk,
			                                              "The table could not be checked!", e);
		}
	}

	/**
	 * Checks if a table with the given name exists.
	 *
	 * @param tableName Name of the table to check.
	 * @return True if the table exists, false if not.
	 * @throws SQLException If the SQL statement could not be executed.
	 */
	private boolean existsTable(final String tableName) throws SQLException {
		final var metaData = connection.getMetaData();

		try (final ResultSet resultSet = metaData.getTables(null, null, tableName, new String[]{"TABLE"})) {
			if (resultSet.next()) {
				return true;
			}
		}

		try (final ResultSet resultSet = metaData.getTables(null, null, tableName.toUpperCase(),
		                                                    new String[]{"TABLE"})) {
			if (resultSet.next()) {
				return true;
			}
		}

		try (final ResultSet resultSet = metaData.getTables(null, null, tableName.toLowerCase(),
		                                                    new String[]{"TABLE"})) {
			return resultSet.next();
		}
	}

	/**
	 * Executes a query in the database.
	 *
	 * @param query Query to be executed.
	 * @throws SQLException If the query could not be executed successfully.
	 */
	@Transactional
	public void executeStatement(final String query) throws SQLException {
		try (final Statement statement = connection.createStatement()) {
			statement.setQueryTimeout(20);
			statement.execute(query);
		}
	}

	/**
	 * Marks the given process as outdated.
	 * If the process is part of a stage, sets the stage and the following processes to outdated.
	 * The changes are not saved to the database.
	 *
	 * @param process The process to mark as outdated.
	 * @throws BadStateException If the process is running or scheduled.
	 */
	public void markProcessOutdated(final BackgroundProcessEntity process) throws BadStateException {
		if (process.getExternalProcessStatus() == ProcessStatus.RUNNING ||
		    process.getExternalProcessStatus() == ProcessStatus.SCHEDULED) {
			throw new BadStateException(BadStateException.PROCESS_STARTED,
			                            "Process cannot be configured if the it is scheduled or started!");
		}

		if (!targetStatus.contains(process.getExternalProcessStatus())) {
			return;
		}

		process.setExternalProcessStatus(ProcessStatus.OUTDATED);

		if (process instanceof ExternalProcessEntity externalProcessEntity) {
			final ExecutionStepEntity stage = externalProcessEntity.getExecutionStep();

			// Set dependent steps to outdated
			markStageOutdated(stage, process.getJobIndex());

			// Set the following stages as outdated
			final PipelineEntity pipeline = stage.getPipeline();
			for (final ExecutionStepEntity other : pipeline.getStages()) {
				if (other.getStageIndex() > stage.getStageIndex()) {
					markStageOutdated(other, -1);
				}
			}
		}
	}

	/**
	 * Marks the given stage as outdated, starting after the given job index.
	 * Pass a negative index to mark all jobs as outdated.
	 * The changes are not saved to the database.
	 *
	 * @param stage The stage to mark as outdated.
	 * @param startJobIndex Index of the first job to set as outdated.
	 * @throws BadStateException If the stage is running or scheduled.
	 */
	private void markStageOutdated(final ExecutionStepEntity stage, final int startJobIndex) throws BadStateException {
		if (stage.getStatus() == StageStatus.RUNNING) {
			throw new BadStateException(BadStateException.PROCESS_STARTED,
			                            "Process cannot be configured if the it is scheduled or started!");
		}

		if (stage.getStatus() == StageStatus.NOT_STARTED) {
			return;
		}

		boolean outdateProcess = false;
		for (final ExternalProcessEntity other : stage.getProcesses()) {
			if (other.getJobIndex() > startJobIndex) {
				// Ignore SKIPPED processes here, as their state can only outdated directly by markProcessOutdated.
				if (targetStatus.contains(other.getExternalProcessStatus())) {
					if (other.getExternalProcessStatus() != ProcessStatus.SKIPPED) {
						other.setExternalProcessStatus(ProcessStatus.OUTDATED);
						outdateProcess = true;
					}
				} else {
					return;
				}
			}
		}

		if ((startJobIndex >= 0 || outdateProcess) && targetStageStatus.contains(stage.getStatus())) {
			stage.setStatus(StageStatus.OUTDATED);
		}
	}

	private Optional<DataSetEntity> getOriginalDataSetEntity(final ProjectEntity project) {
		return Optional.ofNullable(project.getOriginalData().getDataSet());
	}

	/**
	 * Updates the dataset configuration of the given project with the given DTO.
	 *
	 * @param project              The project to update.
	 * @param datasetConfiguration The dataset configuration to set.
	 */
	private void doUpdateDatasetConfiguration(final ProjectEntity project,
	                                          final DatasetConfiguration datasetConfiguration) {
		datasetConfigurationMapper.updateEntity(project.getOriginalData().getDatasetConfiguration(),
		                                        datasetConfiguration);
		log.debug("Stored dataset configuration");
	}

	private DataSetEntity doStoreOriginalDataSet(ProjectEntity project, final DataConfiguration dataConfiguration) {
		final DataSetEntity dataSetEntity;

		if (project.getOriginalData().getDataSet() == null) {
			dataSetEntity = new DataSetEntity(project.getOriginalData());
		} else {
			dataSetEntity = project.getOriginalData().getDataSet();
		}

		final ImportResultEntity importResult = project.getOriginalData().getImportResult();
		importResult.setDataConfiguration(dataConfiguration);
		if (importResult.getMatchedAttributes() == null) {
			// Stored without attribute matching, so all attributes of the dataset are matched
			importResult.setMatchedAttributes(createDataConfiguration(dataConfiguration.getConfigurations()));
		}

		project = projectRepository.save(project);

		log.debug("Stored original dataset");

		return project.getOriginalData().getDataSet();
	}

	private DataSetEntity doStoreDataSet(final DataProcessingEntity dataProcessingEntity, final List<Job> processed) {
		final DataSetEntity dataSetEntity;

		if (dataProcessingEntity.getDataSet() == null) {
			dataSetEntity = new DataSetEntity(dataProcessingEntity);
		} else {
			dataSetEntity = dataProcessingEntity.getDataSet();
		}

		dataSetEntity.setProcessed(processed);

		log.debug("Stored dataset for job {}", dataProcessingEntity.getJob().getName());

		return dataSetRepository.save(dataSetEntity);
	}

	private void checkFile(final ProjectEntity project, final DataConfiguration dataConfiguration
	) throws BadStateException, BadDataConfigurationException, InternalIOException, InternalMissingHandlingException {
		// Check if the file and the file configuration are available
		final FileEntity fileEntity = project.getOriginalData().getFile();
		final LobWrapperEntity file = fileEntity.getFile();
		if (file == null) {
			throw new BadStateException(BadStateException.NO_DATASET_FILE,
			                            "Storing a dataset requires the file for the dataset to be selected!");
		}
		final FileConfigurationEntity fileConfiguration = fileEntity.getFileConfiguration();
		if (fileConfiguration == null) {
			throw new BadStateException(BadStateException.NO_DATASET_FILE_CONFIGURATION,
			                            "Storing a dataset requires the file configuration!");
		}

		// Check if the number of attributes match
		if (dataConfiguration.getConfigurations().size() != fileEntity.getNumberOfAttributes()) {
			throw new BadDataConfigurationException(BadDataConfigurationException.INVALID_NUMBER_OF_ATTRIBUTES,
			                                        "Dataset contains " + fileEntity.getNumberOfAttributes() +
			                                        " attributes, but the data configuration " +
			                                        dataConfiguration.getConfigurations().size() + " attributes!");
		}

		// Do file type dependent checks
		final FileType fileType = fileConfiguration.getFileType();
		final var processor = dataProcessorService.getDataProcessor(fileType);
		processor.validateFileAndConfig(fileEntity, dataConfiguration);
	}

	private DataSetEntity storeDataSet(final DataSet dataSet, final DataSetEntity dataSetEntity)
			throws BadDataConfigurationException, InternalDataSetPersistenceException {
		final String tableName = getTableName(dataSetEntity.getId());

		// Create table
		final String tableQuery = dataschemeGenerator.createSchema(dataSet.getDataConfiguration(), tableName);
		try {
			executeStatement(tableQuery);
		} catch (final SQLException e) {
			LOGGER.error("The Table for the DataSet could not be created!", e);
			throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.TABLE_CREATE,
			                                              "The Table for the DataSet could not be created!", e);
		}

		// Bulk-load the data using PostgreSQL's COPY protocol. This avoids the per-row round-trip
		// and commit cost of individual INSERT statements, which dominates the cost of storing
		// large data sets.
		final String copyQuery = createCopyQuery(dataSet.getDataConfiguration(), tableName);
		try {
			final CopyManager copyManager = connection.unwrap(PGConnection.class).getCopyAPI();
			copyManager.copyIn(copyQuery, new DataSetCopyReader(dataSet));
		} catch (SQLException | IOException e) {
			try {
				deleteDataSet(dataSetEntity);
			} catch (InternalDataSetPersistenceException ignored) {
			}
			LOGGER.error("The DataSet could not be persisted!", e);
			throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.DATA_SET_STORE,
			                                              "The DataSet could not be persisted!", e);
		}

		log.debug("Stored dataset with ID {}", dataSetEntity.getId());

		dataSetEntity.setStoredData(true);
		return dataSetRepository.save(dataSetEntity);
	}

	/**
	 * Builds the {@code COPY ... FROM STDIN} command used to bulk-load a data set into the given table.
	 * The column order matches the schema created by {@link DataschemeGenerator#createSchema}.
	 *
	 * @param dataConfiguration The configuration describing the data columns.
	 * @param tableName         Name of the table to copy into.
	 * @return The COPY command.
	 */
	private String createCopyQuery(final DataConfiguration dataConfiguration, final String tableName) {
		final List<String> columnNames = dataConfiguration.getConfigurations().stream()
		                                                  .map(ColumnConfiguration::getName)
		                                                  .map(this::quoteColumnName)
		                                                  .collect(Collectors.toCollection(ArrayList::new));
		columnNames.add(quoteColumnName(DataschemeGenerator.HOLD_OUT_FLAG_NAME));
		columnNames.add(quoteColumnName(DataschemeGenerator.ROW_INDEX_NAME));

		return "COPY " + tableName + " (" + String.join(",", columnNames) + ") FROM STDIN";
	}

	private DataSet exportDataSet(final DataSetEntity dataSetEntity, final RowSelector rowSelector,
	                              List<String> columnNames, final HoldOutSelector holdOutSelector,
	                              final boolean pagination, final int startRow, final int pageSize,
	                              final boolean exportRowIndexColumn)
			throws BadColumnNameException, InternalDataSetPersistenceException, InternalIOException {
		DataConfiguration dataConfiguration = getDetachedDataConfiguration(
				dataSetEntity.getProject().getOriginalData().getImportResult().getDataConfiguration());

		List<Integer> columnIndices;

		if (columnNames.isEmpty()) {
			columnNames = dataConfiguration.getColumnNames();
			columnIndices = null;
		} else {
			existColumnsOrThrow(dataConfiguration, columnNames);

			final List<String> finalColumnNames = columnNames;
			columnIndices = dataConfiguration.getConfigurations()
			                                 .stream()
			                                 .filter(it -> finalColumnNames.contains(it.getName()))
			                                 .map(ColumnConfiguration::getIndex)
			                                 .toList();

			dataConfiguration = extractColumns(dataConfiguration, columnNames);
		}

		// Export the data from the database
		final List<DataRow> dataRows = new ArrayList<>();

		try (final Statement exportStatement = connection.createStatement()) {

			final String exportQuery = createSelectQuery(dataSetEntity.getId(), rowSelector, columnNames, columnIndices,
			                                             holdOutSelector, pagination, startRow, pageSize,
			                                             exportRowIndexColumn);

			try (final ResultSet resultSet = exportStatement.executeQuery(exportQuery)) {
				while (resultSet.next()) {
					final List<Data> data = new ArrayList<>();
					for (int columnIndex = 0;
					     columnIndex < dataConfiguration.getConfigurations().size(); ++columnIndex) {
						final ColumnConfiguration columnConfiguration = dataConfiguration.getConfigurations()
						                                                                 .get(columnIndex);
						data.add(convertResultToData(resultSet, columnIndex + 1, columnConfiguration.getType()));
					}

					if (exportRowIndexColumn) {
						data.add(convertResultToData(resultSet, dataConfiguration.getConfigurations().size() + 1,
						                             DataType.INTEGER));
					}
					dataRows.add(new DataRow(data));
				}
			}
		} catch (SQLException e) {
			LOGGER.error("The DataSet could not be exported!", e);
			throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.DATA_SET_EXPORT,
			                                              "The DataSet could not be exported!", e);
		}

		return new DataSet(dataRows, dataConfiguration);
	}

	private void existColumnsOrThrow(final DataConfiguration dataConfiguration, final List<String> columnNames)
			throws BadColumnNameException {
		final List<String> dataSetColumns = dataConfiguration.getColumnNames();
		final List<String> unknownColumnNames = columnNames.stream()
		                                                   .filter(Predicate.not(dataSetColumns::contains))
		                                                   .toList();

		if (!unknownColumnNames.isEmpty()) {
			throw new BadColumnNameException(BadColumnNameException.NOT_FOUND,
			                                 "Data set does not contain columns with names: '" +
			                                 String.join("', '", unknownColumnNames) + "'");
		}
	}

	/**
	 * Creates a deep copy of the given data configuration, so modifications do not affect the persisted entity.
	 *
	 * @param dataConfiguration The data configuration to copy.
	 * @return The copy.
	 * @throws InternalIOException If the (de-)serialization failed.
	 */
	private DataConfiguration getDetachedDataConfiguration(
			final DataConfiguration dataConfiguration) throws InternalIOException {
		try {
			return jsonMapper.readValue(jsonMapper.writeValueAsString(dataConfiguration), DataConfiguration.class);
		} catch (JacksonException e) {
			throw new InternalIOException(InternalIOException.DATA_CONFIGURATION_DESERIALIZATION,
			                              "Failed to export data configuration because of a failed deserialization!",
			                              e);
		}
	}

	private String createSelectQuery(final Long dataSetId, final RowSelector rowSelector,
	                                 final List<String> columnNames, @Nullable final Collection<Integer> columnIndices,
	                                 final HoldOutSelector holdOutSelector, final boolean pagination,
	                                 final int startRow, final int pageSize, final boolean exportRowIndexColumn) {
		final List<String> quotedColumnNames = columnNames.stream().map(this::quoteColumnName)
		                                                  .collect(Collectors.toCollection(ArrayList::new));
		if (exportRowIndexColumn) {
			quotedColumnNames.add(quoteColumnName(DataschemeGenerator.ROW_INDEX_NAME));
		}

		String query = "SELECT " + String.join(",", quotedColumnNames) + " FROM " + getTableName(dataSetId) + " d";
		query = appendHoldOutCondition(query, holdOutSelector);
		query = appendRowSelectorCondition(query, rowSelector, columnIndices, dataSetId);

		query += " ORDER BY " + DataschemeGenerator.ROW_INDEX_NAME + " ASC";
		if (pagination) {
			query += " LIMIT " + pageSize + " OFFSET " + startRow;
		}
		query += ";";
		return query;
	}

	private Data convertResultToData(final ResultSet resultSet, final int columnIndex,
	                                 final DataType dataType) throws InternalDataSetPersistenceException {

		try {
			switch (dataType) {
				case BOOLEAN -> {
					return new BooleanData((Boolean) resultSet.getObject(columnIndex));
				}
				case DATE_TIME -> {
					final Timestamp timestamp = resultSet.getTimestamp(columnIndex);
					final LocalDateTime localDateTime = timestamp != null ? timestamp.toLocalDateTime() : null;
					return new DateTimeData(localDateTime);
				}
				case DECIMAL -> {
					final BigDecimal bigDecimal = resultSet.getBigDecimal(columnIndex);
					final Float floatValue = bigDecimal != null ? bigDecimal.floatValue() : null;
					return new DecimalData(floatValue);
				}
				case INTEGER -> {
					return new IntegerData((Integer) resultSet.getObject(columnIndex));
				}
				case TEXT -> {
					return new TextData(resultSet.getString(columnIndex));
				}
				case STRING -> {
					return new StringData(resultSet.getString(columnIndex));
				}
				case DATE -> {
					final Date date = resultSet.getDate(columnIndex);
					final LocalDate localDate = date != null ? date.toLocalDate() : null;
					return new DateData(localDate);
				}
				case UNDEFINED -> {
					LOGGER.error("Undefined data type can not be exported!");
					throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.DATA_TYPE_EXPORT,
					                                              "Undefined data type can not be exported!");
				}
				default -> throw new IllegalStateException("Unexpected value: " + dataType);
			}
		} catch (SQLException e) {
			try {
				final String errorMessage = "Failed to convert value '" + resultSet.getString(columnIndex)
				                            + "' to the given DataType '" + dataType.name() + "'!";
				LOGGER.error(errorMessage, e);
				throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.VALUE_CONVERSION,
				                                              errorMessage, e);
			} catch (SQLException ex) {
				LOGGER.error("Failed to convert value to the given DataType '" + dataType.name() + "'!", ex);
				throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.VALUE_CONVERSION,
				                                              "Failed to convert value to the given DataType '" +
				                                              dataType.name() + "'!", ex);
			}
		}
	}

	private DataConfiguration extractColumns(final DataConfiguration sourceConfiguration,
	                                         final List<String> columnNames) throws BadColumnNameException {
		final DataConfiguration targetConfiguration = new DataConfiguration();

		for (int i = 0; i < columnNames.size(); ++i) {
			final String columnName = columnNames.get(i);

			final ColumnConfiguration columnConfiguration = sourceConfiguration.getColumnConfigurationByColumnName(
					columnName);

			if (columnConfiguration == null) {
				throw new BadColumnNameException(BadColumnNameException.NOT_FOUND,
				                                 "Data set does not contain a column with name: '" + columnName + "'");
			}

			final var updatedColumnConfiguration = new ColumnConfiguration(i,
			                                                               columnName,
			                                                               columnConfiguration.getType(),
			                                                               columnConfiguration.getScale(),
			                                                               columnConfiguration.getConfigurations());
			targetConfiguration.getConfigurations().add(updatedColumnConfiguration);
		}

		return targetConfiguration;
	}

	/**
	 * Checks if the dataset is already stored.
	 * Throws an exception if the dataset is already stored.
	 *
	 * @param dataSet The dataset to check.
	 * @throws BadDataSetIdException If the dataset is already stored.
	 */
	private void throwIfStored(@Nullable final DataSetEntity dataSet) throws BadDataSetIdException {
		if (dataSet == null) {
			return;
		}

		if (dataSet.isStoredData()) {
			throw new BadDataSetIdException(BadDataSetIdException.ALREADY_STORED, "The data has already been stored!");
		}
	}

	/**
	 * Checks if the dataset is already stored and confirmed.
	 *
	 * @param dataSet The dataset to check.
	 * @throws BadDataSetIdException If the dataset is confirmed.
	 */
	private void throwIfConfirmed(@Nullable final DataSetEntity dataSet) throws BadDataSetIdException {
		if (dataSet == null) {
			return;
		}

		if (dataSet.isConfirmedData()) {
			throw new BadDataSetIdException(BadDataSetIdException.ALREADY_CONFIRMED,
			                                "The data has already been confirmed!");
		}
	}

	/**
	 * Checks if the data set for the given step has been confirmed.
	 * Otherwise, deletes the data set if present.
	 *
	 * @param dataSet The data set to be deleted.
	 * @throws BadDataSetIdException               If the data is confirmed.
	 * @throws InternalDataSetPersistenceException If the data set could not be deleted.
	 */
	@Transactional
	protected void deleteDataSetIfNotConfirmedOrThrow(@Nullable final DataSetEntity dataSet)
			throws BadDataSetIdException, InternalDataSetPersistenceException {
		throwIfConfirmed(dataSet);
		deleteDataSet(dataSet);
	}

	/**
	 * Stores the transformation errors of the given transformation result for the given data set.
	 * The errors are inserted in bulk with plain SQL instead of persisting entities one by one,
	 * as a data set can contain millions of errors.
	 * Uses the connection of the current transaction, so the data set does not have to be committed beforehand.
	 *
	 * @param transformationResult The transformation result containing the errors.
	 * @param dataSet              The data set the errors belong to.
	 * @throws InternalDataSetPersistenceException If inserting the errors failed.
	 */
	private void storeTransformationErrors(final TransformationResult transformationResult,
	                                       final DataSetEntity dataSet) throws InternalDataSetPersistenceException {
		if (transformationResult.getTransformationErrors().isEmpty()) {
			return;
		}

		// The errors reference the data set, so it has to be written into the database first
		entityManager.flush();

		final String query =
				"INSERT INTO data_transformation_error_entity " +
				"(id, data_set_id, row_index, column_index, error_type, original_value) " +
				"SELECT nextval('" + TRANSFORMATION_ERROR_SEQUENCE + "'), ?, " +
				"e.row_index, e.column_index, e.error_type, e.original_value " +
				"FROM unnest(?::integer[], ?::integer[], ?::varchar[], ?::varchar[]) " +
				"AS e(row_index, column_index, error_type, original_value)";

		final Connection transactionConnection = DataSourceUtils.getConnection(dataSource);
		try (final PreparedStatement statement = transactionConnection.prepareStatement(query)) {
			final List<Integer> rowIndices = new ArrayList<>(TRANSFORMATION_ERROR_CHUNK_SIZE);
			final List<Integer> columnIndices = new ArrayList<>(TRANSFORMATION_ERROR_CHUNK_SIZE);
			final List<String> errorTypes = new ArrayList<>(TRANSFORMATION_ERROR_CHUNK_SIZE);
			final List<@Nullable String> originalValues = new ArrayList<>(TRANSFORMATION_ERROR_CHUNK_SIZE);

			for (final DataRowTransformationError rowError : transformationResult.getTransformationErrors()) {
				for (final DataTransformationError error : rowError.getDataTransformationErrors()) {
					rowIndices.add(rowError.getIndex());
					columnIndices.add(error.getIndex());
					errorTypes.add(error.getErrorType().name());
					originalValues.add(error.getRawValue());

					if (rowIndices.size() == TRANSFORMATION_ERROR_CHUNK_SIZE) {
						insertTransformationErrors(transactionConnection, statement, dataSet.getId(), rowIndices,
						                           columnIndices, errorTypes, originalValues);
					}
				}
			}

			insertTransformationErrors(transactionConnection, statement, dataSet.getId(), rowIndices, columnIndices,
			                           errorTypes, originalValues);
		} catch (final SQLException e) {
			throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.DATA_SET_STORE,
			                                              "Failed to store the transformation errors!", e);
		} finally {
			DataSourceUtils.releaseConnection(transactionConnection, dataSource);
		}
	}

	/**
	 * Inserts the given transformation errors and clears the given lists afterward.
	 *
	 * @param connection     The connection used to create the arrays.
	 * @param statement      The prepared insert statement.
	 * @param dataSetId      The ID of the data set.
	 * @param rowIndices     The row indices of the errors.
	 * @param columnIndices  The column indices of the errors, aligned with the row indices.
	 * @param errorTypes     The error types, aligned with the row indices.
	 * @param originalValues The original values, aligned with the row indices.
	 * @throws SQLException If inserting the errors failed.
	 */
	private void insertTransformationErrors(final Connection connection, final PreparedStatement statement,
	                                        final @Nullable Long dataSetId, final List<Integer> rowIndices,
	                                        final List<Integer> columnIndices, final List<String> errorTypes,
	                                        final List<@Nullable String> originalValues) throws SQLException {
		if (rowIndices.isEmpty()) {
			return;
		}

		statement.setObject(1, dataSetId);
		statement.setArray(2, connection.createArrayOf("integer", rowIndices.toArray()));
		statement.setArray(3, connection.createArrayOf("integer", columnIndices.toArray()));
		statement.setArray(4, connection.createArrayOf("varchar", errorTypes.toArray()));
		statement.setArray(5, connection.createArrayOf("varchar", originalValues.toArray()));
		statement.executeUpdate();

		rowIndices.clear();
		columnIndices.clear();
		errorTypes.clear();
		originalValues.clear();
	}

	/**
	 * Deletes all transformation errors of the given data set with a single statement.
	 * Uses the connection of the current transaction.
	 *
	 * @param dataSet The data set.
	 * @throws InternalDataSetPersistenceException If deleting the errors failed.
	 */
	private void deleteTransformationErrors(final DataSetEntity dataSet) throws InternalDataSetPersistenceException {
		if (dataSet.getId() == null) {
			return;
		}

		final Connection transactionConnection = DataSourceUtils.getConnection(dataSource);
		try (final PreparedStatement statement = transactionConnection.prepareStatement(
				"DELETE FROM data_transformation_error_entity WHERE data_set_id = ?")) {
			statement.setLong(1, dataSet.getId());
			statement.executeUpdate();
		} catch (final SQLException e) {
			throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.DATA_SET_DELETE,
			                                              "Failed to delete the transformation errors!", e);
		} finally {
			DataSourceUtils.releaseConnection(transactionConnection, dataSource);
		}
	}

	private String appendHoldOutCondition(String query, final HoldOutSelector holdOutSelector) {
		switch (holdOutSelector) {
			case ALL -> {
			}
			case HOLD_OUT -> {
				query = appendWhere(query);
				query += DataschemeGenerator.HOLD_OUT_FLAG_NAME + " = true";
			}
			case NOT_HOLD_OUT -> {
				query = appendWhere(query);
				query += DataschemeGenerator.HOLD_OUT_FLAG_NAME + " = false";
			}
		}

		return query;
	}

	/**
	 * Appends the where condition for filtering by the existence of errors in the given columns.
	 *
	 * @param query         The existing query to be appended.
	 * @param rowSelector   The row selector.
	 * @param columnIndices Indices of the columns which should contain errors. If null, all columns are considered.
	 * @param dataSetId     The ID of the dataset.
	 * @return The appended query.
	 */
	private String appendRowSelectorCondition(String query, final RowSelector rowSelector,
	                                          @Nullable final Collection<Integer> columnIndices, final Long dataSetId) {
		switch (rowSelector) {
			case ALL -> {}
			case VALID -> {
				query = appendWhere(query);
				query += "NOT EXISTS ";
				query = appendTransformationErrorCondition(query, columnIndices, dataSetId);
			}
			case ERRORS -> {
				query = appendWhere(query);
				query += "EXISTS ";
				query = appendTransformationErrorCondition(query, columnIndices, dataSetId);
			}
		}

		return query;
	}

	private String appendWhere(final String query) {
		if (query.contains("WHERE")) {
			return query + " AND ";
		} else {
			return query + " WHERE ";
		}
	}

	/**
	 * Returns general information about the given data configuration.
	 *
	 * @param dataConfiguration The data configuration.
	 * @return The information.
	 */
	private DataConfigurationInfo getDataConfigurationInfo(final DataConfiguration dataConfiguration) {
		int numberColumns = 0;
		int numberNumericColumns = 0;
		int numberCategoricalColumns = 0;
		int numberDateColumns = 0;

		for (final ColumnConfiguration columnConfiguration : dataConfiguration.getConfigurations()) {
			numberColumns++;

			if (columnConfiguration.getScale() != null) {
				switch (columnConfiguration.getScale()) {
					case DATE -> numberDateColumns++;
					case NOMINAL -> numberCategoricalColumns++;
					case ORDINAL, INTERVAL, RATIO -> numberNumericColumns++;
				}
			}
		}

		return new DataConfigurationInfo(numberColumns, numberNumericColumns, numberCategoricalColumns,
		                                 numberDateColumns);
	}

	/**
	 * Counts the number of rows in the given dataset that are retained from the corresponding original dataset.
	 *
	 * @param dataSet The dataset.
	 * @return The number of retained rows.
	 * @throws BadStateException                   If the corresponding project has no original dataset.
	 * @throws InternalDataSetPersistenceException If executing the query failed.
	 */
	private int getNumberOfRetainedRows(
			final DataSetEntity dataSet) throws BadStateException, InternalDataSetPersistenceException {
		final DataSetEntity original = dataSet.getProject().getOriginalData().getDataSet();
		if (original == null) {
			throw new BadStateException(BadStateException.NO_DATA_SET, "No original dataset for comparison available!");
		}

		final String originalTableName = getTableName(original.getId());
		final String otherTableName = getTableName(dataSet.getId());

		final String tableA = "f";
		final String tableB = "s";
		final String joinPart = getJoinStatement(
				dataSet.getProject().getOriginalData().getImportResult().getDataConfiguration(), tableA, tableB);

		final String query =
				"""
				WITH original_table_filtered AS (
				    SELECT *, ROW_NUMBER() OVER (ORDER BY %s) - 1 as row_number
				    FROM %s
				    WHERE %s = false
				)
				SELECT COUNT(*) as matching_rows
				FROM original_table_filtered %s
				JOIN %s %s %s
				    AND %s.row_number = %s.%s;
				""".formatted(DataschemeGenerator.ROW_INDEX_NAME, originalTableName,
				              DataschemeGenerator.HOLD_OUT_FLAG_NAME, tableA, otherTableName, tableB, joinPart, tableA,
				              tableB, DataschemeGenerator.ROW_INDEX_NAME);

		try (final Statement countStatement = connection.createStatement()) {
			try (ResultSet resultSet = countStatement.executeQuery(query)) {
				resultSet.next();
				return resultSet.getInt(1);
			}
		} catch (SQLException e) {
			throw new InternalDataSetPersistenceException(InternalDataSetPersistenceException.DATASET_COMPARISON,
			                                              "Failed to compare rows for dataset with ID '" +
			                                              dataSet.getId() + "'!", e);
		}
	}

	/**
	 * Creates the join statements for joining two datasets on all columns of the dataset.
	 *
	 * @param dataConfiguration The data configuration that contains the column names.
	 * @param tableA            Alias for the first table.
	 * @param tableB            Alias for the second table.
	 * @return The join statement.
	 */
	private String getJoinStatement(final DataConfiguration dataConfiguration, final String tableA,
	                                final String tableB) {
		final StringBuilder joinStatement = new StringBuilder();

		String firstColumn = dataConfiguration.getConfigurations().get(0).getName();
		firstColumn = quoteColumnName(firstColumn);
		joinStatement.append(" ON ")
		             .append(tableA).append(".").append(firstColumn)
		             .append(" = ")
		             .append(tableB).append(".").append(firstColumn);

		for (int i = 1; i < dataConfiguration.getConfigurations().size(); ++i) {
			String columnName = dataConfiguration.getConfigurations().get(i).getName();
			columnName = quoteColumnName(columnName);
			joinStatement.append(" AND ")
			             .append(tableA).append(".").append(columnName)
			             .append(" = ")
			             .append(tableB).append(".").append(columnName);
		}

		return joinStatement.toString();
	}

	/**
	 * Converts the given column name into a quoted identifier, see {@link DataschemeGenerator#quoteColumnName}.
	 *
	 * @param columnName The column name.
	 * @return The quoted identifier.
	 */
	final String quoteColumnName(final String columnName) {
		return DataschemeGenerator.quoteColumnName(columnName);
	}

	/**
	 * Appends a query checking the existing for transformation errors in the given columns of the dataset with the given ID.
	 *
	 * @param query         The query to be appended.
	 * @param columnIndices Indices of the columns to be considered. If null, all columns are considered.
	 * @param dataSetId     The dataset ID.
	 * @return The appended query.
	 */
	private String appendTransformationErrorCondition(String query, @Nullable final Collection<Integer> columnIndices,
	                                                  final long dataSetId) {
		query += "(SELECT 1 FROM data_transformation_error_entity e WHERE e.data_set_id = " + dataSetId +
		         " AND e.row_index = d." + DataschemeGenerator.ROW_INDEX_NAME;

		if (columnIndices != null) {
			query += " AND e.column_index IN (" +
			         String.join(",", columnIndices.stream().map(Object::toString).toList()) + ")";
		}

		query += ")";

		return query;
	}

}
