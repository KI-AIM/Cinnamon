package de.kiaim.cinnamon.platform.helper.fhir;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A column name created by the {@link FhirFlattener}, split into the resource prefix and the element path.
 * In the single layout, the prefix is the resource type, e.g. {@code Observation.code.coding[0].code}.
 * In the wide layout, joined resources carry the position of the resource for the patient,
 * e.g. {@code Observation[2].code.coding[0].code}, while the patient has no index, e.g. {@code Patient.gender}.
 *
 * @param resourceType The resource type, e.g. {@code Observation}.
 * @param index        The position of the joined resource, -1 if the prefix has no index.
 * @param elementPath  The path of the element inside the resource, e.g. {@code code.coding[0].code}.
 * @author Daniel Preciado-Marquez
 */
public record FhirColumnPath(String resourceType, int index, String elementPath) {

	/**
	 * Pattern of a column name: the resource type, an optional index and the element path.
	 */
	private static final Pattern COLUMN_PATTERN = Pattern.compile("^([A-Z][A-Za-z]*)(?:\\[(\\d+)])?\\.(.+)$");

	/**
	 * Parses the given column name.
	 *
	 * @param columnName The column name.
	 * @return The parsed column path.
	 * @throws IllegalArgumentException If the column name is not a valid path.
	 */
	public static FhirColumnPath parse(final String columnName) {
		final Matcher matcher = COLUMN_PATTERN.matcher(columnName);
		if (!matcher.matches()) {
			throw new IllegalArgumentException("Column '" + columnName + "' is not a valid FHIR path.");
		}

		final int index = matcher.group(2) != null ? Integer.parseInt(matcher.group(2)) : -1;
		return new FhirColumnPath(matcher.group(1), index, matcher.group(3));
	}

	/**
	 * Creates the prefix of the columns of a resource.
	 *
	 * @param resourceType The resource type.
	 * @param index        The position of the joined resource, -1 for no index.
	 * @return The prefix, e.g. {@code Observation[2]} or {@code Patient}.
	 */
	public static String prefix(final String resourceType, final int index) {
		return index < 0 ? resourceType : resourceType + "[" + index + "]";
	}

	/**
	 * @return If the prefix has an index, i.e. the column belongs to a joined resource of the wide layout.
	 */
	public boolean hasIndex() {
		return index >= 0;
	}

	/**
	 * @return The prefix of the column, e.g. {@code Observation[2]}.
	 */
	public String prefix() {
		return prefix(resourceType, index);
	}

	/**
	 * Returns the path without the index, as it is used for the resource on its own,
	 * e.g. {@code Observation.code.coding[0].code}.
	 *
	 * @return The path relative to a single resource.
	 */
	public String resourcePath() {
		return resourceType + "." + elementPath;
	}
}
