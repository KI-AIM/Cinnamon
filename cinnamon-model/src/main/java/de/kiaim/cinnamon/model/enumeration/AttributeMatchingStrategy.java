package de.kiaim.cinnamon.model.enumeration;

import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;

/**
 * Enumeration for attribute matching strategies.
 *
 * @author Daniel Preciado-Marquez
 */
public enum AttributeMatchingStrategy {
	/**
	 * Match attributes by their name.
	 * Uses the header of the dataset and the {@link ColumnConfiguration#getName()}.
	 * If the dataset does not have a header, an error will be thrown.
	 * Ignores and overwrites the value of {@link ColumnConfiguration#getIndex()} during import.
	 */
	NAME,
	/**
	 * Match attributes by their index.
	 * Uses the order of the attributes in the dataset and the {@link ColumnConfiguration#getIndex()}.
	 * Ignores and overwrites the value of {@link ColumnConfiguration#getName()} during import.
	 */
	INDEX,
	/**
	 * Match attributes by their FHIR path, only applicable to FHIR files.
	 * Uses the path of the column without the position of the resource, e.g., {@code Observation.code.coding[0].code}
	 * for the column {@code Observation[2].code.coding[0].code}, and the {@link ColumnConfiguration#getFhirPath()}.
	 * A configuration matches all columns with the same path, so each configuration defines a group of attributes.
	 * Ignores and overwrites the values of {@link ColumnConfiguration#getIndex()} and
	 * {@link ColumnConfiguration#getName()} during import.
	 */
	FHIR_PATH,
}
