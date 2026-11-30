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
        expect(spectator.query(byTestId('sidebar-notice-icon'))).toHaveClass('pi pi-info-circle');
    });

    it('renders the icon it is given', () => {
        spectator = createHost(
            `<dot-edit-content-sidebar-notice icon="pi pi-lock">Locked</dot-edit-content-sidebar-notice>`
        );

        expect(spectator.query(byTestId('sidebar-notice-icon'))).toHaveClass('pi pi-lock');
        expect(spectator.query(byTestId('sidebar-notice-icon'))).not.toHaveClass('pi-info-circle');
    });
});
