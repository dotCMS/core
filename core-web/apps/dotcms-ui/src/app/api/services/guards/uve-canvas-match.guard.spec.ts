import { firstValueFrom, Observable, of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { TestBed } from '@angular/core/testing';

import { DotPropertiesService } from '@dotcms/data-access';
import { FeaturedFlags } from '@dotcms/dotcms-models';

import { uveCanvasMatchGuard } from './uve-canvas-match.guard';

describe('uveCanvasMatchGuard', () => {
    const getFeatureFlag = vi.fn();

    const matches = () =>
        TestBed.runInInjectionContext(() =>
            firstValueFrom(
                uveCanvasMatchGuard(
                    {},
                    [],
                    {} as Parameters<typeof uveCanvasMatchGuard>[2]
                ) as Observable<boolean>
            )
        );

    beforeEach(() => {
        TestBed.configureTestingModule({
            providers: [{ provide: DotPropertiesService, useValue: { getFeatureFlag } }]
        });
    });

    it.each([true, false])('should follow the feature flag (%s)', async (flag) => {
        getFeatureFlag.mockReturnValue(of(flag));

        expect(await matches()).toBe(flag);
        expect(getFeatureFlag).toHaveBeenCalledWith(FeaturedFlags.FEATURE_FLAG_UVE_CANVAS);
    });

    it('should leave the editor as it is when the flag cannot be read', async () => {
        getFeatureFlag.mockReturnValue(throwError(() => new Error('offline')));

        expect(await matches()).toBe(false);
    });
});
