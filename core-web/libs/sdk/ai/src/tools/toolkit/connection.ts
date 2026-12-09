import {
    createConnection,
    type DotCMSConnection,
    type DotCMSConnectionConfig
} from './connection-core';

import { NODE_PLATFORM } from '../../platform/node';

export {
    isDotCMSConnection,
    resolveConnection,
    type DotCMSConnection,
    type DotCMSConnectionConfig,
    type Resolvable
} from './connection-core';

/**
 * Describe the dotCMS instance and identity the tools act as.
 *
 * ```ts
 * const dotcms = dotcmsConnection({ url, token: () => secrets.get('dotcms') });
 * const tools = [searchTool(dotcms), pageVerifyTool(dotcms)];
 * ```
 *
 * Nothing is read, validated or fetched here — the values are resolved on each tool call.
 * The tools run their code in Node's (or Bun's) worker sandbox; `@dotcms/ai/browser` has its
 * own `dotcmsConnection` for a web page.
 */
export function dotcmsConnection(config: DotCMSConnectionConfig): DotCMSConnection {
    return createConnection(config, NODE_PLATFORM);
}
