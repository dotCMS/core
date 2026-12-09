# Inventario del `DotEditContentStore`

`(s)` = signal (estado) · `(c)` = computed · `(m)` = method

Todo el estado se declara en `EditContentState` (`edit-content.store.model.ts`) y se inicializa en un solo `withState` del store principal, así que **todos los signals pertenecen al main store**. Los agrupo según los comentarios de `EditContentState`. La única excepción es `withUI`, que vuelve a declarar `isSidebarOpenSaved` y `lastTab` con `withStoredState` para guardarlos en dot-storage (`DOT_STORAGE.editContent`, en sessionStorage).

## Main store — `edit-content.store.ts`

**Root**
- `contentStatus` (s)

**Content**
- `contentType` (s)
- `contentlet` (s)
- `compareContentlet` (s)
- `editMode` (s)

**Workflow**
- `schemesById` (s)
- `schemeId` (s)
- `actionsByScheme` (s)
- `workflowStep` (s)
- `workflowTask` (s)
- `hasWorkflowStep` (s)
- `actionsStatus` (s)
- `savedContentlet` (s)

**UI**
- `view` (s)
- `isSidebarOpenSaved` (s) — guardado en dot-storage (ver `withUI`)
- `lastTab` (s) — guardado en dot-storage (ver `withUI`)
- `activeTab` (s)
- `sidebarOpenOverride` (s)

**Information**
- `information` (s)

**Lock**
- `lockStatus` (s)
- `canLock` (s)

**Form**
- `form` (s)
- `loadingFields` (s)
- `hasAttemptedSubmit` (s)

**Locales**
- `locales` (s)
- `systemDefaultLocale` (s)
- `currentLocale` (s)
- `currentIdentifier` (s)
- `localesStatus` (s)
- `translationMode` (s)
- `translationSourceInode` (s)

**Activities**
- `activities` (s)
- `activitiesStatus` (s)

**Versions / Push Publish / Historical**
- `versions` (s)
- `versionsPagination` (s)
- `versionsStatus` (s)
- `pushPublishHistory` (s)
- `pushPublishHistoryPagination` (s)
- `pushPublishHistoryStatus` (s)
- `isViewingHistoricalVersion` (s)
- `historicalVersionInode` (s)
- `originalContentlet` (s)
- `loadingVersionInode` (s)

**Otros**
- `hiddenFields` (s)
- `folderPath` (s)
- `variantName` (s)

**Métodos y hooks**
- `initialize` (m)
- `onInit`: abre el sidebar temporalmente cuando otro usuario tiene bloqueado el contenido (#38655)

## `withUI`
- `tabs` (c)
- `isSidebarOpen` (c)
- `setActiveTab` (m)
- `toggleSidebar` (m)
- `openSidebarTemporarily` (m)

## `withContent`
- `isNew` (c)
- `isLoaded` (c)
- `isContentEditor2Enabled` (c)
- `isLoadingOrSaving` (c)
- `isSaving` (c)
- `isReloading` (c)
- `isEditorReady` (c)
- `initializeNewContent` (m)
- `initializeExistingContent` (m)
- `disableContentEditor2` (m)

## `withWorkflow`
- `selectScheme` (m)
- `fireWorkflowAction` (m)
- `loadActions` (m)
- `clearSavedContentlet` (m)

## `withInformation`
- `isLoadingInformation` (c)
- `getReferencePages` (m)

## `withLock`
- `isContentLocked` (c)
- `isReadOnly` (c)
- `isPermissionsSettled` (c)
- `isLocking` (c)
- `isLockedByAnotherUser` (c)
- `lockedByName` (c)
- `isFormEditable` (c)
- `lockContent` (m)
- `unlockContent` (m)
- `checkCanLock` (m)

## `withWorkflowSelection`
- `schemeActions` (c)
- `resetAction` (c)
- `schemeOptions` (c)
- `workflowAreaStatus` (c)
- `canSwitchScheme` (c)
- `isLoadingActions` (c)

## `withForm`
- `isFormDirty` (c)
- `initFormState` (m)
- `markFieldEdited` (m)
- `onFormChange` (m)
- `setFieldLoading` (m)
- `markFormSaved` (m)
- `markSubmitAttempted` (m)

## `withFieldVisibility`
- `setFieldVisibility` (m)

## `withLocales`
- `isLoadingLocales` (c)
- `isTranslating` (c)
- `loadContentLocales` (m)
- `loadSystemLocales` (m)
- `switchLocale` (m)

## `withActivities`
- `loadActivities` (m)
- `addComment` (m)

## `withHistory`
- `loadVersions` (m)
- `loadPushPublishHistory` (m)
- `resetVersions` (m)
- `resetPushPublishHistory` (m)
- `clearVersions` (m)
- `clearPushPublishHistory` (m)
- `deletePushPublishHistory` (m)
- `deleteVersion` (m)
- `restoreVersion` (m)
- `handleHistoryAction` (m)
- `loadVersionContent` (m)
- `exitHistoricalView` (m)
- `exitCompareView` (m)
- `restoreCurrentHistoricalVersion` (m)
- `confirmAndRestoreVersion` (m)

## Fuera del store

Lo que antes vivía en el store y ahora vive en el componente que lo usa:
- `compareData` → `$compareData` en `DotEditContentCompareComponent`
- La pestaña del sidebar, la pestaña del selector de locales y el mensaje beta se guardan en dot-storage desde sus componentes (`DOT_STORAGE.editContent.sidebarTab`, `localeSelectorTab`, `betaMessageVisible`)
