import { DotLayout, DotLayoutContainerInstance } from '@dotcms/dotcms-models';
import { DotCMSPageAssetContainers } from '@dotcms/types';

/** What the key of each list of content starts with, before the number of its container. */
const UUID_PREFIX = 'uuid-';

/** A container's path without the site, which only some places name. */
const withoutSite = (identifier: string) => identifier.replace(/^\/\/[^/]+/, '');

/** Every container of a layout, those of its sidebar included. */
const containersOf = ({ body, sidebar }: DotLayout) =>
    [
        ...(body?.rows ?? []).flatMap(({ columns }) =>
            (columns ?? []).flatMap(({ containers }) => containers ?? [])
        ),
        ...(sidebar?.containers ?? [])
    ] as DotLayoutContainerInstance[];

/**
 * Names the content of a page that another template would hide. A page keeps its content by
 * container and by the number the container has in the template, so content shows only where the
 * template has the same container with the same number.
 *
 * @param containers the containers of the page, with their content
 * @param layout the layout of the other template
 * @returns the titles of the hidden content, or `null` for a template made in code: it has no
 * layout, so it cannot be told
 */
export function contentWithoutPlace(
    containers: DotCMSPageAssetContainers,
    layout: DotLayout | null | undefined
): string[] | null {
    if (!layout?.body) {
        return null;
    }

    const places = new Set(
        containersOf(layout).map(({ identifier, uuid }) => `${withoutSite(identifier)}#${uuid}`)
    );

    return Object.entries(containers).flatMap(([key, { container, contentlets }]) => {
        // A layout names a file container by its path, and any other by its identifier
        const names = [key, container.identifier, container.path]
            .filter((name) => !!name)
            .map((name) => withoutSite(name as string));

        return Object.entries(contentlets ?? {})
            .filter(([uuid]) => {
                const place = uuid.replace(UUID_PREFIX, '');

                return !names.some((name) => places.has(`${name}#${place}`));
            })
            .flatMap(([, items]) => items.map(({ title }) => title));
    });
}
