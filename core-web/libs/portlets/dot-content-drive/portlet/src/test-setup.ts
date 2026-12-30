import '@analogjs/vitest-angular/setup-zone';
import '@angular/compiler';
import '@analogjs/vitest-angular/setup-snapshots';
import { setupTestBed } from '@analogjs/vitest-angular/setup-testbed';
import { defineGlobalsInjections } from '@openng/spectator';

import { provideZoneChangeDetection } from '@angular/core';

import { setupResizeObserverMock } from '@dotcms/utils-testing';

setupTestBed({ zoneless: false, providers: [provideZoneChangeDetection()] });

// Spectator's factories default to `teardown: { destroyAfterEach: false }`, which overrides the
// `true` that setupTestBed sets, so no test's injector was ever destroyed. Every test that built the
// real GlobalStore left its DotEventsSocket reconnecting for the rest of the file, and when one was
// mid-reconnect at the end, happy-dom's teardown waited on its timer forever and the run never ended.
defineGlobalsInjections({ teardown: { destroyAfterEach: true } });

// Polyfill structuredClone (the DOM environment does not provide it)
globalThis.structuredClone ??= <T>(obj: T): T => JSON.parse(JSON.stringify(obj));

const originalConsoleError = console.error;

// To avoid the error: Error: Could not parse CSS stylesheet
// https://stackoverflow.com/questions/69906136/console-error-error-could-not-parse-css-stylesheet
console.error = function (...data) {
    if (
        typeof data[0]?.toString === 'function' &&
        data[0].toString().includes('Error: Could not parse CSS stylesheet')
    )
        return;
    originalConsoleError(...data);
};

// We need to setup the ResizeObserver mock globally for testing
// PrimeNG Tabs use this and fails if not setup
setupResizeObserverMock();

// Mock MutationObserver for PrimeNG components
global.MutationObserver = class MutationObserver {
    constructor() {
        //mock constructor
    }
    disconnect() {
        //mock disconnect
    }
    observe() {
        //mock observe
    }
    takeRecords(): MutationRecord[] {
        return [];
    }
};
