package de.kiaim.cinnamon.platform.service;

import de.kiaim.cinnamon.model.configuration.ConfigurationFile;
import de.kiaim.cinnamon.model.configuration.algorithms.Algorithm;
import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.model.configuration.pipeline.JobConfigurationDTO;
import de.kiaim.cinnamon.model.configuration.pipeline.PipelineConfigurationDTO;
import de.kiaim.cinnamon.model.configuration.pipeline.PipelinesConfigurationDTO;
import de.kiaim.cinnamon.model.data.DataSet;
import de.kiaim.cinnamon.model.dto.ErrorRequest;
import de.kiaim.cinnamon.model.dto.ExternalProcessResponse;
import de.kiaim.cinnamon.model.enumeration.ProcessStatus;
import de.kiaim.cinnamon.model.enumeration.StageStatus;
import de.kiaim.cinnamon.model.serialization.mapper.CinnamonJsonMapper;
import de.kiaim.cinnamon.model.status.synthetization.SynthetizationStatus;
import de.kiaim.cinnamon.platform.config.SerializationConfig;
import de.kiaim.cinnamon.platform.exception.*;
import de.kiaim.cinnamon.platform.model.configuration.*;
import de.kiaim.cinnamon.platform.model.entity.*;
import de.kiaim.cinnamon.platform.model.enumeration.DataSetSelector;
import de.kiaim.cinnamon.platform.model.enumeration.HoldOutSelector;
import de.kiaim.cinnamon.platform.model.TransformationResult;
import de.kiaim.cinnamon.model.configuration.data.file.CsvFileConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FileType;
import de.kiaim.cinnamon.platform.model.mapper.ExecutionStepMapper;
import de.kiaim.cinnamon.platform.processor.CsvProcessor;
import de.kiaim.cinnamon.platform.processor.DataProcessor;
import de.kiaim.cinnamon.platform.repository.BackgroundProcessRepository;
import de.kiaim.cinnamon.platform.repository.ExecutionStepRepository;
import de.kiaim.cinnamon.platform.repository.ProjectRepository;
import io.netty.channel.ChannelOption;
import io.netty.channel.ConnectTimeoutException;
import io.netty.handler.timeout.ReadTimeoutException;
import lombok.extern.log4j.Log4j2;
import org.apache.commons.io.IOUtils;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.jspecify.annotations.Nullable;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import reactor.netty.http.client.HttpClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.text.MessageFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Service class for managing processes.
 */
@Service
@Log4j2
public class ProcessService {

	private static final String PROCESS_ID_PLACEHOLDER = "PROCESS_ID";

	/**
	 * Delay between responding to a finish callback and starting the next process.
	 * Value is in seconds.
	 */
	private static final long DELAY_START_NEXT = 1;

	/**
	 * Number of times a callback continuation is retried when the process state
	 * is still being committed by the callback transaction.
	 */
	private static final int MAX_START_NEXT_RETRIES = 3;

	private final boolean sslEnabled;
	private final int port;
	private final String contextPath;

	private final JsonMapper jsonMapper;
	private final YAMLMapper yamlMapper;

	private final CinnamonConfiguration cinnamonConfiguration;

	private final TaskScheduler taskScheduler;
	private final TransactionTemplate transactionTemplate;

	private final BackgroundProcessRepository backgroundProcessRepository;
	private final ExecutionStepRepository executionStepRepository;
	private final ProjectRepository projectRepository;

	private final ExecutionStepMapper executionStepMapper;

	private final CsvProcessor csvProcessor;
	private final DatabaseService databaseService;
	private final DataProcessorService dataProcessorService;
	private final DataSetService dataSetService;
	private final ExternalConfigurationService externalConfigurationService;
	private final ExternalServerInstanceService externalServerInstanceService;
	private final HttpService httpService;
	private final StepService stepService;

	public ProcessService(final SerializationConfig serializationConfig,
	                      @Value("${server.ssl.enabled:false}") final boolean sslEnabled,
	                      @Value("${server.port}") final int port,
	                      @Value("${server.servlet.context-path:}") final String contextPath,
	                      final CinnamonConfiguration cinnamonConfiguration,
	                      final TaskScheduler taskScheduler, final TransactionTemplate transactionTemplate,
	                      final BackgroundProcessRepository backgroundProcessRepository,
	                      final ExecutionStepRepository executionStepRepository,
	                      final ProjectRepository projectRepository,
	                      final ExecutionStepMapper executionStepMapper,
	                      final CsvProcessor csvProcessor,
	                      final DatabaseService databaseService, final DataProcessorService dataProcessorService,
	                      final DataSetService dataSetService,
	                      final ExternalConfigurationService externalConfigurationService,
	                      final ExternalServerInstanceService externalServerInstanceService,
	                      final HttpService httpService, final StepService stepService

	) {
		this.jsonMapper = serializationConfig.jsonMapper();
		this.yamlMapper = serializationConfig.yamlMapper();

		this.sslEnabled = sslEnabled;
		this.port = port;
		this.contextPath = contextPath;
		this.cinnamonConfiguration = cinnamonConfiguration;
		this.taskScheduler = taskScheduler;
		this.transactionTemplate = transactionTemplate;
		this.backgroundProcessRepository = backgroundProcessRepository;
		this.executionStepRepository = executionStepRepository;
		this.projectRepository = projectRepository;
		this.executionStepMapper = executionStepMapper;
		this.csvProcessor = csvProcessor;
		this.databaseService = databaseService;
		this.dataProcessorService = dataProcessorService;
		this.dataSetService = dataSetService;
		this.externalConfigurationService = externalConfigurationService;
		this.externalServerInstanceService = externalServerInstanceService;
		this.httpService = httpService;
		this.stepService = stepService;
	}

	/**
	 * Updates and returns the process status of the pipeline.
	 * If a process is running, the status of that process will be fetched from the external server.
	 * If fetching the status fails,the process will be set to error and the next process of the same job will be started.
	 *
	 * @param project The project.
	 * @return The updated pipeline.
	 * @throws InternalInvalidStateException If a running process has no server instance assigned.
	 */
	@Transactional
	public PipelineEntity getPipeline(final ProjectEntity project) throws InternalInvalidStateException {
		final PipelineEntity pipeline = project.getPipelines().get(0);

		for (final ExecutionStepEntity stage : pipeline.getStages()) {
			if (stage.getStatus() == StageStatus.RUNNING) {
				getStatus(project, stage.getStage());
				break;
			}
		}

		return pipeline;
	}

	/**
	 * Updates and returns the process status of the given step in the given project.
	 * If a process is running, the status of that process will be fetched from the external server.
	 * If fetching the status fails,the process will be set to error and the next process of the same job will be started.
	 *
	 * @param project The project.
	 * @param stage   The stage.
	 * @return The updated execution.
	 * @throws InternalInvalidStateException If the process has no server instance.
	 */
	@Transactional
	public ExecutionStepEntity getStatus(final ProjectEntity project, final Stage stage) throws InternalInvalidStateException {
		final var executionStep = project.getPipelines().get(0).getStageByStep(stage);

		if (executionStep.getStatus() == StageStatus.RUNNING) {
			final var process = executionStep.getCurrentProcess();

			try {
				updateProcessStatus(process);
			} catch (final InternalRequestException e) {
				final ExternalServerInstance instance = stepService.getExternalServerInstanceConfiguration(
						process.getServerInstance());

				setProcessError(executionStep, e.getMessage());

				// Start the next process of the same step
				startScheduledProcess(process.getJob().getEndpoint(), instance);
			}

			projectRepository.save(project);
		}

		return executionStep;
	}

	/**
	 * Configures the pipelines of the given project.
	 * Currently, always uses the first pipeline because multiple pipelines are not supported yet.
	 * The algorithm configuration is also ignored because only one configuration is supported.
	 *
	 * @param project   The project to be configured.
	 * @param pipelines The configuration of the pipelines.
	 * @throws BadStepNameException          If a job in the configuration is not part of the pipeline.
	 * @throws BadStateException             If the pipeline is running or scheduled.
	 * @throws InternalInvalidStateException If the pipeline was not initialized correctly.
	 */
	@Transactional
	public void configurePipelines(final ProjectEntity project,
	                               final PipelinesConfigurationDTO pipelines)
			throws BadStepNameException, BadStateException, InternalInvalidStateException {

		// Currently, always only use the first pipeline because multiple pipelines are not supported yet
		final List<JobConfigurationDTO> jobs = pipelines.getPipelines().get(0).getJobs();
		final Set<String> jobNames = new HashSet<>();

		// Configure jobs from the config
		for (final JobConfigurationDTO job : jobs) {
			configureProcess(project, stepService.getStepConfiguration(job.getName()), !job.getEnabled());
			jobNames.add(job.getName());
		}

		// Set all other job to be skipped
		for (final Stage stage : cinnamonConfiguration.getPipeline().getStageList()) {
			for (final Job job : stage.getJobList()) {
				if (jobNames.contains(job.getName())) {
					continue;
				}
				configureProcess(project, job, true);
			}
		}
	}

	/**
	 * Configures the job by setting the configuration and the skip flag.
	 * Currently, always uses the first configuration for the job.
	 * If skip is true, errors for missing configurations are ignored.
	 * Marks the job as outdated if something changed.
	 *
	 * @param project The project.
	 * @param job     The job to be configured.
	 * @param skip    If the job should be skipped.
	 * @throws BadStateException             If the corresponding process is already running or scheduled.
	 * @throws InternalInvalidStateException If the process entity is missing.
	 */
	@Transactional
	public void configureProcess(final ProjectEntity project, final Job job, final boolean skip)
			throws BadStateException, InternalInvalidStateException {
		// Get process entity
		final Optional<ExternalProcessEntity> optional = project.getPipelines().get(0).getStageByJob(job);
		if (optional.isEmpty()) {
			throw new InternalInvalidStateException(InternalInvalidStateException.MISSING_PROCESS_ENTITY,
			                                        "No process entity for step '" + job.getName() + "' available!");
		}
		final ExternalProcessEntity externalProcess = optional.get();

		if (externalProcess.getExternalProcessStatus() == ProcessStatus.SCHEDULED ||
		    externalProcess.getExternalProcessStatus() == ProcessStatus.RUNNING) {
			throw new BadStateException(BadStateException.PROCESS_STARTED,
			                            "Process cannot be configured if the it is scheduled or started!");
		}

		boolean markAsOutdated = false;

		try {
			// Set the configuration
			ConfigurationListEntity configurationList = project.getConfigurationList(job.getEndpoint().getConfiguration());
			if (configurationList == null || configurationList.getConfigurations().isEmpty()) {
				throw new BadStateException(BadStateException.CONFIGURATION,
				                            "No configuration '" +
				                            job.getEndpoint().getConfiguration().getConfigurationName() + "' for job '" +
				                            job.getName() + "'!");
			}

			BackgroundProcessConfiguration config = configurationList.getConfigurations().get(0);

			if (externalProcess.getConfiguration() == null) {
				externalProcess.setConfiguration(config);
				markAsOutdated = true;
			}
		} catch (final ApiException apiException) {
			if (!skip) {
				throw apiException;
			}
		}

		// Set if the process should be skipped
		if (skip != externalProcess.isSkip()) {
			externalProcess.setSkip(skip);
			markAsOutdated = true;
		}

		if (markAsOutdated) {
			databaseService.markProcessOutdated(externalProcess);
		}

		log.debug("Configured process for job '{}': Skip is {}", externalProcess.getJob().getName(), skip);

		// Save project
		projectRepository.save(project);
	}

	/**
	 * Creates a pipeline configuration from the current state of the project.
	 *
	 * @param project The project to create the configuration for.
	 * @return The pipeline configuration.
	 */
	public PipelinesConfigurationDTO exportPipelinesConfiguration(final ProjectEntity project) {
		final PipelinesConfigurationDTO config = new PipelinesConfigurationDTO();

		// Currently, always only use the first pipeline because multiple pipelines are not supported yet
		final PipelineEntity pipeline = project.getPipelines().get(0);
		final PipelineConfigurationDTO pipelineConfig = new PipelineConfigurationDTO();

		for (final ExecutionStepEntity stage : pipeline.getStages()) {
			for (final ExternalProcessEntity process : stage.getProcesses()) {
				final JobConfigurationDTO jobConfig = new JobConfigurationDTO();
				jobConfig.setName(process.getJob().getName());
				jobConfig.setEnabled(!process.isSkip());
				pipelineConfig.getJobs().add(jobConfig);
			}
		}

		config.getPipelines().add(pipelineConfig);

		return config;
	}

	/**
	 * Starts the execution of the given stage in the given project.
	 * If the job is provided, starts the stage beginning from this job, otherwise start the stage beginning on the first job.
	 *
	 * @param project The project the process corresponds to.
	 * @param stage   The step the process corresponds to.
	 * @throws BadAlgorithmException                     If the algorithm is not available.
	 * @throws BadDataSetIdException                     If no DataConfiguration is associated with the given project.
	 * @throws BadStateException                         If no original data set exist.
	 * @throws BadStepNameException                      If the given job is not part of the given stage.
	 * @throws InternalApplicationConfigurationException If the given step is not configured.
	 * @throws InternalDataSetPersistenceException       If the data set could not be exported due to an internal error.
	 * @throws InternalInvalidStateException             If no ExternalProcessEntity exists for the given step.
	 *                                                   If a finished process does not contain a dataset.
	 * @throws InternalIOException                       If the request body could not be created.
	 * @throws InternalMissingHandlingException          If no implementation exists for a valid configuration.
	 * @throws InternalRequestException                  If the request to the external server for starting the process failed.
	 */
	@Transactional
	public ExecutionStepEntity start(final ProjectEntity project, final Stage stage, @Nullable final Job job)
			throws BadDataSetIdException, BadStateException, BadStepNameException,
					       InternalApplicationConfigurationException, InternalDataSetPersistenceException,
					       InternalInvalidStateException, InternalIOException, InternalMissingHandlingException,
					       InternalRequestException, BadConfigurationNameException, BadAlgorithmException {
		final var pipeline = project.getPipelines().get(0);
		final var executionStep = pipeline.getStageByStep(stage);

		if (executionStep.getStatus() == StageStatus.RUNNING) {
			return executionStep;
		}

		// Start the first step
		try {
			int jobIndex = 0;

			if (job != null) {
				final var process = executionStep.getProcess(job);
				if (process.isEmpty()) {
					throw new BadStepNameException(BadStepNameException.NOT_IN_STAGE,
					                               "Job " + job.getName() + " is not contained in stage " +
					                               executionStep.getStage().getStageName());
				}
				jobIndex = process.get().getJobIndex();
			}

			// Reset status from potential previous execution
			for (int i = jobIndex; i < executionStep.getProcesses().size(); i++) {
				resetProcess(executionStep.getProcesses().get(i));
			}
			if (pipeline.isRunAllStages()) {
				for (int i = executionStep.getStageIndex() + 1; i < pipeline.getStages().size(); i++) {
					resetStage(pipeline.getStages().get(i));
				}
			}

			startNext(executionStep, jobIndex);

		} catch (final ApiException e) {
			var stageInfo = executionStepMapper.toDto(executionStep);
			e.getErrorDetails().setStageInfo(stageInfo);

			setProcessError(executionStep, e.getMessage());
			throw e;
		} catch (final Exception e) {
			setProcessError(executionStep, e.getMessage());
			throw e;
		} finally {
			projectRepository.save(project);
		}

		return executionStep;
	}

	/**
	 * Starts the pipeline.
	 * Previous results are removed.
	 *
	 * @param pipeline The pipeline to start.
	 * @throws BadAlgorithmException                     If the algorithm is not available.
	 * @throws BadConfigurationNameException             If the configuration name used by the process is not valid.
	 * @throws BadDataSetIdException                     If no DataConfiguration is associated with the given project.
	 * @throws BadStateException                         If a process of the stage is running.
	 *                                                   If no original dataset exists but is required by a process.
	 * @throws BadStepNameException                      If the given job is not part of the given stage.
	 * @throws InternalApplicationConfigurationException If the given step is not configured.
	 * @throws InternalDataSetPersistenceException       If a dataset table could not be deleted.
	 *                                                   If the dataset could not be exported due to an internal error.
	 * @throws InternalInvalidStateException             If no ExternalProcessEntity exists for the given step.
	 *                                                   If a finished process does not contain a dataset.
	 * @throws InternalIOException                       If the request body could not be created.
	 * @throws InternalMissingHandlingException          If no implementation exists for a valid configuration.
	 * @throws InternalRequestException                  If the request to the external server for starting the process failed.
	 */
	@Transactional
	public void start(final PipelineEntity pipeline)
			throws BadAlgorithmException, BadConfigurationNameException, BadDataSetIdException, BadStateException,
					       BadStepNameException, InternalApplicationConfigurationException,
					       InternalDataSetPersistenceException, InternalInvalidStateException, InternalIOException,
					       InternalMissingHandlingException, InternalRequestException {
		// Start the pipeline from the first job
		final Stage firstStage = pipeline.getStages().get(0).getStage();
		start(pipeline.getProject(), firstStage, null);
	}

	/**
	 * Cancels the execution of the given stage in the given project.
	 *
	 * @param project The project.
	 * @param stage   The step.
	 * @return The updated execution entity.
	 * @throws InternalInvalidStateException If the process to be canceled has no server instance assigned.
	 */
	@Transactional
	public ExecutionStepEntity cancel(final ProjectEntity project, final Stage stage)
			throws InternalInvalidStateException {
		final var executionStep = project.getPipelines().get(0).getStageByStep(stage);
		cancelStage(executionStep);
		return executionStep;
	}

	/**
	 * Cancels the pipeline by canceling all running processes.
	 *
	 * @param pipeline The pipeline to cancel.
	 * @throws InternalInvalidStateException If the process to be canceled has no server instance assigned.
	 */
	@Transactional
	public void cancel(final PipelineEntity pipeline) throws InternalInvalidStateException {
		for (final ExecutionStepEntity stage : pipeline.getStages()) {
			if (stage.getStatus() == StageStatus.RUNNING) {
				cancel(pipeline.getProject(), stage.getStage());
				break;
			}
		}
	}

	/**
	 * Deletes the pipeline of the given project by deleting all stages.
	 *
	 * @param project The project.
	 * @throws InternalDataSetPersistenceException If a dataset table could not be deleted.
	 * @throws InternalInvalidStateException       If the running process has no server instance assigned.
	 */
	@Transactional
	public void deletePipeline(final ProjectEntity project)
			throws InternalDataSetPersistenceException, InternalInvalidStateException {
		final PipelineEntity pipeline = project.getPipelines().get(0);
		for (final ExecutionStepEntity stage : pipeline.getStages()) {
			deleteStage(stage);
		}
	}

	/**
	 * Deletes all results and configurations of the given stage.
	 *
	 * @param project The project.
	 * @param stage   The step.
	 * @throws InternalDataSetPersistenceException If a dataset table could not be deleted.
	 * @throws InternalInvalidStateException       If the running process has no server instance assigned.
	 */
	@Transactional
	public void deleteStage(final ProjectEntity project, final Stage stage)
			throws InternalDataSetPersistenceException, InternalInvalidStateException {
		// Check if the pipeline contains the given stage.
		final ExecutionStepEntity executionStep = project.getPipelines().get(0).getStageByStep(stage);

		for (final ExecutionStepEntity s : project.getPipelines().get(0).getStages()) {
			deleteStage(s);
			if (s.getStage().equals(stage)) {
				break;
			}
		}

		projectRepository.save(project);
	}

	/**
	 * Checks if the given pipeline is running.
	 *
	 * @param pipeline The pipeline to check.
	 * @return True if the pipeline is running, false otherwise.
	 */
	public boolean isPipelineRunning(final PipelineEntity pipeline) {
		for (final var stage : pipeline.getStages()) {
			if (stage.getStatus() == StageStatus.RUNNING) {
				return true;
			}
		}

		return false;
	}

	/**
	 * Finishes the process with the given process ID.
	 * Either resultFiles or errorRequest has to be not null.
	 * <p>
	 * If resultFiles is not null, checks if they contain an error output as defined in the configuration.
	 * If no error message is present, sets the status to 'finished'
	 * and starts the next process of the stage as well as the next scheduled process of the same job.
	 * If an error is present, aborts the current execution step and stets the status to 'error'.
	 * <p>
	 * If errorRequest is not null, treats the process as failed.
	 *
	 * @param processId   The ID of the process to finish.
	 * @param resultFiles All files send in the callback request.
	 * @throws BadProcessIdException If the given process ID is not valid.
	 * @throws InternalInvalidStateException If the process has no server instance.
	 */
	@Transactional
	public void finishProcess(final UUID processId,
	                          @Nullable final Set<Map.Entry<String, MultipartFile>> resultFiles,
	                          @Nullable final ErrorRequest errorRequest)
			throws BadProcessIdException, InternalInvalidStateException {
		final Optional<BackgroundProcessEntity> backgroundProcessOptional = backgroundProcessRepository.findByUuid(
				processId);
		// Invalid processID
		if (backgroundProcessOptional.isEmpty()) {
			throw new BadProcessIdException(BadProcessIdException.NO_PROCESS,
			                                "No process with the given ID '" + processId +
			                                "' exists!");
		}
		final var process = backgroundProcessOptional.get();
		final ExternalServerInstance instance = stepService.getExternalServerInstanceConfiguration(
				process.getServerInstance());

		// Finish the current process
		final boolean containsError = tryFinishProcess(process, resultFiles, errorRequest);

		if (process instanceof ExternalProcessEntity externalProcess) {
			final Map<String, String> contextMap = MDC.getCopyOfContextMap();
			final Long executionStepId = externalProcess.getExecutionStep().getId();
			final Integer nextJobIndex = process.getJobIndex() + 1;
			final ExternalEndpoint endpoint = externalProcess.getJob().getEndpoint();

			// Run the continuation asynchronously so the callback can return without holding
			// the connection to the external server. The transition itself is transactional
			// and retried below if it races the callback transaction's commit.
			taskScheduler.schedule(() -> {
				if (contextMap != null) {
					MDC.setContextMap(contextMap);
				}
				try {
					// Start the next step of this process
					if (!containsError) {
						tryStartNext(executionStepId, nextJobIndex, 0);
					}

					// Start the next process of the same step
					transactionTemplate.executeWithoutResult(
							status -> startScheduledProcess(endpoint, instance));
				} finally {
					MDC.clear();
				}
			}, Instant.now().plusSeconds(DELAY_START_NEXT));
		}
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	protected boolean tryFinishProcess(final BackgroundProcessEntity process,
	                                   @Nullable final Set<Map.Entry<String, MultipartFile>> resultFiles,
	                                   @Nullable final ErrorRequest errorRequest
	) {
		boolean containsError;

		try {
			containsError = doFinishProcess(process, resultFiles, errorRequest);
		} catch (final Exception e) {
			log.error("Failed to finish process!", e);
			setProcessError(process, e.getMessage());
			containsError = true;
		}

		process.setUuid(null);

		final ProjectEntity project = process.getProject();
		projectRepository.save(project);

		return containsError;
	}

	private void tryStartNext(final Long stageId, final Integer jobIndex, final int attempt) {
		try {
			// Keep the transaction boundary outside the exception handler. If startNext
			// fails after changing the stage to RUNNING, the transaction must roll back.
			transactionTemplate.executeWithoutResult(status -> {
				final ExecutionStepEntity stage = executionStepRepository.findById(stageId).orElseThrow();
				try {
					startNext(stage, jobIndex);
				} catch (final Exception e) {
					// TransactionTemplate callbacks cannot declare checked exceptions.
					// Re-throwing as unchecked is intentional so the transaction rolls back.
					throw new IllegalStateException("Failed to start the next process", e);
				}
			});
		} catch (final Exception e) {
			if (attempt < MAX_START_NEXT_RETRIES) {
				log.warn("Failed to start the next process; retrying ({}/{}).", attempt + 1,
				         MAX_START_NEXT_RETRIES, e);
				taskScheduler.schedule(() -> tryStartNext(stageId, jobIndex, attempt + 1),
				                      Instant.now().plusSeconds(DELAY_START_NEXT));
			} else {
				log.error("Failed to start process after {} attempts!", MAX_START_NEXT_RETRIES, e);
				markStageTransitionFailed(stageId, e.getMessage());
			}
		}
	}

	/**
	 * Prevents a failed continuation from leaving the stage looking like it is
	 * still running forever. The completed process itself is kept finished so
	 * its generated result remains available for recovery or inspection.
	 */
	private void markStageTransitionFailed(final Long stageId, @Nullable final String message) {
		try {
			transactionTemplate.executeWithoutResult(status -> {
				final ExecutionStepEntity stage = executionStepRepository.findById(stageId).orElseThrow();
				if (stage.getStatus() == StageStatus.RUNNING) {
					stage.setStatus(StageStatus.ERROR);
					stage.setCurrentProcessIndex(null);
					final ExternalProcessEntity currentProcess = stage.getCurrentProcess();
					if (currentProcess != null) {
						currentProcess.setStatus(message);
					}
				}
			});
		} catch (final Exception transitionException) {
			log.error("Failed to mark stage transition as an error!", transitionException);
		}
	}

	/**
	 * Finishes the given process.
	 *
	 * @param process      The process to finish.
	 * @param resultFiles  All files sent in the callback request.
	 * @param errorRequest Error sent back in case the process failed.
	 * @return If the process has been finished.
	 * @throws BadDataConfigurationException             If the data configuration is not valid.
	 * @throws BadDatasetException                     If the data set contains a row with too few or too many values.
	 * @throws BadDataSetIdException                     If the data set could not be exported.
	 * @throws BadStateException                         If the file for the dataset has not been stored.
	 * @throws InternalApplicationConfigurationException If the step is not configured.
	 * @throws InternalDataSetPersistenceException       If the data set could not be exported.
	 * @throws InternalInvalidStateException             If no ExternalProcessEntity exists for the given step.
	 *                                                   If the process has no server instance.
	 * @throws InternalIOException                       If a result file could not be read.
	 * @throws InternalMissingHandlingException          If no handling exists for the selector of the process.
	 * @throws InternalRequestException                  If the request to the external server for starting the process failed.
	 */
	protected boolean doFinishProcess(final BackgroundProcessEntity process,
	                                  @Nullable final Set<Map.Entry<String, MultipartFile>> resultFiles,
	                                  @Nullable final ErrorRequest errorRequest
	) throws BadDataConfigurationException, BadDatasetException, BadDataSetIdException, BadStateException, InternalApplicationConfigurationException, InternalDataSetPersistenceException, InternalInvalidStateException, InternalIOException, InternalMissingHandlingException, InternalRequestException {

		final var endpoint = cinnamonConfiguration.getExternalServerEndpoints().get(process.getEndpoint());

		ExternalProcessEntity externalProcess = null;
		DataProcessingEntity dataProcessing = null;
		if (process instanceof ExternalProcessEntity ep) {
			externalProcess = ep;

			if (process instanceof DataProcessingEntity) {
				dataProcessing = (DataProcessingEntity) process;
			}
		}

		final var files = process.getResultFiles();
		files.clear();

		boolean containsError = false;
		String errorMessage = null;

		List<Job> processed;
		if (externalProcess != null) {
			var input = dataSetService.getDataSet(externalProcess);
			processed = new ArrayList<>(input.getProcessed());
			processed.add(externalProcess.getJob());
		} else {
			processed = new ArrayList<>();
		}

		if (errorRequest != null) {
			containsError = true;
			errorMessage = errorRequest.getErrorMessage();
		} else if (resultFiles != null) {

			for (final var entry : resultFiles) {
				try {
					final var value = entry.getValue();

					final var output = getStepOutputConfiguration(endpoint, entry.getKey());

					if (output == null) {
						// If nothing is specified, save as LOB
						files.put(value.getOriginalFilename(), new LobWrapperEntity(value.getBytes()));
					} else {
						switch (output.getEncoding()) {
							case DATA -> {
								final FileConfigurationEntity fileConfigurationEntity = new CsvFileConfigurationEntity(
										new CsvFileConfiguration());

								final DataConfiguration resultDataConfiguration = process.getProject().getOriginalData()
								                                                         .getDataSet()
								                                                         .getDataConfiguration();
								// TODO estimate config if we enable data type changes
//								final DataConfiguration resultDataConfiguration = csvProcessor.estimateDataConfiguration(
//										value.getInputStream(), fileConfigurationEntity,
//										DatatypeEstimationAlgorithm.MOST_GENERAL);
								final TransformationResult transformationResult = csvProcessor.read(
										value.getInputStream(),
										fileConfigurationEntity,
										resultDataConfiguration);
								try {
									databaseService.storeTransformationResult(transformationResult, dataProcessing,
									                                          processed);
								} catch (final BadDataConfigurationException e) {
									throw new InternalInvalidResultException(
											InternalInvalidResultException.INVALID_ESTIMATION,
											"Estimation created an invalid configuration!", e);
								}

							}
							case DATA_SET -> {
								String jsonString = IOUtils.toString(value.getInputStream(), StandardCharsets.UTF_8);
								DataSet dataSet = jsonMapper.readValue(jsonString, DataSet.class);

								TransformationResult transformationResult = new TransformationResult(dataSet,
								                                                                     new ArrayList<>());
								databaseService.storeTransformationResult(transformationResult, dataProcessing,
								                                          processed);
							}
							case ERROR -> {
								containsError = true;
								var errorRequestPart = jsonMapper.readValue(value.getBytes(), ErrorRequest.class);
								errorMessage = errorRequestPart.getErrorMessage();
							}
							case ERROR_MESSAGE -> {
								containsError = true;
								errorMessage = new String(value.getBytes());
							}
							case FILE -> {
								files.put(value.getOriginalFilename(), new LobWrapperEntity(value.getBytes()));
							}
						}
					}

				} catch (final IOException | InternalInvalidResultException e) {
					throw new InternalIOException(InternalIOException.MULTIPART_READING,
					                              "Failed to read result file '" + entry.getKey() + "'!", e);
				}
			}
		}

		// Refresh the external status once before marking callback-based processes
		// as finished. The text-anonymization service writes its final progress to
		// its status endpoint immediately before sending this callback.
		if (externalProcess != null && externalProcess.getJob().isFixStatus()) {
			try {
				updateProcessStatus(externalProcess);
				// Synthetization reports a callback step which needs to be marked
				// complete. Other jobs only need the status refresh.
				if ("synthetization".equals(externalProcess.getJob().getName())) {
					final var synthStatus = jsonMapper.readValue(
							externalProcess.getStatus(), SynthetizationStatus.class);
					for (final var stepStatus : synthStatus.getStatus()) {
						stepStatus.setCompleted("True");
					}
					externalProcess.setStatus(jsonMapper.writeValueAsString(synthStatus));
				}
			} catch (JacksonException e) {
				log.warn("Failed to update detailed status!", e);
			}
		}

		if (containsError) {
			setProcessError(process, errorMessage);
		} else {
			log.debug("Finished process '{}'", process.getUuid());
			process.setExternalProcessStatus(ProcessStatus.FINISHED);
			process.setServerInstance(null);
		}

		return containsError;
	}

	@Nullable
	private StepOutputConfiguration getStepOutputConfiguration(final ExternalEndpoint endpoint, final String partName) {
		for (final var output : endpoint.getOutputs()) {
			if (output.getPartName().equals(partName)) {
				return output;
			}
		}
		return null;
	}

	/**
	 * Returns the process in the given project for the step with the given name.
	 * If the process is running, updates the status by calling the external API.
	 *
	 * @param externalProcess The process which status should be updated.
	 * @throws InternalInvalidStateException If the process has no server instance.
	 * @throws InternalRequestException If the request for the status fails.
	 */
	private void updateProcessStatus(final ExternalProcessEntity externalProcess)
			throws InternalRequestException, InternalInvalidStateException {
		if (externalProcess.getExternalProcessStatus() == ProcessStatus.RUNNING) {
			fetchStatus(externalProcess);
		}
	}

	/**
	 * Starts the given external process if resources are available.
	 * If no resources are available, the process will be scheduled and started if resources are available.
	 *
	 * @param externalProcess The process to be started.
	 * @throws BadAlgorithmException               If the algorithm is not available.
	 * @throws BadConfigurationNameException       If the configuration name used by the process is not valid.
	 * @throws BadStateException                   If no original data set exist.
	 * @throws InternalDataSetPersistenceException If the data set could not be exported.
	 * @throws InternalInvalidStateException       If no ExternalProcessEntity exists for the given step.
	 *                                             If a finished process does not contain data set.
	 * @throws InternalIOException                 If the request could not be created.
	 * @throws InternalMissingHandlingException    If no implementation exists for a valid configuration.
	 * @throws InternalRequestException            If the request to the external server for starting the process failed.
	 */
	public void startOrScheduleBackendProcess(final BackgroundProcessEntity externalProcess)
			throws BadStateException, InternalDataSetPersistenceException, InternalInvalidStateException,
					       InternalIOException, InternalMissingHandlingException, InternalRequestException,
					       BadConfigurationNameException, BadAlgorithmException {
		// Get configuration
		final ExternalEndpoint endpoint = cinnamonConfiguration.getExternalServerEndpoints()
		                                                       .get(externalProcess.getEndpoint());
		final ExternalServer server = endpoint.getServer();

		// Generate new UUID
		final UUID uuid = UUID.randomUUID();
		externalProcess.setUuid(uuid);

		final ExternalServerInstance instance = externalServerInstanceService.findAvailableExternalServerInstance(server, false);
		if (instance != null) {
			doStartBackgroundProcess(externalProcess, instance);
		} else {
			scheduleProcess(externalProcess);
		}
	}

	/**
	 * Starts the given external process if resources are available.
	 * If no resources are available, the process will be scheduled and started if resources are available.
	 *
	 * @param externalProcess The process to be started.
	 * @throws BadAlgorithmException               If the algorithm is not available.
	 * @throws BadConfigurationNameException       If the configuration name used by the process is not valid.
	 * @throws BadStateException                   If no original data set exist.
	 * @throws InternalDataSetPersistenceException If the data set could not be exported.
	 * @throws InternalInvalidStateException       If no ExternalProcessEntity exists for the given step.
	 *                                             If a finished process does not contain data set.
	 * @throws InternalIOException                 If the request could not be created.
	 * @throws InternalMissingHandlingException    If no implementation exists for a valid configuration.
	 * @throws InternalRequestException            If the request to the external server for starting the process failed.
	 */
	private void startOrScheduleProcess(final ExternalProcessEntity externalProcess)
			throws InternalDataSetPersistenceException, InternalRequestException, InternalIOException,
					       InternalInvalidStateException, BadStateException, InternalMissingHandlingException,
					       BadConfigurationNameException, BadAlgorithmException {
		if (externalProcess.getExternalProcessStatus() == ProcessStatus.SCHEDULED ||
		    externalProcess.getExternalProcessStatus() == ProcessStatus.RUNNING) {
			return;
		}

		try {
			final String configuration = externalProcess.getConfigurationString();
			if (configuration == null) {
				throw new InternalInvalidStateException(InternalInvalidStateException.MISSING_CONFIGURATION,
				                                        "No configuration for step '" + externalProcess.getJob().getName() +
				                                        "' found!");
			}

			startOrScheduleBackendProcess(externalProcess);

		} catch (final Exception e) {
			setProcessError(externalProcess, e.getMessage());
			throw e;
		}
	}


	/**
	 * Cancels the given process.
	 *
	 * @param backgroundProcess The process to be canceled.
	 * @throws InternalInvalidStateException If the process has no server instance.
	 */
	@Transactional
	public void cancelProcess(final BackgroundProcessEntity backgroundProcess) throws InternalInvalidStateException {
		if (!(backgroundProcess.getExternalProcessStatus() == ProcessStatus.SCHEDULED ||
		      backgroundProcess.getExternalProcessStatus() == ProcessStatus.RUNNING)) {
			return;
		}

		// Get configuration
		final ExternalEndpoint ese = stepService.getExternalServerEndpointConfiguration(backgroundProcess);
		ExternalServerInstance esi = null;

		if (backgroundProcess.getExternalProcessStatus() == ProcessStatus.SCHEDULED) {
			backgroundProcess.setScheduledTime(null);
		} else if (!ese.getCancelEndpoint().isBlank()) {
			esi = stepService.getExternalServerInstanceConfiguration(backgroundProcess.getServerInstance());

			final String serverUrl = esi.getUrl();
			final String cancelEndpoint = injectUrlParameter(ese.getCancelEndpoint(), backgroundProcess);

			final MultiValueMap<String, String> formData = new LinkedMultiValueMap<>();
			formData.add("session_key", backgroundProcess.getUuid().toString());
			formData.add("pid", backgroundProcess.getExternalId());

			// Do the request
			final HttpClient client = HttpClient.create()
			                                    .option(ChannelOption.CONNECT_TIMEOUT_MILLIS,
			                                            cinnamonConfiguration.getRequestsCancelConnectionTimeout())
			                                    .responseTimeout(Duration.ofMillis(
			                                            cinnamonConfiguration.getRequestsCancelResponseTimeout()));
			final WebClient webClient = WebClient.builder()
			                                     .clientConnector(new ReactorClientHttpConnector(client))
			                                     .baseUrl(serverUrl)
			                                     .build();
			webClient.method(ese.getCancelHttpMethod().asHttpMethod())
			         .uri(cancelEndpoint)
			         .body(BodyInserters.fromFormData(formData))
			         .retrieve()
			         .onStatus(HttpStatusCode::isError,
			                   b -> {
				                   log.warn("Failed to cancel the process on the external module! Got status of {}",
				                            b.statusCode());
				                   return null;
			                   })
			         .toBodilessEntity()
			         .onErrorComplete(throwable -> {
						 log.warn("Failed to cancel the process on the external module!", throwable);
				         return true;
			         })
			         .block();

			backgroundProcess.setServerInstance(null);
		}

		backgroundProcess.setExternalProcessStatus(ProcessStatus.CANCELED);
		log.debug("Canceled process '{}'", backgroundProcess.getUuid());

		backgroundProcessRepository.save(backgroundProcess);

		if (esi != null) {
			// Must be called after save to have a valid state
			startScheduledProcess(ese, esi);
		}
	}

	/**
	 * Continues the pipeline starting from the process with the given index in the given stage.
	 *
	 * @param executionStep The stage to start from.
	 * @param jobIndex The job index to start from.
	 * @throws BadAlgorithmException               If the algorithm is not available.
	 * @throws BadConfigurationNameException       If the configuration name used by the process to start is not valid.
	 * @throws BadStateException                   If no original data set exist.
	 * @throws InternalDataSetPersistenceException If the data set could not be exported.
	 * @throws InternalInvalidStateException       If no ExternalProcessEntity exists for the given step.
	 *                                             If a finished process does not contain a dataset.
	 * @throws InternalIOException                 If the request could not be created.
	 * @throws InternalMissingHandlingException    If no implementation exists for a valid configuration.
	 * @throws InternalRequestException            If the request to the external server for starting the process failed.
	 */
	private void startNext(final ExecutionStepEntity executionStep, final Integer jobIndex)
			throws BadAlgorithmException, BadConfigurationNameException, BadStateException,
					       InternalDataSetPersistenceException, InternalInvalidStateException, InternalIOException,
					       InternalMissingHandlingException, InternalRequestException {
		final PipelineEntity pipeline = executionStep.getPipeline();

		int targetStage = executionStep.getStageIndex();

		// Check if previous stages are finished
		for (int i = 0; i < targetStage; i++) {
			final var stage = pipeline.getStages().get(i);
			if (stage.getStatus() != StageStatus.FINISHED) {
				throw new BadStateException(BadStateException.PRECEDING_STAGE_NOT_FINISHED,
				                            "The preceding stage '" + stage.getStage().getStageName() +
				                            "' is not finished!");
			}
		}

		// Start the next job
		executionStep.setStatus(StageStatus.RUNNING);
		startNextJob(executionStep, jobIndex);

		// Search for job in next stages
		if (executionStep.getStatus() == StageStatus.FINISHED && pipeline.isRunAllStages()) {
			for (int i = targetStage + 1; i < pipeline.getStages().size(); i++) {
				final var stage = pipeline.getStages().get(i);

				stage.setStatus(StageStatus.RUNNING);
				log.debug("Starting next stage '{}'...", stage.getStage().getStageName());
				startNextJob(stage, 0);

				if (stage.getStatus() == StageStatus.RUNNING) {
					break;
				}
			}
		}
	}

	/**
	 * Starts the stage beginning from the given job.
	 * Results of the following jobs are cleared.
	 *
	 * @param executionStep The stage.
	 * @param jobIndex      The job to start.
	 * @throws BadAlgorithmException               If the algorithm is not available.
	 * @throws BadConfigurationNameException       If the configuration name used by the process is not valid.
	 * @throws BadStateException                   If no original data set exist.
	 * @throws InternalDataSetPersistenceException If the data set could not be exported.
	 * @throws InternalInvalidStateException       If no ExternalProcessEntity exists for the given step.
	 *                                             If a finished process does not contain a dataset.
	 * @throws InternalIOException                 If the request could not be created.
	 * @throws InternalMissingHandlingException    If no implementation exists for a valid configuration.
	 * @throws InternalRequestException            If the request to the external server for starting the process failed.
	 */
	private void startNextJob(final ExecutionStepEntity executionStep, final Integer jobIndex)
			throws BadAlgorithmException, BadConfigurationNameException, BadStateException,
					       InternalDataSetPersistenceException, InternalInvalidStateException, InternalIOException,
					       InternalMissingHandlingException, InternalRequestException {
		// Check that previous jobs are finished
		for (int i = 0; i < jobIndex; i++) {
			final ExternalProcessEntity processCandidate = executionStep.getProcesses().get(i);
			if (processCandidate.getExternalProcessStatus() != ProcessStatus.FINISHED &&
			    processCandidate.getExternalProcessStatus() != ProcessStatus.SKIPPED) {
				throw new BadStateException(BadStateException.PRECEDING_JOB_NOT_FINISHED,
				                            "The preceding job '" + processCandidate.getJob().getName() +
				                            "' is not finished or skipped!");
			}
		}

		// Search next job to start
		ExternalProcessEntity process = null;

		for (int i = jobIndex; i < executionStep.getProcesses().size(); i++) {
			final ExternalProcessEntity processCandidate = executionStep.getProcesses().get(i);

			if (processCandidate.isSkip()) {
				log.debug("Skipped job '{}'", processCandidate.getJob().getName());
				processCandidate.setExternalProcessStatus(ProcessStatus.SKIPPED);
			} else {
				// Check if a hold-out split is required and present.
				final boolean requiresHoldOut = stepService.requiresHoldOutSplit(processCandidate.getJob());
				final boolean hasHoldOut = processCandidate.getProject().getOriginalData().isHasHoldOut();

				if (requiresHoldOut && !hasHoldOut) {
					processCandidate.setExternalProcessStatus(ProcessStatus.SKIPPED);
					processCandidate.setStatus(
							"The process requires a hold out split, but no hold out split is present!");
				} else {
					process = processCandidate;
					break;
				}
			}
		}

		if (process !=  null) {
			log.debug("Starting next job '{}'...", process.getJob().getName());
			executionStep.setCurrentProcessIndex(process.getJobIndex());
			startOrScheduleProcess(process);
		} else {
			executionStep.setCurrentProcessIndex(null);
			executionStep.setStatus(StageStatus.FINISHED);
			log.debug("Finished stage '{}'", executionStep.getStage().getStageName());
		}
	}

	/**
	 * Fetches the staus of the given process from the external server.
	 *
	 * @param externalProcess The process.
	 * @throws InternalInvalidStateException If the process has no server instance.
	 * @throws InternalRequestException If the request failed.
	 */
	private void fetchStatus(final ExternalProcessEntity externalProcess) throws InternalRequestException, InternalInvalidStateException {
		// Get configuration
		final Job stepConfiguration = externalProcess.getJob();
		final ExternalEndpoint ese = stepService.getExternalServerEndpointConfiguration(stepConfiguration);
		final ExternalServerInstance esi = stepService.getExternalServerInstanceConfiguration(externalProcess.getServerInstance());

		final String serverUrl = esi.getUrl();
		final String statusEndpoint = ese.getStatusEndpoint();

		if (statusEndpoint.isEmpty()) {
			return;
		}

		final String url =
				serverUrl + statusEndpoint.replace(PROCESS_ID_PLACEHOLDER, externalProcess.getUuid().toString());

		// Do the request
		try {
			final WebClient webClient = WebClient.builder().baseUrl(serverUrl).build();
			final var response = webClient.get()
			                              .uri(url)
			                              .retrieve()
			                              .onStatus(HttpStatusCode::isError,
			                                        errorResponse -> errorResponse.toEntity(String.class)
			                                                                      .map(httpService::buildErrorResponse))
			                              .bodyToMono(String.class)
			                              .block();
			externalProcess.setStatus(response);
		} catch (final RequestRuntimeException e) {
			final String message = httpService.buildError(e, "fetch the status");
			throw new InternalRequestException(InternalRequestException.PROCESS_STATUS, message);
		} catch (WebClientRequestException e) {
			var message = "Failed to fetch the status! " + e.getMessage();
			throw new InternalRequestException(InternalRequestException.PROCESS_STATUS, message);
		}
	}

	/**
	 * Schedules the given process by setting the status to {@link ProcessStatus#SCHEDULED}.
	 *
	 * @param externalProcess The process to be scheduled.
	 */
	private void scheduleProcess(final BackgroundProcessEntity externalProcess) {
		externalProcess.setScheduledTime(Timestamp.valueOf(LocalDateTime.now()));
		externalProcess.setExternalProcessStatus(ProcessStatus.SCHEDULED);
		log.debug("Scheduling process '{}'...", externalProcess.getUuid());
	}

	/**
	 * Starts the next scheduled process for the given endpoint using the given instance.
	 *
	 * @param endpoint The endpoint.
	 * @param instance The instance to be used.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	protected void startScheduledProcess(final ExternalEndpoint endpoint, final ExternalServerInstance instance) {
		final var server = endpoint.getServer();

		final Set<Integer> endpoints = server.getEndpoints().stream()
		                                     .map(ExternalEndpoint::getIndex)
		                                     .collect(Collectors.toSet());
		// TODO account for endpoint max processes
		final List<BackgroundProcessEntity> processes = backgroundProcessRepository.findByEndpointInAndExternalProcessStatusOrderByScheduledTimeAsc(
				endpoints, ProcessStatus.SCHEDULED);

		if (processes.isEmpty()) {
			return;
		}

		for (final var externalProcess : processes) {
			try {
				doStartBackgroundProcess(externalProcess, instance);
				externalProcess.setScheduledTime(null);
				break;
			} catch (final ApiException e) {
				log.warn("Failed to start scheduled process!", e);
				setProcessError(externalProcess, e.getMessage());
			}
		}
	}

	/**
	 * Starts the given process with the given data.
	 *
	 * @param externalProcess The process to be started.
	 * @param instance        The instance to be used.
	 * @throws BadAlgorithmException               If the algorithm is not available.
	 * @throws BadConfigurationNameException       If the configuration name used by the process is not valid.
	 * @throws BadStateException                   If no original data set exist.
	 * @throws InternalDataSetPersistenceException If the data set could not be exported due to an internal error.
	 * @throws InternalInvalidStateException       If a finished process does not contain a dataset.
	 * @throws InternalIOException                 If the request body could not be created.
	 * @throws InternalMissingHandlingException    If no implementation exists for a valid configuration.
	 * @throws InternalRequestException            If the request starting the process failed.
	 */
	private void doStartBackgroundProcess(final BackgroundProcessEntity externalProcess, final ExternalServerInstance instance)
			throws InternalDataSetPersistenceException, InternalIOException, InternalRequestException,
					       BadStateException, InternalInvalidStateException, InternalMissingHandlingException,
					       BadConfigurationNameException, BadAlgorithmException {
		if (externalProcess.getUuid() == null) {
			throw new InternalInvalidStateException(InternalInvalidStateException.MISSING_PROCESS_UUID,
			                                        "The process has no UUID!");
		}

		final var endpoint = cinnamonConfiguration.getExternalServerEndpoints().get(externalProcess.getEndpoint());

		// Prepare body
		final MultipartBodyBuilder bodyBuilder = new MultipartBodyBuilder();

		// Add configured input data sets
		addDataSets(externalProcess, endpoint, bodyBuilder);

		// Add config
		final String configuration = externalProcess.getConfigurationString();
		if (configuration != null) {
			httpService.addConfig(configuration, endpoint, bodyBuilder);
		}

		bodyBuilder.part("session_key", externalProcess.getUuid().toString());
		final String callbackHost = instance.getCallbackHost();
		final var serverAddress = ServletUriComponentsBuilder.newInstance()
		                                                     .scheme(this.sslEnabled ? "https" : "http")
		                                                     .host(callbackHost)
		                                                     .port(this.port)
		                                                     .path(this.contextPath)
		                                                     .build()
		                                                     .toUriString();

		bodyBuilder.part(endpoint.getCallbackPartName(),
		                 serverAddress + "/api/project/" + externalProcess.getProject().getExternalId() +
		                 "/process/" + externalProcess.getUuid() + "/callback");

		// Build the URL
		final String serverUrl = instance.getUrl();
		String url = endpoint.getProcessEndpoint().isBlank()
		             ? getProcessUrl(externalProcess.getConfigurationString(), endpoint.getConfigurationName())
		             : endpoint.getProcessEndpoint();
		url = injectUrlParameter(url, externalProcess);

		// Do the request
		try {
			final var processEndpointTimeout = endpoint.getProcessEndpointTimeout();
			HttpClient client = HttpClient.create()
			                              .option(ChannelOption.CONNECT_TIMEOUT_MILLIS,
			                                      Math.toIntExact(processEndpointTimeout.getConnect().toMillis()))
			                              .responseTimeout(processEndpointTimeout.getResponse());
			final WebClient webClient = WebClient.builder()
			                                     .clientConnector(new ReactorClientHttpConnector(client))
			                                     .baseUrl(serverUrl)
			                                     .build();
			final var response = webClient.post()
			                              .uri(url)
			                              .body(BodyInserters.fromMultipartData(bodyBuilder.build()))
			                              .retrieve()
			                              .onStatus(HttpStatusCode::isError,
			                                        errorResponse -> errorResponse.toEntity(String.class)
			                                                                      .map(httpService::buildErrorResponse))
			                              .bodyToMono(ExternalProcessResponse.class)
			                              .block();

			if (response == null) {
				throw new InternalRequestException(InternalRequestException.PROCESS_START, "Failed to read response!");
			}

			externalProcess.setExternalId(response.getPid());
			externalProcess.setExternalProcessStatus(ProcessStatus.RUNNING);
			externalProcess.setServerInstance(instance.getId());
			log.debug("Started process '{}' with external ID '{}' on server instance '{}'!", externalProcess.getUuid(),
			          response.getPid(), instance.getId());
		} catch (final RequestRuntimeException e) {
			final String message = httpService.buildError(e, "start the process");
			throw new InternalRequestException(InternalRequestException.PROCESS_START, message);
		} catch (WebClientRequestException e) {
			var message = "Failed to start the process! ";
			if (e.getCause() instanceof ConnectTimeoutException || e.getCause() instanceof ReadTimeoutException) {
				message += "Connection timed out!";
			} else if (e.getMessage() != null) {
				message += e.getMessage();
			}
			throw new InternalRequestException(InternalRequestException.PROCESS_START, message);
		}
	}

	private void addDataSets(final BackgroundProcessEntity externalProcess, final ExternalEndpoint ese,
	                         final MultipartBodyBuilder bodyBuilder)
			throws InternalDataSetPersistenceException, InternalIOException, BadStateException, InternalInvalidStateException, InternalMissingHandlingException {
		for (final StepInputConfiguration inputDataSet : ese.getInputs()) {
			final var datasetEntity = dataSetService.getDataSet(inputDataSet.getSelector(), externalProcess);
			final var holdOut = inputDataSet.getSelector() == DataSetSelector.HOLD_OUT
			                    ? HoldOutSelector.HOLD_OUT
			                    : HoldOutSelector.NOT_HOLD_OUT;
			final var dataset = databaseService.exportDataSet(datasetEntity, holdOut);
			addDataSet(bodyBuilder, inputDataSet, dataset);
		}
	}

	private void addDataSet(final MultipartBodyBuilder bodyBuilder,
	                        final StepInputConfiguration stepInputConfiguration,
	                        final DataSet dataSet)
			throws InternalIOException, InternalMissingHandlingException {
		switch (stepInputConfiguration.getEncoding()) {
			case FILE -> {
				addDataSetFile(bodyBuilder, stepInputConfiguration, dataSet);
			}
			case JSON -> {
				addDataSetJson(bodyBuilder, stepInputConfiguration, dataSet);
			}
			default -> {
				throw new InternalMissingHandlingException(
						InternalMissingHandlingException.STEP_INPUT_ENCODING,
						"No handling for adding data set of type '" + stepInputConfiguration.getEncoding() + "'!");
			}
		}
	}

	public void addDataSetJson(final MultipartBodyBuilder bodyBuilder,
	                           final StepInputConfiguration stepInputConfiguration, final DataSet dataSet)
			throws InternalIOException {
		try {
			final String dataSetString = CinnamonJsonMapper.jsonMapper().writeValueAsString(dataSet);
			bodyBuilder.part(stepInputConfiguration.getPartName(),
			                 new ByteArrayResource(dataSetString.getBytes(StandardCharsets.UTF_8)) {
				@Override
				public String getFilename() {
					return stepInputConfiguration.getFileName();
				}
			}).contentType(MediaType.APPLICATION_JSON);
		} catch (final JacksonException e) {
			throw new InternalIOException(InternalIOException.DATA_SET_SERIALIZATION,
			                              "Could not convert dataset to json!", e);
		}
	}

	public void addDataSetFile(final MultipartBodyBuilder bodyBuilder,
	                           final StepInputConfiguration stepInputConfiguration, final DataSet dataSet)
			throws InternalIOException, InternalMissingHandlingException {
		final var outputStream = new ByteArrayOutputStream();

		final DataProcessor dataProcessor = dataProcessorService.getDataProcessor(FileType.CSV);
		dataProcessor.write(outputStream, dataSet);

		bodyBuilder.part(stepInputConfiguration.getPartName(), new ByteArrayResource(outputStream.toByteArray()) {
			@Override
			public String getFilename() {
				return stepInputConfiguration.getFileName();
			}
		});

		try {
			bodyBuilder.part(stepInputConfiguration.getDataConfigurationName(), new ByteArrayResource(
					yamlMapper.writeValueAsString(dataSet.getDataConfiguration()).getBytes()) {
				@Override
				public String getFilename() {
					return stepInputConfiguration.getDataConfigurationName() + ".yaml";
				}
			});
		} catch (JacksonException e) {
			throw new InternalIOException(InternalIOException.DATA_CONFIGURATION_SERIALIZATION,
			                              "Failed to create the data configuration!", e);
		}
	}

	public void setProcessError(final BackgroundProcessEntity process, @Nullable final String message) {
		log.debug("Aborted process '{}' due to an error", process.getUuid());
		process.setExternalProcessStatus(ProcessStatus.ERROR);
		process.setServerInstance(null);
		process.setScheduledTime(null);
		process.setUuid(null);

		if (process instanceof ExternalProcessEntity externalProcess) {
			externalProcess.setStatus(message);

			final ExecutionStepEntity executionStep = externalProcess.getExecutionStep();
			executionStep.setStatus(StageStatus.ERROR);
			executionStep.setCurrentProcessIndex(null);
		}
	}

	private void setProcessError(final ExecutionStepEntity executionStep, @Nullable final String message) {
		final var currentProcess = executionStep.getCurrentProcess();
		if (currentProcess != null) {
			currentProcess.setExternalProcessStatus(ProcessStatus.ERROR);
			currentProcess.setUuid(null);
			currentProcess.setServerInstance(null);
			currentProcess.setScheduledTime(null);
			currentProcess.setStatus(message);
		}

		executionStep.setStatus(StageStatus.ERROR);
		executionStep.setCurrentProcessIndex(null);
	}

	private String injectUrlParameter(final String url, final BackgroundProcessEntity externalProcess) {
		return url.replace(PROCESS_ID_PLACEHOLDER, externalProcess.getUuid().toString());
	}

	/**
	 * Deletes all results and configurations of the given stage.
	 * If the stage is running, the process is aborted.
	 *
	 * @param executionStep Stage to delete.
	 * @throws InternalDataSetPersistenceException If a dataset table could not be deleted.
	 * @throws InternalInvalidStateException       If the running process has no server instance assigned.
	 */
	@Transactional
	protected void deleteStage(final ExecutionStepEntity executionStep)
			throws InternalDataSetPersistenceException, InternalInvalidStateException {
		if (executionStep.getStatus() == StageStatus.RUNNING) {
			cancelStage(executionStep);
		}

		for (final ExternalProcessEntity externalProcessEntity : executionStep.getProcesses()) {
			resetProcess(externalProcessEntity);
			externalProcessEntity.setConfiguration(null);
		}

		executionStep.setCurrentProcessIndex(null);
		executionStep.setStatus(StageStatus.NOT_STARTED);
	}

	@Transactional
	protected void cancelStage(final ExecutionStepEntity executionStep) throws InternalInvalidStateException {
		if (executionStep.getStatus() != StageStatus.RUNNING) {
			return;
		}

		// Cancel the current process
		cancelProcess(executionStep.getCurrentProcess());

		// Update
		executionStep.setStatus(StageStatus.CANCELED);
		executionStep.setCurrentProcessIndex(null);
	}

	/**
	 * Resets the results of previous runs for the given stage.
	 * Configurations are kept.
	 *
	 * @param executionStep The stage to reset.
	 * @throws BadStateException                   If a process of the stage is running.
	 * @throws InternalDataSetPersistenceException If a dataset table could not be deleted.
	 */
	private void resetStage(final ExecutionStepEntity executionStep)
			throws BadStateException, InternalDataSetPersistenceException {
		if (executionStep.getStatus() == StageStatus.RUNNING) {
			throw new BadStateException(BadStateException.PROCESS_STARTED,
			                            "Stage cannot be reset because processes are running");
		}

		executionStep.setCurrentProcessIndex(null);
		executionStep.setStatus(StageStatus.NOT_STARTED);

		for (final ExternalProcessEntity externalProcessEntity : executionStep.getProcesses()) {
			resetProcess(externalProcessEntity);
		}
	}

	/**
	 * Resets the results of the given process.
	 *
	 * @param externalProcess The process to reset.
	 * @throws InternalDataSetPersistenceException If a dataset table could not be deleted.
	 */
	private void resetProcess(final ExternalProcessEntity externalProcess) throws InternalDataSetPersistenceException {
		externalProcess.reset();

		if (externalProcess instanceof DataProcessingEntity dataProcessing) {
			databaseService.deleteDataSet(dataProcessing.getDataSet());
			dataProcessing.setDataSet(null);
		}
	}

	/**
	 * Gets the URL for starting the algorithm defined in the given configuration.
	 *
	 * @param configuration The configuration.
	 * @param configName    Name of the configuration.
	 * @return The URL for starting the algorithm.
	 * @throws BadAlgorithmException         If the algorithm is not available.
	 * @throws BadConfigurationNameException If the configuration name is not valid.
	 * @throws InternalIOException           If the configuration could not be serialized.
	 * @throws InternalRequestException      If fetching the algorithm failed.
	 */
	private String getProcessUrl(final String configuration, final String configName)
			throws BadAlgorithmException, BadConfigurationNameException, InternalIOException, InternalRequestException {
		// 1. Extract the configuration name and algorithm name from the configuration
		final ConfigurationFile configurationFile;
		try {
			configurationFile = yamlMapper.readValue(configuration, ConfigurationFile.class);
		} catch (final JacksonException e) {
			throw new InternalIOException(InternalIOException.CONFIGURATION_SERIALIZATION,
			                              "Failed to serialize configuration!", e);
		}
		final String algorithmName = configurationFile.getParts().get(configName).getAlgorithm().getId();

		// 2. Get the URL for the algorithm definition
		var availableAlgorithms =  externalConfigurationService.fetchAvailableAlgorithms(configName);

		String algorithmDefinitionUrl = null;
		for (final Algorithm algorithm : availableAlgorithms.getAlgorithms()) {
			if (algorithm.getName().equals(algorithmName)) {
				algorithmDefinitionUrl = algorithm.getUrl();
			}
		}

		if (algorithmDefinitionUrl == null) {
			throw new BadAlgorithmException(BadAlgorithmException.ALGORITHM_NOT_AVAILABLE,
			                                MessageFormat.format("No algorithm with name \"{0}\" available!", algorithmName));
		}

		// 3. Get the URL for starting the algorithm
		var algorithmDefinition = externalConfigurationService.fetchAlgorithmDefinition(configName, algorithmDefinitionUrl);
		return algorithmDefinition.getUrl();
	}
}
