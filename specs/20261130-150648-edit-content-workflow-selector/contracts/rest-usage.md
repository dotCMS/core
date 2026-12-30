# REST usage (existing endpoints, unchanged)

| Call | When | Service method |
|---|---|---|
| `GET /api/v1/contenttype/render/id/{id}` | already at init; source of `workflows` | `DotContentTypeService.getContentTypeWithRender` |
| `GET /api/v1/workflow/schemes/schemescontenttypes/{id}` | state `assign`, once per type | `DotWorkflowService.getSchemaContentType` |
| `GET /api/v1/contenttype/id/{id}` | right before assigning (raw type) | `DotContentTypeService.getContentType` |
| `PUT /api/v1/contenttype/id/{id}` body: raw type + `workflow: string[]`, no `workflows` | Assign | `DotContentTypeService.updateContentType` |
| `GET /api/v1/workflow/initialactions/contenttype/{variable}` | after assign, new content / copy | `DotWorkflowsActionsService.getDefaultActions` |
| `GET /api/v1/workflow/defaultactions/contenttype/{variable}` + `GET .../contentlet/{inode}/actions?renderMode=EDITING` | after assign, existing content | `getWorkFlowActions`, `getByInode` |
| portlet access check for `workflow-schemes` | state `no-actions`, once | `DotCurrentUserService.hasAccessToPortlet` |

Error handling: PUT 403 → denied state; any other error → `DotHttpErrorManagerService.handle`. An error after the PUT
succeeded (the actions reload) is handled the same way, but the save stands: the editor's content type still gets the
assigned schemes and the success toast shows.
