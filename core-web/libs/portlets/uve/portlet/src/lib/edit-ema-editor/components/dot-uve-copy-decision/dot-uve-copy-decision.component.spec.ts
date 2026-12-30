import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { DotUveCopyDecisionComponent } from './dot-uve-copy-decision.component';

const PROPS = {
    description: 'Shared by 12 pages',
    allPages: { title: 'All pages', description: 'Changes all of them' },
    thisPage: { title: 'This page', description: 'Makes a copy' }
};

describe('DotUveCopyDecisionComponent', () => {
    let spectator: Spectator<DotUveCopyDecisionComponent>;

    const createComponent = createComponentFactory(DotUveCopyDecisionComponent);
    const option = (mode: string) =>
        spectator.query(byTestId(`copy-mode-${mode}`)) as HTMLButtonElement;

    beforeEach(() => {
        spectator = createComponent({ props: PROPS });
    });

    it.each(['all-pages', 'this-page'])('should give the answer with one click (%s)', (mode) => {
        const chosen = vi.fn();
        spectator.component.chosen.subscribe(chosen);

        spectator.click(option(mode));

        expect(chosen).toHaveBeenCalledExactlyOnceWith(mode);
    });

    it('should say what each answer means', () => {
        expect(option('all-pages')).toHaveText('All pages');
        expect(option('all-pages')).toHaveText('Changes all of them');
        expect(option('this-page')).toHaveText('Makes a copy');
    });

    it('should show text as it is, whatever is in it', () => {
        spectator.setInput('allPages', { title: 'A <b>B</b>', description: '' });

        expect(option('all-pages')).toHaveText('A <b>B</b>');
    });

    it('should disable only the answer that cannot be chosen', () => {
        spectator.setInput('allPages', { ...PROPS.allPages, disabled: true });

        expect(option('all-pages').disabled).toBe(true);
        expect(option('this-page').disabled).toBe(false);
    });

    it('should take no answer while it acts on one', () => {
        spectator.setInput('busy', true);

        expect(option('all-pages').disabled).toBe(true);
        expect(option('this-page').disabled).toBe(true);
    });

    it('should have a title only where nothing around it has one', () => {
        expect(spectator.query('h2')).toBeNull();

        spectator.setInput('title', 'Edit shared content');
        expect(spectator.query('h2')).toHaveText('Edit shared content');
    });
});
