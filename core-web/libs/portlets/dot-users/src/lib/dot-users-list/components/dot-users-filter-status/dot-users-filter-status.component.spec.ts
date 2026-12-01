import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { signal } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';
import { DotCurrentUser } from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotUsersFilterStatusComponent } from './dot-users-filter-status.component';

import { DotUsersListStore, DotUsersStatusFilter } from '../../store/dot-users-list.store';

const MESSAGES = {
    'users.filter.status': 'Status',
    'users.filter.status.all': 'All',
    'users.filter.status.active': 'Active',
    'users.filter.status.inactive': 'Inactive',
    'dot.common.remove': 'Remove'
};

const ADMIN_USER: DotCurrentUser = {
    admin: true,
    email: 'admin@dotcms.com',
    givenName: 'Admin',
    roleId: 'role-admin',
    surname: 'User',
    userId: 'dotcms.org.1',
    loginAs: false
};

describe('DotUsersFilterStatusComponent', () => {
    let spectator: Spectator<DotUsersFilterStatusComponent>;
    const statusFilter = signal<DotUsersStatusFilter>('');
    const loggedUser = signal<DotCurrentUser | null>(ADMIN_USER);

    const createComponent = createComponentFactory({
        component: DotUsersFilterStatusComponent,
        detectChanges: false,
        componentProviders: [
            mockProvider(DotUsersListStore, {
                statusFilter,
                setStatusFilter: vi.fn()
            })
        ],
        providers: [
            mockProvider(GlobalStore, { loggedUser }),
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService(MESSAGES)
            }
        ]
    });

    beforeEach(() => {
        // The store mock is shared by every test: clear its calls so none leaks into the next
        vi.clearAllMocks();
        statusFilter.set('');
        loggedUser.set(ADMIN_USER);
        spectator = createComponent();
        spectator.detectChanges();
    });

    describe('as a CMS Administrator', () => {
        it('should push the selected status to the store on change', () => {
            const store = spectator.inject(DotUsersListStore, true);

            // Simulate the listbox emitting "Inactive"
            spectator.component['$selectedValue'].set('inactive');
            spectator.component['onChange']();

            expect(store.setStatusFilter).toHaveBeenCalledWith('inactive');
        });

        it('should push "active" to the store and label the chip with Active', () => {
            const store = spectator.inject(DotUsersListStore, true);

            spectator.component['$selectedValue'].set('active');
            spectator.component['onChange']();
            statusFilter.set('active');
            spectator.detectChanges();

            expect(store.setStatusFilter).toHaveBeenCalledWith('active');
            expect(
                spectator
                    .query(byTestId('users-filter-status-chip'))
                    ?.querySelector('[data-testid="chip-values"]')?.textContent
            ).toContain('Active');
        });

        it('should label the chip with the store status and offer to remove it', () => {
            statusFilter.set('inactive');
            spectator.detectChanges();

            const chip = spectator.query(byTestId('users-filter-status-chip'));
            expect(chip?.querySelector('[data-testid="chip-values"]')?.textContent).toContain(
                'Inactive'
            );
            expect(chip?.querySelector('[data-testid="chip-remove"]')).toBeTruthy();
        });
    });

    describe('going back to All', () => {
        it('should offer All, Active and Inactive, in that order, from the message keys', () => {
            expect(spectator.component['options']).toEqual([
                { value: '', label: 'All' },
                { value: 'active', label: 'Active' },
                { value: 'inactive', label: 'Inactive' }
            ]);
        });

        it('should start on All with only the chip title and no remove button', () => {
            const chip = spectator.query(byTestId('users-filter-status-chip'));

            expect(spectator.component['$selectedValue']()).toBe('');
            expect(chip?.querySelector('[data-testid="chip-title"]')?.textContent).toContain(
                'Status'
            );
            expect(chip?.querySelector('[data-testid="chip-values"]')).toBeNull();
            expect(chip?.querySelector('[data-testid="chip-remove"]')).toBeNull();
        });

        it('should send an empty status to the store when All is chosen', () => {
            const store = spectator.inject(DotUsersListStore, true);
            statusFilter.set('inactive');
            spectator.detectChanges();

            spectator.component['$selectedValue'].set('');
            spectator.component['onChange']();

            expect(store.setStatusFilter).toHaveBeenCalledWith('');
        });

        it('should send an empty status to the store when the chip is removed', () => {
            const store = spectator.inject(DotUsersListStore, true);
            statusFilter.set('active');
            spectator.detectChanges();

            spectator.click(byTestId('chip-remove'));

            expect(store.setStatusFilter).toHaveBeenCalledWith('');
            expect(spectator.component['$selectedValue']()).toBe('');
        });
    });

    describe('visibility', () => {
        it('should render the chip for a CMS Administrator', () => {
            expect(spectator.query(byTestId('users-filter-status-chip'))).toBeTruthy();
        });

        it('should not render the chip for a user who is not a CMS Administrator', () => {
            loggedUser.set({ ...ADMIN_USER, admin: false });
            spectator.detectChanges();

            expect(spectator.query(byTestId('users-filter-status-chip'))).toBeNull();
        });

        it('should not render the chip while the logged user is unknown', () => {
            loggedUser.set(null);
            spectator.detectChanges();

            expect(spectator.query(byTestId('users-filter-status-chip'))).toBeNull();
        });
    });
});
