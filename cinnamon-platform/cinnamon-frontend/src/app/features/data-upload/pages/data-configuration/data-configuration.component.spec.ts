import { FormArray, FormBuilder, FormGroup } from "@angular/forms";
import { AttributeImportOverview, MissingAttribute } from "@shared/model/attribute-import-overview";
import { ColumnConfiguration } from "@shared/model/column-configuration";
import { DataScale } from "@shared/model/data-scale";
import { DataType } from "@shared/model/data-type";
import { plainToInstance } from "class-transformer";
import { of } from "rxjs";

import { DataConfigurationComponent } from "./data-configuration.component";

describe("DataConfigurationComponent", () => {
	let component: any;
	let configurationService: any;
	let dataService: any;

	function column(index: number, name: string): ColumnConfiguration {
		return plainToInstance(ColumnConfiguration, {
			index: index, name: name, type: DataType.STRING, scale: DataScale.NOMINAL, configurations: [],
		});
	}

	function missing(index: number, name: string, suggestion: ColumnConfiguration | null = null): MissingAttribute {
		return plainToInstance(MissingAttribute, {
			index: index, name: name, suggestedConfiguration: suggestion, confidence: suggestion ? 0.8 : null,
		});
	}

	function overview(values: {
		configOnly?: ColumnConfiguration[],
		dataOnly?: MissingAttribute[],
		ignored?: number[],
		handleConfigOnly?: 'ERROR' | 'IGNORE',
	}): AttributeImportOverview {
		return plainToInstance(AttributeImportOverview, {
			importConfiguration: {
				attributeMatching: 'NAME',
				handleConfigOnly: values.handleConfigOnly ?? 'IGNORE',
				handleDataOnly: 'ERROR',
				attributes: [column(0, "a"), column(2, "c")],
			},
			configOnlyAttributes: values.configOnly ?? [],
			dataOnlyAttributes: values.dataOnly ?? [],
			ignoredAttributes: values.ignored ?? [],
		});
	}

	function forms(form: FormGroup): FormGroup[] {
		return (form.controls['configurations'] as FormArray).controls as FormGroup[];
	}

	function init(value: AttributeImportOverview) {
		component.initAttributeMatching(value, null);
	}

	beforeEach(() => {
		configurationService = {
			confidence: null,
			localAttributeMatching: null,
			storeAttributeMatching: jasmine.createSpy('storeAttributeMatching').and.returnValue(of({})),
		};
		dataService = {
			storeData: jasmine.createSpy('storeData').and.returnValue(of(1)),
		};

		component = new DataConfigurationComponent(
			configurationService,
			dataService,
			{invalidateCache: jasmine.createSpy('invalidateCache')} as any,
			{addError: jasmine.createSpy('addError')} as any,
			{} as any,
			new FormBuilder(),
			{
				isStepCompleted: () => false,
				updateNextStep: jasmine.createSpy('updateNextStep').and.returnValue(of(null)),
			} as any,
			{setLoadingStatus: jasmine.createSpy('setLoadingStatus')} as any,
			{setAndRouteToStep: () => of(null)} as any,
		);
		component.createDataSetConfigurationForm({createHoldOutSplit: false, holdOutSplitPercentage: 0.2});
	});

	it("should create unresolved rows for attributes without configuration", () => {
		init(overview({dataOnly: [missing(1, "b"), missing(3, "")]}));

		const dataOnly = forms(component.dataOnlyForm);
		expect(dataOnly.map(f => f.get('name')!.value)).toEqual(["b", "column_3"]);
		expect(dataOnly.map(f => f.get('type')!.value)).toEqual([DataType.UNDEFINED, DataType.UNDEFINED]);
		// Unresolved attributes prevent confirming
		expect(component.isInvalid).toBeTrue();
	});

	it("should allow confirming when unconfigured attributes are ignored", () => {
		init(overview({dataOnly: [missing(1, "b")], ignored: [1]}));
		expect(component.isInvalid).toBeFalse();

		component.setIgnored(1, false);
		expect(component.isInvalid).toBeTrue();

		component.setIgnored(1, true);
		expect(component.isInvalid).toBeFalse();
	});

	it("should ignore invalid matched attributes", () => {
		init(overview({}));
		forms(component.attributeConfigurationForm)[0].get('type')!.setValue(DataType.UNDEFINED);
		expect(component.isInvalid).toBeTrue();

		component.setIgnored(0, true);
		expect(component.isInvalid).toBeFalse();
	});

	it("should apply the estimation and include the attribute", () => {
		const suggestion = column(1, "");
		suggestion.type = DataType.INTEGER;
		suggestion.scale = DataScale.INTERVAL;
		init(overview({dataOnly: [missing(1, "b", suggestion)], ignored: [1]}));

		component.applyEstimation(0);

		const row = forms(component.dataOnlyForm)[0];
		expect(row.get('type')!.value).toEqual(DataType.INTEGER);
		expect(row.get('name')!.value).toEqual("b");
		expect(row.get('index')!.value).toEqual(1);
		expect(component.isIgnored(1)).toBeFalse();
		expect(component.getConfidence(1)).toEqual(0.8);
		expect(component.isInvalid).toBeFalse();
	});

	it("should assign an unmatched configuration to an attribute without configuration", () => {
		const configOnly = column(7, "old_name");
		const dataOnly = missing(1, "b");
		init(overview({configOnly: [configOnly], dataOnly: [dataOnly]}));

		component.assignConfigOnlyAttribute(component.configOnlyAttributes[0], component.dataOnlyAttributes[0]);

		const row = forms(component.dataOnlyForm)[0];
		expect(row.get('name')!.value).toEqual("b");
		expect(row.get('index')!.value).toEqual(1);
		expect(row.get('type')!.value).toEqual(DataType.STRING);
		expect(component.configOnlyAttributes).toEqual([]);
		expect(component.isInvalid).toBeFalse();
	});

	it("should require unmatched configurations to be assigned or set to optional", () => {
		init(overview({configOnly: [column(7, "old_name")], handleConfigOnly: 'ERROR'}));
		const configOnly = component.configOnlyAttributes[0];
		expect(component.isInvalid).toBeTrue();

		component.setConfigOnlyPresence(configOnly, 'OPTIONAL');

		expect(component.isInvalid).toBeFalse();
		// Optional configurations are still shown
		expect(component.configOnlyAttributes.map((a: ColumnConfiguration) => a.name)).toEqual(["old_name"]);
		expect(component.configOnlyAttributes[0].presence).toEqual('OPTIONAL');

		component.setConfigOnlyPresence(component.configOnlyAttributes[0], null);
		expect(component.configOnlyAttributes[0].presence).toBeNull();
		expect(component.isInvalid).toBeTrue();

		component.setConfigOnlyPresence(component.configOnlyAttributes[0], 'IGNORED');
		expect(component.isInvalid).toBeFalse();
	});

	it("should respect the presence of unmatched configurations", () => {
		const required = column(7, "required");
		required.presence = 'REQUIRED';
		const ignored = column(8, "ignored");
		ignored.presence = 'IGNORED';
		init(overview({configOnly: [required, ignored, column(9, "default")], handleConfigOnly: 'IGNORE'}));

		// Only the explicitly required configuration blocks
		expect(component.isInvalid).toBeTrue();
		expect(component.configOnlyAttributes.map((a: ColumnConfiguration) => component.isRequired(a)))
			.toEqual([true, false, false]);

		component.setConfigOnlyPresence(component.configOnlyAttributes[0], 'OPTIONAL');
		expect(component.isInvalid).toBeFalse();

		component.setConfigOnlyPresence(component.configOnlyAttributes[2], 'REQUIRED');
		expect(component.isInvalid).toBeTrue();
	});

	it("should select the presence of attributes", () => {
		init(overview({dataOnly: [missing(1, "b")], handleConfigOnly: 'ERROR'}));
		const matched = forms(component.attributeConfigurationForm)[0];
		const dataOnly = forms(component.dataOnlyForm)[0];

		// Without explicit presence, the strategy decides
		expect(component.getPresence(matched)).toEqual('DEFAULT');
		expect(component.defaultPresence).toEqual('REQUIRED');

		component.setPresence(matched, 'OPTIONAL');
		expect(matched.get('presence')!.value).toEqual('OPTIONAL');
		expect(component.getPresence(matched)).toEqual('OPTIONAL');

		// An explicit presence equal to the default is kept
		component.setPresence(matched, 'REQUIRED');
		expect(matched.get('presence')!.value).toEqual('REQUIRED');

		component.setPresence(matched, null);
		expect(matched.get('presence')!.value).toBeNull();
		expect(component.getPresence(matched)).toEqual('DEFAULT');

		component.setPresence(dataOnly, 'IGNORED');
		expect(component.isIgnored(1)).toBeTrue();
		expect(component.getPresence(dataOnly)).toEqual('IGNORED');
		expect(component.isInvalid).toBeFalse();

		component.setPresence(dataOnly, null);
		expect(component.isIgnored(1)).toBeFalse();
		expect(component.getPresence(dataOnly)).toEqual('DEFAULT');
		expect(component.isInvalid).toBeTrue();
	});

	it("should change the handling of configurations missing in the data locally", () => {
		init(overview({configOnly: [column(7, "old_name")], handleConfigOnly: 'ERROR'}));
		expect(component.isInvalid).toBeTrue();

		component.setHandleConfigOnly('IGNORE');

		expect(component.defaultPresence).toEqual('OPTIONAL');
		expect(component.isInvalid).toBeFalse();
		expect(configurationService.localAttributeMatching.handleConfigOnly).toEqual('IGNORE');
		expect(configurationService.storeAttributeMatching).not.toHaveBeenCalled();

		// The local handling is kept when initializing again
		init(overview({configOnly: [column(7, "old_name")], handleConfigOnly: 'ERROR'}));
		expect(component.handleConfigOnly).toEqual('IGNORE');
	});

	it("should store the matching when changing the handling of attributes missing in the configuration", () => {
		init(overview({dataOnly: [missing(1, "b"), missing(3, "d")], ignored: [3]}));
		component.setHandleConfigOnly('IGNORE');

		component.setHandleDataOnly('REMOVE_ATTRIBUTE');

		expect(configurationService.storeAttributeMatching).toHaveBeenCalledTimes(1);
		const [attributes, , ignored, handling] = configurationService.storeAttributeMatching.calls.mostRecent().args;
		// Unconfigured attributes are not sent, so the new handling applies to them
		expect(attributes.map((a: ColumnConfiguration) => a.name)).toEqual(["a", "c"]);
		expect(ignored).toEqual([3]);
		expect(handling).toEqual({handleConfigOnly: 'IGNORE', handleDataOnly: 'REMOVE_ATTRIBUTE'});
	});

	it("should keep the local state", () => {
		init(overview({dataOnly: [missing(1, "b")]}));
		component.setIgnored(1, true);

		expect(configurationService.localAttributeMatching.ignoredAttributes).toEqual([1]);

		init(overview({dataOnly: [missing(1, "b")]}));
		expect(component.isIgnored(1)).toBeTrue();
	});

	it("should store the matching including ignored attributes before storing the data", () => {
		const configOnly = column(7, "old_name");
		const discarded = column(8, "discarded");
		const suggestion = column(1, "");
		init(overview({
			configOnly: [configOnly, discarded],
			dataOnly: [missing(1, "b", suggestion), missing(3, "d")],
			ignored: [2, 3],
		}));
		component.applyEstimation(0);
		component.setConfigOnlyPresence(component.configOnlyAttributes[1], 'OPTIONAL');

		component.confirmConfiguration();

		expect(configurationService.storeAttributeMatching).toHaveBeenCalledTimes(1);
		const [attributes, unmatched, ignored] = configurationService.storeAttributeMatching.calls.mostRecent().args;
		// The ignored attribute without configuration is not sent, the configuration of the ignored matched one is kept
		expect(attributes.map((a: ColumnConfiguration) => a.name)).toEqual(["a", "b", "c"]);
		expect(unmatched.map((a: ColumnConfiguration) => [a.name, a.presence ?? null]))
			.toEqual([["old_name", null], ["discarded", 'OPTIONAL']]);
		expect(ignored).toEqual([2, 3]);
		expect(dataService.storeData).toHaveBeenCalledOnceWith();
	});
});
