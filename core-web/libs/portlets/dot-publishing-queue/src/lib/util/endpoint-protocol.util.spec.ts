import { DotEndpointProtocol } from '@dotcms/dotcms-models';

import { isDotCMSReceiver } from './endpoint-protocol.util';

describe('isDotCMSReceiver', () => {
    it.each([DotEndpointProtocol.HTTP, DotEndpointProtocol.HTTPS])('is true for %s', (protocol) => {
        expect(isDotCMSReceiver(protocol)).toBe(true);
    });

    it.each([DotEndpointProtocol.AWS_S3, DotEndpointProtocol.STATIC, null, undefined])(
        'is false for %s',
        (protocol) => {
            expect(isDotCMSReceiver(protocol)).toBe(false);
        }
    );
});
