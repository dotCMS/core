import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';

import { DotMessageService } from '@dotcms/data-access';
import { UI_STORAGE_KEY } from '@dotcms/dotcms-models';

import { DotEditContentSkeletonComponent } from './dot-edit-content-skeleton.component';

describe('DotEditContentSkeletonComponent', () => {
    let spectator: Spectator<DotEditContentSkeletonComponent>;

    const createComponent = createComponentFactory({
        component: DotEditContentSkeletonComponent,
        providers: [mockProvider(DotMessageService, { get: (key: string) => key })],
        detectChanges: false
    });

    afterEach(() => sessionStorage.removeItem(UI_STORAGE_KEY));

    it('stands in for the tab bar and for each field, with a label and an input', () => {
        spectator = createComponent();
        spectator.detectChanges();

        expect(spectator.query(byTestId('edit-content-skeleton__tabs'))).not.toBeNull();

        const fields = spectator.queryAll(byTestId('edit-content-skeleton__field'));
        expect(fields.length).toBeGreaterThan(1);
        fields.forEach((field) => expect(field.querySelectorAll('p-skeleton')).toHaveLength(2));
    });

    it('tells assistive technology the editor is loading', () => {
        spectator = createComponent();
        spectator.detectChanges();

        const root = spectator.query(byTestId('edit-content-skeleton'));
        expect(root?.getAttribute('role')).toBe('status');
        expect(root?.getAttribute('aria-busy')).toBe('true');
        expect(root?.getAttribute('aria-label')).toBe('Loading');
    });

    it('shows the sidebar column when asked to', () => {
        spectator = createComponent({ detectChanges: false });
        spectator.setInput('showSidebar', true);
        spectator.detectChanges();

        expect(spectator.query(byTestId('edit-content-skeleton__sidebar'))).not.toBeNull();
    });

    it('leaves the sidebar column out when asked to', () => {
        spectator = createComponent({ detectChanges: false });
        spectator.setInput('showSidebar', false);
        spectator.detectChanges();

        expect(spectator.query(byTestId('edit-content-skeleton__sidebar'))).toBeNull();
    });

    // Before the editor's store exists (the side panel loading its chunk), the skeleton follows
    // the author's saved sidebar preference, so the editor opens in the same shape.
    it("follows the author's saved sidebar preference by default", () => {
        sessionStorage.setItem(UI_STORAGE_KEY, JSON.stringify({ isSidebarOpen: false }));
        spectator = createComponent();
        spectator.detectChanges();

        expect(spectator.query(byTestId('edit-content-skeleton__sidebar'))).toBeNull();
    });

    it('shows the sidebar column by default when nothing is saved', () => {
        spectator = createComponent();
        spectator.detectChanges();

        expect(spectator.query(byTestId('edit-content-skeleton__sidebar'))).not.toBeNull();
    });
});
