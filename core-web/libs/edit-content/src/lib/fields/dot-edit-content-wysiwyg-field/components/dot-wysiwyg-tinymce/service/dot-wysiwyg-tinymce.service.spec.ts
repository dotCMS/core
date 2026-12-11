import { HttpMethod } from '@openng/spectator';
import { createHttpFactory, SpectatorHttp } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { CONFIG_PATH, DotWysiwygTinymceService } from './dot-wysiwyg-tinymce.service';

describe('DotWysiwygTinyceService', () => {
    let spectator: SpectatorHttp<DotWysiwygTinymceService>;
    const createHttp = createHttpFactory(DotWysiwygTinymceService);

    beforeEach(() => (spectator = createHttp()));

    it('should do the configuration healthcheck', () => {
        spectator.service.getProps().subscribe();
        spectator.expectOne(`${CONFIG_PATH}/tinymceprops`, HttpMethod.GET);
    });

    it('should return null when the instance has no get.vtl (404)', () => {
        const next = vi.fn();
        spectator.service.getProps().subscribe(next);

        spectator.expectOne(`${CONFIG_PATH}/tinymceprops`, HttpMethod.GET).flush(null, {
            status: 404,
            statusText: 'Not Found'
        });

        expect(next).toHaveBeenCalledExactlyOnceWith(null);
    });

    it('should error when the request fails for any other reason', () => {
        const error = vi.fn();
        spectator.service.getProps().subscribe({ error });

        spectator.expectOne(`${CONFIG_PATH}/tinymceprops`, HttpMethod.GET).flush(null, {
            status: 500,
            statusText: 'Server Error'
        });

        expect(error).toHaveBeenCalledTimes(1);
    });
});
