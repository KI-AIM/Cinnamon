import { DataInspectionComponent } from './data-inspection.component';
import { DataType } from '../../model/data-type';
import { AttributeStatistics } from '../../model/statistics';

describe('DataInspectionComponent text routing', () => {
    it('keeps text in data inspections and excludes it only when the evaluation requests it', () => {
        const component = new DataInspectionComponent({} as any, {} as any);
        const attributes = [DataType.TEXT, DataType.INTEGER].map(type =>
            ({attribute_information: {type}} as AttributeStatistics));
        expect(component['resemblanceAttributes'](attributes)).toEqual(attributes);
        component.hideTextAttributes = true;
        expect(component['resemblanceAttributes'](attributes)).toEqual([attributes[1]]);
    });
});
