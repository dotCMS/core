import { MenuItem } from 'primeng/api';

import { MENU_ITEM_DANGER_CLASS } from '../dot-publishing-queue.constants';

/**
 * Whether a menu item destroys something, so its label shows in red.
 *
 * @param item the menu item
 * @returns `true` for an item styled as dangerous
 */
export function isDangerMenuItem(item: MenuItem): boolean {
    return item.styleClass === MENU_ITEM_DANGER_CLASS;
}
