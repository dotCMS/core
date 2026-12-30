/**
 * The spec transform, for the build script and its spec. It lives in `src/spec/transform.ts`
 * because the package ships it: `loadLiveSpec` filters a live instance's spec with the same
 * rules the build applies to the committed one.
 */
export {
    ALLOWED_PREFIXES,
    EXCLUDED_PATTERNS,
    isWhitelistedPath,
    matchesPattern,
    normalizeApiPrefix,
    transformSpec,
    type TransformResult,
    type TransformStats
} from '../src/spec/transform';
