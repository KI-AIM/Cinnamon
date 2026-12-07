package de.kiaim.cinnamon.model.configuration.data.file;

import de.kiaim.cinnamon.model.validation.FhirBundleFileConfigurationValid;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/**
 * Configurations specific for FHIR bundles.
 *
 * @author Daniel Preciado-Marquez
 */
@AllArgsConstructor @NoArgsConstructor
@Getter @Setter
@Schema(description = "Configurations specific for FHIR bundles.")
@FhirBundleFileConfigurationValid
public class FhirBundleFileConfiguration {

	/**
	 * How the resources are arranged into a table.
	 */
	@Schema(description = "How the resources are arranged into a table.", example = "SINGLE")
	@NotNull(message = "Layout must be present")
	private FhirTableLayout layout = FhirTableLayout.SINGLE;

	/**
	 * The resource type to export from the bundle.
	 * Must be set if {@link #layout} is {@link FhirTableLayout#SINGLE}.
	 */
	@Schema(description = "The resource type to export from the bundle. Required for the SINGLE layout.",
	        example = "Patient")
	@Nullable
	private String resourceType = null;

	/**
	 * Configuration of the resources joined to the patient.
	 * Must be set if {@link #layout} is {@link FhirTableLayout#WIDE}.
	 */
	@Schema(description = "Configuration of the resources joined to the patient. Required for the WIDE layout.")
	@Valid
	@Nullable
	private FhirWideConfiguration wideConfiguration = null;

	/**
	 * Creates a configuration for the {@link FhirTableLayout#SINGLE} layout.
	 *
	 * @param resourceType The resource type to export from the bundle.
	 */
	public FhirBundleFileConfiguration(final String resourceType) {
		this(FhirTableLayout.SINGLE, resourceType, null);
	}

	/**
	 * Creates a configuration for the {@link FhirTableLayout#WIDE} layout.
	 *
	 * @param wideConfiguration Configuration of the resources joined to the patient.
	 */
	public FhirBundleFileConfiguration(final FhirWideConfiguration wideConfiguration) {
		this(FhirTableLayout.WIDE, null, wideConfiguration);
	}
}
