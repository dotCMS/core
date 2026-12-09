# Inventario del `DotEditContentStore`

`(s)` = signal (estado de `withState`) · `(c)` = computed

Todo el estado se declara en un solo `withState` del store principal, así que **todos los signals pertenecen al main store**. Los agrupo según los comentarios de `EditContentState`. Ningún feature declara signals propios.

## Main store — `edit-content.store.ts`

**Root**
- `state` (s)
- `error` (s)

**Content**
- `contentType` (s)
- `contentlet` (s)
- `compareContentlet` (s)
- `schemes` (s)
- `initialContentletState` (s)
- `isManualTranslation` (s)

**Workflow**
- `currentSchemeId` (s)
- `currentContentActions` (s)
- `currentStep` (s)
- `lastTask` (s)
- `actionsStatus` (s)
- `workflowActionSuccess` (s)
- `workflowAssign` (s)
- `canAccessWorkflowSchemes` (s)
- `canEditContentTypes` (s)

**User**
- `currentUser` (s)

**UI**
- `uiState` (s)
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
- `queryParams` (s)
- `variantName` (s)

## `withUser`
_(sin computed)_

## `withUI`
- `tabs` (c)
- `isSidebarOpen` (c)
- `activeSidebarTab` (c)
- `isBetaMessageVisible` (c)
- `localeSelectorTab` (c)

## `withContent`
- `isNew` (c)
- `isLoaded` (c)
- `hasError` (c)
- `isPage` (c)
- `isEnabledNewContentEditor` (c)
- `isLoading` (c)
- `isSaving` (c)
- `isReloading` (c)
- `isFullyLoaded` (c)

## `withWorkflow`
- `isLoadingActions` (c)
- `getScheme` (c)
- `showWorkflowActions` (c)
- `resetActionState` (c)
- `getResetWorkflowAction` (c)
- `getActions` (c)
- `workflowSelectOptions` (c)
- `getCurrentStep` (c)

## `withInformation`
- `isLoadingInformation` (c)

## `withLock`
- `isContentLocked` (c)
- `isReadOnly` (c)
- `isPermissionsSettled` (c)
- `isLocking` (c)
- `lockNoticeMessage` (c)
- `isLockedByAnotherUser` (c)
- `lockedByName` (c)

## `withFormEditability`
- `isBusy` (c)
- `readOnlyReason` (c)
- `isFormEditable` (c)

## `withWorkflowSelection`
- `awaitsContentTypeWritePermission` (c)
- `isWorkflowAssignRejected` (c)
- `workflowSelectionState` (c)
- `canSwitchWorkflow` (c)
- `isLoadingWorkflowAssignOptions` (c)
- `isAssigningWorkflow` (c)

## `withForm`
- `isFormDirty` (c)

## `withFieldVisibility`
_(sin computed)_

## `withLocales`
- `isLoadingLocales` (c)
- `isCopyingLocale` (c)

## `withActivities`
_(sin computed)_

## `withHistory`
- `compareData` (c)
