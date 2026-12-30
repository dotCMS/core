import {
    byTestId,
    createHostFactory,
    mockProvider,
    SpectatorHost,
    SpyObject
} from '@openng/spectator/vitest';
import { of, Subject, throwError } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';
import { Component } from '@angular/core';
import { fakeAsync, tick } from '@angular/core/testing';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';

import { DotHttpErrorManagerService } from '@dotcms/data-access';
import { ComponentStatus, DotCMSContentlet, DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { DotBrowsingService } from '@dotcms/ui';
import { createFakeContentlet, mockMatchMedia } from '@dotcms/utils-testing';

import { DotHostFolderFieldComponent } from './components/host-folder-field/host-folder-field.component';
import { DotEditContentHostFolderFieldComponent } from './dot-edit-content-host-folder-field.component';
import { HostFolderFiledStore } from './store/host-folder-field.store';

import { HOST_FOLDER_TEXT_MOCK, TREE_SELECT_SITES_MOCK } from '../../utils/mocks';
import { expectFieldLoading } from '../shared/testing/field-loading.testing';

@Component({
    standalone: false,
    selector: 'dot-custom-host',
    template: ''
})
export class MockFormComponent {
    // Host Props
    formGroup: FormGroup;
    field: DotCMSContentTypeField;
    contentlet: DotCMSContentlet;
}

describe('DotEditContentHostFolderFieldComponent', () => {
    let spectator: SpectatorHost<DotEditContentHostFolderFieldComponent, MockFormComponent>;
    let store: InstanceType<typeof HostFolderFiledStore>;
    let service: SpyObject<DotBrowsingService>;
    let hostFormControl: FormControl;
    let field: DotHostFolderFieldComponent;

    const createHost = createHostFactory({
        component: DotEditContentHostFolderFieldComponent,
        host: MockFormComponent,
        imports: [ReactiveFormsModule],
        providers: [
            HostFolderFiledStore,
            mockProvider(DotHttpErrorManagerService, {
                handle: vi.fn()
            }),
            mockProvider(DotBrowsingService, {
                getSitesPage: vi.fn(() =>
                    of({
                        sites: TREE_SELECT_SITES_MOCK,
                        pagination: {
                            currentPage: 1,
                            perPage: 40,
                            totalEntries: TREE_SELECT_SITES_MOCK.length
                        }
                    })
                ),
                resolveSiteByHostname: vi.fn(() => of(null)),
                getCurrentSiteAsTreeNodeItem: vi.fn(() => of(TREE_SELECT_SITES_MOCK[0])),
                buildTreeByPaths: vi.fn(() => of({ node: TREE_SELECT_SITES_MOCK[0], tree: null })),
                searchFolders: vi.fn(() =>
                    of({
                        folders: [],
                        pagination: { currentPage: 1, perPage: 40, totalEntries: 0 }
                    })
                )
            })
        ],
        detectChanges: false
    });

    beforeEach(() => {
        spectator = createHost(
            `<form [formGroup]="formGroup">
                <dot-edit-content-host-folder-field [field]="field" [contentlet]="contentlet" />
            </form>`,
            {
                hostProps: {
                    formGroup: new FormGroup({
                        [HOST_FOLDER_TEXT_MOCK.variable]: new FormControl()
                    }),
                    field: HOST_FOLDER_TEXT_MOCK,
                    contentlet: createFakeContentlet({
                        [HOST_FOLDER_TEXT_MOCK.variable]: null
                    })
                }
            }
        );
        field = spectator.query(DotHostFolderFieldComponent);
        store = field.store;
        service = spectator.inject(DotBrowsingService);
        hostFormControl = spectator.hostComponent.formGroup.get(
            HOST_FOLDER_TEXT_MOCK.variable
        ) as FormControl;
        mockMatchMedia();
    });

    it('should create the component', () => {
        spectator.detectChanges();
        expect(store).toBeTruthy();
        expect(spectator.component).toBeTruthy();
    });

    it('should load sites into the store on init', () => {
        spectator.detectChanges();

        expect(service.getSitesPage).toHaveBeenCalled();
        expect(store.sites()).toBe(TREE_SELECT_SITES_MOCK);
    });

    it('should render the field trigger', () => {
        spectator.detectChanges();

        const trigger = spectator.query(byTestId('host-folder-trigger'));
        expect(trigger).toBeTruthy();
    });

    describe('Preselected value parity', () => {
        it('should select the root site when the persisted value is a site only', () => {
            const node = TREE_SELECT_SITES_MOCK[0];
            hostFormControl.setValue(node.label);
            spectator.detectChanges();

            expect(store.selectedSite()?.key).toBe(node.key);
            expect(store.confirmedNode()?.key).toBe(node.key);
            expect(hostFormControl.value).toBe(`${node.data.hostname}:/`);
        });

        it('should resolve and highlight a nested folder path via buildTreeByPaths', () => {
            const site = TREE_SELECT_SITES_MOCK[0];
            const nestedNode = {
                key: 'demo.dotcms.comapplicationapivtl',
                label: 'demo.dotcms.com/application/apivtl/',
                data: {
                    id: 'demo.dotcms.comapplicationapivtl',
                    hostname: site.data.hostname,
                    path: '/application/apivtl/',
                    type: 'folder' as const
                }
            };
            service.buildTreeByPaths.mockReturnValue(
                of({
                    node: nestedNode,
                    tree: {
                        path: '/',
                        folders: [nestedNode],
                        parent: {
                            hostName: site.data.hostname,
                            id: site.data.id,
                            path: '/',
                            addChildrenAllowed: true
                        }
                    }
                })
            );

            hostFormControl.setValue('//demo.dotcms.com/application/apivtl/');
            spectator.detectChanges();

            // The leading `//` is stripped before calling buildTreeByPaths so the folder
            // search API receives a well-formed `hostname/path/` value.
            expect(service.buildTreeByPaths).toHaveBeenCalledWith(
                'demo.dotcms.com',
                'demo.dotcms.com',
                '/application/apivtl/'
            );
            expect(store.selectedSite()?.key).toBe(site.key);
            expect(store.confirmedNode()?.key).toBe(nestedNode.key);
        });

        it('should keep the field functional when the persisted path references an unknown site', fakeAsync(() => {
            service.buildTreeByPaths.mockReturnValue(
                of({
                    node: {
                        key: 'unknown-node',
                        label: 'unknown-site.dotcms.com/nonexistent-folder/',
                        data: {
                            id: 'unknown-node',
                            hostname: 'unknown-site.dotcms.com',
                            path: '/nonexistent-folder/',
                            type: 'folder'
                        }
                    },
                    tree: {
                        path: '/',
                        folders: [],
                        parent: {
                            hostName: 'unknown-site.dotcms.com',
                            id: 'unknown-site-id',
                            path: '/',
                            addChildrenAllowed: true
                        }
                    }
                })
            );

            hostFormControl.setValue('unknown-site.dotcms.com/nonexistent-folder/');
            tick();
            spectator.detectChanges();

            expect(store.sitesStatus()).toBe(ComponentStatus.ERROR);
            expect(spectator.query(byTestId('host-folder-trigger'))).toBeTruthy();
            expect(field.$isDisabled()).toBe(false);
        }));
    });

    describe('Staged commit through the UI', () => {
        it('should only propagate the value to the form control after commit', () => {
            spectator.detectChanges();

            const site = TREE_SELECT_SITES_MOCK[1];
            field.onSiteSelect(site);
            expect(hostFormControl.value).not.toBe(`${site.data.hostname}:/`);

            field.onSelect();
            spectator.detectChanges();

            expect(hostFormControl.value).toBe(`${site.data.hostname}:/`);
        });
    });

    describe('Disabled State Management', () => {
        it('should sync disabled state from the main form control to the field', () => {
            spectator.detectChanges();
            expect(field.$isDisabled()).toBe(false);

            hostFormControl.disable();
            spectator.detectChanges();

            expect(field.$isDisabled()).toBe(true);
        });

        it('should sync enabled state from the main form control to the field', () => {
            hostFormControl.disable();
            spectator.detectChanges();
            expect(field.$isDisabled()).toBe(true);

            hostFormControl.enable();
            spectator.detectChanges();

            expect(field.$isDisabled()).toBe(false);
        });
    });

    // #38884: until the sites and folders arrive, today's skeleton stays and the picker can't open.
    describe('Loading state (#38884)', () => {
        const trigger = () => spectator.query(byTestId('host-folder-trigger')) as HTMLButtonElement;
        const copyButton = () =>
            spectator.query(byTestId('host-folder-copy'))?.querySelector('button');
        /** The picker's Sites list; the popover renders it in `body` only while open. */
        const pickerSites = () => document.querySelector('[data-testid="host-folder-sites"]');
        /** The Host/Folder loading state: the trigger's own skeleton, announced. */
        const SKELETON = { status: true, skeleton: 'host-folder-trigger-skeleton' } as const;

        describe('while the sites load', () => {
            let sitesPage$: Subject<{
                sites: typeof TREE_SELECT_SITES_MOCK;
                pagination: { currentPage: number; perPage: number; totalEntries: number };
            }>;

            beforeEach(() => {
                sitesPage$ = new Subject();
                service.getSitesPage.mockReturnValueOnce(sitesPage$);
                spectator.detectChanges();
            });

            it('should keep the trigger skeleton and mark the field busy', () => {
                expectFieldLoading(spectator, { ...SKELETON, busy: true });
                // The picker also renders outside the editor, so it marks its own host busy.
                expect(spectator.query('dot-host-folder-field')?.getAttribute('aria-busy')).toBe(
                    'true'
                );
            });

            it('should disable the trigger and the copy action', () => {
                expect(trigger().disabled).toBe(true);
                expect(copyButton()?.disabled).toBe(true);
            });

            it('should not open the picker when the trigger is clicked', () => {
                spectator.click(byTestId('host-folder-trigger'));
                spectator.detectChanges();

                expect(trigger().getAttribute('aria-expanded')).toBe('false');
                expect(pickerSites()).toBeNull();
            });

            it('should leave the loading state once the sites and the selection arrive', () => {
                sitesPage$.next({
                    sites: TREE_SELECT_SITES_MOCK,
                    pagination: {
                        currentPage: 1,
                        perPage: 40,
                        totalEntries: TREE_SELECT_SITES_MOCK.length
                    }
                });
                spectator.detectChanges();

                expectFieldLoading(spectator, { ...SKELETON, busy: false });
                expect(trigger().disabled).toBe(false);
            });

            // The opposite of the blocked click above, so it cannot pass vacuously.
            it('should open the picker from the trigger once the sites arrive', () => {
                sitesPage$.next({
                    sites: TREE_SELECT_SITES_MOCK,
                    pagination: {
                        currentPage: 1,
                        perPage: 40,
                        totalEntries: TREE_SELECT_SITES_MOCK.length
                    }
                });
                spectator.detectChanges();

                spectator.click(byTestId('host-folder-trigger'));
                spectator.detectChanges();

                expect(pickerSites()).toBeTruthy();
            });

            it('should leave the loading state when the sites request fails', () => {
                sitesPage$.error(new HttpErrorResponse({ status: 500 }));
                spectator.detectChanges();

                expect(store.sitesLoadFailed()).toBe(true);
                expectFieldLoading(spectator, { busy: false });
                expect(trigger().disabled).toBe(false);
            });
        });

        it('should leave the loading state when the current site cannot be resolved for a required field', () => {
            service.getCurrentSiteAsTreeNodeItem.mockReturnValueOnce(
                throwError(() => new HttpErrorResponse({ status: 500 }))
            );
            spectator.setHostInput({
                field: { ...HOST_FOLDER_TEXT_MOCK, required: true }
            });
            spectator.detectChanges();

            expect(store.sitesLoadFailed()).toBe(true);
            expectFieldLoading(spectator, { busy: false });
        });

        it('should look exactly like today when ready and the form is disabled', () => {
            spectator.detectChanges();
            hostFormControl.disable();
            spectator.detectChanges();

            expect(trigger().disabled).toBe(true);
            expect(spectator.query('dot-host-folder-field')?.getAttribute('aria-busy')).toBeNull();
            expectFieldLoading(spectator, { busy: false });
        });
    });
});

/**
 * AC-209 — the control, not just the label, has to say the field is mandatory.
 *
 * The red asterisk is `::after` content and deliberately outside the label's accessible name, so
 * a screen reader never announces it. Without `aria-required` on the control, a required field is
 * announced exactly like an optional one.
 *
 * Host/Folder has no native form control: the affordance is a `<button>` that opens a tree picker.
 * A bare button supports neither `aria-required` nor a `for` association, so it is given the
 * combobox role it already behaves as — it carries `aria-expanded` and opens a listbox-like
 * overlay — which is a role ARIA defines `aria-required` on.
 */
describe('DotEditContentHostFolderFieldComponent — required state for assistive technology', () => {
    let spectator: SpectatorHost<DotEditContentHostFolderFieldComponent, MockFormComponent>;

    const createHost = createHostFactory({
        component: DotEditContentHostFolderFieldComponent,
        host: MockFormComponent,
        imports: [ReactiveFormsModule],
        providers: [
            HostFolderFiledStore,
            mockProvider(DotHttpErrorManagerService, {
                handle: vi.fn()
            }),
            mockProvider(DotBrowsingService, {
                getSitesPage: vi.fn(() =>
                    of({
                        sites: TREE_SELECT_SITES_MOCK,
                        pagination: {
                            currentPage: 1,
                            perPage: 40,
                            totalEntries: TREE_SELECT_SITES_MOCK.length
                        }
                    })
                ),
                resolveSiteByHostname: vi.fn(() => of(null)),
                getCurrentSiteAsTreeNodeItem: vi.fn(() => of(TREE_SELECT_SITES_MOCK[0])),
                buildTreeByPaths: vi.fn(() => of({ node: TREE_SELECT_SITES_MOCK[0], tree: null })),
                searchFolders: vi.fn(() =>
                    of({
                        folders: [],
                        pagination: { currentPage: 1, perPage: 40, totalEntries: 0 }
                    })
                )
            })
        ],
        detectChanges: false
    });

    const render = (required: boolean) => {
        spectator = createHost(
            `<form [formGroup]="formGroup">
                <dot-edit-content-host-folder-field [field]="field" [contentlet]="contentlet" />
            </form>`,
            {
                hostProps: {
                    formGroup: new FormGroup({
                        [HOST_FOLDER_TEXT_MOCK.variable]: new FormControl()
                    }),
                    field: { ...HOST_FOLDER_TEXT_MOCK, required },
                    contentlet: createFakeContentlet({ [HOST_FOLDER_TEXT_MOCK.variable]: null })
                }
            }
        );
        spectator.detectChanges();

        // Throwing rather than returning `T | null` keeps every caller's assertion honest: with
        // an optional chain, `expect(render(false)?.getAttribute('aria-required')).toBeNull()`
        // would pass just as happily if the trigger never rendered at all.
        const trigger = spectator.query(byTestId('host-folder-trigger'));
        if (!trigger) {
            throw new Error('the default host-folder trigger did not render');
        }

        return trigger;
    };

    it('should give the trigger the id the label points at', () => {
        const trigger = render(true);

        expect(trigger.getAttribute('id')).toBe(HOST_FOLDER_TEXT_MOCK.variable);
        expect(spectator.query('label')?.getAttribute('for')).toBe(HOST_FOLDER_TEXT_MOCK.variable);
    });

    it('should expose the trigger as a combobox, the role it already behaves as', () => {
        const trigger = render(true);

        expect(trigger.getAttribute('role')).toBe('combobox');
        expect(trigger.getAttribute('aria-haspopup')).toBe('tree');
    });

    it('should mark the trigger required when the field is required', () => {
        expect(render(true).getAttribute('aria-required')).toBe('true');
    });

    it('should not mark the trigger when the field is not required', () => {
        expect(render(false).getAttribute('aria-required')).toBeNull();
    });
});
