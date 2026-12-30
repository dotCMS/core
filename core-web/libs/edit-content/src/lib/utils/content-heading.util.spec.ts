import { contentHeading } from './content-heading.util';

describe('contentHeading', () => {
    const IDENTIFIER = '528f1db0dea5c3c4b7e8a6d1f2e3a4b5';

    it('heads content with its title when it has one', () => {
        expect(contentHeading({ title: 'My post', identifier: IDENTIFIER }, 'Blog')).toBe(
            'My post'
        );
    });

    // dotCMS titles content whose type has no title field with its identifier (#38965).
    it("heads content titled with its identifier with the content type's name", () => {
        expect(contentHeading({ title: IDENTIFIER, identifier: IDENTIFIER }, 'Blog')).toBe('Blog');
    });

    it("heads content with no title with the content type's name", () => {
        expect(contentHeading({ title: '', identifier: IDENTIFIER }, 'Blog')).toBe('Blog');
        expect(contentHeading({ identifier: IDENTIFIER }, 'Blog')).toBe('Blog');
    });

    it('keeps a title when the identifier is not known yet', () => {
        expect(contentHeading({ title: 'My post' }, 'Blog')).toBe('My post');
    });
});
