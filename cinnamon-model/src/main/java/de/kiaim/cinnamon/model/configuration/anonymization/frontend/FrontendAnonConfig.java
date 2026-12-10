package de.kiaim.cinnamon.model.configuration.anonymization.frontend;

import de.kiaim.cinnamon.model.exception.anonymization.InvalidAttributeConfigException;
import de.kiaim.cinnamon.model.exception.anonymization.InvalidGeneralizationSettingException;
import de.kiaim.cinnamon.model.exception.anonymization.InvalidRiskThresholdException;
import de.kiaim.cinnamon.model.exception.anonymization.InvalidSuppressionLimitException;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Class to represent the anonymization configuration received from the frontend.
 * In combination with the data configuration, this object will be used to generate a JAL AnonymizationConfiguration object.
 */
@Getter
@Setter
@ToString
public class FrontendAnonConfig {
    private List<FrontendPrivacyModelConfig> privacyModels;
    private List<FrontendAttributeConfig> attributeConfiguration;
    /**
     * Optional PII/sensitive settings for a text-anonymization worker. The
     * ARX-based module does not use these values, but retaining them lets the
     * platform forward one anonymization configuration to both workers.
     */
    @Nullable
    private Map<String, Object> textAnonymizationConfigurations;

    public FrontendAttributeConfig getAttributeConfigByIndex(int index) {
        return attributeConfiguration.stream()
                .filter(config -> config.getIndex() == index)
                .findFirst()
                .orElseThrow(() -> new RuntimeException("No attribute found with index  " + index));
    }

    // Validate attribute configurations based on DataType, AttributeProtection, and DataScale
    public void validateAttributeConfigurations() throws InvalidAttributeConfigException {
        for (FrontendAttributeConfig attribute : attributeConfiguration) {
            // Each attribute is responsible for its own validation
            attribute.validate();
        }
    }

    // Call this method to validate the whole config
    public void validateConfig() throws InvalidRiskThresholdException, InvalidSuppressionLimitException, InvalidGeneralizationSettingException, InvalidAttributeConfigException {
        validateAttributeConfigurations();
        privacyModels.get(0).getModelConfiguration().validate();
    }
}
