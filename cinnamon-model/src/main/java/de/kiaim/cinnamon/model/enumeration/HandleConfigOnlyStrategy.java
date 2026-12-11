package de.kiaim.cinnamon.model.enumeration;

/**
 * Enumeration for strategies to handle configuration-only attributes during the import process.
 * Can be overridden per attribute by {@link AttributePresence}.
 *
 * @author Daniel Preciado-Marquez
 */
public enum HandleConfigOnlyStrategy {
	/**
	 * Throw an error if there are attributes in the configuration that are not present in the imported dataset.
	 * The error is thrown when storing the dataset, so mismatches can be resolved by the user beforehand.
	 */
	ERROR,
	/**
	 * Ignore attributes in the configuration that are not present in the imported dataset.
	 */
	IGNORE,
}
