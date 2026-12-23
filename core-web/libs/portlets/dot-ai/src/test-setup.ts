import '@analogjs/vitest-angular/setup-zone';
import '@angular/compiler';
import '@analogjs/vitest-angular/setup-snapshots';
import { setupTestBed } from '@analogjs/vitest-angular/setup-testbed';

import { provideZoneChangeDetection } from '@angular/core';

import * as webStreams from 'node:stream/web';

import { setupResizeObserverMock } from '@dotcms/utils-testing';

setupTestBed({ zoneless: false, providers: [provideZoneChangeDetection()] });

// PrimeNG TabList requires ResizeObserver, which jsdom does not provide.
setupResizeObserverMock();

// The Vercel AI SDK (the agent prototype) streams through the Web Streams API, which every
// browser has but the jsdom VM context does not expose. Node's own implementation fills in
// whatever is missing.
for (const name of [
    'ReadableStream',
    'WritableStream',
    'TransformStream',
    'TextEncoderStream',
    'TextDecoderStream'
] as const) {
    if (!(name in globalThis)) {
        Object.defineProperty(globalThis, name, {
            value: webStreams[name],
            configurable: true,
            writable: true
        });
    }
}
