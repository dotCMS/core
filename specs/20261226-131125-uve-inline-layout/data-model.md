# Data model

No stored data changes.

| Name | Fields | Rules |
|---|---|---|
| Layout scope | `PAGE`, `TEMPLATE` | `PAGE` when absent |
| Layout save request (existing form, extended) | `layout`, `themeId`, `title`, `hostId`, **`scope`**, **`templateInode`** | `templateInode` required for `TEMPLATE` |
| Scope information | `templateId`, `templateTitle`, `templateInode`, `templateHasDraft`, `pageCount`, `page`, `everyPage` | `page` / `everyPage` = `available` + `reason` |
| Unavailable reason | `NO_TEMPLATE_PERMISSION`, `NO_PAGE_PERMISSION`, `OWN_LAYOUT`, `SYSTEM_TEMPLATE`, `ADVANCED_TEMPLATE`, `VARIANT` | absent when available |
| Removal impact | `pages`, `contents` | distinct pages and distinct content items in the containers being removed |

Editor state: scope `undecided -> PAGE | TEMPLATE`, `TEMPLATE -> PAGE` allowed, `PAGE -> TEMPLATE` not once saved, reset when another page loads. Save `idle -> saving -> saved | failed`, `failed -> saving` on retry; no new operation while `saving`.
