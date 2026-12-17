import { Component, input } from '@angular/core';

/**
 * A compact notice box (yellow, or soft red for errors) for the sidebar's Actions tab: an icon on
 * the left and the projected text, wrapping within the sidebar's width. Presentational only; the
 * caller decides when it shows and what it says. Used for the lock notice above the lock button
 * (#38655), and meant for the other warnings of that tab so they all look the same.
 */
@Component({
    selector: 'dot-edit-content-sidebar-notice',
    templateUrl: './dot-edit-content-sidebar-notice.component.html'
})
export class DotEditContentSidebarNoticeComponent {
    /** Material Symbols name of the icon shown before the text (`info`, `lock`, ...). */
    readonly icon = input<string>('info');

    /**
     * `warning` (yellow, announced politely as a status) by default; `error` (soft red, announced
     * as an alert) for a request the server refused.
     */
    readonly severity = input<'warning' | 'error'>('warning');
}
