package de.kiaim.cinnamon.platform.model.dto;

import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import lombok.Getter;
import lombok.Setter;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;

/**
 * Request for storing the original dataset.
 *
 * @author Daniel Preciado-Marquez
 */
@Getter @Setter
public class StoreDataRequest {

	/**
	 * Configuration of all attributes in the data.
	 * Replaces the stored attribute matching, including ignored attributes.
	 * If not present, the stored attribute matching is used.
	 */
	@Parameter(description = "Configuration of all attributes in the data as JSON or YAML. Replaces the stored attribute matching, including ignored attributes. If not present, the stored attribute matching is used.",
	           content = {@Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
	                               schema = @Schema(implementation = DataConfiguration.class)),
	                      @Content(mediaType = MediaType.APPLICATION_YAML_VALUE,
	                               schema = @Schema(implementation = DataConfiguration.class)),
	           })
	@Valid
	@Nullable
	private DataConfiguration configuration;
}
