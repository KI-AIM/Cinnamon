package de.kiaim.cinnamon.model.enumeration;

/**
 * Enumeration for strategies to handle attributes that are only present in the imported dataset and not in the
 * configuration during the import process.
 *
 * @author Daniel Preciado-Marquez
 */
public enum HandleDataOnlyStrategy {
	/**
	 * Throw an error if there are attributes in the imported dataset that are not present in the configuration.
	 * The error is thrown when storing the dataset, so mismatches can be resolved by the user beforehand.
	 */
	ERROR,
	/**
	 * Estimate the configuration for attributes that are only present in the imported dataset.
	 */
	ESTIMATE_CONFIG,
	/**
	 * Ignore attributes that are only present in the imported dataset, so they are not imported.
	 */
	REMOVE_ATTRIBUTE,
}
