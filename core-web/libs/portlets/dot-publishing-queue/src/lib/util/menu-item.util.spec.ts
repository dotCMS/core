import { isDangerMenuItem } from './menu-item.util';

import { MENU_ITEM_DANGER_CLASS } from '../dot-publishing-queue.constants';

describe('isDangerMenuItem', () => {
    it('is true for an item styled as dangerous', () => {
        expect(isDangerMenuItem({ label: 'Delete', styleClass: MENU_ITEM_DANGER_CLASS })).toBe(
            true
        );
    });

    it('is false for any other item', () => {
        expect(isDangerMenuItem({ label: 'Edit' })).toBe(false);
        expect(isDangerMenuItem({ label: 'Edit', styleClass: 'other' })).toBe(false);
    });
});
