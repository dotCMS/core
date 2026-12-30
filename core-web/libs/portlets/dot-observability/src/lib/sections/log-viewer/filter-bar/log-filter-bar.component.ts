import {
    ChangeDetectionStrategy,
    Component,
    DestroyRef,
    inject,
    input,
    output
} from '@angular/core';

import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';

import { DotMessagePipe } from '@dotcms/ui';

import {
    LOG_LEVELS,
    LogLevel,
    LogViewerFilter,
    LogViewerNodes
} from '../../../models/log-viewer.models';

/** How long typing in the text field must pause before the filter changes. */
export const LOG_FILTER_TEXT_DEBOUNCE_MS = 300;

/** `datetime-local` value (local time, to the second) of an ISO instant. */
function toLocalInput(iso: string | null): string {
    if (!iso) {
        return '';
    }
    const date = new Date(iso);
    const pad = (value: number) => String(value).padStart(2, '0');

    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

/**
 * The Log viewer's filters: minimum level, this node or every node, logger or package names as
 * chips, text and a time range. It holds no state of its own; every change is emitted as a whole new filter, which
 * the section puts in the address.
 */
@Component({
    selector: 'dot-log-filter-bar',
    imports: [ButtonModule, InputTextModule, DotMessagePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './log-filter-bar.component.html'
})
export class DotLogFilterBarComponent {
    readonly filter = input.required<LogViewerFilter>();
    readonly filterChange = output<LogViewerFilter>();

    protected readonly levels = LOG_LEVELS;
    protected readonly toLocalInput = toLocalInput;

    #textTimer: ReturnType<typeof setTimeout> | undefined;

    constructor() {
        inject(DestroyRef).onDestroy(() => clearTimeout(this.#textTimer));
    }

    protected setLevel(level: LogLevel | null): void {
        this.#emit({ level });
    }

    protected setNodes(nodes: LogViewerNodes): void {
        this.#emit({ nodes });
    }

    protected addPart(input: HTMLInputElement): void {
        const part = input.value.trim();
        input.value = '';
        if (part && !this.filter().logger.includes(part)) {
            this.#emit({ logger: [...this.filter().logger, part] });
        }
    }

    protected removeName(name: string): void {
        this.#emit({ names: this.filter().names.filter((value) => value !== name) });
    }

    protected removePart(part: string): void {
        this.#emit({ logger: this.filter().logger.filter((value) => value !== part) });
    }

    protected setText(text: string): void {
        clearTimeout(this.#textTimer);
        this.#textTimer = setTimeout(() => this.#emit({ text }), LOG_FILTER_TEXT_DEBOUNCE_MS);
    }

    protected setTime(field: 'from' | 'to', value: string): void {
        this.#emit({ [field]: value ? new Date(value).toISOString() : null });
    }

    protected clear(): void {
        clearTimeout(this.#textTimer);
        const { follow, nodes } = this.filter();
        this.filterChange.emit({
            level: null,
            logger: [],
            names: [],
            text: '',
            from: null,
            to: null,
            nodes,
            follow
        });
    }

    #emit(change: Partial<LogViewerFilter>): void {
        this.filterChange.emit({ ...this.filter(), ...change });
    }
}
