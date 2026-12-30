import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { signal } from '@angular/core';

import { MessageService } from 'primeng/api';
import { Select } from 'primeng/select';

import { DotMessageService, DotPageLayoutService } from '@dotcms/data-access';
import { DotTemplate } from '@dotcms/dotcms-models';

import { DotUveSharedTemplateComponent } from './dot-uve-shared-template.component';

import { UVEStore } from '../../../store/dot-uve.store';

const template = (identifier: string, title: string, uuids: string[] | null) =>
    ({
        identifier,
        title,
        hostName: 'site.com',
        layout: uuids && {
            body: {
                rows: [
                    {
                        columns: [
                            { containers: uuids.map((uuid) => ({ identifier: 'one', uuid })) }
                        ]
                    }
                ]
            }
        }
    }) as unknown as DotTemplate;

const WIDE = template('wide', 'Wide', ['1', '2']);
const NARROW = template('narrow', 'Narrow', ['1']);
const CODE = template('code', 'Code', null);

describe('DotUveSharedTemplateComponent', () => {
    let spectator: Spectator<DotUveSharedTemplateComponent>;

    const store = {
        pageAsset: signal({}),
        layoutTemplatePicker: signal(false),
        layoutTemplateUndo: signal<{ templateId: string; title: string } | null>(null),
        layoutSaveStatus: signal('idle'),
        $layoutIsBusy: (): boolean => store.layoutSaveStatus() === 'saving',
        layoutCancelTemplate: vi.fn(),
        layoutUseTemplate: vi.fn(),
        layoutUndoTemplate: vi.fn(),
        layoutForgetTemplate: vi.fn()
    };
    const findTemplates = vi.fn();

    const createComponent = createComponentFactory({
        component: DotUveSharedTemplateComponent,
        providers: [
            MessageService,
            { provide: UVEStore, useValue: store },
            mockProvider(DotPageLayoutService, { findTemplates }),
            mockProvider(DotMessageService, {
                get: vi.fn((key: string, ...args: string[]) => [key, ...args].join(' '))
            })
        ]
    });

    /** The dialog and the toast are attached to the body, outside the component. */
    const inPage = (id: string) => spectator.query(byTestId(id), { root: true }) as HTMLElement;
    const confirm = () =>
        inPage('shared-template-confirm').querySelector('button') as HTMLButtonElement;
    const open = () => {
        store.layoutTemplatePicker.set(true);
        spectator.detectChanges();
        spectator.detectChanges();
    };
    const choose = (value: DotTemplate | null) => {
        spectator.triggerEventHandler('p-select', 'ngModelChange', value);
        spectator.detectChanges();
    };
    const select = () => spectator.query(Select, { root: true }) as Select;
    const listed = () =>
        [...inPage('shared-template-hidden-items').querySelectorAll('li')].map((item) =>
            item.textContent?.trim()
        );
    const setItems = (titles: string[]) =>
        store.pageAsset.set({
            containers: {
                one: {
                    container: { identifier: 'one' },
                    contentlets: { 'uuid-2': titles.map((title) => ({ title })) }
                }
            }
        });

    beforeEach(() => {
        vi.clearAllMocks();
        store.layoutTemplatePicker.set(false);
        store.layoutTemplateUndo.set(null);
        store.layoutSaveStatus.set('idle');
        setItems(['News']);
        findTemplates.mockReturnValue(of([WIDE, NARROW, CODE]));
        spectator = createComponent();
    });

    it('should get the templates only when it opens', () => {
        expect(findTemplates).not.toHaveBeenCalled();

        open();

        expect(findTemplates).toHaveBeenCalledExactlyOnceWith('');
        expect(select().options).toEqual([CODE, NARROW, WIDE]);
    });

    it('should say that no template was found when the list cannot be loaded', () => {
        vi.spyOn(console, 'error').mockImplementationOnce(() => undefined);
        findTemplates.mockReturnValue(throwError(() => new Error('failed')));

        open();

        expect(select().loading).toBe(false);
        expect(select().emptyMessage).toBe('uve.layout.template.find.none');
    });

    it('should change nothing until a template is chosen and confirmed', () => {
        open();
        expect(confirm()).toBeDisabled();
        expect(inPage('shared-template-warning')).toBeNull();

        choose(WIDE);
        expect(store.layoutUseTemplate).not.toHaveBeenCalled();

        spectator.click(confirm());
        expect(store.layoutUseTemplate).toHaveBeenCalledExactlyOnceWith({
            identifier: 'wide',
            title: 'Wide'
        });
    });

    it('should warn that content can move, and name none when all of it has a place', () => {
        open();
        choose(WIDE);

        expect(inPage('shared-template-warning')).toHaveText('uve.layout.template.moved');
        expect(inPage('shared-template-hidden')).toBeNull();
    });

    it('should count and list the content that the template hides', () => {
        open();
        choose(NARROW);

        expect(inPage('shared-template-hidden')).toHaveText('uve.layout.template.hidden.one 1');
        expect(listed()).toEqual(['News']);
        expect(inPage('shared-template-hidden-more')).toBeNull();
        expect(inPage('shared-template-warning')).toHaveText('uve.layout.template.moved.other');
    });

    it('should list only the first items until the user asks for all of them', () => {
        setItems(['A', 'B', 'C', 'D', 'E', 'F', 'G']);
        open();
        choose(NARROW);
        const more = () => inPage('shared-template-hidden-more');

        expect(inPage('shared-template-hidden')).toHaveText('uve.layout.template.hidden 7');
        expect(listed()).toEqual(['A', 'B', 'C', 'D', 'E']);
        expect(more()).toHaveText('uve.layout.template.hidden.more 2');

        spectator.click(more());
        expect(listed()).toHaveLength(7);
        expect(more()).toHaveText('uve.layout.template.hidden.less');

        spectator.click(more());
        expect(listed()).toHaveLength(5);
    });

    it('should say when it cannot tell what a template hides', () => {
        open();
        choose(CODE);

        expect(inPage('shared-template-hidden')).toHaveText('uve.layout.template.hidden.unknown');
    });

    it('should have nothing chosen when it opens again', () => {
        open();
        choose(WIDE);
        store.layoutTemplatePicker.set(false);
        spectator.detectChanges();

        open();

        expect(confirm()).toBeDisabled();
    });

    it('should wait for a change that is being saved', () => {
        store.layoutSaveStatus.set('saving');
        open();
        choose(WIDE);

        expect(confirm()).toBeDisabled();
    });

    it('should close without a change', () => {
        open();
        spectator.click(
            inPage('shared-template-cancel').querySelector('button') as HTMLButtonElement
        );

        expect(store.layoutCancelTemplate).toHaveBeenCalled();
        expect(store.layoutUseTemplate).not.toHaveBeenCalled();
    });

    it('should offer to undo the change, until it is no longer possible', () => {
        store.layoutTemplateUndo.set({ templateId: 'own', title: 'Wide' });
        spectator.detectChanges();
        spectator.detectChanges();

        expect(inPage('shared-template-done')).toHaveText('uve.layout.template.done Wide');
        spectator.click(
            inPage('shared-template-undo').querySelector('button') as HTMLButtonElement
        );
        expect(store.layoutUndoTemplate).toHaveBeenCalledTimes(1);

        const clear = vi.spyOn(spectator.inject(MessageService), 'clear');
        store.layoutTemplateUndo.set(null);
        spectator.detectChanges();
        expect(clear).toHaveBeenCalled();
    });
});
