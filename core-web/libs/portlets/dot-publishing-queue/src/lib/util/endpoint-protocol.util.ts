import { DotEndpointProtocol } from '@dotcms/dotcms-models';

/**
 * Whether an endpoint type is a dotCMS receiver (HTTP or HTTPS), which has an address, a port and
 * a token, answers status checks and can run an integrity check. The static types have none of it.
 *
 * @param protocol the endpoint type
 * @returns `true` for a dotCMS receiver
 */
export function isDotCMSReceiver(protocol: DotEndpointProtocol | null | undefined): boolean {
    return protocol === DotEndpointProtocol.HTTP || protocol === DotEndpointProtocol.HTTPS;
}
