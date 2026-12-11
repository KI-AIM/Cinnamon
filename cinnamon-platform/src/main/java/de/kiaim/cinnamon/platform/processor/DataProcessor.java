package de.kiaim.cinnamon.platform.processor;

import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.model.data.DataSet;
import de.kiaim.cinnamon.model.enumeration.AttributeMatchingStrategy;
import de.kiaim.cinnamon.platform.exception.BadDataConfigurationException;
import de.kiaim.cinnamon.platform.exception.BadDatasetException;
import de.kiaim.cinnamon.platform.exception.BadFileConfigurationException;
import de.kiaim.cinnamon.platform.exception.InternalIOException;
import de.kiaim.cinnamon.platform.model.dto.DataConfigurationEstimation;
import de.kiaim.cinnamon.platform.model.dto.FileConfigurationEstimation;
import de.kiaim.cinnamon.platform.model.entity.FileConfigurationEntity;
import de.kiaim.cinnamon.platform.model.entity.FileCompatibilityEntity;
import de.kiaim.cinnamon.platform.model.entity.FileEntity;
import de.kiaim.cinnamon.platform.model.entity.LobWrapperEntity;
import de.kiaim.cinnamon.platform.model.enumeration.DatatypeEstimationAlgorithm;
import de.kiaim.cinnamon.platform.model.TransformationResult;
import de.kiaim.cinnamon.model.configuration.data.file.FileType;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

public interface DataProcessor {


	/**
	 * Returns the FileType this processor can handle.
	 * @return The FileType.
	 */
	FileType getSupportedDataType();

	/**
	 * Checks if the given file is compatible with this processor.
	 * Extracts metadata from the file that only depends on the file content and not the file configuration.
	 *
	 * @param data              The file content.
	 * @param fileCompatibility The file compatibility to populate.
	 */
	void checkFileCompatibility(LobWrapperEntity data, FileCompatibilityEntity fileCompatibility);

	/**
	 * Estimates the file configuration based on the file's content.
	 *
	 * @param data              The file content
	 * @param fileCompatibility The file compatibility information.
	 * @return The estimated file configuration.
	 * @throws InternalIOException If reading the data failed.
	 */
	FileConfigurationEstimation estimateFileConfiguration(LobWrapperEntity data,
	                                                      FileCompatibilityEntity fileCompatibility)
			throws InternalIOException;

	/**
	 * Validates that the given file configuration can be applied, independent of a file.
	 * Called before the file configuration is stored.
	 * Constraints that only depend on the configuration itself are validated by Bean Validation beforehand.
	 *
	 * @param fileConfiguration The file configuration to be validated.
	 * @throws BadFileConfigurationException If the configuration cannot be applied.
	 */
	default void validateFileConfiguration(FileConfigurationEntity fileConfiguration)
			throws BadFileConfigurationException {
	}

	/**
	 * Validates that the given file and data configuration are compatible.
	 * Null checks and attribute count validation are done beforehand,
	 * so {@code file.getFile()} and {@code file.getFileConfiguration()} are guaranteed to be not null.
	 *
	 * @param file              The file containing the dataset.
	 * @param dataConfiguration The data configuration to be validated.
	 * @throws BadDataConfigurationException In case of incompatibilities between file and configuration.
	 * @throws InternalIOException           If reading the file failed.
	 */
	default void validateFileAndConfig(FileEntity file, DataConfiguration dataConfiguration)
			throws BadDataConfigurationException, InternalIOException {
	}

	/**
	 * Analyzes the file after the file or the file configuration has been stored.
	 * Implementations can derive metadata that is expensive to compute and store it in the file configuration,
	 * so it can be reused by the other methods instead of reading the whole file again.
	 * Called before {@link #getAttributeNames(InputStream, FileConfigurationEntity)}.
	 *
	 * @param data              The raw data InputStream.
	 * @param fileConfiguration Configuration describing the format of the data. Can be modified.
	 * @throws InternalIOException If reading the data failed.
	 */
	default void analyzeFile(InputStream data, FileConfigurationEntity fileConfiguration)
			throws InternalIOException {
	}

	/**
	 * Returns a list of attribute names in the given data.
	 * If the file has a natural order of the attributes, the names should be returned in that order.
	 * This method might be called directly after the estimation.
	 * Implementations must be able to handle the value returned by
	 * {@link #estimateFileConfiguration(LobWrapperEntity, FileCompatibilityEntity)}.
	 *
	 * @param data              The raw data InputStream
	 * @param fileConfiguration Configuration describing the format of the data.
	 * @return The names of the attributes in the data.
	 * @throws InternalIOException If reading the data failed.
	 */
	List<String> getAttributeNames(InputStream data, FileConfigurationEntity fileConfiguration) throws InternalIOException;

	/**
	 * Receives data from the frontend, converts it to
	 * the corresponding filetype and performs the
	 * correct transformation method to create a DataSet
	 * and a TransformationResult with the transformation errors
	 *
	 * @param data              the raw data InputStream
	 * @param fileConfiguration Configuration describing the format of the data.
	 * @return TransformationResult
	 * @throws BadDatasetException If the row has too few or too many values.
	 * @throws InternalIOException If reading the data failed.
	 */
	TransformationResult read(InputStream data, FileConfigurationEntity fileConfiguration,
	                          DataConfiguration configuration) throws BadDatasetException, InternalIOException ;

    /**
     * Receives data from frontend, converts it to
     * the corresponding filetype and tries to estimate
     * the datatypes and datatype dependent configurations of each column.
     * @param data the raw data InputStream
     * @param fileConfiguration Configuration describing the format of the data.
     * @return DataConfigurationEstimation, only DataConfiguration populated
     * @throws InternalIOException If reading the data failed.
     */
    DataConfigurationEstimation estimateDataConfiguration(InputStream data, FileConfigurationEntity fileConfiguration,
                                                          DatatypeEstimationAlgorithm algorithm) throws InternalIOException;

	/**
	 * Estimates the configuration of each column for matching the attributes with the given strategy.
	 * Only differs from {@link #estimateDataConfiguration(InputStream, FileConfigurationEntity,
	 * DatatypeEstimationAlgorithm)} for strategies grouping multiple columns into one configuration,
	 * where the columns of a group are estimated together, so they have the same settings.
	 *
	 * @param data              The raw data.
	 * @param fileConfiguration Configuration describing the format of the data.
	 * @param algorithm         The algorithm for estimating the data types.
	 * @param strategy          The strategy for matching the configurations against the attributes.
	 * @return The estimation.
	 * @throws InternalIOException If reading the data failed.
	 */
	default DataConfigurationEstimation estimateDataConfiguration(final InputStream data,
	                                                              final FileConfigurationEntity fileConfiguration,
	                                                              final DatatypeEstimationAlgorithm algorithm,
	                                                              final AttributeMatchingStrategy strategy)
			throws InternalIOException {
		return estimateDataConfiguration(data, fileConfiguration, algorithm);
	}

	/**
	 * Writes the data to the output stream.
	 *
	 * @param outputStream The output stream to write to.
	 * @param dataset      The dataset to write.
	 * @throws InternalIOException If reading the data failed.
	 */
	void write(OutputStream outputStream, DataSet dataset) throws InternalIOException;

}
