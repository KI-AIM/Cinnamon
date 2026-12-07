package de.kiaim.cinnamon.platform.model.entity;


import de.kiaim.cinnamon.model.configuration.data.file.FhirBundleFileConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FhirTableLayout;
import de.kiaim.cinnamon.model.configuration.data.file.FhirWideConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FileType;
import de.kiaim.cinnamon.platform.converter.FhirWideConfigurationAttributeConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * File configuration for FHIR bundles.
 * Contains metadata required to read a file.
 *
 * @author Daniel Preciado-Marquez
 */
@Entity
@DiscriminatorValue(value = FileType.Values.FHIR_BUNDLE)
@Getter @Setter
public class FhirBundleFileConfigurationEntity extends FhirFileConfigurationEntity {

	/**
	 * How the resources are arranged into a table.
	 */
	@Enumerated(EnumType.STRING)
	@Column(name = "fhir_layout")
	private FhirTableLayout layout = FhirTableLayout.SINGLE;

	/**
	 * The resource type to export from the bundle.
	 * Used by the {@link FhirTableLayout#SINGLE} layout.
	 */
	@Column(name = "fhir_resource_type")
	@Nullable
	private String resourceType;

	/**
	 * Configuration of the resources joined to the patient.
	 * Used by the {@link FhirTableLayout#WIDE} layout.
	 */
	@Column(name = "fhir_wide_configuration", columnDefinition = "json")
	@Convert(converter = FhirWideConfigurationAttributeConverter.class)
	@JdbcTypeCode(SqlTypes.JSON)
	@Nullable
	private FhirWideConfiguration wideConfiguration;

	/**
	 * Default constructor for Spring.
	 */
	public FhirBundleFileConfigurationEntity() {
		this.fileType = FileType.FHIR_BUNDLE;
	}

	/**
	 * Creates a new FHIR file configuration from the given DTO.
	 *
	 * @param configuration The configuration.
	 */
	public FhirBundleFileConfigurationEntity(final FhirBundleFileConfiguration configuration) {
		this.layout = configuration.getLayout();
		this.resourceType = configuration.getResourceType();
		this.wideConfiguration = configuration.getWideConfiguration();
		this.fileType = FileType.FHIR_BUNDLE;
	}

	/**
	 * Checks if the configuration required by the layout is set, so the bundle can be flattened.
	 * The resource type can be null after the estimation, until the user selected one.
	 *
	 * @return True if the bundle can be flattened with this configuration.
	 */
	public boolean isConfigured() {
		return switch (layout) {
			case SINGLE -> resourceType != null;
			case WIDE -> wideConfiguration != null && !wideConfiguration.getJoinedResources().isEmpty();
		};
	}
}
