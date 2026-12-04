import { QueryList } from '@angular/core';
import { ConfigurationGroupComponent } from './configuration-group.component';

describe('ConfigurationGroupComponent missing saved groups', () => {
  it('deactivates options in an absent group without throwing', () => {
    const component = new ConfigurationGroupComponent();
    component.fromGroupName = 'free_text';
    component.group = {options: {text_length_pair_distribution: {}}} as any;
    const option = {fromGroupName: 'text_length_pair_distribution', setActive: jasmine.createSpy('setActive'),
                    handleMissingOptions: jasmine.createSpy('handleMissingOptions')};
    component['options'] = new QueryList<any>();
    component['options'].reset([option as unknown as ConfigurationGroupComponent]);
    component['configurations'] = new QueryList<any>();
    component['matCheckboxes'] = new QueryList<any>();
    expect(() => component.handleMissingOptions({resemblance: {mean: {}}})).not.toThrow();
    expect(option.setActive).toHaveBeenCalledWith(false);
  });
});
