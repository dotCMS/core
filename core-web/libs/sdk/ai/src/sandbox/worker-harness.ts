/**
 * The sandbox worker harness — the code that runs INSIDE the worker.
 *
 * It is identical for both backends (Node `worker_threads` and Bun Web Workers); the only
 * difference is the transport, so each backend prepends a tiny bootstrap that defines two
 * functions the harness calls — `__post(msg)` and `__onMessage(handler)` — and (for Node)
 * neutralizes `require`. Keeping the harness in ONE place means a protocol change (e.g. the
 * error round-tripping below) is written once, not copy-pasted into two ~150-line strings.
 *
 * Hoisted to a module constant (it is fully static) so it is not re-allocated per execution.
 */
const HARNESS_BODY = `
      // Block direct network access — all calls must go through adapters
      const __networkError = () => { throw new Error('Network access is disabled in sandbox'); };
      const __disableGlobalApi = (name) => {
        try {
          Object.defineProperty(globalThis, name, { value: __networkError, writable: false, configurable: false });
        } catch { /* ignore if already frozen */ }
      };
      __disableGlobalApi('fetch');
      __disableGlobalApi('XMLHttpRequest');
      __disableGlobalApi('WebSocket');
      __disableGlobalApi('EventSource');
      if (globalThis.navigator && typeof globalThis.navigator === 'object') {
        try {
          Object.defineProperty(globalThis.navigator, 'sendBeacon', { value: __networkError, writable: false, configurable: false });
        } catch { /* ignore */ }
      }

      // Clean process environment so sandboxed code cannot read host secrets.
      if (typeof process !== 'undefined') { process.env = {}; }

      const logs = [];
      const pendingCalls = new Map();
      let callId = 0;

      const console = {
        log: (...args) => logs.push(args.map(a => typeof a === 'object' ? JSON.stringify(a) : String(a)).join(' ')),
        warn: (...args) => logs.push('[WARN] ' + args.map(a => typeof a === 'object' ? JSON.stringify(a) : String(a)).join(' ')),
        error: (...args) => logs.push('[ERROR] ' + args.map(a => typeof a === 'object' ? JSON.stringify(a) : String(a)).join(' ')),
        info: (...args) => logs.push('[INFO] ' + args.map(a => typeof a === 'object' ? JSON.stringify(a) : String(a)).join(' ')),
      };
      globalThis.console = console;

      globalThis.pick = (arr, fields) => {
        if (!Array.isArray(arr)) return arr;
        return arr.map(item => {
          const result = {};
          for (const field of fields) {
            const parts = field.split('.');
            let value = item;
            let key = parts[parts.length - 1];
            for (const part of parts) value = value?.[part];
            result[key] = value;
          }
          return result;
        });
      };

      globalThis.table = (arr, maxRows = 10) => {
        if (!Array.isArray(arr) || arr.length === 0) return '(empty)';
        const items = arr.slice(0, maxRows);
        const keys = Object.keys(items[0]);
        const header = '| ' + keys.join(' | ') + ' |';
        const sep = '|' + keys.map(() => '---').join('|') + '|';
        const rows = items.map(item => '| ' + keys.map(k => String(item[k] ?? '')).join(' | ') + ' |');
        let result = [header, sep, ...rows].join('\\n');
        if (arr.length > maxRows) result += '\\n... +' + (arr.length - maxRows) + ' more rows';
        return result;
      };

      globalThis.count = (arr, field) => {
        if (!Array.isArray(arr)) return {};
        return arr.reduce((acc, item) => {
          const key = String(item[field] ?? 'unknown');
          acc[key] = (acc[key] || 0) + 1;
          return acc;
        }, {});
      };

      globalThis.sum = (arr, field) => {
        if (!Array.isArray(arr)) return 0;
        return arr.reduce((acc, item) => acc + (Number(item[field]) || 0), 0);
      };

      globalThis.first = (arr, n = 5) => {
        if (!Array.isArray(arr)) return arr;
        return arr.slice(0, n);
      };

      // Resolve OpenAPI $refs against spec.components.schemas, expanding nested refs up to
      // 'depth' levels. Beyond depth, { $ref } objects are left verbatim so the model can
      // resolve the next hop in a follow-up query (progressive disclosure). Only available in
      // the search sandbox, where the 'spec' global is injected.
      //
      // THREE bounds, not one. 'depth' alone was never sufficient: it is chosen by the model,
      // and asking for a bigger number is exactly what a model does when depth 2 looks
      // truncated. Expansion copies the whole target subtree per $ref hop with no memo, so
      // cost grows multiplicatively with fan-out — and the committed spec is NOT acyclic
      // (self-refs on FolderView/MultiPart/Permissionable, the BodyPart -> MultiPart ->
      // BodyPart cycle, and fan-out around 10 on PageView). resolveRef('PageView', 12) would
      // exhaust the worker's heap and get it killed, which the caller sees as an opaque
      // sandbox death with the accumulated logs lost. The formatSandboxResult cap does not
      // help: that applies to the result string, long after the graph is built in memory.
      globalThis.resolveRef = (schemaOrName, depth = 2) => {
        const MAX_DEPTH = 5;
        const MAX_NODES = 50000;
        const spec = globalThis.spec;
        const schemas = spec && spec.components && spec.components.schemas;
        if (!schemas) {
          throw new Error('resolveRef() needs the spec global (spec.components.schemas). It is only available in the search sandbox.');
        }
        // Clamped rather than rejected, and the clamp is self-evident in the output: an
        // unexpanded { $ref } is the same signal the model already follows for a deeper hop.
        const requested = Number(depth);
        const maxDepth = Math.max(0, Math.min(Number.isFinite(requested) ? requested : 2, MAX_DEPTH));
        let budget = MAX_NODES;
        const nameOf = (ref) => String(ref).split('/').pop();
        const expand = (node, d, path) => {
          if (--budget < 0) {
            throw new Error('resolveRef() expanded more than ' + MAX_NODES + ' nodes and was stopped before exhausting worker memory. Resolve a smaller schema, or use a lower depth and follow the remaining $refs in a second call.');
          }
          if (Array.isArray(node)) return node.map((item) => expand(item, d, path));
          if (!node || typeof node !== 'object') return node;
          if (typeof node.$ref === 'string') {
            if (d <= 0) return node;
            const name = nameOf(node.$ref);
            // Already on this branch's ancestry: expanding again would recurse forever on a
            // self-referential or mutually-referential schema. Leaving the $ref verbatim is
            // the same progressive-disclosure contract as running out of depth.
            if (path.indexOf(name) !== -1) return node;
            const target = schemas[name];
            if (!target) return node;
            return expand(target, d - 1, path.concat(name));
          }
          const out = {};
          for (const key of Object.keys(node)) out[key] = expand(node[key], d, path);
          return out;
        };
        if (typeof schemaOrName === 'string') {
          const name = nameOf(schemaOrName);
          const target = schemas[name];
          if (!target) {
            throw new Error('Unknown schema "' + schemaOrName + '". List names with Object.keys(spec.components.schemas).');
          }
          return expand(target, maxDepth, [name]);
        }
        return expand(schemaOrName, maxDepth, []);
      };

      __onMessage(async (msg) => {
        const { type, data } = msg;

        if (type === 'init') {
          const { variables, adapterMethods, globals } = data;

          for (const [key, value] of Object.entries(variables || {})) {
            globalThis[key] = value;
          }

          for (const [key, value] of Object.entries(globals || {})) {
            globalThis[key] = value;
          }

          globalThis.adapters = {};
          for (const [adapterName, methods] of Object.entries(adapterMethods)) {
            const adapterObj = {};
            for (const methodName of methods) {
              adapterObj[methodName] = async (...args) => {
                const id = ++callId;
                return new Promise((resolve, reject) => {
                  pendingCalls.set(id, { resolve, reject });
                  __post({
                    type: 'adapter_call',
                    adapter: adapterName,
                    method: methodName,
                    args,
                    id
                  });
                });
              };
            }
            globalThis.adapters[adapterName] = adapterObj;
            globalThis[adapterName] = adapterObj;
          }

          __post({ type: 'ready' });
        }

        else if (type === 'adapter_result') {
          const { id, result, error } = data;
          const pending = pendingCalls.get(id);
          if (pending) {
            pendingCalls.delete(id);
            if (error) {
              // 'error' is the serialized DotCMSError shape ({ name, code, message, detail }).
              // Rebuild a plain Error (class identity can't cross the boundary) but keep the
              // code/name/detail so model code can branch on them.
              const e = new Error(error.message);
              if (error.name) e.name = error.name;
              if (error.code) e.code = error.code;
              if (error.detail) e.detail = error.detail;
              pending.reject(e);
            }
            else pending.resolve(result);
          }
        }

        else if (type === 'execute') {
          try {
            // Block dynamic import() — \`require\` is already removed, but \`import('node:fs')\`
            // / \`import('node:net')\` would re-open filesystem/network access and bypass the
            // adapter boundary. This is a source-level guard (matches the "confinement for
            // trusted code generators" threat model; not hardened against deliberate obfuscation).
            if (/\\bimport\\s*\\(/.test(data.code)) {
              throw new Error('Dynamic import() is disabled in the sandbox; reach the host only through adapters.');
            }
            // The browser sandbox compiles the code into the worker script (its frame allows no
            // eval) and defines __dotcmsCompiled; Node and Bun compile it here.
            const fn = typeof globalThis.__dotcmsCompiled === 'function'
              ? globalThis.__dotcmsCompiled
              : new (Object.getPrototypeOf(async function(){}).constructor)(data.code);
            const result = await fn();
            __post({ type: 'result', success: true, value: result, logs });
          } catch (err) {
            __post({
              type: 'result',
              success: false,
              error: { name: err.name, message: err.message, code: err.code, detail: err.detail, stack: err.stack },
              logs
            });
          }
        }
      });
`;

/**
 * Build the full worker source for a backend. `bootstrap` defines `__post` / `__onMessage`
 * (and, on Node, neutralizes `require`) before the shared harness body runs.
 */
function buildWorkerSource(bootstrap: string): string {
    return `${bootstrap}\n${HARNESS_BODY}`;
}

/** Node `worker_threads` bootstrap: transport via `parentPort`, plus `require` removal. */
const NODE_WORKER_CODE = buildWorkerSource(`
      const { parentPort } = require('worker_threads');
      const __post = (m) => parentPort.postMessage(m);
      const __onMessage = (handler) => parentPort.on('message', handler);
      try {
        Object.defineProperty(globalThis, 'require', { value: undefined, writable: false, configurable: false });
      } catch { /* ignore */ }
`);

/** Bun / Web Worker bootstrap: transport via `self`. */
const BUN_WORKER_CODE = buildWorkerSource(`
      const __post = (m) => self.postMessage(m);
      const __onMessage = (handler) => { self.onmessage = (event) => handler(event.data); };
      try {
        Object.defineProperty(globalThis, 'require', { value: undefined, writable: false, configurable: false });
      } catch { /* ignore */ }
`);

/**
 * Browser Web Worker bootstrap: transport via `self`, and every API a browser worker could reach
 * the network or another context with taken away before the code runs.
 *
 * This list is the second layer, not the boundary. The boundary is the frame the worker runs in
 * (`frame-channel.ts`): an opaque origin with no cookie, under a policy that denies all network.
 * Taking the APIs away as well means a gap in one layer is not a way out: a nested `Worker` or
 * `SharedWorker` would start with clean globals, `caches.add` and `importScripts` fetch, and
 * `BroadcastChannel` reaches other contexts. Each is replaced by a getter that throws, on the
 * object and on any prototype that holds it, so neither assignment nor a prototype's descriptor
 * brings it back.
 */
const WEB_WORKER_CODE = buildWorkerSource(`
      const __post = (m) => self.postMessage(m);
      const __onMessage = (handler) => { self.onmessage = (event) => handler(event.data); };
      // Second layer (see the comment on WEB_WORKER_CODE): the frame is the boundary.
      const __remove = (target, name) => {
        const blocked = function () {
          throw new Error(name + ' is disabled in the sandbox; reach the host only through adapters.');
        };
        for (let level = target; level && level !== Object.prototype; level = Object.getPrototypeOf(level)) {
          if (level !== target && !Object.prototype.hasOwnProperty.call(level, name)) continue;
          try {
            Object.defineProperty(level, name, { get: blocked, set: blocked, configurable: false });
          } catch { /* a non-configurable property stays as the browser made it */ }
        }
      };
      for (const name of ['Worker', 'SharedWorker', 'caches', 'indexedDB', 'BroadcastChannel',
        'WebSocket', 'WebTransport', 'EventSource', 'XMLHttpRequest', 'fetch', 'importScripts']) {
        __remove(globalThis, name);
      }
      if (globalThis.navigator && typeof globalThis.navigator === 'object') {
        __remove(globalThis.navigator, 'sendBeacon');
        __remove(globalThis.navigator, 'serviceWorker');
      }
      // No string becomes code (the frame's policy refuses eval too): the model's code is
      // compiled into this script, so nothing here needs eval, Function or a timer string.
      __remove(globalThis, 'eval');
      __remove(globalThis, 'Function');
      for (const fn of [function () {}, async function () {}, function* () {}, async function* () {}]) {
        __remove(Object.getPrototypeOf(fn), 'constructor');
      }
      for (const name of ['setTimeout', 'setInterval']) {
        const timer = globalThis[name];
        if (typeof timer !== 'function') continue;
        try {
          Object.defineProperty(globalThis, name, {
            value: (callback, ...rest) => {
              if (typeof callback !== 'function') {
                throw new Error(name + ' with a string is disabled in the sandbox; pass a function.');
              }
              return timer(callback, ...rest);
            },
            writable: false,
            configurable: false
          });
        } catch { /* ignore */ }
      }
`);

/**
 * Default per-execution resource caps, shared by both backends so a runaway/ballooning
 * script can't exhaust the host. (Node applies these via `worker_threads.resourceLimits`;
 * Bun applies what its Worker supports.)
 */
export const DEFAULT_RESOURCE_LIMITS = {
    maxOldGenerationSizeMb: 256,
    maxYoungGenerationSizeMb: 32,
    stackSizeMb: 4
} as const;

export { NODE_WORKER_CODE, BUN_WORKER_CODE, WEB_WORKER_CODE };
