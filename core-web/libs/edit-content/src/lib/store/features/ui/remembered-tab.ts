import { Tab } from '../../../models/dot-edit-content-form.interface';
import { RememberedTab } from '../../../models/dot-edit-content.model';

/** The tab to show and the tab to remember, as one patch for the store. */
export interface TabSelection {
    activeTab: number;
    lastTab: RememberedTab | null;
}

/**
 * Builds the remembered tab for a contentlet shown on `index`.
 *
 * @param tabs The content type's tabs.
 * @param identifier The contentlet's identifier.
 * @param index The tab shown.
 * @returns The tab to remember, or `null` when `index` is not one of `tabs`.
 */
export function rememberTab(tabs: Tab[], identifier: string, index: number): RememberedTab | null {
    const tab = tabs[index];

    return tab ? { identifier, title: tab.title, index } : null;
}

/**
 * Finds the current position of a remembered tab: its old index when the title still matches
 * there, otherwise the first tab with that title (the tabs were reordered).
 *
 * @param tabs The content type's tabs now.
 * @param remembered The remembered tab.
 * @returns The tab's index, or -1 when the content type no longer has it.
 */
function findRememberedTab(tabs: Tab[], remembered: RememberedTab): number {
    if (tabs[remembered.index]?.title === remembered.title) {
        return remembered.index;
    }

    return tabs.findIndex((tab) => tab.title === remembered.title);
}

/**
 * Picks the tab an existing contentlet opens on when it lands in the editor (#38858).
 *
 * - The same item reloading in place (a save, a Move, a first save of new content, a switch to
 *   a translated locale) keeps the tab shown, when it still exists.
 * - Reopening the contentlet just closed opens the tab it was closed on, when it still exists.
 * - Anything else opens the first tab, and the remembered tab now points at it, which also
 *   forgets a remembered tab the content type no longer has.
 *
 * @param tabs The tabs of the content type that just loaded.
 * @param identifier The identifier of the contentlet that just loaded.
 * @param shownTab The tab shown now when the same item reloads in place, otherwise `null`.
 * @param lastTab The remembered tab from sessionStorage.
 * @returns The tab to show and the tab to remember.
 */
export function resolveTabOnLoad(
    tabs: Tab[],
    identifier: string,
    shownTab: number | null,
    lastTab: RememberedTab | null
): TabSelection {
    let activeTab = 0;

    if (shownTab !== null && shownTab < tabs.length) {
        activeTab = shownTab;
    } else if (lastTab?.identifier === identifier) {
        activeTab = Math.max(findRememberedTab(tabs, lastTab), 0);
    }

    return { activeTab, lastTab: rememberTab(tabs, identifier, activeTab) };
}
