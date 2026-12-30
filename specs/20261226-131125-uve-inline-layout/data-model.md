# Data model

No stored data changes.

| Name | Fields | Rules |
|---|---|---|
| Layout scope | `PAGE`, `TEMPLATE` | absent = the behavior before this feature, which today's editor relies on |
| Layout save request (existing form, extended) | `layout`, `themeId`, `title`, `hostId`, **`scope`**, **`templateInode`** | `templateInode` required for `TEMPLATE` |
| Layout reference | `templateId`, `templateTitle`, `templateInode`, `templateHasDraft`, `pageCount`, `page`, `everyPage` | `page` / `everyPage` = `available` + `reason` |
| Unavailable reason | `NO_TEMPLATE_PERMISSION`, `NO_PAGE_PERMISSION`, `OWN_LAYOUT`, `SYSTEM_TEMPLATE`, `ADVANCED_TEMPLATE`, `VARIANT` | absent when available |

Editor state: scope `undecided -> PAGE | TEMPLATE`, `TEMPLATE -> PAGE` allowed, `PAGE -> TEMPLATE` not once saved, reset when another page loads. Save `idle -> saving -> saved | failed`, `failed -> saving` on retry; no new operation while `saving`.
