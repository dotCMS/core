# Edit Content Library

The content editor: the form, its sidebar and the layout that holds them.

## Keep the loading skeleton in step with the editor

While the content loads, the editor shows `dot-edit-content-skeleton`
(`src/lib/components/dot-edit-content-skeleton/`). It copies the editor's layout so that
nothing moves when the real form replaces it. The side panel shows the same skeleton while
the editor's code is still loading.

**When you change the editor's layout, update the skeleton in the same change.** "Layout"
means anything that moves or resizes what the skeleton copies:

| You change… | In… | Update in the skeleton |
|---|---|---|
| The form's tab bar (height, padding, classes, what sits at its end) | `dot-edit-content-form/dot-edit-content-form.component.html` | The form's `p-tablist` and the status/language/toggle group |
| The form's padding, max width or the spacing between fields | `dot-edit-content-form/` | The field column's container |
| The sidebar's width or its tab bar | `dot-edit-content-sidebar/dot-edit-content-sidebar.component.html`, `dot-edit-content-layout/` | The `<aside>` width and its `p-tablist` |
| The order or shape of the sidebar's sections (workflow actions, information, locales) | `dot-edit-content-sidebar/components/` | The matching block in the `<aside>` |
| When the sidebar shows | the store's `isSidebarOpen` | The `showSidebar` input and its default |

How the skeleton is built:

- **Every placeholder block is a PrimeNG `p-skeleton`.** Where the editor uses a PrimeNG
  component for its chrome (the `p-tabs` tab bars, `p-divider`), the skeleton uses the same one
  with the same classes, so the theme gives both the same size.
- **Field outlines, cards and borders are Tailwind** (`border-surface-*`, `bg-surface-50`).
- **Sizes copy the real values, not the design's pixels.** The `#input` template uses the same
  padding, font size and line height as Lara's `pInputText`, so it is exactly as tall as a real
  input. The field column sits in the same `p-tabpanels` / `p-tabpanel` as the form's, with the
  same classes, so the theme's panel padding applies to both; the rest of the spacing copies the
  form's (`p-4`, the `space-y-5` from `.form .fields`, the `gap-1` from `.form .field`). The app's root font size is 14px, so a rem-based Tailwind size such as
  `w-90` comes out smaller than the same number in a 16px-root design: write px widths as `w-[…px]`.
- **The placeholder areas stay `aria-hidden` and `inert`.** Screen readers hear only "Loading",
  and keyboard focus cannot land on a placeholder tab.

Check it by opening the editor with the network throttled in DevTools: the skeleton and the
loaded form should line up without a jump.
