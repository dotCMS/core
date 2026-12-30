# Feature Specification: Public Form Submissions

**Feature Branch**: `issue-39186-public-form-submissions-spec`

**Created**: 2026-12-29

**Status**: Draft

**Type**: New Feature

**Issue**: [#39186](https://github.com/dotCMS/core/issues/39186)

**Input**: User description: "A dedicated public submission endpoint, `POST /api/v1/forms/{form}/submissions`, that an administrator turns on per form. It accepts an allowlist of fields, checks a CAPTCHA (Cloudflare Turnstile) and a hidden trap field, applies per-address, concurrency, body size and daily limits, saves unpublished content under a submission account that cannot sign in, answers `202` with no content, runs one workflow action with email sent in the background, and is used by the existing `<dot-form>` component. File uploads and further items come later."

## Problem and Goal

Many sites need a contact, feedback or registration form that a visitor can send without signing in. Today dotCMS offers three ways to do that:

- Allow anonymous writes on the content APIs. This is a setting for the whole installation, and it opens far more than one form.
- Send the form to the customer's own server, which then calls dotCMS with a token. This needs a server that many sites do not have.
- Write a custom scripting endpoint. The site then has to build its own field checks, CAPTCHA check and rate limits.

The goal is a built-in way to accept public submissions for chosen forms only. It works with anonymous content writes turned off, needs no token in the browser and no customer server, and has spam and volume controls from the start.

In this document, a **form** is a content type, made with Form Builder or not, that an administrator has allowed to receive public submissions. A **CAPTCHA** is a check, run by an outside provider, that helps tell people from automated programs.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - A visitor sends a form without signing in (Priority: P1)

A visitor fills in a form on a public page, either served by dotCMS or by a separate front end, and sends it. The site stores the submission for staff to review and tells the visitor that it was received.

**Why this priority**: This is the feature. Everything else makes it manageable or safer to run.

**Independent Test**: With one form turned on and anonymous API access set to `NONE`, send a valid submission from a browser with no session or token. Confirm the answer and the stored, unpublished item.

**Acceptance Scenarios**:

1. **Given** a form that is turned on and anonymous API access set to `NONE`, **When** a visitor sends valid values and passes the CAPTCHA, **Then** the answer is `202` with `{"accepted": true}` and one unpublished item exists in the form's configured destination with those values.
2. **Given** an accepted submission, **When** the visitor reads the answer, **Then** it contains no identifier, no stored values and no details of the content type.
3. **Given** a submission that leaves out a required field or has a value the field does not allow, **When** it is sent, **Then** it is refused with `400`, the answer names each field to correct, and nothing is stored.
4. **Given** a visitor whose browser also sends a staff session cookie or an API token, **When** they send the form, **Then** the submission is handled and stored exactly as for any other visitor, under the submission account.
5. **Given** a separate front end on an origin in the allowed list, **When** its page sends the form from the browser, **Then** the submission is accepted and the page can read the answer.
6. **Given** an accepted submission, **When** an anonymous visitor looks for it through pages, search, REST or GraphQL, **Then** they cannot read it.

---

### User Story 2 - An administrator turns a form on and off (Priority: P1)

An administrator sets up public submissions for a site, then turns them on for one form by choosing the fields, the destination and the workflow action. The screen says what is missing before the form can go live. The administrator can turn the form off at any time.

**Why this priority**: Nothing may accept public submissions unless an administrator chose it, so the first story cannot ship without this one.

**Independent Test**: On a new installation, confirm that no form accepts submissions. Set up the site and one form, confirm that only that form accepts them, then turn it off and confirm that it stops.

**Acceptance Scenarios**:

1. **Given** a new or upgraded installation, **When** a submission is sent to any content type, **Then** the answer is `404`.
2. **Given** a site with no CAPTCHA keys, **When** an administrator tries to turn on a form, **Then** the form is not turned on and the screen says that the CAPTCHA must be set up first.
3. **Given** a form with a required field that visitors cannot fill in and that has no default value, **When** an administrator tries to turn it on, **Then** the form is not turned on and the screen names the field.
4. **Given** a user who can edit content types but is not an administrator, **When** they save the content type through the screen or the API, **Then** they cannot turn public submissions on or off or change these settings, and their other changes are saved.
5. **Given** a form that is turned on, **When** an administrator turns it off, **Then** new submissions get `404` and submissions already stored are unchanged.
6. **Given** a form that does not exist, one that is turned off, and one whose site is not set up, **When** the same submission is sent to each, **Then** the three answers are identical.
7. **Given** CMS Anonymous or the Front-end User role has View permission on the content type or on content in the destination, and the form is not marked as having public submissions, **When** an administrator tries to turn it on, **Then** the form is not turned on and the screen names the role and where it has View. After the administrator removes that permission or marks the form's submissions as public, the form can be turned on.
8. **Given** a form that is turned on and not marked as having public submissions, **When** CMS Anonymous or the Front-end User role gains View permission on the content type or on content in the destination, **Then** new submissions get `503`, nothing is stored, and administrators see what to fix.

---

### User Story 3 - Automated and excessive submissions are limited (Priority: P1)

A site owner can leave a public form open without it filling up with automated entries or slowing down the site.

**Why this priority**: A public form without these controls is not something we can recommend, so they belong in the first release.

**Independent Test**: Send submissions that each break one rule (no CAPTCHA response, trap field filled in, too many from one address, too large, over the daily cap). Confirm that each is handled as described and that none is stored.

**Acceptance Scenarios**:

1. **Given** a form that is turned on, **When** a submission has a missing, expired or already used CAPTCHA response, or one issued for another form or for a hostname that is not allowed, **Then** it is refused and nothing is stored.
2. **Given** the hidden trap field that people do not see, **When** a submission arrives with it filled in, **Then** the answer looks like an accepted submission, nothing is stored, and it is counted as discarded.
3. **Given** an address that has reached its limit for a form, **When** it sends another submission, **Then** the answer is `429` with the time to wait, and visitors at other addresses can still send the form.
4. **Given** a request larger than the size limit, **When** it is sent, **Then** it is refused with `413` without being read in full.
5. **Given** a form that has reached its daily cap, **When** another valid submission arrives, **Then** it is refused with `429`, an administrator is told that the cap was reached, and other forms are unaffected.
6. **Given** many submissions that fail the CAPTCHA, **When** a genuine visitor then sends the form, **Then** the failed ones have not used up any of the daily cap.

---

### User Story 4 - Existing Form Builder forms use the new path (Priority: P2)

A site that uses Form Builder turns on public submissions for an existing form. The form on its pages then works for visitors who are not signed in, with no template changes.

**Why this priority**: These sites have no simple alternative today. The endpoint is useful without this story, but these sites would have to rebuild their forms.

**Independent Test**: Place an existing form with supported fields on a page, turn it on, remove View and Edit permission from CMS Anonymous, and send it as an anonymous visitor.

**Acceptance Scenarios**:

1. **Given** a Form Builder form that is turned on and CMS Anonymous without View or Edit permission on it, **When** an anonymous visitor opens the page, **Then** the form is shown with its CAPTCHA and can be sent.
2. **Given** a Form Builder form that is not turned on, **When** a user who has permission today opens and sends it, **Then** it looks and works as it did before this feature.
3. **Given** a form with a success callback, **When** a submission is accepted, **Then** the callback runs and receives the values the visitor typed, without an identifier or inode.
4. **Given** a form with fields that public submissions do not support, **When** an administrator turns it on, **Then** the screen lists the fields that visitors will not see.
5. **Given** a refused submission, **When** the answer arrives, **Then** the form shows a clear message, announces it to assistive technology, and keeps what the visitor typed.

---

### User Story 5 - Staff are notified and review submissions (Priority: P2)

Staff learn about a new submission through the workflow action that the administrator chose, for example an email, and then review it in the content screens they already use.

**Why this priority**: Submissions are stored and can be found without a notification, but most forms are only useful if someone is told.

**Independent Test**: Choose a workflow action that sends an email, send a submission, and confirm the stored item, the email, and that a slow mail server does not delay the visitor.

**Acceptance Scenarios**:

1. **Given** a form whose workflow action sends an email, **When** a submission is accepted, **Then** that action runs once and the email is sent in the background.
2. **Given** a mail server that is slow or unavailable, **When** a visitor sends the form, **Then** the visitor gets the normal answer without waiting for it, the submission is stored, and the failure is logged.
3. **Given** a submission that contains symbols or markup, **When** staff view it, **Then** they see the same characters the visitor typed, as plain text.
4. **Given** a staff member without permission on the destination, **When** they look for submissions, **Then** they cannot see them.

### Edge Cases

- **The CAPTCHA provider is down or slow.** The submission is refused with `503` after a short wait, nothing is stored, and the visitor is asked to try again. The provider's outage therefore stops the form, but not the rest of the site.
- **The setup stops being valid**, for example because the workflow action, the destination or an allowed field was removed, the action was changed to do something that is not allowed, an allowed field became unique or became the publish or expire date, or a permission was withdrawn. The form refuses submissions with `503`, and administrators see what to fix.
- **Visitors gain View permission while a form is on.** If CMS Anonymous or the Front-end User role gains View on the content type or on content in the destination, including through inherited permissions, and the form is not marked as having public submissions, the form refuses new submissions with `503` until the permission is removed or an administrator marks the form's submissions as public. Stored submissions are unchanged.
- **The save fails.** The visitor gets a `500` and is never told that the submission was accepted.
- **The visitor clicks twice.** A CAPTCHA response is good for one submission, so the second request is refused. If the visitor loses the connection and sends again with a new CAPTCHA response, two items may exist. The first version does not merge them.
- **A browser fills in the trap field automatically.** That submission would be discarded, so the trap field must be hidden from people, assistive technology and automatic form filling.
- **Many people share one address**, as in an office or school. The per-address limit must be adjustable per form.
- **The request names a property that is not an allowed field**, such as an identifier, site, workflow action, permission or publish date. The whole submission is refused with `400`.
- **Several nodes run the site.** Limits are counted on each node, so the total for the site can be up to the limit times the number of nodes. The settings screen and the documentation say so.
- **A form is copied or push published.** A copy starts turned off. A form that is push published for the first time arrives turned off, and an administrator turns it on at the receiving site. Later pushes do not change the receiving site's public submission settings.
- **Someone publishes a submission.** It then follows the normal read permissions of its destination. Anonymous and front-end visitors can read it only if CMS Anonymous or the Front-end User role has View, and a form that is not marked as having public submissions does not accept new ones in that state (FR-040). Any other role with View can read it too. The settings screen and the documentation say so.
- **A form is placed on several sites.** It uses the setup of the site that holds its destination. The other sites must be in that setup's allowed origins, or their visitors' submissions are refused.
- **The page is cached.** A form on a cached page can still be sent.
- **The site is moved back to an earlier dotCMS version.** Forms stop accepting public submissions. Stored submissions stay readable as normal content.

## Requirements *(mandatory)*

### Functional Requirements

**Turning it on**

- **FR-001**: Public submissions MUST be off for every site and every content type by default, including after an upgrade.
- **FR-002**: A form MUST accept submissions only when an administrator has both set up public submissions for the site that applies to it (FR-004) and turned them on for that form.
- **FR-003**: Only administrators MUST be able to view or change the site setup, or to change a form's public submission settings, through any screen or API. Saves by other users MUST leave those settings unchanged.
- **FR-004**: The site setup MUST hold the CAPTCHA keys, the allowed origins and the default limits. The keys MUST be held in a per-site App configuration, where values entered on screen are stored encrypted and only administrators can view them. As with other App values, an environment variable MUST be able to supply each key, for one site or for all sites, so that each environment can have its own keys without anyone entering them on screen. The CAPTCHA secret key MUST never be sent to a visitor. The site setup that applies to a form MUST be that of the site that holds the form's configured destination, whatever hostname the request used. In the first version a form uses one site setup, even if it is placed on several sites.
- **FR-005**: The form settings MUST hold the allowed fields, one destination (a site or folder), one workflow action, optional limits that replace the site defaults, and whether the form's submissions are public (FR-040), which is off by default. The destination MUST NOT be System Host. Submissions MUST be stored in the default language unless the administrator chooses another language in the form settings. The visitor MUST NOT be able to set it.
- **FR-006**: Turning on a form MUST require working CAPTCHA keys and a valid combination of fields, destination, workflow action and permissions, including that CMS Anonymous and the Front-end User role do not have the View permission described in FR-040 unless the form's submissions are marked as public. The screen MUST name everything that is missing or not allowed.
- **FR-007**: The submission account MUST have only the permissions a form needs: to create content of that type, to add it to the destination, and to use the chosen action. Turning on a form MUST check these permissions and tell the administrator which ones to grant. It MUST NOT grant them automatically, because that can replace permissions the content type or folder currently inherits with its own.
- **FR-040**: A form MUST NOT be turned on while CMS Anonymous or the Front-end User role has View permission on the content type or on content in the destination site or folder, whether set there or inherited, unless an administrator has marked that form's submissions as public. This is a form setting, off by default, for cases such as a guestbook. If a form that is on is not marked as public and either role has that permission, because the permission was added or the mark was removed, the form MUST refuse new submissions with `503` until this is fixed. Submissions are stored unpublished, and visitors with only these roles cannot read unpublished content today, so this rule protects submissions after someone publishes them. It MUST NOT change how permissions are evaluated.
- **FR-008**: Administrators MUST be able to turn off one form, or all forms that use a site's setup, with immediate effect on new submissions and no effect on stored ones.
- **FR-038**: Turning public submissions on or off, and changing the site setup or form settings, MUST be logged with the user, the form or site and the time, without the CAPTCHA secret key. This does not apply to values supplied by environment variables, which are changed outside dotCMS.
- **FR-039**: Any type with the Form or Content base type and supported fields can be turned on, except built-in system types such as Site. Other base types MUST NOT be.

**Accepting a submission**

- **FR-009**: The system MUST offer one public endpoint, `POST /api/v1/forms/{form}/submissions`, that works at every anonymous API access setting and does not change what that setting allows elsewhere. `{form}` MUST accept the content type's variable name or its identifier. Both refer to the same form, and limits and counts MUST be shared between them.
- **FR-010**: The endpoint MUST only create new items. It MUST NOT read, update, publish or delete content.
- **FR-011**: The endpoint MUST ignore any session or token sent with the request and always store the submission under the submission account.
- **FR-012**: The submission account MUST be built in, unable to sign in or hold an API token, and without administrator, Back-end User, Front-end User or Scripting Developer roles. Administrators MUST be able to select the account in the existing permission and workflow screens. They MUST NOT be able to give it any of these roles, sign in as it, or create a token for it.
- **FR-013**: The endpoint MUST accept only the allowed fields, the CAPTCHA response and the trap field. A request with any other property MUST be refused.
- **FR-014**: Administrators MUST be able to allow only text (including whole-number and decimal), text area, select, radio, checkbox, date, date and time, and time fields. Fields marked unique MUST NOT be allowed, because the answer would show whether a value already exists. A field that the content type uses as its publish or expire date MUST NOT be allowed, and a form MUST NOT be turned on if such a field would be given a value by default.
- **FR-015**: Each value MUST be checked against the field's own rules (required, type, pattern and listed options) and a maximum length before anything is stored. The server MUST fill in the configured default value for fields that visitors cannot send. It MUST NOT take these values from the request.
- **FR-016**: Values MUST be stored as typed and always shown as plain text.
- **FR-017**: The system MUST store an accepted submission as unpublished content in the configured destination. Nothing a visitor sends may cause a submission to be published. The workflow action MUST save the submission, and MUST NOT publish, push publish, move, archive or delete it. This MUST be checked when the form is turned on and again for each submission, so that a later change to the action makes the form refuse submissions with `503`. The first version MUST NOT add a separate store for submissions, so that today's workflow, permissions and screens apply to them.
- **FR-018**: The answer MUST be `202` with `{"accepted": true}` and nothing else, and MUST be sent only after the submission is stored. The one exception is a submission discarded because of the trap field (FR-024).
- **FR-019**: Other outcomes MUST use these answers, and none of them may include stored content or internal error details:

  | Outcome | Answer |
  |---|---|
  | Invalid or unexpected field, or CAPTCHA not passed | `400`, with a code and, for fields, their names |
  | Request is not valid JSON | `400` |
  | Origin not allowed | `403` |
  | Form unknown, turned off, or site not set up | `404`, identical in all three cases |
  | Request too large | `413` |
  | Address limit or daily cap reached | `429`, with the time to wait |
  | CAPTCHA provider unavailable, too many CAPTCHA checks or saves at once, or setup no longer valid | `503` |
  | Submission could not be saved | `500`, with no internal detail |

**Spam and volume controls**

- **FR-037**: Checks MUST run from cheapest to most expensive: request size, form lookup (including that the form's setup is still valid), origin, address limit, trap field, then field names and values. Only a request that passes all of these may be sent to the CAPTCHA provider, and only one that passes the CAPTCHA may count towards the daily cap or start a save.
- **FR-020**: Every submission MUST carry a CAPTCHA response that the server checks with the provider, including that it was issued for this form, on the site's own hostnames or an allowed origin. There MUST be no setting that turns the CAPTCHA off.
- **FR-021**: If the provider cannot confirm the response within a fixed time (5 seconds to start with), the submission MUST be refused.
- **FR-022**: The system MUST limit how many requests one address can make to a form in a period, including requests that a later check refuses. IPv6 addresses in the same /64 network MUST count as one address.
- **FR-023**: The visitor's real address MUST be used for that limit when the site is behind a trusted proxy or content delivery network. An address supplied by the visitor MUST NOT be trusted.
- **FR-024**: Each form MUST have a hidden trap field. A submission with it filled in MUST be discarded and answered as if accepted.
- **FR-025**: The system MUST limit the size of a request, the number of CAPTCHA checks in progress, and the number of submissions one form can save at the same time.
- **FR-026**: The system MUST apply a daily cap per form that counts only submissions that passed the CAPTCHA. The first time each day that a form reaches it, administrators MUST be notified. The day starts at midnight in the server's time zone. Counts are kept per node and may start again when a node restarts, and each node may send its own notification.
- **FR-027**: Browser requests MUST be accepted only from the hostnames of the site whose setup applies and from its allowed origins.
- **FR-028**: Administrators MUST be able to see, per form, how many submissions were accepted, refused and discarded, with the reason.

**Workflow and notification**

- **FR-029**: An accepted submission MUST run the form's configured workflow action exactly once. The visitor MUST NOT be able to choose or influence which action runs.
- **FR-030**: Email sent by that action MUST be sent in the background. A failed email MUST be logged and MUST NOT affect the visitor's answer or the stored submission. Delivery is best effort: an email that has not been sent when a node stops may be lost, but the stored submission is not.

**Existing forms**

- **FR-031**: `<dot-form>` and every built-in template that places it MUST use the new endpoint when the form is turned on, and MUST then show it to visitors without View or Edit permission on the content type.
- **FR-032**: When a form is turned on, `<dot-form>` MUST show and send only the allowed fields, include the CAPTCHA and trap field, and run the success callback after an accepted submission with the typed values only.
- **FR-033**: When a form is not turned on, `<dot-form>` MUST behave as it does today.
- **FR-034**: The first version MUST NOT accept files. Uploads need type checks, malware scanning and quarantine, and are left for a later version if there is enough demand.

**Privacy and documentation**

- **FR-035**: Submitted values, CAPTCHA responses and keys MUST NOT be written to logs. The visitor's address MUST NOT be stored with the submission.
- **FR-036**: The documentation MUST cover setup, a browser example for headless sites, the answers above, how limits work with several nodes, who can read submissions, how to set up a destination folder whose content CMS Anonymous and the Front-end User role cannot view, when to mark a form's submissions as public, what publishing one does, what the CAPTCHA provider receives about visitors, and how to delete old ones.

### Key Entities

- **Site setup**: Per site, and used by every form whose destination is in that site. CAPTCHA keys (held in an App configuration), allowed origins and default limits.
- **Form settings**: Per content type. On or off, allowed fields, destination, workflow action, language, limits, and whether submissions are public (off by default).
- **Submission**: One unpublished item with the allowed values, created by the submission account.
- **Submission account**: A built-in account that owns submissions and cannot sign in.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: With the CAPTCHA keys at hand, an administrator can take an existing form with supported fields from off to accepting submissions in under 10 minutes, without writing code or creating a token.
- **SC-002**: On a site with anonymous API access set to `NONE`, an anonymous visitor can send a turned-on form, while every other anonymous content write is still refused.
- **SC-003**: In normal conditions, 95% of visitors see the result within 3 seconds of sending the form, whatever the state of the mail server.
- **SC-004**: In acceptance tests, 100% of submissions without a valid CAPTCHA response, and 100% of those beyond a limit on one node, are not stored.
- **SC-005**: While one address sends 100 times its allowed rate, a visitor at another address can still send the same form, and page response times stay within 10% of normal.
- **SC-006**: No answer from the endpoint contains stored content, and unknown and turned-off forms cannot be told apart from the answer.
- **SC-007**: An existing Form Builder form with supported fields works for anonymous visitors after it is turned on, with no template change.
- **SC-008**: Forms that are not turned on show no change in the existing form tests.

## Out of Scope

These may follow in later versions:

- File uploads, depending on demand (see FR-034).
- A separate store for submissions, if volumes or retention needs call for one (see FR-017).
- Other CAPTCHA providers, such as hCaptcha and reCAPTCHA.
- An SDK helper and a React component.
- Automatic deletion after a retention period, and export of submissions.
- Spam scoring.
- Limits counted across all nodes.

These are not planned as part of this feature:

- Updating existing content, or a public endpoint for reading submissions back. A form marked as having public submissions (FR-040) only allows the normal read permissions to apply after staff publish an item.
- Relationship, rich text, custom, category, tag and other complex fields.
- Automatic publishing.
- API tokens limited to certain endpoints or content types.
- Rate limits for custom scripting endpoints.
- Changes to what the anonymous API access setting allows.

## Legacy Considerations *(dotCMS-specific, mandatory)*

- **Existing behavior touched**: Form Builder, including the `<dot-form>` component and the built-in templates that place it, is an older part of the product that is still in use. The feature also touches content type settings and workflow actions that send email.
- **Backward-compatibility expectations**: Forms that are not turned on, the existing content and workflow APIs, and the anonymous access setting keep working unchanged. The existing `/api/v1/form` path, used for success callbacks, also keeps working unchanged. For a form that is turned on, the success callback no longer receives a saved item. The default callback adds the identifier to its thank-you address, so the settings screen must point this out before the form is turned on.
- **Known related decisions**: Core removed its earlier built-in CAPTCHA in 2018 (#13631), so this adds a new one instead of reviving it. An open request asks for form email to be sent in the background (#30763). The in-memory limits for dotAI (#39112) set the precedent for counting on each node. The plan will formally consult `dotCMS/platform-adrs`.

## Assumptions

- **CAPTCHA provider**: Cloudflare Turnstile is the only provider in the first version. Customers create their own Turnstile account and keys, and allow it in their content security policy if they have one.
- **Provider outage**: Refusing submissions during an outage is preferred to accepting them unchecked.
- **Real visitor address on Cloud**: dotCMS Cloud passes the real visitor address to dotCMS. This must be confirmed before release, because otherwise many visitors could share one limit.
- **Starting limits**, all adjustable and to be confirmed in planning: 20 requests per address per form in 10 minutes, 64 KB per request, a 5 second wait for the CAPTCHA provider, 5 simultaneous saves per form, and 1,000 submissions per form per day.
- **Requests without an origin**: Programs other than browsers may leave the origin out. Such requests still go through every other check, since the origin check only concerns pages on other websites.
- **Eligible content types**: Public submissions are not limited to Form Builder forms (FR-039).
- **Custom script steps**: The plan decides whether a workflow action that runs a custom script can be chosen, given the limits in FR-017.
- **Retention**: Until automatic deletion exists, customers delete old submissions themselves, following the documentation.
- **Release**: The feature is planned for the main release line. Whether to bring it to LTS releases is a separate decision.
