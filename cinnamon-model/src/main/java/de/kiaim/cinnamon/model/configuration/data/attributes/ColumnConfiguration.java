package de.kiaim.cinnamon.model.configuration.data.attributes;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import tools.jackson.databind.annotation.JsonDeserialize;
import de.kiaim.cinnamon.model.enumeration.AttributeMatchingStrategy;
import de.kiaim.cinnamon.model.enumeration.AttributePresence;
import de.kiaim.cinnamon.model.enumeration.DataScale;
import de.kiaim.cinnamon.model.enumeration.DataType;
import de.kiaim.cinnamon.model.enumeration.HandleConfigOnlyStrategy;
import de.kiaim.cinnamon.model.serialization.ColumnConfigurationDeserializer;
import de.kiaim.cinnamon.model.validation.DataTypeNotUndefined;
import de.kiaim.cinnamon.model.validation.DateFormatProvidedConstraint;
import de.kiaim.cinnamon.model.validation.ScaleApplicableToType;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.*;
import org.jspecify.annotations.Nullable;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * Every column stores its own configuration
 * to allow for dynamically constructed data
 * configurations
 */
@Schema(description = "Configuration of a single column in the data set.")
@DateFormatProvidedConstraint @ScaleApplicableToType
@JsonPropertyOrder({"index", "name", "fhirPath", "type", "scale", "presence", "configurations"})
@NoArgsConstructor
@Getter @Setter
@EqualsAndHashCode
@ToString
@JsonDeserialize(using = ColumnConfigurationDeserializer.class)
public class ColumnConfiguration implements Serializable {

    /**
     * The index of the column.
     * Can be null between the upload step and the data configuration step.
     */
    @Schema(description = "Index of the column in the data set.", example = "1")
    @NotNull(message = "The index must not be empty!")
    @Min(value = 0, message = "The index must not be negative!")
    @Nullable
    Integer index;

    /**
     * The name of the column.
     * Can be null between the upload step and the data configuration step.
     */
    @Schema(description = "Name of the column.", example = "dateOfBirth")
    @NotBlank(message = "The column name must not be empty!")
    @Pattern(regexp = "^\\S+$", message = "The column name must not contain space characters!")
    @Nullable
    String name;

    /**
     * The datatype of the column.
     * Can be null between the upload step and the data configuration step.
     */
    @Schema(description = "Data type of the column.", example = "DATE")
    @NotNull(message = "The data type must not be empty!")
    @DataTypeNotUndefined()
    @Nullable
    DataType type = DataType.UNDEFINED;

    /**
     * The scale of the column.
     * Can be null between the upload step and the data configuration step.
     */
    @Schema(description = "Data scale of the column.", example = "INTERVAL")
    @NotNull(message = "The data scale must not be empty!")
    @Nullable
    DataScale scale;

    /**
     * Whether the configuration must match an attribute in the data and whether the attribute is imported.
     * Only used by the import configuration, null follows {@link HandleConfigOnlyStrategy}.
     * Always null in the configuration of a dataset.
     */
    @Schema(description = "Only used by the import configuration. Whether the configuration must match an attribute in the data and whether the attribute is imported. If not set, handleConfigOnly decides.")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Nullable
    AttributePresence presence;

    /**
     * The FHIR path of the attributes matched by this configuration, e.g. {@code Observation.valueQuantity.value}.
     * Only used by the import configuration with {@link AttributeMatchingStrategy#FHIR_PATH}.
     * Always null in the configuration of a dataset.
     */
    @Schema(description = "Only used by the import configuration with the FHIR_PATH matching strategy. FHIR path of the attributes matched by this configuration.", example = "Observation.valueQuantity.value")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Nullable
    String fhirPath;

    /**
     * A list of configurations for the column
     */
    @ArraySchema(
            schema = @Schema(
                    description = "List of different configurations depending on the data type.",
                    example = "[{\"name\": \"DateFormatConfiguration\", \"dataFormatter\": \"yyyy-MM-dd\"}]",
             anyOf = {DateFormatConfiguration.class, DateTimeFormatConfiguration.class, RangeConfiguration.class,
                     StringPatternConfiguration.class, TextLanguageConfiguration.class}))
    List<@Valid Configuration> configurations = new ArrayList<>();

    public ColumnConfiguration(@Nullable final Integer index, @Nullable final String name,
                               @Nullable final DataType type, @Nullable final DataScale scale,
                               final List<Configuration> configurations) {
        this.index = index;
        this.name = name;
        this.type = type;
        this.scale = scale;
        this.configurations = configurations;
    }

    /**
     * Adds a new configuration to the column configuration
     * @param configuration to add
     */
    public void addConfiguration(Configuration configuration) {
        this.configurations.add(configuration);
    }

	/**
	 * Returns the additional configuration of the given class.
	 * Returns null if no configuration is available.
	 *
	 * @param clazz Class of the configuration to return.
	 * @param <T> The {@link Configuration} implementation.
	 * @return The configuration or null.
	 */
	@JsonIgnore
	@Nullable
	public <T extends Configuration> T getConfiguration(final Class<T> clazz) {
		for (final Configuration configuration : configurations) {
			if (clazz.isAssignableFrom(configuration.getClass())) {
				return clazz.cast(configuration);
			}
		}

		return null;
	}
}
