# dotAI Request Limits

The dotAI REST endpoints call a paid model provider. Without limits, one user looping requests, or one stolen API token, can run up the provider bill and tie up threads other users need. dotCMS applies three limits to these endpoints, plus a switch for the two per-user ones. All are on by default and can be changed without a restart.

Code: `com.dotcms.ai.ratelimit` (`AiRequestLimits` is the entry point the resources call). Issue: [#37155](https://github.com/dotCMS/core/issues/37155).

## The limits

| Limit | Applies to | Setting | Default |
|---|---|---|---|
| Request rate | each user | `DOT_AI_RATE_LIMIT_REQUESTS_PER_MINUTE` | `60` |
| Requests running at once | each user | `DOT_AI_RATE_LIMIT_MAX_RUNNING` | `5` |
| Per-user limits on/off | — | `DOT_AI_RATE_LIMIT_ENABLED` | `true` |
| Streamed answers running at once | the whole node | `DOT_INFERENCE_MAX_CONCURRENT_STREAMS` | `50` |

- **Rate.** A user who has been idle can send up to N requests at once. After that, one more becomes available every 60 ÷ N seconds, up to N. All covered endpoints share one budget per user.
- **Running at once.** A streamed answer counts as running until it ends, however it ends: normally, with an error, because the client left, or because it was never written.
- **On/off.** Turns off only the two per-user limits. The node stream ceiling always applies.
- **Stream ceiling.** The existing inference setting. It now counts streamed answers from both endpoint families together. `0` refuses every stream.

Settings are server configuration (environment variables or the system table), not per-site dotAI App settings. A numeric setting that is not a usable whole number falls back to its default, with a warning logged at most once a minute.

## Covered endpoints

| Endpoint | Methods |
|---|---|
| `/api/v1/ai/completions` (streamed and whole) | POST |
| `/api/v1/ai/completions/rawPrompt` (streamed and whole) | POST |
| `/api/v1/ai/text/generate` | GET, POST |
| `/api/v1/ai/image/generate` | GET, POST |
| `/api/v1/ai/search` | GET, POST |
| `/api/v1/ai/search/related` | GET, POST |
| `/api/inference/v1/chat/completions` (streamed and whole) | POST |
| `/api/inference/v1/embeddings` | POST |
| `/api/inference/v1/images/generations` | POST |

Not covered: `GET /api/inference/v1/models`, the `/test` probes, `GET`/`PUT /api/v1/ai/completions/config`, the admin-only `POST /api/v1/ai/embeddings` and `POST /api/v1/ai/providers/test/{capability}`, and the `$ai` viewtools.

## What counts

- Every signed-in request to a covered endpoint uses one unit of the rate, whatever its outcome, including bad input and provider errors.
- A request to `/api/inference/v1/images/generations` uses one unit per image it asks for. A request for more images than the rate N can never fit and gets `400` naming `n`. A request the endpoint refuses for its image count uses at most the per-request image ceiling (`DOT_INFERENCE_MAX_IMAGES_PER_REQUEST`), so a typo in `n` cannot drain the budget.
- A request refused by the rate or the running cap uses no units, so a client that keeps retrying is not locked out for longer.
- A stream refused by the node ceiling has already used its unit and keeps it used.
- No refused request holds a running slot or a stream slot.
- Administrators are limited like everyone else. A stolen admin token spends money too.
- Anonymous callers get `401` before any of this, and are not counted.

## Refusals

Every refusal says how long to wait in a `Retry-After` header (whole seconds):

| Refused by | Status | `Retry-After` |
|---|---|---|
| Per-user rate | `429` | seconds until the user has enough budget for this request, at least 1 |
| Per-user running cap | `429` | `5` |
| Node stream ceiling | `429` | `5` |

The body follows each family's existing shape: `{"error": "<message>"}` on `/api/v1/ai/*`, and `{"error": {"type": "rate_limit_error", ...}}` on `/api/inference/v1/*` (see [Inference API](INFERENCE_API.md#errors)).

Refusals are logged with the endpoint and the user id: at most once a minute per user at warning level (once a minute per node for the stream ceiling), and every refusal at debug level. The prompt and request body are never logged.

## Counted per node

Counts live in memory on each node and start from zero on restart. In a cluster of N nodes behind a load balancer, a user can reach up to N times the configured limits. Memory grows only with recently active users; a user's counts are dropped once they are idle, never while they have requests running.

## Relation to the instance-wide limiter

The instance-wide request-cost limiter (`RATE_LIMIT_*` settings, off by default) is unchanged. Each allowed `/api/v1/ai/*` request is now charged on it once, at the `HTTP_FETCH` price the `/api/inference/v1/*` endpoints already use, so an operator who turns that limiter on sees AI calls in it. Refused and anonymous requests are not charged.

## What stays the customer's responsibility

- **Choose limits that suit your usage.** The defaults suit people working in the editor. An application that calls with **one token on behalf of many visitors** (for example a headless site using the dotCMS JS SDK, or a server-side app on the inference endpoints) shares one user's budget: raise the limits, or turn the per-user limits off and rely on the stream ceiling and your own controls.
- **Set spend caps at your model provider.** These limits bound request counts, not money.
- **Do not put `$ai` viewtools on pages anonymous visitors can reach.** Viewtools do not go through these endpoints and are not limited here.
