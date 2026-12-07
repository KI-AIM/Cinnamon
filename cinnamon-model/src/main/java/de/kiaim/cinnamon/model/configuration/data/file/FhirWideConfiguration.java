package de.kiaim.cinnamon.model.configuration.data.file;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * Configuration of the {@link FhirTableLayout#WIDE} layout.
 * The patient is the anchor of each row, the configured resource types are joined to it
 * by their hard-coded reference to the patient.
 *
 * @author Daniel Preciado-Marquez
 */
@AllArgsConstructor @NoArgsConstructor
@Getter @Setter
@Schema(description = "Configuration of the wide layout, joining resources to the patient.")
public class FhirWideConfiguration {

	/**
	 * The resource types joined to the patient, in the order of their columns.
	 */
	@ArraySchema(arraySchema = @Schema(description = "The resource types joined to the patient, " +
	                                                 "in the order of their columns."))
	@NotEmpty(message = "At least one resource type must be joined")
	private List<@NotNull @Valid FhirJoinedResource> joinedResources = new ArrayList<>();
}
