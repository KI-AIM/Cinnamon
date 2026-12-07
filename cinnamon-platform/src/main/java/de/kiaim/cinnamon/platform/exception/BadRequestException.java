package de.kiaim.cinnamon.platform.exception;

import de.kiaim.cinnamon.model.dto.ErrorDetails;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * Exceptions that occur in the API because of invalid requests, for example, invalid column names.
 */
public abstract class BadRequestException extends ApiException {

	/**
	 * Error class code for {@link BadColumnNameException}.
	 */
	public static final String COLUMN_NAME = "1";

	/**
	 * Error class code for {@link BadConfigurationNameException}.
	 */
	public static final String CONFIGURATION_NAME = "2";

	/**
	 * Error class code for {@link BadDataSetIdException}.
	 */
	public static final String DATA_SET_ID = "3";

	/**
	 * Error class code for {@link BadDataTypeException}.
	 */
	public static final String DATA_TYPE = "4";

	/**
	 * Error class code for {@link BadFileException}.
	 */
	public static final String FILE = "5";

	/**
	 * Error class code for {@link BadProcessIdException}.
	 */
	public static final String PROCESS_ID = "6";

	/**
	 * Error class code for {@link BadStepNameException}.
	 */
	public static final String STEP_NAME = "7";

	/**
	 * Error class code for {@link BadStateException}
	 */
	public static final String STATE = "8";

	/**
	 * Error class code for {@link BadDataConfigurationException}.
	 */
	public static final String DATA_CONFIGURATION = "9";

	/**
	 * Error class code for {@link BadQueryException}.
	 */
	public static final String QUERY = "10";

	/**
	 * Error class code for {@link BadArgumentException}.
	 */
	public static final String ARGUMENT = "11";

	/**
	 * Error class code for {@link BadUserConfirmationException}.
	 */
	public static final String USER_CONFIRMATION = "12";

	/**
	 * Error class code for {@link BadDatasetException}.
	 */
	public static final String DATASET = "13";

	/**
	 * Error class code for {@link BadConfigurationFileException}.
	 */
	public static final String CONFIGURATION_FILE = "14";

	/**
	 * Error class code for {@link BadAlgorithmException}.
	 */
	public static final String ALGORITHM = "15";

	/**
	 * Error class code for {@link BadUserException}.
	 */
	public static final String USER = "16";

	/**
	 * Error class code for {@link BadProjectException}.
	 */
	public static final String WORKFLOW = "17";

	/**
	 * Error class code for {@link BadAppStateException}.
	 */
	public static final String APP_STATE = "18";

	/**
	 * Error class code for {@link BadMailSettingsException}.
	 */
	public static final String MAIL_SETTINGS = "19";

	/**
	 * Error class code for {@link BadEmailTemplateException}.
	 */
	public static final String EMAIL_TEMPLATE = "20";

	/**
	 * Error class code for {@link BadUserInvitationException}.
	 */
	public static final String USER_INVITATION = "21";

	/**
	 * Error class code for {@link BadFileConfigurationException}.
	 */
	public static final String FILE_CONFIGURATION = "22";

	public BadRequestException(final String exceptionCode, final String message) {
		super(exceptionCode, message);
	}

	public BadRequestException(final String exceptionCode, final String message, final ErrorDetails errorDetails) {
		super(exceptionCode, message, errorDetails);
	}

	public BadRequestException(final String exceptionCode, final String message, final Throwable cause) {
		super(exceptionCode, message, cause);
	}

	@Override
	public HttpStatusCode getStatus() {
		return HttpStatus.BAD_REQUEST;
	}

	@Override
	protected String getExceptionTypeCode() {
		return BAD_REQUEST;
	}
}
