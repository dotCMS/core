import { DestroyRef, inject, NgZone, signal, Signal } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';

import {
    OBSERVABILITY_ROOT_LOGGER,
    ObservabilityLoggingChange
} from '../models/observability.models';

/** How often countdowns are worked out again; the live region never repeats them. */
export const OBSERVABILITY_COUNTDOWN_TICK_MS = 15_000;

/**
 * The browser time in epoch milliseconds, moving on every countdown tick. Call it in an injection
 * context; the timer stops with the caller.
 */
export function injectTickingNow(): Signal<number> {
    const now = signal(Date.now());
    // Outside the zone so the timer does not keep the app from settling; the signal still marks
    // the view for checking.
    const timer = inject(NgZone).runOutsideAngular(() =>
        setInterval(() => now.set(Date.now()), OBSERVABILITY_COUNTDOWN_TICK_MS)
    );
    inject(DestroyRef).onDestroy(() => clearInterval(timer));

    return now;
}

/** The readable name of a profile, or its id when it has no name. */
export function profileLabel(messages: DotMessageService, profileId: string): string {
    const key = `observability.profile.${profileId}.name`;
    const label = messages.get(key);

    return label && label !== key ? label : profileId;
}

/** The area a change covers: the profile's name, or the logger names and their level. */
export function changeLabel(
    messages: DotMessageService,
    change: ObservabilityLoggingChange
): string {
    return change.type === 'PROFILE' && change.profileId
        ? profileLabel(messages, change.profileId)
        : messages.get(
              'observability.logging.notice.level',
              loggerNames(messages, change.names),
              change.level
          );
}

/** Whole minutes left before `endsAt` on the server clock, or null for a change that lasts until restart. */
export function minutesLeft(endsAt: string | null, serverNowMs: number): number | null {
    return endsAt === null ? null : Math.floor((Date.parse(endsAt) - serverNowMs) / 60_000);
}

/** "29 minutes left", "Less than a minute left" or "Until restart". */
export function remainingText(
    messages: DotMessageService,
    endsAt: string | null,
    serverNowMs: number
): string {
    const minutes = minutesLeft(endsAt, serverNowMs);
    if (minutes === null) {
        return messages.get('observability.logging.notice.until-restart');
    }

    if (minutes < 1) {
        return messages.get('observability.logging.notice.remaining.under-minute');
    }

    return minutes === 1
        ? messages.get('observability.logging.notice.remaining.minute')
        : messages.get('observability.logging.notice.remaining.minutes', `${minutes}`);
}

/** "Root logger" for the root logger, otherwise the logger name itself. */
export function loggerName(messages: DotMessageService, name: string): string {
    return name === OBSERVABILITY_ROOT_LOGGER
        ? messages.get('observability.logging.logger.root')
        : name;
}

/** The logger names of a change on one line, with the root logger in words. */
export function loggerNames(messages: DotMessageService, names: string[]): string {
    return names.map((name) => loggerName(messages, name)).join(', ');
}

/**
 * The readable name of a logger (FR-045): "Root logger", or the last part of its name, the class or
 * package it stands for. The full name is shown beside it.
 */
export function loggerLabel(messages: DotMessageService, name: string): string {
    return name === OBSERVABILITY_ROOT_LOGGER
        ? messages.get('observability.logging.logger.root')
        : name.slice(name.lastIndexOf('.') + 1);
}

/** A logger name the server accepts: ROOT, or Java identifiers joined by dots, at most 512 characters. */
export function isLoggerName(text: string): boolean {
    return (
        text === OBSERVABILITY_ROOT_LOGGER ||
        (text.length <= 512 && /^[A-Za-z_$][\w$]*(\.[A-Za-z_$][\w$]*)*$/.test(text))
    );
}
