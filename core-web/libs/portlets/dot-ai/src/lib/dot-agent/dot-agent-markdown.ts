import { MARKED_OPTIONS, provideMarkdown } from 'ngx-markdown';

import type { Provider } from '@angular/core';

import type { MarkedOptions, RendererThis, Tokens } from 'marked';

/**
 * How the agent's transcript renders model output: Markdown that loads nothing by itself.
 *
 * The model reads whatever the instance returns, so a content item can carry instructions, and
 * a read needs no approval. An image whose URL carries what the model just read would send it
 * out the moment the answer renders, and the back-end CSP sets no `img-src`. So the transcript
 * draws no image and no raw HTML:
 *
 * - a Markdown image becomes a link to it, labelled with its alt text, that the user has to
 *   click; with a URL that is not `http`, `https` or relative, only the alt text is shown;
 * - raw HTML (`<img>`, `<picture>`, `<video>`, `<iframe>`, `<style>`, a `style` attribute with a
 *   CSS `url(...)`, any tag) is shown as the text it is, never parsed;
 * - a link keeps only an `http`, `https` or relative URL (anything else is shown as its text)
 *   and opens in a new tab with `rel="noopener noreferrer"`.
 *
 * These are per-call marked renderers, so they apply only to the `<markdown>` elements under the
 * component that provides them, and Angular's HTML sanitizer still runs on the result.
 * `MARKED_OPTIONS.renderer` would not do: ngx-markdown installs a renderer on marked's shared
 * instance, which would change every other Markdown screen in dotAdmin.
 */
export const AGENT_MARKED_OPTIONS: MarkedOptions = {
    extensions: {
        renderers: {
            image: (token) => renderImage(token as Tokens.Image),
            link(this: RendererThis, token) {
                const link = token as Tokens.Link;

                return renderLink(link.href, link.title, this.parser.parseInline(link.tokens));
            },
            html: (token) => {
                const html = token as Tokens.HTML | Tokens.Tag;
                const text = escapeHtml(html.text);

                return html.block ? `<p>${text}</p>` : text;
            }
        },
        childTokens: {}
    }
};

/** The providers that give a component's `<markdown>` elements {@link AGENT_MARKED_OPTIONS}. */
export function provideAgentMarkdown(): Provider[] {
    return provideMarkdown({
        markedOptions: { provide: MARKED_OPTIONS, useValue: AGENT_MARKED_OPTIONS }
    });
}

/** An image as a link to it, or as its alt text alone when its URL is not one to follow. */
function renderImage(image: Tokens.Image): string {
    // marked has already escaped an image's alt text.
    const label = image.text || escapeHtml(image.href);

    return isFollowableHref(image.href) ? renderLink(image.href, image.title, label) : label;
}

/** A link that opens in a new tab without a referrer, or `html` alone when `href` is not followable. */
function renderLink(href: string, title: string | null | undefined, html: string): string {
    if (!isFollowableHref(href)) {
        return html;
    }
    const titleAttribute = title ? ` title="${escapeHtml(title)}"` : '';

    return (
        `<a href="${escapeHtml(href)}"${titleAttribute} rel="noopener noreferrer" ` +
        `target="_blank">${html}</a>`
    );
}

/**
 * Whether `href` is `http`, `https` or relative. A URL with whitespace or a control character in
 * it is refused, since a browser strips some of those before reading the scheme
 * (`java\nscript:`).
 */
function isFollowableHref(href: string): boolean {
    if ([...href].some((char) => char.charCodeAt(0) <= 0x20 || char.charCodeAt(0) === 0x7f)) {
        return false;
    }
    const scheme = /^([a-z][a-z0-9+.-]*):/i.exec(href)?.[1]?.toLowerCase();

    return scheme === undefined || scheme === 'http' || scheme === 'https';
}

/** `text` with the characters HTML gives meaning to escaped. */
function escapeHtml(text: string): string {
    return text
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}
