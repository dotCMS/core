/**
 * What heads content in the editor (the full-screen breadcrumb and page title, the side panel's
 * heading): its title, or the content type's name when it has none.
 *
 * dotCMS titles content whose type has no title field with its identifier, which is no name for
 * an author, so a title equal to the identifier counts as none (#38965).
 *
 * @param content The content's title and identifier, as far as they are known.
 * @param typeName The content type's name.
 * @returns The heading.
 */
export function contentHeading(
    content: { title?: string | null; identifier?: string | null },
    typeName: string
): string {
    const { title, identifier } = content;

    return title && title !== identifier ? title : typeName;
}
