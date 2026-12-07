package de.kiaim.cinnamon.platform.exception;

/**
 * Exception thrown when a file configuration is valid on its own, but cannot be applied,
 * e.g. because it references unsupported features.
 *
 * @author Daniel Preciado-Marquez
 */
public class BadFileConfigurationException extends BadRequestException {

	/**
	 * Exception code for FHIR resource types that cannot be joined to the patient in the wide layout.
	 */
	public static final String UNSUPPORTED_FHIR_RESOURCE_TYPE = "1";

	/**
	 * Exception code for sort paths of joined FHIR resources that do not point to a date or date-time element.
	 */
	public static final String INVALID_FHIR_SORT_PATH = "2";

	public BadFileConfigurationException(final String exceptionCode, final String message) {
		super(exceptionCode, message);
	}

	@Override
	protected String getExceptionClassCode() {
		return FILE_CONFIGURATION;
	}
}
