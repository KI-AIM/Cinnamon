package de.kiaim.cinnamon.platform.model.entity;

import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.platform.converter.DataConfigurationAttributeConverter;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * Entity representing the result of matching the import configuration against the data.
 * Derived from the {@link de.kiaim.cinnamon.platform.model.entity.admin.ImportConfigurationEntity} and the file,
 * it is not edited directly.
 * Contains the data configuration describing the imported dataset, shared by all datasets of the project.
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
	 * The data configuration containing the attributes matched to the data, ordered by their index.
	 * Describes the imported dataset and is shared by all datasets of the project.
	 * Null if no attributes have been configured yet.
	 */
	@Convert(converter = DataConfigurationAttributeConverter.class)
	@JdbcTypeCode(SqlTypes.JSON)
	@Column(columnDefinition = "json")
	@Nullable
	private DataConfiguration dataConfiguration = null;

	/**
	 * Attribute configurations that could not be matched to an attribute in the data (config-only attributes).
	 * Null if no attribute matching has been performed yet.
	 */
	@Convert(converter = DataConfigurationAttributeConverter.class)
	@JdbcTypeCode(SqlTypes.JSON)
	@Column(columnDefinition = "json")
	@Nullable
	private DataConfiguration unmatchedAttributes = null;
}
