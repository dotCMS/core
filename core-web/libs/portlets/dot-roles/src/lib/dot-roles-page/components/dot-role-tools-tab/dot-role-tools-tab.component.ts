import { Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { CheckboxModule } from 'primeng/checkbox';
import { SkeletonModule } from 'primeng/skeleton';
import { TableModule } from 'primeng/table';

import { DotMessageService } from '@dotcms/data-access';
import { DotEmptyContainerComponent, DotMessagePipe, PrincipalConfiguration } from '@dotcms/ui';

import { DotRoleToolGroupRow } from '../../../models/dot-roles.models';
import { DotRolesStore } from '../../store/dot-roles.store';

/**
 * How many portlet titles the Included Tools column spells out before
 * collapsing the rest into "and N more...". Four keeps the cell on one line at
 * the narrowest supported panel width.
 */
const INCLUDED_TOOLS_PREVIEW = 4;

/**
 * `getPorletTitlesFromLayout` resolves each portlet title through
 * `LanguageUtil.get(...)`, which returns the KEY itself when no translation
 * exists — so custom portlets come back as the raw
 * `com.dotcms.repackage.javax.portlet.title.c_Activities` rather than
 * "Activities". Recover a readable label from the key instead of printing it.
 */
const PORTLET_TITLE_KEY_PREFIX = 'com.dotcms.repackage.javax.portlet.title.';

function toReadableToolName(title: string): string {
    if (!title.startsWith(PORTLET_TITLE_KEY_PREFIX)) {
        return title;
    }

    // `c_Blog-Entries` -> `Blog Entries`. The `c_` marks a custom portlet and
    // carries no meaning for the reader.
    return title
        .slice(PORTLET_TITLE_KEY_PREFIX.length)
        .replace(/^c_/, '')
        .replace(/[-_]+/g, ' ')
        .trim();
}

/**
 * Tools tab — grant / revoke tool groups on the selected role.
 *
 * Deliberately narrower than the legacy Dojo screen: it lists the tool groups
 * and toggles which ones the role gets. Creating, editing and deleting tool
 * groups is not here — those have no v1 endpoints (only `RoleAjax` DWR) and
 * belong to a dedicated Tools portlet.
 */
@Component({
    selector: 'dot-role-tools-tab',
    imports: [
        FormsModule,
        CheckboxModule,
        TableModule,
        SkeletonModule,
        DotMessagePipe,
        DotEmptyContainerComponent
    ],
    templateUrl: './dot-role-tools-tab.component.html',
    host: { class: 'block h-full' }
})
export class DotRoleToolsTabComponent {
    protected readonly store = inject(DotRolesStore);
    readonly #messageService = inject(DotMessageService);

    protected readonly $emptyToolGroupsConfig = computed<PrincipalConfiguration>(() => ({
        title: this.#messageService.get('roles.tools.empty'),
        icon: 'construction',
        iconStyle: 'material-symbols-rounded'
    }));

    /**
     * The role's grants. This is what gets POSTed on every toggle, since the
     * endpoint is a full replace.
     */
    protected readonly $grantedIds = computed(() =>
        this.store
            .toolGroups()
            .filter((group) => group.granted)
            .map((group) => group.id)
    );

    // PrimeNG's default `rowTrackBy` is object identity, so the reconcile
    // that follows a save — which rebuilds every row object — makes Angular
    // destroy and re-create each `<tr>`, and with it the `p-checkbox`. That
    // re-creation is the visible blink on the boxes the admin just ticked.
    // Tracking by id lets Angular patch the existing rows in place instead.
    protected readonly trackByGroupId = (_index: number, group: DotRoleToolGroupRow): string =>
        group.id;

    /**
     * Whether a row's checkbox is disabled. Every row is the role's own grant
     * or no grant at all, so only the role's flag and a save in flight lock
     * it; the group itself never does.
     *
     * @param _group the row being rendered; kept so the template reads per row
     * @returns true when the checkbox must not be toggled
     */
    protected isLocked(_group: DotRoleToolGroupRow): boolean {
        return !this.store.canEditRoleLayouts() || this.store.toolGroupsSaving();
    }

    protected includedTools(group: DotRoleToolGroupRow): string {
        const titles = (group.portletTitles ?? []).filter(Boolean).map(toReadableToolName);
        if (titles.length === 0) {
            return '';
        }
        if (titles.length <= INCLUDED_TOOLS_PREVIEW) {
            return titles.join(', ');
        }

        const shown = titles.slice(0, INCLUDED_TOOLS_PREVIEW).join(', ');

        return `${shown} and ${titles.length - INCLUDED_TOOLS_PREVIEW} more...`;
    }

    /**
     * Saves the role's grants with the toggled group added or removed.
     *
     * @param group the row whose checkbox changed
     * @param checked the checkbox's new value
     */
    protected onToggle(group: DotRoleToolGroupRow, checked: boolean): void {
        const current = new Set(this.$grantedIds());
        if (checked) {
            current.add(group.id);
        } else {
            current.delete(group.id);
        }

        this.store.saveToolGroups(Array.from(current));
    }
}
