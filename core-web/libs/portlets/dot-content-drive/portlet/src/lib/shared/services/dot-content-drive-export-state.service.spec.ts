import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of, throwError } from 'rxjs';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { ApplicationRef } from '@angular/core';

import { DotPropertiesService } from '@dotcms/data-access';
import { FEATURE_FLAG_NOT_FOUND } from '@dotcms/dotcms-models';

import { DotContentDriveExportStateService } from './dot-content-drive-export-state.service';

import {
    EXPORT_DOWNLOAD_URL_LIFETIME,
    MAX_SELECTED_ITEMS_KEY,
    MAX_SELECTION_ITEMS
} from '../constants';

describe('DotContentDriveExportStateService', () => {
    let spectator: SpectatorService<DotContentDriveExportStateService>;

    const createService = createServiceFactory({
        service: DotContentDriveExportStateService,
        providers: [
            mockProvider(DotPropertiesService, {
                getKey: vi.fn().mockReturnValue(of(FEATURE_FLAG_NOT_FOUND))
            })
        ]
    });

    // The mock is shared by every test, so its call count must not carry over.
    afterEach(() => vi.clearAllMocks());

    /** Lets the configuration read the service starts settle. */
    const settle = () => spectator.inject(ApplicationRef).whenStable();

    describe('running flag', () => {
        it('should be true from start() until end()', () => {
            spectator = createService();

            expect(spectator.service.$exporting()).toBe(false);

            spectator.service.start();
            expect(spectator.service.$exporting()).toBe(true);

            spectator.service.end();
            expect(spectator.service.$exporting()).toBe(false);
        });
    });

    // FR-004a: every Export button asks the service for the limit, so one that appears later (the
    // selection block's, when a selection starts) starts from the configured value and not from
    // the default while its own request is pending.
    // The downloaded file is released here rather than by the button, so a download outlives the
    // button that started it and no timer is left with a component that is gone
    describe('releasing a downloaded file', () => {
        it('should release the file once the browser has had time to take it, not before', () => {
            spectator = createService();
            const original = URL.revokeObjectURL;
            const revokeObjectURL = vi.fn();
            URL.revokeObjectURL = revokeObjectURL;
            vi.useFakeTimers();

            try {
                spectator.service.releaseLater('blob:http://localhost/file');

                vi.advanceTimersByTime(EXPORT_DOWNLOAD_URL_LIFETIME - 1);
                expect(revokeObjectURL).not.toHaveBeenCalled();

                vi.advanceTimersByTime(1);
                expect(revokeObjectURL).toHaveBeenCalledWith('blob:http://localhost/file');
            } finally {
                vi.useRealTimers();
                URL.revokeObjectURL = original;
            }
        });
    });

    describe('selection limit', () => {
        it('should start from the default until the configuration answers', () => {
            spectator = createService();

            expect(spectator.service.$maxSelectedItems()).toBe(MAX_SELECTION_ITEMS);
        });

        it('should hold the configured number once the configuration answers', async () => {
            spectator = createService({
                providers: [
                    mockProvider(DotPropertiesService, {
                        getKey: vi.fn().mockReturnValue(of('5'))
                    })
                ]
            });

            await settle();

            expect(spectator.service.$maxSelectedItems()).toBe(5);
        });

        it('should read the configuration key once, however many times the limit is read', async () => {
            spectator = createService();
            const propertiesService = spectator.inject(DotPropertiesService);

            await settle();
            spectator.service.$maxSelectedItems();
            spectator.service.$maxSelectedItems();

            expect(propertiesService.getKey).toHaveBeenCalledTimes(1);
            expect(propertiesService.getKey).toHaveBeenCalledWith(MAX_SELECTED_ITEMS_KEY);
        });

        it('should fall back to the default when the configuration cannot be read', async () => {
            spectator = createService({
                providers: [
                    mockProvider(DotPropertiesService, {
                        getKey: vi.fn().mockReturnValue(throwError(() => new Error('offline')))
                    })
                ]
            });

            await settle();

            expect(spectator.service.$maxSelectedItems()).toBe(MAX_SELECTION_ITEMS);
        });

        it.each([
            { configured: FEATURE_FLAG_NOT_FOUND, reason: 'the key is not set' },
            { configured: '', reason: 'the value is empty' },
            { configured: '0', reason: 'the value is 0' },
            { configured: '-1', reason: 'the value is negative' },
            { configured: 'abc', reason: 'the value is not a number' }
        ])('should fall back to the default when $reason', async ({ configured }) => {
            spectator = createService({
                providers: [
                    mockProvider(DotPropertiesService, {
                        getKey: vi.fn().mockReturnValue(of(configured))
                    })
                ]
            });

            await settle();

            expect(spectator.service.$maxSelectedItems()).toBe(MAX_SELECTION_ITEMS);
        });
    });
});
