import { vi } from 'vitest';

import { DotUploadService } from './dot-upload.service';

describe('DotUploadService', () => {
    let service: DotUploadService;
    const originalFetch = global.fetch;

    const respondWith = (status: number, body: unknown) =>
        (global.fetch = vi.fn().mockResolvedValue({
            status,
            json: () => Promise.resolve(body)
        }) as unknown as typeof fetch);

    beforeEach(() => {
        service = new DotUploadService();
    });

    afterEach(() => {
        global.fetch = originalFetch;
    });

    describe('when the server rejects a file', () => {
        it('should reject with the server message', async () => {
            respondWith(400, { message: 'File name not allowed' });

            await expect(
                service.uploadFile({ file: new File([''], 'page.html') })
            ).rejects.toMatchObject({ message: 'File name not allowed' });
        });
    });

    describe('when the server rejects a URL', () => {
        it('should reject with the server message', async () => {
            respondWith(400, { message: 'Invalid url' });

            await expect(
                service.uploadFile({ file: 'https://example.com/x.png' })
            ).rejects.toMatchObject({ message: 'Invalid url' });
        });
    });
});
