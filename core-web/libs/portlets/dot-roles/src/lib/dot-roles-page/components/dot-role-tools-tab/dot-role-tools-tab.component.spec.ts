import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { Mock, vi } from 'vitest';

import { CUSTOM_ELEMENTS_SCHEMA } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotRoleToolsTabComponent } from './dot-role-tools-tab.component';

import { DotRoleToolGroupRow } from '../../../models/dot-roles.models';
import { DotRolesStore } from '../../store/dot-roles.store';

const MESSAGES = {
    'roles.tools.column.group': 'Tool Group',
    'roles.tools.column.included': 'Included Tools',
    'roles.tools.empty': 'No tool groups',
    'roles.tools.cannot-edit': 'Cannot edit',
    'roles.error.load-failed': 'Failed'
};

const SELECTED_ROLE_ID = 'r-categories';

const row = (overrides: Partial<DotRoleToolGroupRow> = {}): DotRoleToolGroupRow => ({
    id: 'tg-1',
    name: 'Site',
    granted: true,
    ...overrides
});

describe('DotRoleToolsTabComponent', () => {
    let spectator: Spectator<DotRoleToolsTabComponent>;

    const createComponent = createComponentFactory({
        component: DotRoleToolsTabComponent,
        schemas: [CUSTOM_ELEMENTS_SCHEMA],
        detectChanges: false,
        componentProviders: [
            mockProvider(DotRolesStore, {
                toolGroups: vi.fn().mockReturnValue([]),
                toolGroupsStatus: vi.fn().mockReturnValue('LOADED'),
                toolGroupsSaving: vi.fn().mockReturnValue(false),
                selectedRoleStatus: vi.fn().mockReturnValue('LOADED'),
                selectedRoleId: vi.fn().mockReturnValue(SELECTED_ROLE_ID),
                canEditRoleLayouts: vi.fn().mockReturnValue(true),
                saveToolGroups: vi.fn().mockResolvedValue(true)
            })
        ],
        providers: [{ provide: DotMessageService, useValue: new MockDotMessageService(MESSAGES) }]
    });

    const store = () => spectator.inject(DotRolesStore, true);

    beforeEach(() => {
        spectator = createComponent();
        // `mockProvider` builds its vi.fn()s once, at factory scope, so a
        // `mockReturnValue` in one test leaks into the next. Re-seed the
        // defaults here and let each test override what it needs.
        (store().toolGroups as Mock).mockReturnValue([]);
        (store().toolGroupsStatus as Mock).mockReturnValue('LOADED');
        (store().toolGroupsSaving as Mock).mockReturnValue(false);
        (store().selectedRoleStatus as Mock).mockReturnValue('LOADED');
        (store().selectedRoleId as Mock).mockReturnValue(SELECTED_ROLE_ID);
        (store().canEditRoleLayouts as Mock).mockReturnValue(true);
        (store().saveToolGroups as Mock).mockClear();
    });

    describe('row identity across the post-save reconcile', () => {
        it('keeps the same <tr> when the reconcile rebuilds the row objects', () => {
            (store().toolGroups as Mock).mockReturnValue([row()]);
            spectator.detectChanges();

            const before = spectator.query(byTestId('tool-group-row-tg-1'));
            expect(before).toBeTruthy();

            // What the silent reconcile after a save does: same data, brand
            // new object references. With PrimeNG's default identity
            // `rowTrackBy` this tears the row down and rebuilds the
            // checkbox — the blink.
            (store().toolGroups as Mock).mockReturnValue([row()]);
            spectator.detectChanges();

            expect(spectator.query(byTestId('tool-group-row-tg-1'))).toBe(before);
        });
    });

    it('renders the empty state when the catalog is empty', () => {
        spectator.detectChanges();

        expect(spectator.query(byTestId('tools-empty'))).toBeTruthy();
        expect(spectator.query(byTestId('tools-table'))).toBeNull();
    });

    it('renders the skeleton while loading', () => {
        (store().toolGroupsStatus as Mock).mockReturnValue('LOADING');
        spectator.detectChanges();

        expect(spectator.query(byTestId('tools-loading-skeleton'))).toBeTruthy();
    });

    it('renders the error state', () => {
        (store().toolGroupsStatus as Mock).mockReturnValue('ERROR');
        spectator.detectChanges();

        expect(spectator.query(byTestId('tools-error'))).toBeTruthy();
    });

    it('shows the cannot-edit notice when the role blocks layout edits', () => {
        (store().canEditRoleLayouts as Mock).mockReturnValue(false);
        spectator.detectChanges();

        expect(spectator.query(byTestId('cannot-edit-notice'))).toBeTruthy();
    });

    describe('included tools column', () => {
        const included = (titles?: string[]) =>
            (
                spectator.component as unknown as {
                    includedTools: (g: DotRoleToolGroupRow) => string;
                }
            ).includedTools(row({ portletTitles: titles }));

        it('joins every title when there are four or fewer', () => {
            expect(included(['Pages', 'Browser', 'Templates'])).toBe('Pages, Browser, Templates');
        });

        it('collapses the tail into "and N more..." past four', () => {
            expect(included(['Pages', 'Browser', 'Templates', 'Containers', 'Menus'])).toBe(
                'Pages, Browser, Templates, Containers and 1 more...'
            );
        });

        it('recovers a readable name when the portlet title came back untranslated', () => {
            // LanguageUtil.get returns the key itself when a portlet has no
            // title translation, which is what custom portlets hit.
            expect(
                included([
                    'com.dotcms.repackage.javax.portlet.title.c_Blog-Entries',
                    'com.dotcms.repackage.javax.portlet.title.c_Activities'
                ])
            ).toBe('Blog Entries, Activities');
        });

        it('leaves an already-translated title untouched', () => {
            expect(included(['Pages', 'Browser'])).toBe('Pages, Browser');
        });

        it('renders nothing for a group with no portlets', () => {
            expect(included([])).toBe('');
            expect(included(undefined)).toBe('');
        });
    });

    describe('locking', () => {
        // Tool groups are not inherited, so every row is the selected role's
        // own grant or no grant at all: nothing is locked because of an
        // ancestor. Only the role's own flag and a save in flight lock rows.
        const isLocked = (group: DotRoleToolGroupRow) =>
            (
                spectator.component as unknown as {
                    isLocked: (g: DotRoleToolGroupRow) => boolean;
                }
            ).isLocked(group);

        it('leaves a granted row editable', () => {
            (store().toolGroups as Mock).mockReturnValue([row()]);
            spectator.detectChanges();

            expect(isLocked(row())).toBe(false);
        });

        it('leaves a row the role does not have editable', () => {
            const ungranted = row({ granted: false });
            (store().toolGroups as Mock).mockReturnValue([ungranted]);
            spectator.detectChanges();

            expect(isLocked(ungranted)).toBe(false);
        });

        it('locks every row while a save is in flight', () => {
            (store().toolGroupsSaving as Mock).mockReturnValue(true);
            spectator.detectChanges();

            expect(isLocked(row())).toBe(true);
            expect(isLocked(row({ granted: false }))).toBe(true);
        });

        it('locks every row when the role does not allow editing its tool groups', () => {
            (store().canEditRoleLayouts as Mock).mockReturnValue(false);
            spectator.detectChanges();

            expect(isLocked(row())).toBe(true);
            expect(isLocked(row({ granted: false }))).toBe(true);
        });
    });

    describe('columns', () => {
        it('has no Granted From column: every granted row belongs to the selected role', () => {
            (store().toolGroups as Mock).mockReturnValue([row(), row({ id: 'tg-2' })]);
            spectator.detectChanges();

            const table = spectator.query(byTestId('tools-table'));
            expect(table?.querySelectorAll('th').length).toBe(3);
            expect(table?.textContent).not.toContain('Granted From');
            expect(table?.querySelector('p-tag')).toBeNull();
        });
    });

    describe('toggling', () => {
        const toggle = (group: DotRoleToolGroupRow, checked: boolean) =>
            (
                spectator.component as unknown as {
                    onToggle: (g: DotRoleToolGroupRow, c: boolean) => void;
                }
            ).onToggle(group, checked);

        it('sends every granted group plus the newly checked one', () => {
            const granted = row({ id: 'tg-1' });
            const ungranted = row({ id: 'tg-2', granted: false });
            (store().toolGroups as Mock).mockReturnValue([granted, ungranted]);
            spectator.detectChanges();

            toggle(ungranted, true);

            expect(store().saveToolGroups).toHaveBeenCalledWith(['tg-1', 'tg-2']);
        });

        it('drops the unchecked group from the set', () => {
            const a = row({ id: 'tg-1' });
            const b = row({ id: 'tg-2' });
            (store().toolGroups as Mock).mockReturnValue([a, b]);
            spectator.detectChanges();

            toggle(a, false);

            expect(store().saveToolGroups).toHaveBeenCalledWith(['tg-2']);
        });

        it('leaves out the groups the role does not have', () => {
            const granted = row({ id: 'tg-1' });
            const ungranted = row({ id: 'tg-2', granted: false });
            const checked = row({ id: 'tg-3', granted: false });
            (store().toolGroups as Mock).mockReturnValue([granted, ungranted, checked]);
            spectator.detectChanges();

            toggle(checked, true);

            expect(store().saveToolGroups).toHaveBeenCalledWith(['tg-1', 'tg-3']);
        });
    });
});
