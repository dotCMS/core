import {
    afterRenderEffect,
    ChangeDetectionStrategy,
    Component,
    ElementRef,
    input,
    output,
    viewChild
} from '@angular/core';

import { ButtonModule } from 'primeng/button';

import { DotMessagePipe } from '@dotcms/ui';

import { LogEntry } from '../../../models/log-viewer.models';
import { formatLogTime, isoTime } from '../log-time';

/**
 * One entry in full: every line of the message and the whole stack trace, as text. It takes focus
 * when it opens and when another entry is shown in it, so Escape closes it straight away; the
 * close button closes it too, and the section gives focus back to the entry's row.
 */
@Component({
    selector: 'dot-log-entry-detail',
    imports: [ButtonModule, DotMessagePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    template: `
        @let item = entry();
        <section
            #panel
            class="flex flex-col gap-3 border-t border-gray-300 p-3"
            role="region"
            aria-labelledby="log-entry-detail-title"
            tabindex="-1"
            data-testid="log-entry-detail"
            (keydown.escape)="closed.emit()">
            <div class="flex items-center justify-between gap-2">
                <h2 id="log-entry-detail-title" class="m-0 text-base font-semibold">
                    {{ 'observability.logs.detail.title' | dm }}
                </h2>
                <button
                    pButton
                    type="button"
                    [text]="true"
                    size="small"
                    [attr.aria-label]="'observability.logs.detail.close' | dm"
                    data-testid="log-entry-detail-close"
                    (click)="closed.emit()">
                    <i class="pi pi-times" aria-hidden="true"></i>
                </button>
            </div>
            <dl class="m-0 grid grid-cols-[max-content_1fr] gap-x-4 gap-y-1 text-sm">
                <dt class="text-gray-700">{{ 'observability.logs.column.time' | dm }}</dt>
                <dd class="m-0" data-testid="log-entry-detail-time">
                    <time [attr.datetime]="iso(item.timestamp)">{{ format(item.timestamp) }}</time>
                </dd>
                <dt class="text-gray-700">{{ 'observability.logs.column.level' | dm }}</dt>
                <dd class="m-0" data-testid="log-entry-detail-level">{{ item.level }}</dd>
                <dt class="text-gray-700">{{ 'observability.logs.column.logger' | dm }}</dt>
                <dd class="m-0 break-all" data-testid="log-entry-detail-logger">
                    {{ item.logger }}
                </dd>
                <dt class="text-gray-700">{{ 'observability.logs.column.thread' | dm }}</dt>
                <dd class="m-0 break-all" data-testid="log-entry-detail-thread">
                    {{ item.thread }}
                </dd>
            </dl>
            @if (item.messageTruncated || item.thrownTruncated) {
                <p class="m-0 text-sm" data-testid="log-entry-detail-truncated">
                    {{ 'observability.logs.detail.truncated' | dm }}
                </p>
            }
            <h3 class="m-0 text-sm font-semibold">
                {{ 'observability.logs.detail.message' | dm }}
            </h3>
            <pre
                class="m-0 max-h-64 overflow-auto text-sm break-all whitespace-pre-wrap"
                data-testid="log-entry-detail-message"
                >{{ item.message }}</pre
            >
            @if (item.thrown !== null) {
                <h3 class="m-0 text-sm font-semibold">
                    {{ 'observability.logs.detail.thrown' | dm }}
                </h3>
                <pre
                    class="m-0 max-h-64 overflow-auto text-sm break-all whitespace-pre-wrap"
                    data-testid="log-entry-detail-thrown"
                    >{{ item.thrown }}</pre
                >
            }
        </section>
    `
})
export class DotLogEntryDetailComponent {
    readonly entry = input.required<LogEntry>();
    readonly closed = output<void>();

    protected readonly format = formatLogTime;
    protected readonly iso = isoTime;
    protected readonly panel = viewChild.required<ElementRef<HTMLElement>>('panel');

    constructor() {
        // On opening and whenever another entry is shown in it, so Escape always reaches it.
        afterRenderEffect(() => {
            this.entry();
            this.panel().nativeElement.focus();
        });
    }
}
