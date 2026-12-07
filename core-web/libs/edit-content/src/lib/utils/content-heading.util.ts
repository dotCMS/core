/** What the editor knows about the content when it names it in its header. */
export interface DotContentHeadingSource {
    /** The contentlet's title, as the server returned it. */
    title?: string | null;
    /** The contentlet's identifier, when it has been saved. */
    identifier?: string | null;
    /** The contentlet's inode, when it has been saved. */
    inode?: string | null;
    /** The content type's name, such as "Blog Post". */
    contentTypeName?: string | null;
    /**
     * The content type's variable, such as `BlogPost`. The editor heads new content with it while
     * the type's name is not known, so it is also the last thing to fall back to here.
     */
    contentTypeVariable?: string | null;
}

/**
 * Whether a title names the content, rather than being empty or the identifier or inode that
 * dotCMS writes into `title` when the content type has no title field.
 *
 * @param source The content's title and ids.
 * @returns `true` when the title is the content's own.
 */
export function hasRealTitle(source: DotContentHeadingSource): boolean {
    const title = source.title?.trim();

    if (!title) {
        return false;
    }

    return title !== source.identifier && title !== source.inode;
}

/**
 * The text the Edit Content header shows for a piece of content: its title when it has a real one,
 * otherwise the content type's name, otherwise the content type's variable (what the editor shows
 * for new content before the type's name is known). Never the identifier dotCMS uses as the title
 * of content whose type has no title field.
 *
 * @param source The content's title and ids, and its content type's name and variable.
 * @returns The heading, or an empty string when nothing names the content.
 */
export function resolveContentHeading(source: DotContentHeadingSource): string {
    if (hasRealTitle(source)) {
        return source.title ?? '';
    }

    return source.contentTypeName || source.contentTypeVariable || '';
}
