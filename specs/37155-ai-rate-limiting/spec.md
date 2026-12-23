# Feature Specification: dotAI: Per-user rate limit and concurrency cap on the dotAI REST endpoints

**Feature Branch**: `37155-ai-rate-limiting`

**Created**: 2026-12-14

**Status**: Draft

**Related GitHub Issue**: [dotCMS/core#37155](https://github.com/dotCMS/core/issues/37155) — part of epic [dotCMS/core#37255](https://github.com/dotCMS/core/issues/37255)

**Input**: User description: "https://github.com/dotCMS/core/issues/37155"

## Overview

The dotAI REST endpoints can call a paid model provider on every request. Nothing limits how often a user may call them, or how many calls a user may have running at once.

A user who loops requests, or a stolen API token, can:
- run up the site's provider bill (denial of wallet);
- tie up server threads and the site's provider quota, so other users get slow or failed answers.

This work adds two per-user limits to those endpoints: how many requests a user may make per minute, and how many may be running at once. It also puts streamed answers from the older completions endpoints under the node-wide stream ceiling the newer inference endpoints already have. A request over any of these limits gets a clear `429` and never reaches the provider. All limits have defaults and can be changed in configuration.

### Who can reach these endpoints today

Every covered endpoint requires a signed-in user, back end or front end; the `/api/inference/v1/*` endpoints accept only a bearer token. An anonymous call is refused with `401` before any AI work runs (or with `429` first, if an operator has turned on the instance-wide limiter and it is exhausted), so an anonymous caller cannot spend any AI budget through these endpoints.

The issue asks for a per-IP limit for anonymous callers. That criterion does not apply here, because none of these endpoints has an anonymous path. FR-018 makes that a tested requirement, so a later change cannot quietly open them to anonymous callers. Counting anonymous calls per IP before sign-in would need a second copy of the sign-in logic, for no cost saving. The issue author is asked to confirm this reading on the spec PR.

The larger risk of anonymous visitors spending AI budget comes from `$ai` viewtools on public pages, which do not use these endpoints; this work covers that risk only through documentation (FR-009).

## User Scenarios & Testing *(mandatory)*

### User Story 1 - A request burst from one user is refused with 429 (Priority: P1)

A user sends more requests to the covered endpoints than their rate allows. Requests within the limit are served. Requests over it get a `429` that says when to retry, and the provider is not called for them.

**Why this priority**: This is the denial-of-wallet control the issue exists for.

**Independent Test**: Set a small rate. Send that many requests plus one, back to back, as the same user. The extra request gets `429` and makes no provider call.

**Acceptance Scenarios**:

1. **Given** a rate of N requests per minute and a user who has sent nothing recently, **When** the user sends N requests back to back, **Then** all N are served.
2. **Given** the same user has just used all N, **When** they send one more, **Then** they get `429` with a `Retry-After` header and a message saying the per-user limit was reached, and the provider is not called.
3. **Given** the user was refused, **When** they wait the number of seconds `Retry-After` gave, **Then** their next request is served.
4. **Given** the user's requests are spread across different covered endpoints (for example search, then text generation, then image generation), **When** together they pass N, **Then** the request that passes it is refused: the budget is shared across all covered endpoints.
5. **Given** an endpoint reached by GET, which hands off to the same endpoint's POST handling, **When** the user calls it once, **Then** it counts as one request, not two.
6. **Given** a user with K requests available, **When** they ask `/api/inference/v1/images/generations` for K images, **Then** the request is served and uses all K. A request for more images than they have available now gets `429`, with `Retry-After` giving the wait until that many are available. A request for more images than the rate N gets `400` naming `n`, because it can never be served.
7. **Given** N+5 requests from one idle user that arrive at the same moment, **When** they are checked, **Then** at most N are served and the rest get `429`.

---

### User Story 2 - One user's burst does not affect other users (Priority: P1)

A user who hits their limit is refused. Other users keep being served at their own limits.

**Why this priority**: The issue requires normal usage to be unaffected. A limit that blocks everyone when one user misbehaves turns the control into a denial of service.

**Independent Test**: User A uses up their limit. User B then sends requests and is served.

**Acceptance Scenarios**:

1. **Given** user A has been refused with `429`, **When** user B sends a request within B's limit, **Then** B is served.
2. **Given** one user calls with a session and also with an API token, **When** both are used, **Then** both count against that one user's limit.

---

### User Story 3 - Too many requests running at once are refused (Priority: P2)

A user who already has the maximum number of requests running gets `429` for one more. As soon as one of theirs finishes, a new one is accepted.

**Why this priority**: A streamed answer holds a server thread until it ends. Without a cap, a few slow streams from one user can hold threads that other users need. A rate limit alone does not bound this.

**Independent Test**: Set the running cap to 1. Start a streamed completion that stays open. Send a second request as the same user: it gets `429`. Let the first finish, then send another: it is served.

**Acceptance Scenarios**:

1. **Given** a running cap of M and a user with M requests running, **When** they send another, **Then** it gets `429` with a `Retry-After` header and the provider is not called.
2. **Given** a streamed response, **When** it is still streaming, **Then** it counts as running until the stream ends.
3. **Given** a request that ends any way other than success (provider error, the client disconnects mid-stream, or the stream is never written), **When** it ends, **Then** its slot is freed. No request ever leaves a slot taken.
4. **Given** M+5 requests from one user that arrive at the same moment, **When** they are checked, **Then** at most M run at once and the rest get `429`.

---

### User Story 4 - Streams from the older completions endpoints count toward the node's stream ceiling (Priority: P2)

Streamed answers from `/api/v1/ai/completions` and `/api/v1/ai/completions/rawPrompt` count toward the same node-wide stream ceiling as streamed chats from `/api/inference/v1/chat/completions`. When the node is at its ceiling, a new stream from either family is refused with `429`.

**Why this priority**: Today only the inference family has this ceiling. The older endpoints stream the same way and can hold the same threads, so many users streaming at once can still exhaust the node.

**Independent Test**: Set the node stream ceiling to 1. Open a stream on the older completions endpoint. Request a stream on the inference endpoint as another user: it gets `429`. The reverse order also gives `429`.

**Acceptance Scenarios**:

1. **Given** a node at its stream ceiling, **When** any user asks either family for a streamed answer, **Then** it gets `429` with a `Retry-After` header and the provider is not called.
2. **Given** a user under their own running cap and a node at its stream ceiling, **When** the user asks for a stream, **Then** they get the node-ceiling `429`, and the refused request holds none of their running slots.
3. **Given** a non-streamed request, **When** the node is at its stream ceiling, **Then** the node ceiling does not refuse it.

---

### User Story 5 - Operators can change the limits (Priority: P2)

An operator can change the rate, the running cap, and turn the per-user limits off, through server configuration. Each setting is documented with its default.

**Why this priority**: The issue makes the policy numbers the customer's decision. dotCMS ships the control and sensible defaults; customers set their own numbers. An application that calls with one token on behalf of many people needs higher numbers than one person does.

**Independent Test**: Change the rate setting, send requests, and confirm the new number applies without a restart. Turn the limits off and confirm a burst is no longer refused.

**Acceptance Scenarios**:

1. **Given** an operator sets a different rate or running cap, **When** the next request arrives, **Then** the new number applies, without restarting the node.
2. **Given** an operator lowers a limit, **When** a user already has more requests running than the new cap, **Then** those requests are not cut off; new ones are refused until the user is under the new cap.
3. **Given** an operator turns the per-user limits off, **When** a user sends a burst, **Then** no request is refused by the per-user limits.
4. **Given** requests are running, **When** an operator turns the per-user limits off and back on, or changes a number, **Then** no slot is left taken and no count falls below zero once those requests end.
5. **Given** a numeric setting holds a value that is not a positive whole number, **When** the limit is checked, **Then** the default for that setting is used and a warning is logged.

---

### Edge Cases

- **Admin users**: the limits apply to every signed-in user, administrators included. A stolen admin token spends money too.
- **What counts**: every signed-in request to a covered endpoint counts toward the rate, whatever its outcome (including bad input and provider errors), except one refused by the per-user rate limit or running cap; those use no rate budget, so a client that keeps retrying is not locked out for longer than its limit. A stream refused by the node ceiling has already used its rate budget and keeps it used. No refused request holds a running slot or stream slot.
- **Anonymous calls** get `401` as today, before any AI work, and do not count toward any limit (FR-018).
- **One token for many people**: an application that calls with one token on behalf of many visitors (for example a headless site using the dotCMS JS SDK, or a server-side app on the inference endpoints) shares one user's budget. Operators raise the limits or turn them off for that case (FR-009).
- **Several nodes**: each node counts on its own, so a user spread across N nodes can reach up to N times the limit (FR-008).
- **Server restart**: counts start again from zero. They are not stored.
- **Many distinct users**: memory grows only with recently active users. A user's counts are dropped once they are idle, never while they have requests running.
- **Image requests**: on `/api/inference/v1/images/generations` a request uses one unit of the budget per image asked for; the running cap counts the request once. A request for more images than the rate N can never be served and gets `400` naming `n`. The older image endpoint always makes one image and uses one unit.
- **Limiter failure**: if the per-user limiter itself fails unexpectedly, the request is served as if the per-user limits were off, and the error is logged (FR-020).

## Requirements *(mandatory)*

### Endpoints covered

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

The `/api/inference/v1/*` endpoints were added after the issue was filed. They are included (FR-010) because they spend the same provider budget and have no per-user limit today. `GET /api/inference/v1/models` only reads configuration and is not covered.

### Functional Requirements

- **FR-001**: Each signed-in user MUST have a request budget shared across all covered endpoints. With a rate of N per minute, a user who has been idle may send up to N requests at once; after that, one more request becomes available every 60 ÷ N seconds, up to N. A request to `/api/inference/v1/images/generations` uses one unit per image it asks for; every other covered request uses one unit. An image request for more images than N MUST be refused with `400` naming `n`, because it can never fit the budget; this matches how that endpoint already refuses an image count above its per-request ceiling. An image request the endpoint refuses for its image count uses at most the per-request image ceiling (`DOT_INFERENCE_MAX_IMAGES_PER_REQUEST`) in units, so a mistyped `n` cannot use up the user's budget.
- **FR-002**: Each signed-in user MUST be allowed at most a configured number of covered requests running at once. A streamed response counts as running until it ends: normally, with an error, because the client went away, or because it was never written. A request MUST give back exactly what it took when it ends, even if the settings changed while it ran: turning the limits off and on, or changing a number, never leaves a slot taken or a count below zero. Lowering the rate also caps the requests a user has available at the new number.
- **FR-003**: A request over a per-user limit MUST be refused with HTTP `429` and a `Retry-After` header in whole seconds, and MUST NOT call the model provider, return `500`, or be dropped silently. For a rate refusal, `Retry-After` is the seconds until the user has enough budget for the refused request (one unit, or the number of images asked for), rounded up, at least 1. For a running-cap refusal, it is the same fixed wait the inference stream ceiling uses (5 seconds). On the `/api/v1/ai/*` endpoints the body is `{"error": "<message>"}`.
- **FR-004**: One user reaching a limit MUST NOT refuse requests from any other user.
- **FR-005**: Limits MUST be counted by user, whatever the user signed in with (session, API token or other bearer token).
- **FR-006**: The per-user limits MUST apply to every signed-in user, administrators included.
- **FR-007**: The per-user limits MUST have three server configuration settings: `DOT_AI_RATE_LIMIT_REQUESTS_PER_MINUTE` (default 60), `DOT_AI_RATE_LIMIT_MAX_RUNNING` (default 5) and `DOT_AI_RATE_LIMIT_ENABLED` (default true). Each node reads them from its own configuration; the limits they set apply per user. The on/off switch turns off only the per-user limits; it does not affect the node stream ceiling (FR-014). They are server settings, not per-site dotAI App settings. A change MUST apply to the next request without a restart. A value of either new numeric setting that is not a positive whole number MUST fall back to its default, with a warning logged at most once a minute per setting. The on/off switch is read like every other dotCMS on/off setting.
- **FR-008**: Counts MUST be kept per server node. In a cluster of N nodes behind a load balancer, a user can reach up to N times the configured limit; the documentation MUST say so.
- **FR-009**: Documentation MUST list the settings with their defaults, and state what stays the customer's responsibility: setting limits that suit their usage (including raising them for an application that calls with one token on behalf of many people), setting spend caps at the model provider, and not placing `$ai` viewtools on pages anonymous visitors can reach, because these limits do not cover viewtools. The release notes MUST say the per-user limits are on by default and name the settings to change them.
- **FR-010**: The covered `/api/inference/v1/*` endpoints MUST share the same per-user budget and running cap as the `/api/v1/ai/*` endpoints. Their refusals MUST use that family's existing error format (`rate_limit_error`, status `429`, with `Retry-After`; an image count above N is `invalid_request_error`, status `400`, naming `n`), with a message saying the per-user limit was reached, so it is not confused with the node stream ceiling or with the provider's own rate limit. Their other existing caps (`DOT_INFERENCE_*` settings) MUST keep working.
- **FR-011**: Refusals by the per-user limits and by the node stream ceiling MUST be logged with the endpoint, and with the user id for per-user refusals: at most once a minute per user for per-user refusals and once a minute per node for the node ceiling, every refusal at debug level, never with the prompt or the request body.
- **FR-012**: The existing instance-wide request rate limiter (the `RATE_LIMIT_*` settings) MUST keep its current behavior and defaults.
- **FR-013**: Each covered `/api/v1/ai/*` endpoint MUST be charged on the existing instance-wide request rate limiter at the price the `/api/inference/v1/*` endpoints use for one remote call. It is charged once per request, and only after the request has passed the per-user limits and, for a stream, the node stream ceiling. Refused and anonymous requests are not charged. This delivers part of the matching acceptance criterion of #37491: the admin-only `/api/v1/ai/embeddings` and `/api/v1/ai/providers` endpoints stay unpriced here.
- **FR-014**: Streamed responses from `/api/v1/ai/completions` and `/api/v1/ai/completions/rawPrompt` MUST count toward the existing node-wide stream ceiling (`DOT_INFERENCE_MAX_CONCURRENT_STREAMS`, default 50), together with streamed chats from `/api/inference/v1/chat/completions`. A stream refused by the ceiling on the `/api/v1/ai/*` endpoints MUST get `429` with `Retry-After: 5` and `{"error": "<message>"}`. No stream slot may be lost, whichever family took it, however the request ends (normally, with an error, because the client went away, or before the stream was written). The documentation of that setting MUST say it now covers both families.
- **FR-015**: A request refused by the per-user rate limit or the per-user running cap MUST use no rate budget. A request refused by any of these limits (per-user rate, per-user running cap, node stream ceiling) MUST hold no running slot or stream slot.
- **FR-016**: Every covered endpoint that already declares its responses in its published API documentation MUST list the `429`. The existing `429` description on `/api/inference/v1/chat/completions`, and the `429` row of the inference API documentation, MUST name the per-user limits as well as the node ceiling.
- **FR-017**: Integration tests MUST prove SC-001, SC-002, SC-003, SC-006, SC-007 and SC-008 by calling the covered endpoints with a stubbed model provider. Unit tests MUST prove SC-004, SC-005 and SC-009, using a controlled clock where time matters, including the cases an endpoint call cannot produce (a stream that is never written).
- **FR-018**: A caller with no signed-in user MUST NOT reach the model provider through any covered endpoint: the call is refused with `401` before any AI work, unless the existing instance-wide limiter refuses it first with `429`.
- **FR-019**: The per-user rate limit, the per-user running cap and the node stream ceiling MUST hold for requests from one user that arrive at the same moment: together they MUST NOT let more requests through than any of those limits allows, and a request refused by a later check MUST give back any running or stream slot an earlier check took.
- **FR-020**: An unexpected error inside the per-user limiter MUST NOT fail the request: the request is served as if the per-user limits were off, and the error is logged at most once a minute.

### Key Entities

- **User request budget**: for one user, the requests available now and the requests running now. Exists only in memory, only while the user is active.
- **Node stream count**: streamed responses running on this node across both families. Exists only in memory.
- **Limit settings**: requests per minute, requests running at once, on/off; plus the existing node stream ceiling. Read from server configuration.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: With a rate of N per minute, N+1 requests sent back to back by one idle user produce exactly N served responses and one `429`, and the refused request makes no provider call.
- **SC-002**: While one user is being refused, a second user's requests within their own limit are all served (0 refusals).
- **SC-003**: With a running cap of 1, a second request sent while a streamed completion is open is refused; after the stream ends, the next request is served.
- **SC-004**: After 100 requests that fail at the provider, are abandoned mid-stream, are refused, or end without their stream ever being written, the same user can still have the full running cap of requests running, and the node can still serve its full stream ceiling (no slot is lost).
- **SC-005**: A user who sends requests at a steady rate no higher than the configured rate is never refused.
- **SC-006**: No refusal from these limits returns `500`; every refusal is `429` with `Retry-After`.
- **SC-007**: With the node stream ceiling at 1, an open stream on either family causes a stream request on the other family to be refused with `429`.
- **SC-008**: An anonymous request to every covered endpoint, sent with otherwise valid input, gets `401`, and the provider is called 0 times.
- **SC-009**: With a rate of N and a running cap of M, N+5 requests sent at the same moment by one idle user give at most M running at once, at most N served, and `429` for every other request.

## Assumptions

- "Reuse existing dotCMS rate-limiting infrastructure" (issue) is met by charging the `/api/v1/ai/*` endpoints on the existing instance-wide limiter (FR-013), by extending the inference family's node stream ceiling to the older completions endpoints (FR-014), and by following that ceiling's running count and its `429` with `Retry-After` for the per-user running cap. The instance-wide limiter itself gets no per-user key, because that would change its meaning for every endpoint (FR-012).
- One shared budget across all covered endpoints. Per-endpoint budgets and a separate node-wide rate setting are not part of this work. The instance-wide limiter is off by default (`RATE_LIMIT_ENABLED=false`), so out of the box the per-user limits and the node stream ceiling are the only controls on these endpoints; an operator who wants a node-wide rate cap turns that limiter on.
- Not covered: the `/test` probes and `GET`/`PUT /api/v1/ai/completions/config`, which do not call the provider; and the admin-only operations that call the provider, `POST /api/v1/ai/embeddings` and `POST /api/v1/ai/providers/test/{capability}`. These are operator jobs (indexing content, testing a provider connection) rather than AI features users call, and the issue does not list them; limiting them is out of scope here.
- `$ai` viewtools are not covered; they do not use these endpoints. FR-009 documents the customer's part.
- Screens that call these endpoints (block editor AI content, AI image prompt, dotAI tools) send one request per user action, so the defaults do not affect them. On a `429` they show a generic failure (the status text, or "Completions stream failed: 429"). No screen change is part of this work.
- Provider-side spend caps and the policy numbers each customer chooses are customer-owned, per the epic.
