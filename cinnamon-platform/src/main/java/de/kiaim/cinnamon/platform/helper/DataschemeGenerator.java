package de.kiaim.cinnamon.platform.helper;

import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.platform.exception.BadDataConfigurationException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

@Service
public class DataschemeGenerator {

	public static final String HOLD_OUT_FLAG_NAME = "is_hold_out";
	public static final String ROW_INDEX_NAME = "row_index";

	/**
	 * Maximum length of identifiers in bytes. PostgreSQL silently truncates longer identifiers (NAMEDATALEN - 1).
	 */
	public static final int MAX_IDENTIFIER_BYTES = 63;

	/**
	 * Number of hex characters of the hash appended to shortened identifiers.
	 */
	private static final int HASH_LENGTH = 16;

	/**
	 * Creates a statement to create a table with the given name in the database based on the given DataConfiguration.
	 *
	 * @param dataConfiguration DataConfiguration for creating the schema.
	 * @param tableName         Name of the table.
	 * @return Query in the form of a String.
	 * @throws BadDataConfigurationException If an attributes has an undefined data type.
	 */
	public String createSchema(final DataConfiguration dataConfiguration, final String tableName)
			throws BadDataConfigurationException {
		final String query = "CREATE TABLE " + tableName +
		                     "(" +
		                     "%s" +
		                     ");";

		final List<String> columns = new ArrayList<>();

		// Add columns from the data set
		for (int i = 0; i < dataConfiguration.getConfigurations().size(); ++i) {
			final ColumnConfiguration columnConfiguration = dataConfiguration.getConfigurations().get(i);
			switch (columnConfiguration.getType()) {
				case BOOLEAN -> {
					columns.add(createColumnString(columnConfiguration.getName(), "boolean"));
				}
				case DATE -> {
					columns.add(createColumnString(columnConfiguration.getName(), "date"));
				}
				case DATE_TIME -> {
					columns.add(createColumnString(columnConfiguration.getName(), "timestamp"));
				}
				case DECIMAL -> {
					columns.add(createColumnString(columnConfiguration.getName(), "numeric"));
				}
				case INTEGER -> {
					columns.add(createColumnString(columnConfiguration.getName(), "integer"));
				}
				case TEXT -> {
					columns.add(createColumnString(columnConfiguration.getName(), "character varying"));
				}
				case STRING -> {
					columns.add(createColumnString(columnConfiguration.getName(), "character varying"));
				}
				case UNDEFINED -> {
					throw new BadDataConfigurationException(BadDataConfigurationException.UNDEFINED_DATA_TYPE,
					                                        "Can't create table schema with an undefined column type!");
				}
			}
		}

		// Add column for hold out flag
		columns.add(createColumnString(HOLD_OUT_FLAG_NAME, "boolean"));

		// Add column for row number
		columns.add(createColumnString(ROW_INDEX_NAME, "integer"));

		return query.formatted(String.join(",", columns));
	}

	private String createColumnString(final String columnName, final String dataType) {
		return quoteColumnName(columnName) + " " + dataType;
	}

	/**
	 * Converts the column name into a quoted SQL identifier.
	 * Must be used for every reference to a column of a data set table.
	 *
	 * @param columnName The column name.
	 * @return The quoted identifier, see {@link #toIdentifier}.
	 */
	public static String quoteColumnName(final String columnName) {
		return "\"" + toIdentifier(columnName).replace("\"", "\"\"") + "\"";
	}

	/**
	 * Converts the column name into the identifier of the database column.
	 * Names within {@link #MAX_IDENTIFIER_BYTES} are kept.
	 * PostgreSQL truncates longer names, so names with a common prefix would collide,
	 * e.g. the flattened FHIR paths {@code ...coding[0].code} and {@code ...coding[0].system}.
	 * Therefore, longer names are shortened and suffixed with a hash of the full name.
	 *
	 * @param columnName The column name.
	 * @return The identifier of at most {@link #MAX_IDENTIFIER_BYTES} bytes.
	 */
	public static String toIdentifier(final String columnName) {
		final byte[] bytes = columnName.getBytes(StandardCharsets.UTF_8);
		if (bytes.length <= MAX_IDENTIFIER_BYTES) {
			return columnName;
		}

		final String hash = HexFormat.of().formatHex(sha256(bytes)).substring(0, HASH_LENGTH);
		final int maxPrefixBytes = MAX_IDENTIFIER_BYTES - HASH_LENGTH - 1;

		// Truncate at code point boundaries, so multibyte characters are not split
		final StringBuilder prefix = new StringBuilder();
		int prefixBytes = 0;
		for (int i = 0; i < columnName.length(); ) {
			final int codePoint = columnName.codePointAt(i);
			final int length = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8).length;
			if (prefixBytes + length > maxPrefixBytes) {
				break;
			}
			prefix.appendCodePoint(codePoint);
			prefixBytes += length;
			i += Character.charCount(codePoint);
		}

		return prefix + "_" + hash;
	}

	private static byte[] sha256(final byte[] bytes) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(bytes);
		} catch (final NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 is not available", e);
		}
	}

}
