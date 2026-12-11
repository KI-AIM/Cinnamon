import { DateFormatConfiguration } from "@shared/model/date-format-configuration";
import { DateTimeFormatConfiguration } from "@shared/model/date-time-format-configuration";
import { RangeConfiguration } from "@shared/model/range-configuration";
import { StringPatternConfiguration } from "@shared/model/string-pattern-configuration";
import { TextLanguageConfiguration } from "@shared/model/text-language-configuration";
import { TransformFnParams } from "class-transformer/types/interfaces";
import { DataType } from "./data-type";
import { Configuration } from "./configuration";
import { Type, Transform, plainToInstance } from "class-transformer";
import { DataScale } from "./data-scale";

/**
 * Whether an attribute configuration of the import configuration must match an attribute in the data
 * and whether the matched attribute is imported.
 */
export type AttributePresence = 'REQUIRED' | 'OPTIONAL' | 'IGNORED';

/**
 * Pattern of an attribute name of a flattened FHIR resource:
 * the resource type, the optional position of the resource and the path of the element.
 */
const FHIR_COLUMN_PATTERN = /^([A-Z][A-Za-z]*)(?:\[\d+])?\.(.+)$/;

/**
 * Returns the FHIR path of the given attribute name without the position of the resource,
 * e.g., Observation.code.coding[0].code for Observation[2].code.coding[0].code.
 * Matches the FHIR path used by the server for the FHIR_PATH matching strategy.
 * @param name The name of the attribute.
 * @return The FHIR path or null if the name is not a FHIR path.
 */
export function getFhirPath(name: string): string | null {
    const match = FHIR_COLUMN_PATTERN.exec(name);
    return match === null ? null : match[1] + "." + match[2];
}

export class ColumnConfiguration {
    index: number;
    name: string;
    type: DataType;
    scale: DataScale;
    /**
     * Only used by the import configuration. If not set, handleConfigOnly decides whether the configuration is required.
     */
    presence?: AttributePresence | null;
    /**
     * Only used by the import configuration with the FHIR_PATH matching strategy.
     * FHIR path of the attributes matched by this configuration, e.g. Observation.valueQuantity.value.
     */
    fhirPath?: string | null;

    @Transform(transformConfigurations, { toClassOnly: true })
    @Type(() => Configuration)
    configurations: Configuration[] = [];

    addConfiguration(configuration: Configuration) {
        this.configurations.push(configuration);
    }

    removeConfiguration(configuration: Configuration) {
        const index = this.configurations.indexOf(configuration, 0);
        if (index > -1) {
            this.configurations.splice(index, 1);
        }
    }

}

/**
 * Transforms an array of {@link Configuration} objects into the concrete instance.
 *
 * @param params Transform function parameter.
 */
function transformConfigurations(params: TransformFnParams): Configuration[] {
    const result = [] as Configuration[];

    if (!params.value) {
        return result;
    }

    for (const obj of params.value) {
        const name = obj.getName() as string;
        switch (name) {
            case DateFormatConfiguration.NAME:
                result.push(plainToInstance(DateFormatConfiguration, obj));
                break;
            case DateTimeFormatConfiguration.NAME:
                result.push(plainToInstance(DateTimeFormatConfiguration, obj));
                break;
            case RangeConfiguration.NAME:
                result.push(plainToInstance(RangeConfiguration, obj));
                break;
            case StringPatternConfiguration.NAME:
                result.push(plainToInstance(StringPatternConfiguration, obj));
                break;
            case TextLanguageConfiguration.NAME:
                result.push(plainToInstance(TextLanguageConfiguration, obj));
                break;
            default:
                console.error("Unhandled configuration type: " + name);
                result.push(obj);
        }
    }

    return result;
}
