package de.kiaim.cinnamon.platform.helper;

import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.model.dto.AttributeMatchingResult;
import de.kiaim.cinnamon.model.enumeration.AttributeMatchOutcome;
import de.kiaim.cinnamon.model.enumeration.AttributeMatchingStrategy;
import de.kiaim.cinnamon.platform.exception.InternalIOException;
import de.kiaim.cinnamon.platform.exception.InternalMissingHandlingException;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Matches attribute configurations against the attributes of the data.
 * Does not modify the given configurations, matched attributes are copies with the index and name of the data.
 *
 * @author Daniel Preciado-Marquez
 */
public final class AttributeMatcher {

	private AttributeMatcher() {
	}

	/**
	 * Supplies an estimated configuration of all attributes in the data.
	 * Only called if there are attributes in the data without configuration.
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
	 * Result of the matching.
	 *
	 * @param matched    Configurations of attributes present in the data, ordered by their index.
	 * @param configOnly Configurations not matching any attribute in the data, in the given order.
	 * @param results    The matching outcome for every configuration and every attribute in the data.
	 */
	public record Result(List<ColumnConfiguration> matched, List<ColumnConfiguration> configOnly,
	                     List<AttributeMatchingResult> results) {
	}

	/**
	 * Matches the given attribute configurations against the attributes in the data.
	 * Each attribute in the data is matched at most once, the first matching configuration wins.
	 * Matching by name falls back to matching by index if the data has no header.
	 * If an estimation is given, attributes only present in the data are configured with the estimated configuration.
	 *
	 * @param attributes       The attribute configurations.
	 * @param strategy         The matching strategy.
	 * @param attributesInData The names of the attributes in the data, empty names if the data has no header.
	 * @param estimation       Supplier for estimated configurations, null if attributes only present in the data
	 *                         should not be configured.
	 * @return The result of the matching.
	 * @throws InternalIOException              If the estimation failed reading the file.
	 * @throws InternalMissingHandlingException If the estimation found no processor for the file.
	 */
	public static Result match(final List<ColumnConfiguration> attributes, AttributeMatchingStrategy strategy,
	                           final List<String> attributesInData, @Nullable final EstimationSupplier estimation)
			throws InternalIOException, InternalMissingHandlingException {
		// Matching by name is not possible if the file has no header
		if (strategy == AttributeMatchingStrategy.NAME && attributesInData.stream().allMatch(String::isEmpty)) {
			strategy = AttributeMatchingStrategy.INDEX;
		}

		final List<AttributeMatchingResult> results = new ArrayList<>();
		final List<ColumnConfiguration> matched = new ArrayList<>();
		final List<ColumnConfiguration> configOnly = new ArrayList<>();
		final boolean[] isMatched = new boolean[attributesInData.size()];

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
				matched.add(copy);
				results.add(createResult(strategy, copy, AttributeMatchOutcome.MATCHED));
			} else {
				configOnly.add(copy(attribute));
				results.add(createResult(strategy, attribute, AttributeMatchOutcome.CONFIG_ONLY));
			}
		}

		// Configure attributes only present in the data with the estimation
		if (estimation != null && hasUnmatched(isMatched)) {
			for (final ColumnConfiguration estimated : estimation.estimate().getConfigurations()) {
				final Integer index = estimated.getIndex();
				if (index != null && index >= 0 && index < isMatched.length && !isMatched[index]) {
					isMatched[index] = true;
					matched.add(estimated);
					results.add(createResult(strategy, estimated, AttributeMatchOutcome.MATCHED));
				}
			}
		}

		for (int i = 0; i < isMatched.length; i++) {
			if (!isMatched[i]) {
				results.add(strategy == AttributeMatchingStrategy.NAME
				            ? new AttributeMatchingResult(null, attributesInData.get(i), AttributeMatchOutcome.DATA_ONLY)
				            : new AttributeMatchingResult(i, null, AttributeMatchOutcome.DATA_ONLY));
			}
		}

		matched.sort(Comparator.comparing(ColumnConfiguration::getIndex));
		return new Result(matched, configOnly, results);
	}

	/**
	 * Creates a shallow copy of the given configuration with its own list of additional configurations.
	 *
	 * @param attribute The configuration to copy.
	 * @return The copy.
	 */
	public static ColumnConfiguration copy(final ColumnConfiguration attribute) {
		return new ColumnConfiguration(attribute.getIndex(), attribute.getName(), attribute.getType(),
		                               attribute.getScale(), new ArrayList<>(attribute.getConfigurations()));
	}

	private static boolean hasUnmatched(final boolean[] isMatched) {
		for (final boolean m : isMatched) {
			if (!m) {
				return true;
			}
		}
		return false;
	}

	private static AttributeMatchingResult createResult(final AttributeMatchingStrategy strategy,
	                                                    final ColumnConfiguration attribute,
	                                                    final AttributeMatchOutcome outcome) {
		return strategy == AttributeMatchingStrategy.NAME
		       ? new AttributeMatchingResult(null, attribute.getName(), outcome)
		       : new AttributeMatchingResult(attribute.getIndex(), null, outcome);
	}
}
