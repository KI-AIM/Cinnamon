package de.kiaim.cinnamon.platform.model.entity;

import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.platform.converter.DataConfigurationAttributeConverter;
import io.hypersistence.utils.hibernate.type.json.JsonType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.Type;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Entity representing the result of matching the import configuration against the data.
 * Derived from the {@link de.kiaim.cinnamon.platform.model.entity.admin.ImportConfigurationEntity} and the file.
 * <p>
 * Attributes of the data are either configured ({@link #matchedAttributes} and not {@link #ignoredAttributes}),
 * ignored ({@link #ignoredAttributes}), or unresolved (neither).
 * The {@link #dataConfiguration} describes the imported dataset and only contains the configured attributes.
 *
 * @author Daniel Preciado-Marquez
 */
@Entity
@Getter @Setter
public class ImportResultEntity {

	/**
	 * Primary key.
	 */
	@GeneratedValue(strategy = GenerationType.SEQUENCE)
	@Id
	private @Nullable Long id;

	/**
	 * Configurations of the attributes in the data, ordered by their index.
	 * The index refers to the attribute in the data.
	 * Contains configurations of ignored attributes, so the configuration is kept if the attribute is included again.
	 * Null if no attribute matching has been performed yet.
	 */
	@Convert(converter = DataConfigurationAttributeConverter.class)
	@JdbcTypeCode(SqlTypes.JSON)
	@Column(columnDefinition = "json")
	@Nullable
	private DataConfiguration matchedAttributes = null;

	/**
	 * Indices of the attributes in the data that are not imported, ordered ascending.
	 */
	@Type(JsonType.class)
	@Column(columnDefinition = "json")
	private List<Integer> ignoredAttributes = new ArrayList<>();

	/**
	 * Attribute configurations that could not be matched to an attribute in the data (config-only attributes).
	 * Null if no attribute matching has been performed yet.
	 */
	@Convert(converter = DataConfigurationAttributeConverter.class)
	@JdbcTypeCode(SqlTypes.JSON)
	@Column(columnDefinition = "json")
	@Nullable
	private DataConfiguration unmatchedAttributes = null;

	/**
	 * The data configuration describing the imported dataset, shared by all datasets of the project.
	 * Only contains the configured attributes, the index refers to the column in the dataset.
	 * Null if no attributes have been configured yet.
	 */
	@Convert(converter = DataConfigurationAttributeConverter.class)
	@JdbcTypeCode(SqlTypes.JSON)
	@Column(columnDefinition = "json")
	@Nullable
	private DataConfiguration dataConfiguration = null;

	/**
	 * Estimated configurations of all attributes in the data, ordered by their index.
	 * Only estimated if attributes in the data are missing a configuration, null otherwise.
	 */
	@Convert(converter = DataConfigurationAttributeConverter.class)
	@JdbcTypeCode(SqlTypes.JSON)
	@Column(columnDefinition = "json")
	@Nullable
	private DataConfiguration estimatedAttributes = null;

	/**
	 * Confidences between 0 and 1 of the {@link #estimatedAttributes}, ordered by the index of the attribute.
	 * Null if no estimation is available.
	 */
	@Type(JsonType.class)
	@Column(columnDefinition = "json")
	@Nullable
	private List<Float> estimatedConfidences = null;

	/**
	 * Returns the ignored attributes, an empty list if the column has not been initialized yet.
	 *
	 * @return The indices of the ignored attributes.
	 */
	public List<Integer> getIgnoredAttributes() {
		return ignoredAttributes == null ? new ArrayList<>() : ignoredAttributes;
	}
}
