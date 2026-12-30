import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { signal } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';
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

describe('DotUsersFilterStatusComponent', () => {
    let spectator: Spectator<DotUsersFilterStatusComponent>;
    const statusFilter = signal<DotUsersStatusFilter>('');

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
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService(MESSAGES)
            }
        ]
    });

    /**
     * Opens the chip's popover and clicks the option with the given label,
     * the way a user picks a status, so the listbox bindings are exercised.
     */
    const pickOption = (label: string) => {
        spectator.click(byTestId('users-filter-status-chip'));
        spectator.detectChanges();
        const option = spectator
            .queryAll(byTestId('users-filter-status-item'), { root: true })
            .find((item) => item.textContent?.trim() === label);
        expect(option).toBeTruthy();
        spectator.click(option as HTMLElement);
        spectator.detectChanges();
    };

    const chipValues = () =>
        spectator
            .query(byTestId('users-filter-status-chip'))
            ?.querySelector('[data-testid="chip-values"]')?.textContent;

    beforeEach(() => {
        // The store mock is shared by every test: clear its calls so none leaks into the next
        vi.clearAllMocks();
        statusFilter.set('');
        spectator = createComponent();
        spectator.detectChanges();
    });

    it('should render the chip', () => {
        expect(spectator.query(byTestId('users-filter-status-chip'))).toBeTruthy();
    });

    describe('choosing a status', () => {
        it('should send the clicked option to the store', () => {
            const store = spectator.inject(DotUsersListStore, true);

            pickOption('Inactive');

            expect(store.setStatusFilter).toHaveBeenCalledWith('inactive');
        });

        it('should label the chip with Active when the store holds it', () => {
            statusFilter.set('active');
            spectator.detectChanges();

            expect(chipValues()).toContain('Active');
        });

        it('should label the chip with the store status and offer to remove it', () => {
            statusFilter.set('inactive');
            spectator.detectChanges();

            const chip = spectator.query(byTestId('users-filter-status-chip'));
            expect(chipValues()).toContain('Inactive');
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

        it('should send an empty status to the store when All is clicked', () => {
            const store = spectator.inject(DotUsersListStore, true);
            statusFilter.set('inactive');
            spectator.detectChanges();

            pickOption('All');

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
});
