# GitHub Project #7 — Field Reference

**Contents:** [Status field](#field-status) · [Technology field](#field-technology) · [Priority field](#field-priority) · [Sprint / Iteration fields](#sprint--iteration-fields) · [Filter by status (fast)](#filter-issues-by-status-fast--flat-structure) · [Filter by sprint (GraphQL)](#filter-issues-by-sprint-iteration-graphql--full-fieldvalues) · [Filter by epic (GraphQL)](#filter-issues-by-epic-graphql--sub-issues) · [Type Labels](#type-label-taxonomy)

```
Project: dotCMS - Product Planning
Project Number: 7
Project Node ID: PVT_kwDOAA9Wz84AKDq_
```

## Field: Status

Field ID: `PVTSSF_lADOAA9Wz84AKDq_zgGQTm4`

| Option | Option ID |
|---|---|
| New | `f75ad846` |
| Future | `47fc9ee4` |
| Next 2-4 Sprints | `25ecbb2a` |
| Next Sprint | `69d37ccf` |
| Current Sprint Backlog | `98236657` |
| On Hold | `085afabe` |
| In Progress | `2d61e9f1` |
| In Review | `d773edc0` |
| QA | `48373cc3` |
| Done | `0a6e784e` |

> Default on creation: **New** (set automatically — do not set via mutation)

## Field: Technology

Field ID: `PVTSSF_lADOAA9Wz84AKDq_zgH5iBk`

| Option | Option ID |
|---|---|
| Platform | `dd7e7bda` |
| Front-end | `0db2723c` |
| Java | `82b4e691` |
| Go-To-Market | `4ab07e09` |
| FE and BE | `227314e6` |

## Field: Priority

Field ID: `PVTSSF_lADOAA9Wz84AKDq_zg8SfMQ`

| Option | Option ID |
|---|---|
| Low | `2fd28bd8` |
| Medium | `2d9f80db` |
| High | `6baeb606` |
| Critical | `25ea92ea` |

---

## Sprint / Iteration Fields

Project #7 holds sprint schedules in iteration fields named `{Name} Sprint` (e.g., `Falcon Sprint`, `Scout Sprint`). These are GitHub Project V2 **iteration fields** — distinct from the Status single-select field — and hold the actual sprint schedule. They are project fields, not labels: pick one by its name, never through a label.

### Known sprint field IDs (stable — one per field, does not change per sprint)

| Field name | Field ID |
|---|---|
| Falcon Sprint | `PVTIF_lADOAA9Wz84AKDq_zgcwTUQ` |
| Maintenance Sprint | `PVTIF_lADOAA9Wz84AKDq_zgIGutk` |
| Scout Sprint | `PVTIF_lADOAA9Wz84AKDq_zgdo3T0` |
| Platform Sprint | `PVTIF_lADOAA9Wz84AKDq_zgj83DM` |

> These were the only iteration fields as of 2026-02-27. Run the discovery query below for the current list.

### Discover all sprint fields and their iterations

```bash
gh api graphql -f query='
  {
    node(id: "PVT_kwDOAA9Wz84AKDq_") {
      ... on ProjectV2 {
        fields(first: 50) {
          nodes {
            ... on ProjectV2IterationField {
              id
              name
              configuration {
                iterations { id title startDate duration }
                completedIterations { id title startDate duration }
              }
            }
          }
        }
      }
    }
  }'
```

Each iteration object has: `id`, `title` (e.g. "Sprint 42"), `startDate` (YYYY-MM-DD), `duration` (days).

### Identify current / next / previous sprint

From the field's `configuration`:

| User intent | Which iteration |
|---|---|
| "current sprint" / "this sprint" | `iterations[]` where `startDate` ≤ today AND `startDate + duration days` > today |
| "next sprint" | `iterations[]` where `startDate` > today, earliest one |
| "last sprint" / "previous sprint" | `completedIterations[]`, most recent by `startDate` |
| Specific name (e.g. "Sprint 42") | Match `title` exactly in `iterations[]` or `completedIterations[]` |

### Filter issues by status (fast — flat structure)

`gh issue list --json projectItems` returns a flat object per project with `status.name` directly:

```json
{ "title": "dotCMS - Product Planning", "status": { "optionId": "2d61e9f1", "name": "In Progress" } }
```

Filter by status value (replace `@me` with a login for another person):
```bash
gh issue list --repo dotCMS/core \
  --assignee "@me" \
  --state open \
  --json number,title,url,updatedAt,projectItems \
  --limit 100 | jq --arg status "In Progress" '
  [.[] |
    . as $issue |
    ((.projectItems // []) | map(select(.title == "dotCMS - Product Planning")) | first // {}) as $proj |
    select($proj.status.name == $status) |
    {number: $issue.number, title: $issue.title, url: $issue.url, status: $proj.status.name, updatedAt: $issue.updatedAt}
  ] | sort_by(.updatedAt) | reverse'
```

### Filter issues by sprint iteration (GraphQL — full fieldValues)

Sprint/iteration field values are **not** included in `gh issue list --json projectItems`. Use GraphQL with `orderBy: UPDATED_AT DESC` and `states: [OPEN, CLOSED]` — Done issues are closed, and the repo has thousands of issues, so the query narrows them with `filterBy` and pages through the rest.

> **Critical:** Do NOT use `gh issue list` for sprint queries. It lists open issues only unless told otherwise, so Done items are missed, and it cannot read iteration fields.

`ISSUE_FILTER` always carries `since` (only issues updated after that time), set to the start date of the iteration **before** the target sprint, so issues planned into the sprint before it began are included. Add `assignee` to limit it to one person:

| Scope | `ISSUE_FILTER` |
|---|---|
| Whole sprint | `{since: "2026-02-10T00:00:00Z"}` |
| One person's sprint issues | `{since: "2026-02-10T00:00:00Z", assignee: "LOGIN"}` |

```bash
# Replace ISSUE_FILTER, SPRINT_TITLE, SPRINT_FIELD with actual values
# e.g. {since: "2026-02-10T00:00:00Z"}, "Sprint 4: Feb 24, 2026", "Scout Sprint"
gh api graphql --paginate -f query='
  query($endCursor: String) {
    repository(owner: "dotCMS", name: "core") {
      issues(first: 100, after: $endCursor, filterBy: ISSUE_FILTER, states: [OPEN, CLOSED],
             orderBy: {field: UPDATED_AT, direction: DESC}) {
        pageInfo { hasNextPage endCursor }
        nodes {
          number title url state
          assignees(first: 5) { nodes { login } }
          updatedAt
          projectItems(first: 5) {
            nodes {
              project { number }
              fieldValues(first: 20) {
                nodes {
                  ... on ProjectV2ItemFieldSingleSelectValue {
                    name field { ... on ProjectV2SingleSelectField { name } }
                  }
                  ... on ProjectV2ItemFieldIterationValue {
                    title field { ... on ProjectV2IterationField { name } }
                  }
                }
              }
            }
          }
        }
      }
    }
  }' | jq -s --arg sprint "SPRINT_TITLE" --arg fieldName "SPRINT_FIELD" '
  [.[].data.repository.issues.nodes[] |
    . as $issue |
    ((.projectItems.nodes // []) | map(select(.project.number == 7)) | first) as $proj |
    select($proj) |
    (($proj.fieldValues.nodes // []) | map(select(.field.name == $fieldName)) | first | .title // null) as $iterTitle |
    (($proj.fieldValues.nodes // []) | map(select(.field.name == "Status")) | first | .name // null) as $status |
    select($iterTitle == $sprint) |
    {
      number: $issue.number,
      title: $issue.title,
      url: $issue.url,
      state: $issue.state,
      status: ($status // "—"),
      assignees: [$issue.assignees.nodes[].login],
      updatedAt: $issue.updatedAt
    }
  ] | sort_by(.status, .updatedAt) | reverse'
```

> **jq shell-quoting hazard:** The `!=` operator is escaped as `\!=` in bash heredocs, causing a compile error. Use chained `select()` calls instead — e.g. `select($x) | select($x == $y)` rather than `select($x != null)`. Also avoid using the same name for a jq `--arg` variable and an internal variable (e.g. don't use `$sprint` as both `--arg sprint` and as an internal binding — use `$iterTitle` for the internal one).

### Filter issues by epic (GraphQL — sub-issues)

Lists an epic's sub-issues with their assignees and Project #7 Status. Sub-issues are the epic's children, so no label is involved.

```bash
# Replace EPIC_NUM with the epic's issue number
gh api graphql -f query='
  {
    repository(owner: "dotCMS", name: "core") {
      issue(number: EPIC_NUM) {
        subIssues(first: 100) {
          nodes {
            number title url state
            assignees(first: 5) { nodes { login } }
            updatedAt
            projectItems(first: 5) {
              nodes {
                project { number }
                fieldValues(first: 20) {
                  nodes {
                    ... on ProjectV2ItemFieldSingleSelectValue {
                      name field { ... on ProjectV2SingleSelectField { name } }
                    }
                    ... on ProjectV2ItemFieldIterationValue {
                      title field { ... on ProjectV2IterationField { name } }
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }' | jq '
  [.data.repository.issue.subIssues.nodes[] |
    . as $issue |
    select($issue.state == "OPEN") |
    ((.projectItems.nodes // []) | map(select(.project.number == 7)) | first) as $proj |
    (($proj.fieldValues.nodes // []) | map(select(.field.name == "Status")) | first | .name // null) as $status |
    {
      number: $issue.number,
      title: $issue.title,
      url: $issue.url,
      status: ($status // "—"),
      assignees: [$issue.assignees.nodes[].login],
      updatedAt: $issue.updatedAt
    }
  ] | sort_by(.status, .updatedAt) | reverse'
```

- Drop `select($issue.state == "OPEN")` to include closed sub-issues.
- For a sprint filter, add `--arg sprint` / `--arg fieldName`, the `$iterTitle` binding and the `select($iterTitle == $sprint)` line from the sprint query above, and drop the `OPEN` select so the sprint's Done (closed) sub-issues are kept.
- For a Status-only view (no sprint field), add `select($status == "STATUS")` after the `$status` binding.

---

## Type Label Taxonomy

Apply one `Type :` label per issue. Select based on template + description keywords.

```
Type : Defect
Type : Task
Type : Spike
Type : New Functionality
Type : Refactoring
Type : CI/CD
Type : Documentation
Type : Test Automation
Type : Technical Design
Type : Visual Design
Type : Research
Type : Question
Type : Manual Testing
Type : Copy
```

### Selection mapping

| Template | Default | Refine on keywords |
|---|---|---|
| Defect | `Type : Defect` | — |
| Spike | `Type : Spike` | — |
| Task | `Type : Task` | "refactor" → `Type : Refactoring`; "CI/CD / pipeline / workflow" → `Type : CI/CD`; "docs / documentation" → `Type : Documentation`; "test automation / e2e" → `Type : Test Automation`; "technical design / ADR" → `Type : Technical Design` |
| Feature | `Type : New Functionality` | — |
| Epic | `Type : New Functionality` | — |
| UX | `Type : Visual Design` | — |
