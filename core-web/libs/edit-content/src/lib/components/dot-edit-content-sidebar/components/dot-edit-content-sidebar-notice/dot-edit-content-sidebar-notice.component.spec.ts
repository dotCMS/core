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
    it('is a yellow status by default', () => {
        const spectator = createHost(
            `<dot-edit-content-sidebar-notice>Heads up</dot-edit-content-sidebar-notice>`
        );
        const box = spectator.query(byTestId('sidebar-notice'));

        expect(box).toHaveAttribute('role', 'status');
        expect(box).toHaveClass('bg-(--p-yellow-50)');
        expect(box).not.toHaveClass('bg-(--p-red-50)');
    });

    // Developer, 2026-12-01: a request the server refused is shown in soft red.
    it('is a soft red alert with severity error', () => {
        const spectator = createHost(
            `<dot-edit-content-sidebar-notice severity="error">Refused</dot-edit-content-sidebar-notice>`
        );
        const box = spectator.query(byTestId('sidebar-notice'));

        expect(box).toHaveAttribute('role', 'alert');
        expect(box).toHaveClass('bg-(--p-red-50)');
        expect(box).not.toHaveClass('bg-(--p-yellow-50)');
    });
});
