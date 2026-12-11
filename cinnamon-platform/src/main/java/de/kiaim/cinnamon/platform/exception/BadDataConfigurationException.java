package de.kiaim.cinnamon.platform.exception;

import de.kiaim.cinnamon.model.dto.ErrorDetails;
import de.kiaim.cinnamon.model.enumeration.DataType;

/**
 * Exceptions regarding invalid data configurations.
 */
public class BadDataConfigurationException extends BadRequestException {

	/**
	 * Exception code invalid number of attributes.
	 */
	public static final String INVALID_NUMBER_OF_ATTRIBUTES = "1";

	/**
	 * Exception code for data type {@link DataType#UNDEFINED} in requests.
	 */
	public static final String UNDEFINED_DATA_TYPE = "2";

	/**
	 * Exception code for a mismatch of the attribute names.
	 */
	public static final String FHIR_ATTRIBUTE_MISMATCH = "3";

	/**
	 * Exception code for attribute mismatches between the data and the configuration.
	 */
	public static final String ATTRIBUTE_MISMATCH = "4";

	/**
	 * Exception code for a data configuration that violates the validation constraints.
	 */
	public static final String INVALID_CONFIGURATION = "5";

	public BadDataConfigurationException(final String exceptionCode, final String message) {
		super(exceptionCode, message);
	}

	public BadDataConfigurationException(final String exceptionCode, final String message, final ErrorDetails details) {
		super(exceptionCode, message, details);
	}

	@Override
	protected String getExceptionClassCode() {
		return DATA_CONFIGURATION;
	}
}
