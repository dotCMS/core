import { byTestId, createHostFactory, SpectatorHost } from '@openng/spectator/vitest';

import { DotEditContentSidebarNoticeComponent } from './dot-edit-content-sidebar-notice.component';

describe('DotEditContentSidebarNoticeComponent', () => {
    let spectator: SpectatorHost<DotEditContentSidebarNoticeComponent>;

    const createHost = createHostFactory(DotEditContentSidebarNoticeComponent);

    it('renders the projected text with the default icon, as a status', () => {
        spectator = createHost(
            `<dot-edit-content-sidebar-notice><span>Content locked by <b>Ann Lee.</b></span></dot-edit-content-sidebar-notice>`
        );

        expect(spectator.query(byTestId('sidebar-notice'))).toHaveAttribute('role', 'status');
        expect(spectator.query(byTestId('sidebar-notice-content'))).toHaveText(
            'Content locked by Ann Lee.'
        );
        const icon = spectator.query(byTestId('sidebar-notice-icon'));
        expect(icon).toHaveClass('material-symbols-outlined');
        expect(icon?.textContent?.trim()).toBe('info');
        expect(icon).toHaveAttribute('aria-hidden', 'true');
    });

    // Material Symbols: the icon name is the element's text, not a class (ANGULAR_STANDARDS).
    it('renders the Material Symbol it is given as the icon text', () => {
        spectator = createHost(
            `<dot-edit-content-sidebar-notice icon="lock">Locked</dot-edit-content-sidebar-notice>`
        );

        const icon = spectator.query(byTestId('sidebar-notice-icon'));
        expect(icon).toHaveClass('material-symbols-outlined');
        expect(icon?.textContent?.trim()).toBe('lock');
        expect(icon).not.toHaveClass('lock');
    });
});
