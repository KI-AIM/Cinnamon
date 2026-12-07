package de.kiaim.cinnamon.platform.converter;

import de.kiaim.cinnamon.model.configuration.data.file.FhirWideConfiguration;
import de.kiaim.cinnamon.platform.config.SerializationConfig;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

/**
 * Converts a {@link FhirWideConfiguration} into its JSON representation for persistence and back.
 * Uses the application's {@link JsonMapper} for the same reasons as {@link DataConfigurationAttributeConverter}.
 *
 * @author Daniel Preciado-Marquez
 */
@Converter
public class FhirWideConfigurationAttributeConverter implements AttributeConverter<FhirWideConfiguration, String> {

	private final JsonMapper jsonMapper;

	public FhirWideConfigurationAttributeConverter(final SerializationConfig serializationConfig) {
		this.jsonMapper = serializationConfig.jsonMapper();
	}

	@Nullable
	@Override
	public String convertToDatabaseColumn(@Nullable final FhirWideConfiguration attribute) {
		if (attribute == null) {
			return null;
		}

		return jsonMapper.writeValueAsString(attribute);
	}

	@Nullable
	@Override
	public FhirWideConfiguration convertToEntityAttribute(@Nullable final String dbData) {
		if (dbData == null) {
			return null;
		}

		return jsonMapper.readValue(dbData, FhirWideConfiguration.class);
	}
}
