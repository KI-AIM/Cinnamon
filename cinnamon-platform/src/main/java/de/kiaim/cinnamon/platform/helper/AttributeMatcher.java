package de.kiaim.cinnamon.platform.helper;

import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.model.data.Data;
import de.kiaim.cinnamon.model.data.DataRow;
import de.kiaim.cinnamon.model.data.DataSet;
import de.kiaim.cinnamon.model.enumeration.AttributeMatchingStrategy;
import de.kiaim.cinnamon.model.enumeration.AttributePresence;
import de.kiaim.cinnamon.model.enumeration.DataScale;
import de.kiaim.cinnamon.model.enumeration.DataType;
import de.kiaim.cinnamon.model.enumeration.HandleConfigOnlyStrategy;
import de.kiaim.cinnamon.platform.exception.InternalIOException;
import de.kiaim.cinnamon.platform.exception.InternalMissingHandlingException;
import de.kiaim.cinnamon.platform.model.DataRowTransformationError;
import de.kiaim.cinnamon.platform.model.DataTransformationError;
import de.kiaim.cinnamon.platform.model.TransformationResult;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Matches attribute configurations against the attributes of the data
 * and derives the configurations needed for reading and describing the imported dataset.
 * Does not modify the given configurations, matched attributes are copies with the index and name of the data.
 *
 * @author Daniel Preciado-Marquez
 */
public final class AttributeMatcher {

	private AttributeMatcher() {
	}

	/**
	 * Supplies an estimated configuration of all attributes in the data.
	 * Only called if there are attributes in the data that are neither configured nor ignored.
	 */
	@FunctionalInterface
	public interface EstimationSupplier {
		/**
		 * @return The estimated data configuration.
		 * @throws InternalIOException              If reading the file failed.
		 * @throws InternalMissingHandlingException If no processor for the file type of the file could be found.
		 */
		DataConfiguration estimate() throws InternalIOException, InternalMissingHandlingException;
	}

	/**
	 * Defines how attributes are handled that are only present in the data.
	 */
	public enum DataOnlyHandling {
		/**
		 * The attributes stay unresolved.
		 */
		KEEP,
		/**
		 * The attributes are configured with the estimated configuration.
		 */
		ESTIMATE,
		/**
		 * The attributes are ignored.
		 */
		IGNORE,
	}

	/**
	 * Result of the matching.
	 *
	 * @param matched    Configurations of attributes present in the data, ordered by their index.
	 *                   Contains configurations of ignored attributes if they define a type.
	 * @param ignored    Indices of the ignored attributes in the data, ordered ascending.
	 * @param configOnly Configurations not matching any attribute in the data, in the given order.
	 */
	public record Result(List<ColumnConfiguration> matched, List<Integer> ignored,
	                     List<ColumnConfiguration> configOnly) {
	}

	/**
	 * Matches the given attribute configurations against the attributes in the data.
	 * Each attribute in the data is matched at most once, the first matching configuration wins.
	 * Matching by name falls back to matching by index if the data has no header.
	 * Attributes matched by a configuration with {@link AttributePresence#IGNORED} are ignored.
	 * The configuration is kept as matched if it defines a type, so it is available if the attribute is included again.
	 * Otherwise, the attribute is treated like an attribute without configuration that is ignored.
	 *
	 * @param attributes       The attribute configurations.
	 * @param strategy         The matching strategy.
	 * @param attributesInData The names of the attributes in the data, empty names if the data has no header.
	 * @param dataOnly         Handling of attributes that are neither configured nor ignored.
	 * @param estimation       Supplier for estimated configurations, required for {@link DataOnlyHandling#ESTIMATE}.
	 * @return The result of the matching.
	 * @throws InternalIOException              If the estimation failed reading the file.
	 * @throws InternalMissingHandlingException If the estimation found no processor for the file.
	 */
	public static Result match(final List<ColumnConfiguration> attributes, AttributeMatchingStrategy strategy,
	                           final List<String> attributesInData,
	                           final DataOnlyHandling dataOnly, @Nullable final EstimationSupplier estimation)
			throws InternalIOException, InternalMissingHandlingException {
		// Matching by name is not possible if the file has no header
		if (strategy == AttributeMatchingStrategy.NAME && attributesInData.stream().allMatch(String::isEmpty)) {
			strategy = AttributeMatchingStrategy.INDEX;
		}

		final List<ColumnConfiguration> matched = new ArrayList<>();
		final List<ColumnConfiguration> configOnly = new ArrayList<>();
		final boolean[] isMatched = new boolean[attributesInData.size()];
		final boolean[] isIgnored = new boolean[attributesInData.size()];

		for (final ColumnConfiguration attribute : attributes) {
			final int dataIndex = switch (strategy) {
				case NAME -> attribute.getName() == null ? -1 : attributesInData.indexOf(attribute.getName());
				case INDEX -> attribute.getIndex() != null && attribute.getIndex() >= 0 &&
				              attribute.getIndex() < attributesInData.size() ? attribute.getIndex() : -1;
			};

			if (dataIndex >= 0 && !isMatched[dataIndex]) {
				isMatched[dataIndex] = true;
				final ColumnConfiguration copy = copy(attribute);
				copy.setIndex(dataIndex);
				if (strategy == AttributeMatchingStrategy.NAME || !attributesInData.get(dataIndex).isEmpty()) {
					copy.setName(attributesInData.get(dataIndex));
				}

				if (attribute.getPresence() == AttributePresence.IGNORED) {
					isIgnored[dataIndex] = true;
					if (!isConfigured(attribute)) {
						continue;
					}
				}
				matched.add(copy);
			} else {
				configOnly.add(copy(attribute));
			}
		}

		// Handle attributes only present in the data
		if (dataOnly == DataOnlyHandling.ESTIMATE && estimation != null && hasUnresolved(isMatched, isIgnored)) {
			for (final ColumnConfiguration estimated : estimation.estimate().getConfigurations()) {
				final Integer index = estimated.getIndex();
				if (index != null && index >= 0 && index < isMatched.length && !isMatched[index] &&
				    !isIgnored[index]) {
					isMatched[index] = true;
					matched.add(estimated);
				}
			}
		} else if (dataOnly == DataOnlyHandling.IGNORE) {
			for (int i = 0; i < isMatched.length; i++) {
				isIgnored[i] |= !isMatched[i];
			}
		}

		final List<Integer> ignored = new ArrayList<>();
		for (int i = 0; i < isIgnored.length; i++) {
			if (isIgnored[i]) {
				ignored.add(i);
			}
		}

		matched.sort(Comparator.comparing(ColumnConfiguration::getIndex));
		return new Result(matched, ignored, configOnly);
	}

	/**
	 * Returns the indices of the attributes in the data that are neither configured nor ignored.
	 *
	 * @param matched         Configurations of the attributes in the data.
	 * @param ignored         Indices of the ignored attributes.
	 * @param numberOfColumns Number of attributes in the data.
	 * @return The indices ordered ascending.
	 */
	public static List<Integer> getUnresolved(final Collection<ColumnConfiguration> matched,
	                                          final Collection<Integer> ignored, final int numberOfColumns) {
		final Set<Integer> resolved = new HashSet<>(ignored);
		for (final ColumnConfiguration attribute : matched) {
			resolved.add(attribute.getIndex());
		}

		final List<Integer> unresolved = new ArrayList<>();
		for (int i = 0; i < numberOfColumns; i++) {
			if (!resolved.contains(i)) {
				unresolved.add(i);
			}
		}
		return unresolved;
	}

	/**
	 * Creates the configuration describing the imported dataset.
	 * Contains copies of the matched configurations that are not ignored, re-indexed to their position in the dataset.
	 *
	 * @param matched Configurations of the attributes in the data, ordered by their index.
	 * @param ignored Indices of the ignored attributes.
	 * @return The data configuration of the dataset.
	 */
	public static DataConfiguration toDataSetConfiguration(final List<ColumnConfiguration> matched,
	                                                       final Collection<Integer> ignored) {
		final List<ColumnConfiguration> attributes = new ArrayList<>();
		for (final ColumnConfiguration attribute : matched) {
			if (!ignored.contains(attribute.getIndex())) {
				final ColumnConfiguration copy = copy(attribute);
				copy.setIndex(attributes.size());
				copy.setPresence(null);
				attributes.add(copy);
			}
		}

		final DataConfiguration dataConfiguration = new DataConfiguration();
		dataConfiguration.setConfigurations(attributes);
		return dataConfiguration;
	}

	/**
	 * Creates the configuration for reading all attributes of the data.
	 * Attributes without configuration, e.g. ignored ones, are read as strings, so they cannot cause errors.
	 *
	 * @param matched          Configurations of the attributes in the data.
	 * @param ignored          Indices of the ignored attributes.
	 * @param attributesInData The names of the attributes in the data.
	 * @return The configuration containing every attribute of the data at its index.
	 */
	public static DataConfiguration toReadConfiguration(final List<ColumnConfiguration> matched,
	                                                    final Collection<Integer> ignored,
	                                                    final List<String> attributesInData) {
		final ColumnConfiguration[] attributes = new ColumnConfiguration[attributesInData.size()];
		for (final ColumnConfiguration attribute : matched) {
			final Integer index = attribute.getIndex();
			if (index != null && index >= 0 && index < attributes.length && !ignored.contains(index)) {
				attributes[index] = copy(attribute);
			}
		}
		for (int i = 0; i < attributes.length; i++) {
			if (attributes[i] == null) {
				attributes[i] = new ColumnConfiguration(i, attributesInData.get(i), DataType.STRING, DataScale.NOMINAL,
				                                        new ArrayList<>());
			}
		}

		final DataConfiguration dataConfiguration = new DataConfiguration();
		dataConfiguration.setConfigurations(new ArrayList<>(List.of(attributes)));
		return dataConfiguration;
	}

	/**
	 * Returns the indices of the attributes in the data that are part of the imported dataset.
	 * The position in the list is the index of the column in the dataset.
	 *
	 * @param matched Configurations of the attributes in the data, ordered by their index.
	 * @param ignored Indices of the ignored attributes.
	 * @return The indices of the attributes in the data.
	 */
	public static List<Integer> getSourceIndices(final List<ColumnConfiguration> matched,
	                                             final Collection<Integer> ignored) {
		final List<Integer> sourceIndices = new ArrayList<>();
		for (final ColumnConfiguration attribute : matched) {
			if (!ignored.contains(attribute.getIndex())) {
				sourceIndices.add(attribute.getIndex());
			}
		}
		return sourceIndices;
	}

	/**
	 * Projects a transformation result read with {@link #toReadConfiguration} onto the attributes of the dataset.
	 * Removes the values and transformation errors of ignored attributes and re-indexes the remaining errors.
	 *
	 * @param result               The transformation result containing all attributes of the data.
	 * @param sourceIndices        Indices of the attributes in the data that are part of the dataset,
	 *                             see {@link #getSourceIndices}.
	 * @param dataSetConfiguration The configuration of the dataset, see {@link #toDataSetConfiguration}.
	 * @return The transformation result of the dataset.
	 */
	public static TransformationResult project(final TransformationResult result, final List<Integer> sourceIndices,
	                                           final DataConfiguration dataSetConfiguration) {
		final Map<Integer, Integer> targetIndices = new HashMap<>();
		for (int i = 0; i < sourceIndices.size(); i++) {
			targetIndices.put(sourceIndices.get(i), i);
		}

		final List<DataRow> rows = new ArrayList<>(result.getDataSet().getDataRows().size());
		for (final DataRow row : result.getDataSet().getDataRows()) {
			final List<Data> values = new ArrayList<>(sourceIndices.size());
			for (final int sourceIndex : sourceIndices) {
				values.add(row.getData().get(sourceIndex));
			}
			rows.add(new DataRow(values));
		}

		final List<DataRowTransformationError> errors = new ArrayList<>();
		for (final DataRowTransformationError rowError : result.getTransformationErrors()) {
			final DataRowTransformationError projected = new DataRowTransformationError(rowError.getIndex());
			for (final DataTransformationError error : rowError.getDataTransformationErrors()) {
				final Integer target = targetIndices.get(error.getIndex());
				if (target != null) {
					projected.addError(new DataTransformationError(target, error.getErrorType(), error.getRawValue()));
				}
			}
			if (!projected.getDataTransformationErrors().isEmpty()) {
				errors.add(projected);
			}
		}

		return new TransformationResult(new DataSet(rows, dataSetConfiguration), errors);
	}

	/**
	 * Creates a shallow copy of the given configuration with its own list of additional configurations.
	 *
	 * @param attribute The configuration to copy.
	 * @return The copy.
	 */
	public static ColumnConfiguration copy(final ColumnConfiguration attribute) {
		final ColumnConfiguration copy = new ColumnConfiguration(attribute.getIndex(), attribute.getName(),
		                                                         attribute.getType(), attribute.getScale(),
		                                                         new ArrayList<>(attribute.getConfigurations()));
		copy.setPresence(attribute.getPresence());
		return copy;
	}

	/**
	 * Checks if the given configuration defines a type, in contrast to a configuration that only ignores an attribute.
	 *
	 * @param attribute The configuration.
	 * @return If the configuration defines a type.
	 */
	public static boolean isConfigured(final ColumnConfiguration attribute) {
		return attribute.getType() != null && attribute.getType() != DataType.UNDEFINED;
	}

	/**
	 * Checks if the given configuration must match an attribute in the data.
	 *
	 * @param attribute        The configuration.
	 * @param handleConfigOnly The strategy used if the configuration does not define its presence.
	 * @return If the configuration is required.
	 */
	public static boolean isRequired(final ColumnConfiguration attribute,
	                                 final HandleConfigOnlyStrategy handleConfigOnly) {
		return attribute.getPresence() == null
		       ? handleConfigOnly == HandleConfigOnlyStrategy.ERROR
		       : attribute.getPresence() == AttributePresence.REQUIRED;
	}

	private static boolean hasUnresolved(final boolean[] isMatched, final boolean[] isIgnored) {
		for (int i = 0; i < isMatched.length; i++) {
			if (!isMatched[i] && !isIgnored[i]) {
				return true;
			}
		}
		return false;
	}
}
