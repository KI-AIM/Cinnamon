package de.kiaim.cinnamon.platform.processor;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.parser.DataFormatException;
import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.model.data.DataRow;
import de.kiaim.cinnamon.model.data.DataSet;
import de.kiaim.cinnamon.model.enumeration.AttributeMatchingStrategy;
import de.kiaim.cinnamon.platform.config.SerializationConfig;
import de.kiaim.cinnamon.platform.exception.BadDataConfigurationException;
import de.kiaim.cinnamon.platform.exception.BadDatasetException;
import de.kiaim.cinnamon.platform.exception.BadFileConfigurationException;
import de.kiaim.cinnamon.platform.exception.InternalIOException;
import de.kiaim.cinnamon.platform.helper.AttributeMatcher;
import de.kiaim.cinnamon.platform.model.DataRowTransformationError;
import de.kiaim.cinnamon.platform.helper.fhir.FhirBundleEntry;
import de.kiaim.cinnamon.platform.helper.fhir.FhirFlattener;
import de.kiaim.cinnamon.platform.helper.fhir.FhirPatientReferences;
import de.kiaim.cinnamon.platform.helper.fhir.FhirPatientResourceStatistics;
import de.kiaim.cinnamon.platform.helper.fhir.FhirTable;
import de.kiaim.cinnamon.platform.helper.fhir.FhirTypeMapper;
import de.kiaim.cinnamon.platform.helper.fhir.FhirWideTable;
import de.kiaim.cinnamon.platform.model.dto.DataConfigurationEstimation;
import de.kiaim.cinnamon.platform.model.dto.FileConfigurationEstimation;
import de.kiaim.cinnamon.platform.model.entity.*;
import de.kiaim.cinnamon.platform.model.enumeration.DatatypeEstimationAlgorithm;
import de.kiaim.cinnamon.platform.model.TransformationResult;
import de.kiaim.cinnamon.model.configuration.data.file.FhirBundleFileConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FhirJoinedResource;
import de.kiaim.cinnamon.model.configuration.data.file.FhirTableLayout;
import de.kiaim.cinnamon.model.configuration.data.file.FhirWideConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FileConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FileType;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Resource;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Class for processing FHIR bundles.
 * Reading a FHIR bundle flattens the resources of the configured type into a {@link FhirTable} using the
 * {@link FhirFlattener}. The data configuration is derived from the FHIR datatypes using the {@link FhirTypeMapper}.
 * Writing a FHIR bundle creates one resource per row by reversing the flattening.
 *
 * @author Daniel Preciado-Marquez
 */
@Service
public class FhirBundleProcessor extends CommonDataProcessor implements DataProcessor {

	private final FhirContext fhirContext;
	private final FhirFlattener fhirFlattener;
	private final JsonMapper jsonMapper;

	public FhirBundleProcessor(final FhirContext fhirContext, final FhirFlattener fhirFlattener,
	                           final SerializationConfig serializationConfig) {
		this.fhirContext = fhirContext;
		this.fhirFlattener = fhirFlattener;
		this.jsonMapper = serializationConfig.jsonMapper();
	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public FileType getSupportedDataType() {
		return FileType.FHIR_BUNDLE;
	}

	/**
	 * {@inheritDoc}
	 * Also stores the contained resource types, the maximum and total number of resources per patient
	 * and the available sort paths, see {@link FhirFlattener#analyzePatientResources}.
	 */
	@Override
	public void checkFileCompatibility(final LobWrapperEntity data, final FileCompatibilityEntity fileCompatibility) {
		final List<FhirBundleEntry> entries;
		try {
			entries = parseBundleEntries(data.getLobString());
		} catch (final Exception ignored) {
			return;
		}

		final Set<String> resourceTypes = new LinkedHashSet<>();
		for (final FhirBundleEntry entry : entries) {
			resourceTypes.add(entry.resource().fhirType());
		}

		fileCompatibility.getCompatibleFileTypes().add(FileType.FHIR_BUNDLE);
		fileCompatibility.setFhirResourceTypes(resourceTypes);
		final FhirPatientResourceStatistics statistics = fhirFlattener.analyzePatientResources(entries);
		fileCompatibility.setFhirMaxResourcesPerPatient(statistics.maxResourcesPerPatient());
		fileCompatibility.setFhirResourceCounts(statistics.resourceCounts());
		fileCompatibility.setFhirSortPaths(statistics.sortPaths());
	}

	@Override
	public FileConfigurationEstimation estimateFileConfiguration(final LobWrapperEntity data,
	                                                             final FileCompatibilityEntity fileCompatibility) {
		final var fhirFileConfiguration = new FhirBundleFileConfiguration();
		if (fileCompatibility.getFhirResourceTypes() != null && fileCompatibility.getFhirResourceTypes().size() == 1) {
			fhirFileConfiguration.setResourceType(fileCompatibility.getFhirResourceTypes().iterator().next());
		}

		final var fileConfiguration = new FileConfiguration();

		fileConfiguration.setFileType(FileType.FHIR_BUNDLE);
		fileConfiguration.setFhirBundleFileConfiguration(fhirFileConfiguration);

		return new FileConfigurationEstimation(fileConfiguration);
	}

	/**
	 * {@inheritDoc}
	 * Validates that all resource types joined in the wide layout can be joined to the patient
	 * and that their sort paths point to date or date-time elements.
	 */
	@Override
	public void validateFileConfiguration(final FileConfigurationEntity fileConfiguration)
			throws BadFileConfigurationException {
		final var fhirFileConfiguration = (FhirBundleFileConfigurationEntity) fileConfiguration;
		final FhirWideConfiguration wideConfiguration = fhirFileConfiguration.getWideConfiguration();
		if (fhirFileConfiguration.getLayout() != FhirTableLayout.WIDE || wideConfiguration == null) {
			return;
		}

		for (final FhirJoinedResource joinedResource : wideConfiguration.getJoinedResources()) {
			if (!FhirPatientReferences.isSupported(joinedResource.getResourceType())) {
				throw new BadFileConfigurationException(
						BadFileConfigurationException.UNSUPPORTED_FHIR_RESOURCE_TYPE,
						"Resource type '" + joinedResource.getResourceType() + "' cannot be joined to the patient. " +
						"Supported resource types are: " +
						String.join(", ", FhirPatientReferences.getSupportedResourceTypes()));
			}

			final String sortPath = joinedResource.getSortPath();
			if (sortPath != null && !fhirFlattener.isValidSortPath(joinedResource.getResourceType(), sortPath)) {
				throw new BadFileConfigurationException(
						BadFileConfigurationException.INVALID_FHIR_SORT_PATH,
						"Sort path '" + sortPath + "' is not a date or date-time element of resource type '" +
						joinedResource.getResourceType() + "'.");
			}
		}
	}

	/**
	 * {@inheritDoc}
	 * Validates that column names match the paths of the FHIR bundle.
	 */
	@Override
	public void validateFileAndConfig(FileEntity file, DataConfiguration dataConfiguration)
			throws BadDataConfigurationException, InternalIOException {
		final var fileData = Objects.requireNonNull(file.getFile());
		final var fileConfiguration = (FhirBundleFileConfigurationEntity) Objects.requireNonNull(
				file.getFileConfiguration());

		final List<String> expectedColumns = getDerivedDataConfiguration(
				fileConfiguration, () -> getTable(fileData.getLobStream(), fileConfiguration)).getColumnNames();

		compareColumnNames(dataConfiguration, expectedColumns);
	}

	/**
	 * {@inheritDoc}
	 * Flattens the bundle and stores the derived data configuration in the file configuration.
	 */
	@Override
	public void analyzeFile(final InputStream data, final FileConfigurationEntity fileConfiguration)
			throws InternalIOException {
		final FhirBundleFileConfigurationEntity fhirFileConfiguration = (FhirBundleFileConfigurationEntity) fileConfiguration;
		if (!fhirFileConfiguration.isConfigured()) {
			// The resource type can be null after the estimation
			fhirFileConfiguration.setDerivedDataConfiguration(null);
			fhirFileConfiguration.setDerivedPathDataConfiguration(null);
			return;
		}

		storeDerivedDataConfigurations(fhirFileConfiguration, getTable(data, fhirFileConfiguration));
	}

	/**
	 * Derives the data configurations for the given table and stores them in the file configuration,
	 * so the file does not have to be flattened again for estimating the configuration.
	 *
	 * @param fileConfiguration The file configuration to store the configurations in.
	 * @param table             The flattened FHIR resources.
	 */
	public void storeDerivedDataConfigurations(final FhirFileConfigurationEntity fileConfiguration,
	                                           final FhirTable table) {
		fileConfiguration.setDerivedDataConfiguration(deriveDataConfiguration(table));
		fileConfiguration.setDerivedPathDataConfiguration(derivePathDataConfiguration(table));
	}

	/**
	 * {@inheritDoc}
	 * Returns the column names of the derived data configuration, which contain the FHIR paths.
	 */
	@Override
	public List<String> getAttributeNames(final InputStream data, final FileConfigurationEntity fileConfiguration
	) throws InternalIOException {
		final FhirBundleFileConfigurationEntity fhirFileConfiguration = (FhirBundleFileConfigurationEntity) fileConfiguration;
		if (!fhirFileConfiguration.isConfigured()) {
			// The resource type can be null after the estimation
			return List.of();
		}

		return getDerivedDataConfiguration(fhirFileConfiguration, () -> getTable(data, fhirFileConfiguration))
				.getColumnNames();
	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public TransformationResult read(final InputStream data,
	                                 final FileConfigurationEntity fileConfiguration,
	                                 final DataConfiguration configuration
	) throws BadDatasetException, InternalIOException {
		return read(getTable(data, (FhirBundleFileConfigurationEntity) fileConfiguration), configuration);
	}

	/**
	 * Transforms the rows of the given table into a data set.
	 *
	 * @param table         The flattened FHIR resources.
	 * @param configuration The data configuration.
	 * @return The transformation result.
	 * @throws BadDatasetException If the number of values in a row does not match the configuration.
	 */
	public TransformationResult read(final FhirTable table, final DataConfiguration configuration)
			throws BadDatasetException {
		final List<DataRow> dataRows = new ArrayList<>();
		final List<DataRowTransformationError> errors = new ArrayList<>();
		for (int rowIndex = 0; rowIndex < table.rows().size(); rowIndex++) {
			transformRow(table.rows().get(rowIndex), rowIndex, configuration, dataRows, errors);
		}

		return new TransformationResult(new DataSet(dataRows, configuration), errors);
	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public DataConfigurationEstimation estimateDataConfiguration(
			final InputStream data,
			final FileConfigurationEntity fileConfiguration,
			final DatatypeEstimationAlgorithm algorithm
	) throws InternalIOException {
		return estimateDataConfiguration(data, fileConfiguration, algorithm, AttributeMatchingStrategy.NAME);
	}

	/**
	 * {@inheritDoc}
	 * For {@link AttributeMatchingStrategy#FHIR_PATH}, the columns with the same FHIR path are derived together
	 * and contain their path, see {@link #derivePathDataConfiguration(FhirTable)}.
	 */
	@Override
	public DataConfigurationEstimation estimateDataConfiguration(
			final InputStream data,
			final FileConfigurationEntity fileConfiguration,
			final DatatypeEstimationAlgorithm algorithm,
			final AttributeMatchingStrategy strategy
	) throws InternalIOException {
		final var fhirFileConfiguration = (FhirBundleFileConfigurationEntity) fileConfiguration;
		return toEstimation(getDerivedDataConfiguration(fhirFileConfiguration, strategy,
		                                                () -> getTable(data, fhirFileConfiguration)));
	}

	/**
	 * Returns the data configuration derived from the FHIR datatypes.
	 * Uses the configuration stored in the file configuration by {@link #analyzeFile} if available,
	 * so the file does not have to be flattened again. Otherwise, the given table is flattened.
	 *
	 * @param fileConfiguration The file configuration possibly containing the derived configuration.
	 * @param tableSupplier     Supplies the flattened table if no configuration is stored.
	 * @return A copy of the derived data configuration, which can be modified.
	 * @throws InternalIOException If flattening the file failed.
	 */
	public DataConfiguration getDerivedDataConfiguration(final FhirFileConfigurationEntity fileConfiguration,
	                                                     final FhirTableSupplier tableSupplier)
			throws InternalIOException {
		return getDerivedDataConfiguration(fileConfiguration, AttributeMatchingStrategy.NAME, tableSupplier);
	}

	/**
	 * Returns the data configuration derived from the FHIR datatypes for matching with the given strategy.
	 * For {@link AttributeMatchingStrategy#FHIR_PATH}, the columns with the same FHIR path are derived together,
	 * see {@link #derivePathDataConfiguration(FhirTable)}.
	 * Uses the configuration stored in the file configuration by {@link #analyzeFile} if available,
	 * so the file does not have to be flattened again. Otherwise, the given table is flattened.
	 *
	 * @param fileConfiguration The file configuration possibly containing the derived configuration.
	 * @param strategy          The strategy for matching the configurations against the attributes.
	 * @param tableSupplier     Supplies the flattened table if no configuration is stored.
	 * @return A copy of the derived data configuration, which can be modified.
	 * @throws InternalIOException If flattening the file failed.
	 */
	public DataConfiguration getDerivedDataConfiguration(final FhirFileConfigurationEntity fileConfiguration,
	                                                     final AttributeMatchingStrategy strategy,
	                                                     final FhirTableSupplier tableSupplier)
			throws InternalIOException {
		final boolean byPath = strategy == AttributeMatchingStrategy.FHIR_PATH;
		final DataConfiguration stored = byPath
		                                 ? fileConfiguration.getDerivedPathDataConfiguration()
		                                 : fileConfiguration.getDerivedDataConfiguration();
		if (stored == null) {
			return deriveDataConfiguration(tableSupplier.get(), byPath);
		}

		// Copy the stored configuration, so modifications of the caller are not persisted in the file configuration
		return jsonMapper.readValue(jsonMapper.writeValueAsString(stored), DataConfiguration.class);
	}

	/**
	 * Derives the data configuration for the given table from the FHIR datatypes of the columns.
	 *
	 * @param table The flattened FHIR resources.
	 * @return The data configuration.
	 */
	public DataConfiguration deriveDataConfiguration(final FhirTable table) {
		return deriveDataConfiguration(table, false);
	}

	/**
	 * Derives the data configuration for matching the attributes by their FHIR path.
	 * The columns with the same FHIR path, e.g. {@code Observation[0].valueQuantity.value} and
	 * {@code Observation[1].valueQuantity.value}, are derived from the values of all of them,
	 * so they have the same settings and form one configuration.
	 * The columns contain their FHIR path, columns without a path are derived on their own.
	 *
	 * @param table The flattened FHIR resources.
	 * @return The data configuration.
	 */
	public DataConfiguration derivePathDataConfiguration(final FhirTable table) {
		return deriveDataConfiguration(table, true);
	}

	/**
	 * Wraps the derived data configuration into an estimation.
	 * The confidence is 1 for all columns, as the data types are fixed by the FHIR specification.
	 *
	 * @param dataConfiguration The derived data configuration.
	 * @return The estimation.
	 */
	public DataConfigurationEstimation toEstimation(final DataConfiguration dataConfiguration) {
		final float[] confidences = new float[dataConfiguration.getConfigurations().size()];
		Arrays.fill(confidences, 1.0f);
		return new DataConfigurationEstimation(dataConfiguration, confidences);
	}

	/**
	 * Derives the data configuration for the given table from the FHIR datatypes of the columns.
	 * No estimation based on samples is performed, as the FHIR datatypes are fixed by the specification.
	 * Columns without a known FHIR datatype are configured as {@link de.kiaim.cinnamon.model.enumeration.DataType#STRING}.
	 *
	 * @param table     The flattened FHIR resources.
	 * @param algorithm Unused, the data types are derived from the FHIR datatypes.
	 * @return The data configuration. The confidence is 1 for all columns.
	 */
	public DataConfigurationEstimation estimateDataConfiguration(final FhirTable table,
	                                                             final DatatypeEstimationAlgorithm algorithm) {
		return toEstimation(deriveDataConfiguration(table, false));
	}

	/**
	 * Derives the data configuration for the given table from the FHIR datatypes of the columns.
	 *
	 * @param table  The flattened FHIR resources.
	 * @param byPath Whether the columns with the same FHIR path are derived together from all their values.
	 * @return The data configuration.
	 */
	private DataConfiguration deriveDataConfiguration(final FhirTable table, final boolean byPath) {
		final int numberColumns = table.columnNames().size();

		// Columns derived together, either all columns with the same FHIR path or a single column
		final List<@Nullable String> fhirPaths = new ArrayList<>();
		final Map<String, List<Integer>> groups = new LinkedHashMap<>();
		for (int columnIndex = 0; columnIndex < numberColumns; columnIndex++) {
			final String fhirPath = byPath ? AttributeMatcher.getFhirPath(table.columnNames().get(columnIndex)) : null;
			fhirPaths.add(fhirPath);
			final String key = fhirPath != null ? fhirPath : "\0" + columnIndex;
			groups.computeIfAbsent(key, k -> new ArrayList<>()).add(columnIndex);
		}

		final ColumnConfiguration[] columnConfigurations = new ColumnConfiguration[numberColumns];
		for (final List<Integer> group : groups.values()) {
			final List<String> values = new ArrayList<>();
			for (final List<@Nullable String> row : table.rows()) {
				for (final int columnIndex : group) {
					final String value = row.get(columnIndex);
					if (value != null && !value.isEmpty()) {
						values.add(value);
					}
				}
			}

			for (final int columnIndex : group) {
				final ColumnConfiguration columnConfiguration =
						FhirTypeMapper.toColumnConfiguration(table.columns().get(columnIndex), values);
				columnConfiguration.setIndex(columnIndex);
				columnConfiguration.setName(table.columnNames().get(columnIndex));
				columnConfiguration.setFhirPath(fhirPaths.get(columnIndex));
				columnConfiguration.setScale(Objects.requireNonNull(columnConfiguration.getType()).getDefaultScale());
				columnConfigurations[columnIndex] = columnConfiguration;
			}
		}

		final DataConfiguration dataConfiguration = new DataConfiguration();
		for (final ColumnConfiguration columnConfiguration : columnConfigurations) {
			dataConfiguration.addColumnConfiguration(columnConfiguration);
		}
		return dataConfiguration;
	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public void write(OutputStream outputStream, DataSet dataset) throws InternalIOException {
		final Bundle bundle = toBundle(dataset);

		try {
			final Writer writer = new OutputStreamWriter(outputStream, StandardCharsets.UTF_8);
			fhirContext.newJsonParser()
			           .setPrettyPrint(true)
			           .encodeResourceToWriter(bundle, writer);
			writer.flush();
		} catch (final IOException e) {
			throw new InternalIOException(InternalIOException.FHIR_WRITING, "Failed to write FHIR bundle.", e);
		}
	}

	/**
	 * Converts the data set into a bundle.
	 * For the single layout, each row becomes one resource.
	 * For the wide layout, detected by {@link FhirFlattener#isWideLayout}, each row becomes a patient and the
	 * resources joined to it, with new ids and references, see {@link FhirFlattener#unflattenWide}.
	 *
	 * @param dataset The data set with the FHIR paths as column names.
	 * @return The FHIR bundle.
	 * @throws InternalIOException If the column names are not FHIR paths of a single resource type
	 *                             or of the wide layout.
	 */
	public Bundle toBundle(final DataSet dataset) throws InternalIOException {
		final DataConfiguration dataConfiguration = dataset.getDataConfiguration();
		final List<String> columnNames = dataConfiguration.getColumnNames();
		final List<ColumnConfiguration> columnConfigurations = dataConfiguration.getConfigurations();

		final Bundle bundle = new Bundle();
		try {
			final boolean wide = FhirFlattener.isWideLayout(columnNames);
			final String resourceType = wide ? null : FhirFlattener.getResourceType(columnNames);

			for (final DataRow dataRow : dataset.getDataRows()) {
				final List<@Nullable String> values = new ArrayList<>(columnNames.size());
				for (int i = 0; i < columnNames.size(); i++) {
					values.add(FhirTypeMapper.toFhirValue(dataRow.getData().get(i), columnConfigurations.get(i)));
				}

				if (resourceType == null) {
					// References use the relative form Patient/<id>, which also works for NDJSON
					for (final Resource resource : fhirFlattener.unflattenWide(columnNames, values)) {
						bundle.addEntry().setResource(resource);
					}
				} else {
					bundle.addEntry().setResource(fhirFlattener.unflatten(resourceType, columnNames, values));
				}
			}
		} catch (final IllegalArgumentException e) {
			throw new InternalIOException(InternalIOException.FHIR_WRITING, "Failed to write FHIR bundle.", e);
		}

		return bundle;
	}

	/**
	 * Compares the column names of the given DataConfiguration with the given expected ones.
	 * Throws an exception if they do not match.
	 *
	 * @param dataConfiguration   The DataConfiguration to be compared.
	 * @param expectedColumnNames The column names to compare against.
	 * @throws BadDataConfigurationException If the column names do not match.
	 */
	public void compareColumnNames(final DataConfiguration dataConfiguration, final List<String> expectedColumnNames)
			throws BadDataConfigurationException {
		for (int i = 0; i < dataConfiguration.getConfigurations().size(); i++) {
			final String columnName = dataConfiguration.getConfigurations().get(i).getName();
			final String fhirColumnName = expectedColumnNames.get(i);
			if (!Objects.equals(columnName, fhirColumnName)) {
				throw new BadDataConfigurationException(BadDataConfigurationException.FHIR_ATTRIBUTE_MISMATCH,
				                                        "Attribute number " + (i + 1) + " with name '" + columnName +
				                                        "' does not match the column name of the FHIR bundle '" +
				                                        fhirColumnName + "'");
			}
		}
	}

	/**
	 * Returns the resource types contained in the FHIR bundle.
	 * If the FHIR bundle is invalid, an exception is thrown.
	 *
	 * @param data The FHIR bundle.
	 * @return Set of resource types.
	 * @throws DataFormatException If the data is not a valid FHIR bundle.
	 */
	public Set<String> getRessourceTypes(final String data) {
		final Set<String> resourceTypes = new LinkedHashSet<>();
		for (final Resource resource : parseBundle(data)) {
			resourceTypes.add(resource.fhirType());
		}
		return resourceTypes;
	}

	/**
	 * Flattens the resources of the given type in the FHIR bundle into a table.
	 *
	 * @param bundle       The FHIR bundle as JSON.
	 * @param resourceType The resource type to be included in the table.
	 * @return The table.
	 * @throws DataFormatException If the data is not a valid FHIR bundle.
	 */
	public FhirTable getTable(final String bundle, final String resourceType) {
		return fhirFlattener.flatten(parseBundle(bundle), resourceType);
	}

	/**
	 * Flattens the FHIR bundle into a table with one row per patient, see {@link FhirFlattener#flattenWide}.
	 *
	 * @param bundle            The FHIR bundle as JSON.
	 * @param wideConfiguration The configuration of the resources joined to the patient.
	 * @return The table and statistics about skipped resources.
	 * @throws DataFormatException If the data is not a valid FHIR bundle.
	 */
	public FhirWideTable getWideTable(final String bundle, final FhirWideConfiguration wideConfiguration) {
		return fhirFlattener.flattenWide(parseBundleEntries(bundle), wideConfiguration);
	}

	/**
	 * Parses the FHIR bundle and returns the contained resources.
	 *
	 * @param bundle The FHIR bundle as JSON.
	 * @return The resources of the bundle entries.
	 * @throws DataFormatException If the data is not a valid FHIR bundle.
	 */
	private List<Resource> parseBundle(final String bundle) {
		return parseBundleEntries(bundle).stream().map(FhirBundleEntry::resource).toList();
	}

	/**
	 * Parses the FHIR bundle and returns the entries containing a resource.
	 *
	 * @param bundle The FHIR bundle as JSON.
	 * @return The resources of the bundle entries together with their full URLs.
	 * @throws DataFormatException If the data is not a valid FHIR bundle.
	 */
	private List<FhirBundleEntry> parseBundleEntries(final String bundle) {
		final Bundle parsedBundle = fhirContext.newJsonParser().parseResource(Bundle.class, bundle);
		final List<FhirBundleEntry> entries = new ArrayList<>();
		for (final Bundle.BundleEntryComponent entry : parsedBundle.getEntry()) {
			if (entry.hasResource()) {
				entries.add(new FhirBundleEntry(entry.hasFullUrl() ? entry.getFullUrl() : null, entry.getResource()));
			}
		}
		return entries;
	}

	/**
	 * Reads the given FHIR bundle and flattens the resources into a table according to the configured layout.
	 *
	 * @param fhirBundle        The FHIR bundle.
	 * @param fileConfiguration The FHIR configuration for importing the FHIR bundle.
	 *                          Must be {@link FhirBundleFileConfigurationEntity#isConfigured() configured}.
	 * @return The table.
	 * @throws InternalIOException If reading the FHIR bundle failed.
	 */
	private FhirTable getTable(final InputStream fhirBundle, final FhirBundleFileConfigurationEntity fileConfiguration)
			throws InternalIOException {
		final String content;
		try {
			content = new String(fhirBundle.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new InternalIOException(InternalIOException.FHIR_BUNDLE_READING, "Failed to read the FHIR bundle.", e);
		}

		return switch (fileConfiguration.getLayout()) {
			case SINGLE -> getTable(content, Objects.requireNonNull(fileConfiguration.getResourceType()));
			case WIDE -> getWideTable(content, Objects.requireNonNull(fileConfiguration.getWideConfiguration()))
					.table();
		};
	}

	/**
	 * Supplies the flattened table of a FHIR file.
	 */
	@FunctionalInterface
	public interface FhirTableSupplier {
		/**
		 * @return The flattened table.
		 * @throws InternalIOException If reading the file failed.
		 */
		FhirTable get() throws InternalIOException;
	}
}
