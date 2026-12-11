package de.kiaim.cinnamon.model.enumeration;

/**
 * Defines whether an attribute configuration of the import configuration must match an attribute in the data
 * and whether the matched attribute is imported.
 * If not set, {@link HandleConfigOnlyStrategy} decides whether the configuration must match.
 *
 * @author Daniel Preciado-Marquez
 */
public enum AttributePresence {
	/**
	 * The configuration must match an attribute in the data, independent of {@link HandleConfigOnlyStrategy}.
	 */
	REQUIRED,
	/**
	 * The configuration may stay unmatched, independent of {@link HandleConfigOnlyStrategy}.
	 * The attribute is imported if it is present.
	 */
	OPTIONAL,
	/**
	 * The matched attribute is not imported.
	 * The configuration may stay unmatched and does not require a type or scale.
	 */
	IGNORED,
}
