# Feature Specification: Publishing Queue v2 with Publishing Environments

**Feature Branch**: `issue-34734-publishing-queue-environments-spec`

**Created**: 2026-12-07

**Status**: Draft

**Type**: New Feature

**Input**: User description: "Publishing Queue v2 + Publishing Environments, shipped together in one implementation PR (dotCMS/core#38038). Parent epic dotCMS/core#34734; covers #38037 (New rows, already implemented in #38038) and #37815 (Publishing Environments UI, not started); epic #37813. The Publishing Queue v2 part is specified as already built, plus two fixes (bulk Retry must ignore New rows; Last Update must not clip dates). The Publishing Environments part starts from the earlier spec (branch issue-37813-publishing-environments-spec) and changes it: follow the design's Save model (changes held until Save, discard prompt on close, partial failures reported), treat the server-side access checks as already in place, decide how the endpoint Status column relates to dotCMS/core#38027, keep parity with the legacy Configuration tab except Receive From, and account for dotCMS/core#38702 (a key is required for push publishing endpoints). Follow-up: the backend for the endpoint status check (#38027) is built in this feature too, and so is who-pushed / sent-vs-received (#38074) with its 'Pushed by' column."

## Context

The Publishing Queue (Beta) is the Angular replacement for the legacy Publishing Queue tool. Its second design iteration ("Publishing Queue v2") does two things:

1. **Unsent bundles move into the main table.** Bundles a user has started but not sent show as **New** rows at the top of the table, with a **Set up** action that opens their items and lets the user configure and send them, download them or remove them. This part is already built (dotCMS/core#38038) and is specified here as it stands, so the whole feature has one reference.
2. **Publishing Environments opens from the queue.** Publishing Environments are the destinations push publishing sends bundles to. Each environment groups one or more endpoints (remote dotCMS servers, AWS S3 buckets or static targets), has a push mode, and lists the users and roles allowed to send to it. Today they are managed in a tab of the legacy Configuration tool. In v2 they are managed in a dialog opened from a **Publishing Environments** button in the Publishing Queue toolbar. That button exists today but does nothing, which is why both parts ship together: the queue cannot be released with an inert button.

**Feature parity with the Configuration tool's Publishing Environments tab is the primary requirement for the second part.** The Configuration tab stays in place and keeps working.

Design reference: the "Publishing Queue v2" artboard of the Publishing Queue design (the queue table, the Set Up dialog, and the Publishing Environments dialog with the environment list on the left and the selected environment's endpoints on the right).

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Finish and send a bundle from the queue (Priority: P1)

A content author who added content to a bundle but has not sent it yet finds it at the top of the Publishing Queue as a New row, sees how many items it holds and when it was created, opens it, reviews or removes items, and then sends it to an environment, downloads it, or deletes it.

**Why this priority**: Unsent bundles were hidden in a separate dialog in the first Angular version; finding and finishing them is the most common job in the queue. This story is already built and must keep working.

**Independent Test**: Add content to two bundles without sending them, open Publishing Queue (Beta), and check that both show as New rows above the sent bundles; open one with Set up, remove an item, send it with Configure & Send, and check it leaves the New rows and appears as a sent bundle.

**Acceptance Scenarios**:

1. **Given** the user has unsent bundles, **When** they open Publishing Queue (Beta), **Then** each unsent bundle shows as a row with a **New** status above the first page of sent bundles, with its name, id, item count ("N items"), Date Entered and Last Update. New rows do not count toward the table's page total.
2. **Given** the user is a CMS Admin, **When** they open the queue, **Then** New rows show every user's unsent bundles; other users see only their own.
3. **Given** a New row, **When** the user looks at its actions, **Then** it shows a **Set up** button and a more-actions menu offering only **Generate / download** and **Delete**; clicking the row or its item count also opens Set up.
4. **Given** the user clicks Set up, **When** the Set Up dialog opens, **Then** it shows the bundle's name, item count and id, and lists its items with name and type, paged, with a remove action per item, and **Remove**, **Download** and **Configure** buttons for the bundle.
5. **Given** the Set Up dialog lists a content item, **When** the user clicks it or presses Enter on it, **Then** the content opens in the side panel over the dialog in the editor its type uses; saving or deleting there reloads the dialog's items, and closing the panel returns focus to the same row.
6. **Given** the Set Up dialog, **When** the user chooses Configure, picks push options and an environment and sends, **Then** the bundle is sent, the dialog closes and the table refreshes so the bundle is no longer a New row.
7. **Given** the Set Up dialog, **When** the user chooses Remove and confirms, **Then** the unsent bundle is deleted and disappears from the table.
8. **Given** the status filter, **When** the user selects only **New**, **Then** only New rows show, all of them at once, with no further page; **When** they select only other statuses, **Then** New rows are hidden; a search term narrows New rows by name as it does sent bundles.
9. **Given** New rows are shown, **When** the user selects one or more New rows (directly or with select-all) together with sent bundles and clicks bulk **Retry**, **Then** only the sent bundles are retried and the New rows are left untouched; bulk **Delete** removes every selected bundle, New ones included.
10. **Given** a CMS Admin searches by name, **When** New rows are narrowed, **Then** matching unsent bundles of every user show, not only the admin's own.
11. **Given** the table lists New rows and sent bundles, **When** it loads, **Then** New rows show above the sent bundles, newest first, and the sent bundles are ordered by Last Update, most recent first. The columns are not sortable, as in the legacy queue.
12. **Given** the table at a typical desktop width (1280 px and up), **When** the user reads Date Entered and Last Update, **Then** every date and time is shown in full, never cut off.

---

### User Story 2 - Open Publishing Environments from the queue and browse them (Priority: P1)

An administrator working in the Publishing Queue opens Publishing Environments from the toolbar, sees every environment they are allowed to see, picks one and sees its push mode, who can send to it and its endpoints, then closes the dialog and is back in the queue exactly where they were.

**Why this priority**: The toolbar button is the reason both parts ship together; the read view is the smallest slice that replaces "go to Configuration to look at environments".

**Independent Test**: With a few environments configured, open Publishing Queue (Beta) as an admin, open the dialog, select each environment and check its detail, then close the dialog.

**Acceptance Scenarios**:

1. **Given** a CMS Admin or a user with access to the Configuration tool is on Publishing Queue (Beta) with no bundles selected, **When** they look at the toolbar, **Then** they see an outlined **Publishing Environments** button next to Refresh, and **Upload Bundle** beside it.
2. **Given** a Publishing Queue user who is neither a CMS Admin nor has the Configuration tool, **When** they look at the toolbar, **Then** the Publishing Environments button is not shown.
3. **Given** bundles are selected in the queue, **When** the user looks at the toolbar, **Then** the bulk actions take the toolbar's place and the Publishing Environments button is not shown.
4. **Given** the button is visible, **When** the user clicks it, **Then** a dialog titled "Publishing Environments" opens with the environment list on the left and the selected environment's detail on the right; the first environment is selected.
5. **Given** the dialog is open, **When** the user looks at the environment list, **Then** each environment shows its name, its endpoint count ("No endpoints", "1 endpoint", "N endpoints") and its push mode ("Push to One Endpoint" / "Push to All Endpoints").
6. **Given** an environment is selected, **When** the user looks at the detail, **Then** it shows the environment name, its push mode, "Who can send: …" with the assigned users and roles (or "No users or roles assigned"), an **Add Endpoint** button, a more-actions menu, and the endpoints table.
7. **Given** there are no environments the user can see, **When** the dialog opens, **Then** it shows "No environments configured", a short explanation and an **Add Environment** button instead of the two panes.
8. **Given** the selected environment has no endpoints, **When** the detail shows, **Then** the endpoints area shows "No endpoints in this environment" with a hint that nothing can be pushed there until an endpoint is added.
9. **Given** the queue has a search, a status filter or a page set, **When** the user closes the dialog without pending changes (X, **Cancel**, ESC or a click outside it), **Then** the dialog closes at once and the queue keeps its search, filter, selection and page.

---

### User Story 3 - Edit environments and endpoints, then save them together (Priority: P1)

An administrator makes several changes in the dialog — creates an environment, sets who can send to it, adds endpoints to it, switches an endpoint off, deletes another — sees all of them reflected in the dialog as they go, and sends them to the server with one **Save**. If they change their mind, **Cancel** throws the changes away.

**Why this priority**: Environment and endpoint management is the core of the old tab, and the design's Save model is how every change in this dialog reaches the server.

**Independent Test**: Make one change of each kind (create, edit and delete an environment; create, edit, enable/disable and delete an endpoint), check the dialog shows them before saving, press Save, reopen the dialog and the Configuration tab and confirm every change persisted. Repeat with Cancel and confirm nothing persisted.

**Acceptance Scenarios**:

1. **Given** the dialog is open, **When** the user clicks **New** (or **Add Environment** in the empty state), **Then** an Add Environment dialog opens on top with: Environment name (required), Push mode as two selectable cards ("Push to One Endpoint — each bundle goes to a single endpoint", "Push to All Endpoints — each bundle goes to every endpoint"; One is preselected), and "Who can send to this environment" as a searchable users-and-roles picker.
2. **Given** the Add Environment dialog, **When** the user confirms with an empty name, or with a name another environment in the dialog already uses, **Then** it stays open and says why.
3. **Given** valid values, **When** the user confirms the Add Environment dialog, **Then** the new environment appears in the list, selected, marked as not yet saved; nothing is sent to the server yet.
4. **Given** an environment is selected, **When** the user opens its more-actions menu (or right-clicks it in the list), **Then** they see Edit, Delete Push History and Delete (Delete styled as dangerous, separated from the others). Editing reopens the environment dialog filled with its current values.
5. **Given** an environment is selected, **When** the user clicks **Add Endpoint**, **Then** an Add Endpoint dialog opens on top, with the subtitle "Environment: {name}", Endpoint name (required), Type (required) and an Enabled switch that is on by default, and the fields of the chosen type (User Story 4).
6. **Given** the endpoints table, **When** the user flips an endpoint's Enabled switch, edits an endpoint, or deletes one after confirming "Delete endpoint {name}?", **Then** the table shows the change at once, the row is marked as not yet saved (or, for a deletion, shown as pending removal), and nothing is sent to the server yet.
7. **Given** the user deletes an environment after confirming "Delete environment {name}?" (which warns that its endpoints will be removed and it cannot be undone once saved), **When** the confirmation closes, **Then** the environment leaves the list and the first remaining environment is selected; the deletion is sent on Save.
8. **Given** an environment with pending endpoint edits, **When** the user deletes the environment, **Then** the deletion replaces those edits; choosing Cancel on a later discard prompt keeps every pending change, the deletion included, and choosing Discard puts the environment and its endpoints back as they are saved.
9. **Given** the user deletes environment "Prod" and renames "Staging" to "Prod" (or deletes endpoint "A" and adds a new endpoint "A") before one Save, **When** they press Save, **Then** both changes succeed.
10. **Given** the user creates an endpoint and deletes it, or edits an endpoint twice, or switches it off and on again, before one Save, **When** they press Save, **Then** only the net effect is sent: nothing, one update with the final values, and nothing.
11. **Given** there are pending changes, **When** the user looks at the dialog, **Then** they can tell that there are unsaved changes and which environments and endpoints they affect, and **Save** is enabled; with no pending changes Save is disabled.
12. **Given** pending changes, **When** the user presses **Save**, **Then** every pending change is sent to the server, a progress indicator shows while saving, and on success the dialog closes, a confirmation says the environments were saved, and reopening the dialog shows the saved state.
13. **Given** pending changes, **When** the user closes the dialog by any means (X, **Cancel**, or ESC or a click outside it while no other dialog is open on top of it), **Then** they are asked "Discard unsaved changes?"; confirming discards them and closes the dialog, cancelling returns to the dialog with every change intact.
14. **Given** some changes fail on Save (User Story 6), **When** saving ends, **Then** the dialog stays open as described there.

---

### User Story 4 - Configure an endpoint and get its authorization token (Priority: P1)

An administrator adds the servers or buckets an environment pushes to, choosing the endpoint type and filling the fields that type needs, and gets an authorization token from a receiving server without leaving the dialog.

**Why this priority**: An environment without a working endpoint cannot receive anything; the endpoint form is where most configuration mistakes happen.

**Independent Test**: In one environment, add an HTTP endpoint using Get Token, an HTTPS endpoint with a pasted token, and (with a Platform license) an AWS S3 and a Static endpoint; try saving a Dynamic endpoint without a token; Save; reopen and confirm every endpoint persisted and works.

**Acceptance Scenarios**:

1. **Given** the Type list, **When** the install has a Platform license, **Then** it offers Dynamic dotCMS HTTP, Dynamic dotCMS HTTPS, Static AWS S3 and Static; **When** it does not, **Then** only the two Dynamic types are offered.
2. **Given** a Dynamic type is chosen, **When** the form shows its fields, **Then** it asks for Address (required), Port (required; prefilled 80 for HTTP and 443 for HTTPS) and "Authorization token or file path", with a **Get Token** button.
3. **Given** a new Dynamic endpoint, **When** the user confirms it with an empty or blank token field, **Then** the form stays open and says an authorization token or key file is required.
4. **Given** a Static or Static AWS S3 type is chosen, **When** the form shows its fields, **Then** it asks for Properties as one `key=value` per line, prefilled with that type's template, with the hint that `{hostname}` and `{languageIso}` are replaced at push time.
5. **Given** the user clicks **Get Token**, **When** they enter the receiving server's login, password and an expiration date and request it, **Then** the token is requested from the receiving server right away and, on success, fills the token field; on failure the server's message is shown and the field is unchanged. Either way the password is cleared from the form.
6. **Given** a user who is not a CMS Admin, or a server where requesting tokens from receivers is turned off, **When** they open the endpoint form, **Then** **Get Token** is not offered, and the form says a token can be pasted instead.
7. **Given** the user edits an existing endpoint, **When** the form opens, **Then** it is titled Edit Endpoint and is filled with the endpoint's current values; an authorization token already stored is not displayed, and leaving the token field empty keeps the stored one.
8. **Given** the endpoints table, **When** the user looks at a row, **Then** it shows the endpoint name with its address underneath (`protocol://address:port` for Dynamic types, the bucket or publish target for Static types), its type, its status (User Story 7), and an Enabled switch; a row actions menu appears on hover with Check Integrity (where allowed), Edit and Delete.

---

### User Story 5 - Delete push history and check integrity (Priority: P2)

An administrator clears an environment's push history when they need to resend everything, and checks whether a receiving server and this server agree on content types, sites, folders, pages, files and roles, fixing or discarding the conflicts found.

**Why this priority**: Part of parity and important for keeping environments healthy, but environments and endpoints can be managed and used without them.

**Independent Test**: Delete an environment's push history and confirm the next push resends everything; run Check Integrity against a reachable receiver with no conflicts, an unreachable one, and one with a known conflict (fix locally, fix remotely and discard each work).

**Acceptance Scenarios**:

1. **Given** a saved environment, **When** the user chooses Delete Push History and confirms "Delete push history for {name}?", **Then** the push history is deleted on the server right away (this is an action, not a pending change) and a banner says the next push to that environment will resend all content.
2. **Given** an environment or endpoint that is not yet saved, or has pending changes, **When** the user opens its menu, **Then** Delete Push History and Check Integrity are not offered for it until the changes are saved.
3. **Given** an environment in Push to One mode, **When** the user opens endpoint row menus, **Then** Check Integrity is offered only on the first endpoint; in Push to All mode, on every endpoint; never on AWS S3 or Static endpoints.
4. **Given** the user chooses Check Integrity, **When** the check starts, **Then** a dismissible "Checking integrity…" banner names the endpoint and that endpoint's status shows Checking until the check finishes; a check already running when the dialog opens is followed the same way.
5. **Given** the check cannot start, **When** the server answers, **Then** a red banner titled "Integrity check could not start" shows the server's message; **Given** it finishes with no conflicts, **Then** a green banner says the endpoint is in sync.
6. **Given** the check finishes with conflicts, **When** the result arrives, **Then** an Integrity results dialog opens listing the conflicts grouped by type — Content Types, Sites, Folders, HTML Pages, File Assets, Roles — showing only the types that have conflicts; the user can fix each type on this server or the remote one, or discard the conflicts, and each outcome is reported.

---

### User Story 6 - Understand and recover from a save that partly fails (Priority: P1)

When some of the changes sent by Save are refused by the server (a duplicate name, an endpoint without a usable key, an environment someone else deleted), the administrator sees which ones failed and why, keeps the failed changes to fix them, and does not lose or repeat the ones that succeeded.

**Why this priority**: With one Save for many changes, a partial failure is a normal outcome; getting it wrong either loses work or saves things twice.

**Independent Test**: Prepare three pending changes where the middle one will be refused (for example, an endpoint whose key file does not exist); press Save; check the other two are saved, the failed one is still pending with the server's message, fix it, Save again and confirm nothing is duplicated.

**Acceptance Scenarios**:

1. **Given** pending changes, **When** some succeed and others are refused on Save, **Then** the dialog stays open, a banner says how many changes were saved and how many failed, and each failed environment or endpoint is marked with the server's message.
2. **Given** a partial failure, **When** the user looks at the dialog, **Then** the changes that succeeded are no longer pending (they are saved and are not sent again), and the failed ones are still pending and can be edited.
3. **Given** a change that depends on another — an endpoint added to an environment that is created in the same Save — **When** the environment's creation fails, **Then** its endpoints are not sent, stay pending, and are marked as waiting on the environment.
4. **Given** a partial failure, **When** the user fixes the failed changes and presses Save again, **Then** only the still-pending changes are sent.
5. **Given** a partial failure, **When** the user closes the dialog, **Then** the discard prompt applies only to the changes still pending; the saved ones stay saved.
6. **Given** every change fails, **When** saving ends, **Then** nothing is shown as saved and all changes stay pending with their messages.
7. **Given** the connection is lost during Save, **When** it comes back, **Then** the dialog stays open, reloads what is saved on the server in place, keeps the changes whose outcome is unknown pending, and marks them for the user to review against what was reloaded before saving again; nothing pending is lost.

---

### User Story 7 - See whether each endpoint is reachable (Priority: P2)

An administrator looking at an environment sees, per endpoint, whether the receiving server can be reached and accepts its token, without running an integrity check.

**Why this priority**: Shown in the design and useful for spotting broken endpoints, but every other story works without it. It needs a new server capability, which this feature builds (dotCMS/core#38027).

**Independent Test**: With one reachable endpoint with a valid token, one unreachable endpoint and one with an expired token, open the environment and check each row's status and reason.

**Acceptance Scenarios**:

1. **Given** an environment is shown, **When** its endpoints load, **Then** each Dynamic endpoint's status shows **Checking…** and then **Success** (reachable and token accepted) or **Failed** with the reason available to the user (unreachable, token invalid or expired).
2. **Given** an AWS S3 or Static endpoint, **When** its row shows, **Then** its status is a neutral "—".
3. **Given** a receiver is slow or unreachable, **When** the environment is shown, **Then** the rest of the dialog is usable at once and that row shows Failed when the wait runs out.
4. **Given** the status check runs, **When** it finishes, **Then** nothing has changed on this server or the receiver, no integrity check was started, and the stored token appears nowhere in what the check returns or logs.
5. **Given** a receiver running an older dotCMS version, **When** its status is checked, **Then** the row shows Success when the receiver answers an existing authenticated read, Failed "token invalid" or "token expired" when it refuses the token as such, Failed "unreachable" when it does not answer within the wait, and "—" with "Status not available for this receiver" for any other answer; never an error that breaks the dialog.
6. **Given** a user who is neither a CMS Admin nor has the Configuration tool, **When** they ask the server for an endpoint's status directly, **Then** the server refuses.
7. **Given** a new endpoint, or a saved one whose address, port or token has a pending edit, **When** its row shows, **Then** its status is "—" with "Unsaved" until it is saved.
8. **Given** the user selects several environments quickly, **When** status checks are still running for one no longer selected, **Then** their results do not change what is shown, and an endpoint checked moments ago is not checked again right away.

---

### User Story 8 - See who pushed a bundle and whether it was sent or received (Priority: P2)

A publisher looking at the queue sees, per bundle, who pushed it, or, on a server in the middle of a chain (for example staging), that the bundle was received from another server and from which one. This answers "who sent this?" and stops a bundle that staging received and then pushed on to production from looking like it was pushed twice.

**Why this priority**: Requested in feedback on the first Angular version, and it removes a real source of confusion on chained servers, but the queue works without it.

**Independent Test**: Push a bundle as one user and retry it as another; on a second server, receive a bundle from the first and upload one manually; check the "Pushed by" column on both servers, including for a bundle pushed before this change.

**Acceptance Scenarios**:

1. **Given** a bundle this server sent, **When** the user looks at its row, **Then** the "Pushed by" column shows the full name of the user who pushed it, or who last retried it, with a **Sent** tag.
2. **Given** a sent bundle pushed before this feature existed, **When** the user looks at its row, **Then** the column shows the bundle's creator with the Sent tag, since who pushed it was never recorded.
3. **Given** a bundle received from another server, **When** the user looks at its row, **Then** the column shows a **Received** tag with "from {host}", and keeps showing it after the bundle finishes publishing or fails.
4. **Given** a bundle uploaded manually on this server, **When** the user looks at its row, **Then** the column shows a Received tag with the name of the user who uploaded it.
5. **Given** a New row (an unsent bundle), **When** the user looks at it, **Then** the column shows the bundle's creator.
6. **Given** a sent bundle that is still being prepared, bundled or scheduled, **When** the user looks at its row, **Then** it is already shown as Sent.
7. **Given** the bundle details dialog, **When** it opens, **Then** it shows the same who-pushed and sent-or-received information.
8. **Given** a user without access to the Publishing Queue tool, **When** they ask the server directly for the publishing list or a bundle's details, **Then** the server refuses, as it does today, so other users' names are not exposed to them.

---

### Edge Cases

- **Unlicensed install**: below the Professional license level the Publishing Environments dialog shows the unlicensed state instead of the environment list (the Publishing Queue already requires the license, so this is a fallback).
- **Non-admin creates an environment that excludes their own roles, or that has no endpoints**: it stays listed. The dialog lists every environment to everyone who may manage environments, as the Configuration tab does (FR-037); who can send to it only affects pushing.
- **Many unsent bundles**: New rows are not capped; on an install with many abandoned unsent bundles the first page grows accordingly. Accepted for this feature; search and the New filter narrow them.
- **Name swap in one Save** (environment or endpoint A renamed to B and B to A): no order of requests can apply it, so one of the renames is reported as a failed change (User Story 6) and can be finished with a second Save.
- **Pending change to something another admin deleted meanwhile**: on Save the server refuses it; it is reported as a failed change (User Story 6), not lost silently.
- **Two admins editing the same environment**: the last save wins, as in the Configuration tab.
- **Pending changes and a running integrity check**: an integrity check runs against the saved configuration only, which is why it is not offered on unsaved or changed endpoints.
- **Integrity check still running when the dialog is closed**: it keeps running on the server; reopening the dialog resumes following it.
- **Deleting (pending) the environment whose endpoint is being checked**: the banner stays until the check finishes or is dismissed; the deletion is only sent on Save.
- **Switching environments while a banner is shown**: the banner belongs to the environment it was raised for and is cleared when another environment is selected.
- **Server error on load**: the dialog shows an error state with the server's message instead of an empty list that looks like "No environments configured".
- **Long names and addresses**: names truncate in the list; endpoint addresses wrap rather than overflow the table.
- **A New row whose bundle id is not a time-ordered id** (bundles created by old versions): Date Entered and Last Update show "—".
- **A New row whose item count cannot be read**: the Items cell shows "—" and the row still opens.
- **"Receive From"** (receiving servers for installs with token authentication turned off): not part of the dialog (see Assumptions).
- **A bundle whose publishing history cannot be read**: "Pushed by" shows the people it knows about and no Sent or Received tag, rather than a wrong one.
- **A user who pushed a bundle and was later deleted**: "Pushed by" shows "—" for that user instead of failing the row.
- **Rolling back to a version without this feature**: the extra stored "who pushed" information is ignored by the older version; nothing breaks and nothing needs cleaning up.

## Requirements *(mandatory)*

### Functional Requirements

**Publishing Queue v2 (built in dotCMS/core#38038, except FR-009 and FR-010)**

- **FR-001**: The queue table MUST show the user's unsent bundles (every user's, for a CMS Admin) as rows with a **New** status, above the first page of sent bundles, without counting them in the page total.
- **FR-002**: A New row MUST show the bundle's name, id, number of items, Date Entered and Last Update. The dates come from the creation time carried by the bundle id; when it carries none they MUST show "—". When the item count is unavailable it MUST show "—".
- **FR-003**: A New row MUST offer **Set up** and a more-actions menu with only **Generate / download** and **Delete**; clicking the row or its item count MUST open Set up.
- **FR-004**: The Set Up dialog MUST show one bundle's items (name and type, paged), let the user remove an item, and offer **Remove** (delete the bundle after confirming), **Download** and **Configure** (choose push options and an environment, then send). The table MUST refresh when the dialog closes.
- **FR-005**: A content item in the Set Up dialog MUST open in the side panel over the dialog, by click or Enter, in the editor its type uses; a save or delete there MUST reload the dialog's items, and closing the panel MUST return focus to the item's row.
- **FR-006**: The status filter MUST include a **New** option, combinable with the other statuses; a search term MUST narrow New rows by name. New rows MUST NOT be paged: every New row that matches the filter and search shows above the first page of sent bundles, and on no other page. With only **New** selected, the table MUST show every unsent bundle at once and the page controls MUST have no further page to move to. New rows MUST NOT be capped, MUST stay pinned above the sent bundles, newest first, and a CMS Admin's search MUST match every user's unsent bundles, not only their own. Sent bundles MUST be ordered by Last Update, most recent first; the table MUST NOT offer column sorting, matching the legacy queue, which has none.
- **FR-007**: New rows MUST reload on Refresh, after any change made from the queue, and when the browser tab regains focus.
- **FR-008**: The toolbar MUST show **Upload Bundle**, and the **Publishing Environments** button per FR-011 and FR-012, when no bundles are selected; bulk actions replace them while bundles are selected.
- **FR-009**: Bulk **Retry** MUST act only on selected bundles that have been sent; selected New rows MUST be skipped. Bulk **Delete** MUST include selected New rows.
- **FR-010**: At 1280 px wide and above, Date Entered and Last Update MUST show their full value without clipping.

**Publishing Environments — entry point and access**

- **FR-011**: The **Publishing Environments** button MUST be shown only to users who can open the Publishing Queue (Beta) and are also CMS Admins or have access to the Configuration tool. Access to the Configuration tool alone does not make the button reachable, and having it does not change who may use the Publishing Queue.
- **FR-012**: Clicking it MUST open a dialog titled "Publishing Environments", sized for the two-pane layout and never larger than the browser window, with a footer holding **Cancel** and **Save**.
- **FR-013**: The dialog MUST NOT add a menu entry, tool or address of its own; it is reachable only from the Publishing Queue (Beta) toolbar.
- **FR-014**: Closing the dialog MUST leave the queue's search, status filter, selection and page unchanged.

**Environments and endpoints**

- **FR-015**: The dialog MUST list every environment the user can see, each with name, endpoint count and push mode, and show the selected environment's detail beside the list, including "Who can send" with the assigned users and roles or "No users or roles assigned".
- **FR-016**: The dialog MUST show an empty state with **Add Environment** when the user can see no environments, and an error state with the server's message when environments cannot be loaded.
- **FR-017**: Users MUST be able to create, edit and delete an environment, with a required unique name, a push mode (Push to One Endpoint, default; Push to All Endpoints) and any number of users and roles allowed to send to it, picked through a search; edit and delete are reached from the more-actions menu or by right-clicking the environment.
- **FR-018**: Users MUST be able to create, edit, enable or disable, and delete an endpoint in the selected environment, with a required name, a required type, the fields that type requires, and an Enabled switch (on by default). Deleting MUST ask for confirmation.
- **FR-019**: The endpoint types MUST be Dynamic dotCMS HTTP, Dynamic dotCMS HTTPS, Static AWS S3 and Static; the two Static types MUST be offered only with a Platform license.
- **FR-020**: Dynamic types MUST require Address, Port (prefilled 80 / 443) and, for a new endpoint, a non-blank authorization token or key file path; Static types MUST accept their configuration as `key=value` properties, prefilled with the type's template.
- **FR-021**: Users MUST be able to request an authorization token from a receiving server by entering its login, password and an expiration date; the request is made at once and, on success, the token fills the field. The password MUST never be stored or logged, and MUST be cleared from the form once the request finishes. Get Token MUST be offered only where the server allows it today (CMS Admins, on servers where requesting tokens from receivers is turned on); otherwise the form MUST say a token can be pasted instead.
- **FR-022**: Editing an endpoint MUST NOT display an already stored authorization token; leaving the token field empty MUST keep the stored token.
- **FR-023**: The endpoints table MUST show, per endpoint, name with address, type, status and an Enabled switch, plus a row actions menu with Check Integrity (where allowed), Edit and Delete.

**Saving**

- **FR-024**: Creating, editing and deleting environments and endpoints, and enabling or disabling endpoints, MUST be held in the dialog as pending changes and shown at once, and MUST be sent to the server only when the user presses **Save**.
- **FR-025**: The dialog MUST show that there are unsaved changes and which environments and endpoints they affect; **Save** MUST be enabled only while there are pending changes.
- **FR-026**: ESC and a click outside MUST close only the topmost open layer (a confirmation, the Get Token form, an endpoint or environment form, the Integrity results, the discard prompt, or the dialog itself), and focus MUST return to the element that opened that layer. Closing the dialog itself with pending changes (X, Cancel, or ESC or a click outside when it is the topmost layer) MUST ask "Discard unsaved changes?"; confirming discards them and closes, cancelling returns to the dialog with the changes intact. Without pending changes the dialog MUST close at once.
- **FR-027**: Before Save, pending changes to the same environment or endpoint MUST be combined into their net effect: created then deleted sends nothing, edited then deleted sends only the deletion, several edits send one update with the final values, and switching Enabled back to its saved value sends nothing. Deleting an environment replaces any pending changes to its endpoints. Save MUST send deletions first, then updates, then creations, with environments created before their endpoints and endpoints deleted before their environment, so that a name freed in the same Save can be reused. On Save, each remaining change MUST be sent once. When every change succeeds, the dialog MUST close and confirm the save. When some fail, the dialog MUST stay open, report how many were saved and how many failed, mark each failed environment or endpoint with the server's message, keep the failed changes pending and editable, and stop treating the successful ones as pending.
- **FR-028**: A change that depends on another pending change (an endpoint of an environment created in the same Save) MUST NOT be sent when the change it depends on fails; it MUST stay pending, marked as waiting on it.
- **FR-029**: When the outcome of a change is unknown (the connection was lost during Save), the dialog MUST stay open, reload the saved state from the server in place once it can, keep the change pending and mark it for the user to review against what was reloaded; no pending change may be lost.
- **FR-030**: Delete Push History, Get Token, Check Integrity and the integrity fix and discard actions MUST take effect on the server immediately, not on Save. Delete Push History, Check Integrity and the integrity fix and discard actions MUST be offered only for environments and endpoints that are saved and have no pending changes. Get Token MUST be available in the endpoint form whether the endpoint is new, saved or has pending changes, since its only effect is to fill the form's token field; the token reaches the endpoint on Save.

**Push history and integrity**

- **FR-031**: Users MUST be able to delete a saved environment's push history after confirming, with the outcome reported.
- **FR-032**: Check Integrity MUST be offered on the first endpoint of a Push to One environment, on every endpoint of a Push to All environment, and never on Static or Static AWS S3 endpoints.
- **FR-033**: While a check runs, the dialog MUST show a dismissible "Checking integrity…" banner naming the endpoint and a Checking status on its row, and MUST follow the check until it finishes, including checks already running when the dialog opens. When a check cannot start, it MUST show an error banner with the server's message; when it finishes without conflicts, a success banner.
- **FR-034**: When a check finds conflicts, the dialog MUST open an Integrity results dialog grouping them by Content Types, Sites, Folders, HTML Pages, File Assets and Roles, and let the user fix each type on this server or on the remote one, or discard the conflicts, reporting each outcome.

**Endpoint status**

- **FR-035**: The Status column MUST show each Dynamic endpoint's current health, fetched with a lightweight check that has no side effects (never an integrity check): **Success** when the receiver is reachable and accepts the stored token; **Failed** when it is unreachable or the token is invalid or expired, with the reason available to the user; **Checking…** while loading or while an integrity check runs on that endpoint; a neutral "—" for Static and Static AWS S3 endpoints; and a neutral "—" with "Disabled" for an endpoint whose Enabled switch is off, which a push skips, so it is not checked and its receiver is not contacted. A slow or unreachable receiver MUST NOT delay the rest of the dialog. A new endpoint, or one whose address, port or token has a pending edit, MUST show "—" with "Unsaved" instead of checking what is stored. Results for an environment that is no longer selected MUST NOT change the view, and an endpoint MUST NOT be checked again within a short interval of its last check.
- **FR-035a**: The server MUST offer that lightweight check as part of this feature (it does not exist today; dotCMS/core#38027 is delivered here). For a given endpoint it MUST report whether the receiver answered within a bounded wait and whether it accepted the endpoint's stored token, with a reason on failure. It MUST NOT contact the receiver of a disabled endpoint, MUST NOT change anything on either server, MUST NOT run or start an integrity check, MUST be allowed only for CMS Admins and Configuration users (FR-036), and MUST NOT reveal the stored token in its answer or its logs. A refused token MUST NOT count as a failed login on the receiver (today nothing on the receiver counts it), and the repeat limit in FR-035 keeps refused checks from filling the receiver's logs.
- **FR-035b**: The check MUST work against receivers that run an older dotCMS version which knows nothing about it, by making an existing authenticated read that changes nothing: if the receiver answers it, **Success**; if the receiver refuses the token as invalid or as expired, **Failed** with that reason; if it does not answer within the wait, **Failed** "unreachable"; any other answer, a neutral "—" with "Status not available for this receiver".

**Access, license and compatibility**

- **FR-036**: Every server operation the dialog uses MUST be allowed only for CMS Admins and users with the Configuration tool. This is the server's existing behavior for environment and endpoint changes, endpoint reads, integrity checks and push-history deletion; this feature MUST NOT loosen it.
- **FR-037**: The dialog MUST list every environment, including environments with no endpoints and environments none of the user's roles can send to, to everyone allowed to manage environments (FR-036), as the Configuration tab does today. Which environments a user may push to (the push dialog's list, filtered by the user's roles) MUST NOT change.
- **FR-038**: Below the Professional license level the dialog MUST show the unlicensed state instead of the environment list.
- **FR-039**: The Configuration tool's Publishing Environments tab MUST keep working unchanged, so rolling back this feature requires no code change or redeploy; environments and endpoints changed in either place MUST appear in the other.
- **FR-040**: Every action the Configuration tab offers today MUST be available in the dialog, except "Receive From".

**Who pushed, sent or received (dotCMS/core#38074)**

- **FR-041**: The system MUST record which user pushed a bundle every time it is pushed, from every way a push can start (the Publishing Queue's Configure & Send, the legacy push dialog, the legacy push of an existing bundle, and the Push and Push Now workflow actions), and MUST replace it with the retrying user whenever a bundle is retried, from the new or the legacy queue.
- **FR-042**: The system MUST tell, for every bundle in the queue, whether this server sent it or received it, in every status, including bundles pushed before this feature existed, without migrating existing data.
- **FR-043**: For a received bundle, the system MUST report the host it came from; for a bundle uploaded manually, the user who uploaded it and no host.
- **FR-044**: The publishing list and a bundle's details MUST report who pushed the bundle (when recorded), who created it, whether it was sent or received, and the host it came from (for received bundles); the list of unsent bundles MUST report who created each one. Each of these MUST be empty, not wrong, when it is not known.
- **FR-045**: The queue table MUST show a "Pushed by" column: for a sent bundle, the pusher's full name (or the creator's when the pusher was not recorded) with a **Sent** tag; for a received bundle, a **Received** tag with "from {host}", or the uploader's name for a manual upload; for a New row, the creator. When whether a bundle was sent or received cannot be told (its publishing history cannot be read), the column MUST show the people it knows about with no Sent or Received tag, never a guessed one. The bundle details dialog MUST show the same information.
- **FR-046**: The publishing list and bundle details MUST stay available only to users with access to the Publishing Queue, the legacy or the Beta tool, as they are today; since they now carry other users' names, this feature MUST NOT loosen that.
- **FR-047**: Recording who pushed a bundle MUST NOT change how the publishing history is stored, so a rollback to an earlier version keeps reading it.

### Key Entities

- **Unsent bundle (New row)**: a bundle a user has created and added content to but not sent. Has a name, an id that carries its creation time, an owner and its items.
- **Bundle item**: a piece of content or other asset queued in a bundle; has a name and a type.
- **Environment**: a named push-publishing destination. Has a push mode (to one endpoint or to all), the users and roles allowed to send to it, and its endpoints.
- **Endpoint**: a receiver inside an environment. Has a name, a type (Dynamic HTTP / HTTPS, Static AWS S3, Static), an address and port or a set of properties, an authorization token or key file (Dynamic types), an enabled flag, and a current status.
- **Pending change**: an environment or endpoint creation, edit, enable/disable or deletion made in the dialog and not yet saved; after a failed Save it carries the server's message, and it may depend on another pending change.
- **Authorization token**: a credential issued by a receiving server for a given user and expiration date, stored on the endpoint and used to authenticate pushes. Secret: never shown once stored.
- **Integrity check / conflict**: a background comparison between this server and one endpoint, with a state (running, finished, could not start) and, when finished, conflicts grouped by type that can be fixed on either side or discarded.
- **Push history**: the record of what has already been pushed to an environment; deleting it makes the next push resend everything.
- **Bundle origin**: for each bundle in the queue, who created it, who pushed or last retried it (when recorded), whether this server sent or received it, and, for received bundles, the host it came from.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 100% of the actions available in the Configuration tab's Publishing Environments section (except Receive From) can be completed from the dialog.
- **SC-002**: An administrator can open the dialog from the queue, create an environment, add a working Dynamic endpoint using Get Token and save, in under 3 minutes, without leaving the Publishing Queue.
- **SC-003**: After a Save in which some changes fail, 0 successful changes are sent again by the next Save and 0 failed changes are lost.
- **SC-004**: 0 pending changes are lost without the user confirming the discard prompt.
- **SC-005**: A user can find an unsent bundle and send it from the queue in under 1 minute, without opening any other tool.
- **SC-006**: Users who are neither CMS Admins nor have the Configuration tool never see the Publishing Environments button, and 0 of the server operations the dialog uses succeed for them.
- **SC-007**: Closing the dialog returns the user to the queue with search, filter, selection and page unchanged in 100% of cases.
- **SC-008**: A bulk Retry never sends a retry request for a New row.
- **SC-009**: On a server that both receives and sends bundles, 100% of queue rows are labelled Sent or Received correctly, so no received bundle looks like a duplicate push.
- **SC-010**: Every bundle pushed or retried after this feature ships shows the name of the user who did it.

## Legacy Considerations *(dotCMS-specific — mandatory)*

- **Existing behavior touched**: the Publishing Queue (Beta) (unsent bundles, the Set Up dialog, the toolbar, the status filter); the list of unsent bundles the legacy tools also use, which now reports an item count per bundle (an added field; existing users of the list ignore it); push-publishing environment and endpoint management, today in the legacy Configuration tool (server-rendered pages and legacy actions); and the server-to-server push authentication between a sender and its receivers, which the new endpoint status check (FR-035a) exercises without sending anything. The status check is a new server operation. The publishing list and details gain fields (additive); who may read them does not change (FR-046). Managing environments gets a listing of every environment for those allowed to manage them (FR-037), matching the Configuration tab; the role-filtered list used for pushing is unchanged. Who pushed a bundle is stored in a new optional field of the bundle record, added by an upgrade (dotCMS/core#38074); older versions ignore it, so a rollback is safe, and the publishing history format does not change (FR-047). Every push path, including the legacy push dialog and the workflow push actions, starts recording the pusher.
- **Backward-compatibility expectations**: the legacy Publishing Queue tool and the Configuration tab keep working unchanged; the Configuration tab remains the place for "Receive From". Environments, endpoints and tokens created in either place are the same data and appear in both. The only schema change is one new optional field on the bundle record, with no backfill. Rolling back is hiding the button or the Beta portlet; nothing needs migrating back.
- **Known related decisions**: the Publishing Queue (Beta) migration (dotCMS/core#34734) hosts this feature; Dojo-to-Angular migrations keep the legacy screen available until the new one is promoted (promotion is dotCMS/core#36483, out of scope). Server-side access to environments, endpoints, integrity checks and push-history deletion was already restricted to CMS Admins and Configuration users by dotCMS/core#38286, #38346, #38023 and the push-history permission checks. The plan will consult `dotCMS/platform-adrs`.

## Dependencies

| Dependency | What it provides | Blocks | Issue |
|---|---|---|---|
| Endpoint status check | A lightweight, side-effect-free check of whether each receiver is reachable and accepts its token | Nothing outside this feature: it is built here (FR-035a, FR-035b) | dotCMS/core#38027 (not started; delivered by this feature) |
| Endpoint key required | The server refuses to store a push publishing endpoint without a usable key (empty, blank, or a missing or unreadable key file) | Nothing; FR-020 matches it, and FR-027 reports its refusals | dotCMS/core#38702 (in review) |

## Assumptions

- The rule for who may manage environments is the one the server already applies: CMS Admin or access to the Configuration tool. No new permission or role is introduced.
- Saving sends one server request per pending change; there is no all-or-nothing save on the server, which is why partial failures are reported per change (FR-027) rather than rolled back.
- Delete Push History and integrity checks are actions on existing server state, not configuration edits, so they act immediately even though edits wait for Save (FR-030). Get Token also acts immediately, but on the receiving server: it only fetches a token into the form, so it needs no saved endpoint. Both behaviors are visible in the design.
- "Receive From" (the list of receiving servers used when token-based push authentication is turned off) is not part of the dialog. Token-based authentication is on by default; installs that turn it off keep using the Configuration tab.
- The Integrity results dialog and the discard prompt have no visual design yet; they follow the rest of the dialog's style, and the integrity results follow the Configuration tab's six-type dialog.
- The users-and-roles picker searches the same users and roles the Configuration tab offers today.
- The Publishing Queue already requires the Professional license; the dialog's unlicensed state is a fallback, not a new gate.
- Integrity checks are never run automatically, because they make the receiver export all of its content metadata.
- Bundles received from another server do not carry the remote user who pushed them, so "Pushed by" for them shows only the host they came from.
- Out of scope, each worth its own issue: the queue job rewriting the status of received bundles on the receiving server, and the bundle owner set when generating a bundle never being saved (both noted in dotCMS/core#38074).
