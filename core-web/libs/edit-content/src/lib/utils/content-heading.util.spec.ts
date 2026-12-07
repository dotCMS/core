import { describe, expect, it } from 'vitest';

import { hasRealTitle, resolveContentHeading } from './content-heading.util';

const IDENTIFIER = '528f1db0dea5e3d2c4b1a9f8e7d6c5b4';
const INODE = 'a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d';

const TYPE = { contentTypeName: 'Test Edit Content Screen', contentTypeVariable: 'TestEditScreen' };

describe('content-heading.util', () => {
    describe('resolveContentHeading', () => {
        it('uses the real title', () => {
            expect(
                resolveContentHeading({
                    title: 'My blog post',
                    identifier: IDENTIFIER,
                    inode: INODE,
                    ...TYPE
                })
            ).toBe('My blog post');
        });

        it("uses the content type's name when the title is the identifier", () => {
            expect(
                resolveContentHeading({
                    title: IDENTIFIER,
                    identifier: IDENTIFIER,
                    inode: INODE,
                    ...TYPE
                })
            ).toBe('Test Edit Content Screen');
        });

        it("uses the content type's name when the title is the inode", () => {
            expect(
                resolveContentHeading({
                    title: INODE,
                    identifier: IDENTIFIER,
                    inode: INODE,
                    ...TYPE
                })
            ).toBe('Test Edit Content Screen');
        });

        it.each([undefined, null, '', '   '])(
            "uses the content type's name when the title is %j",
            (title) => {
                expect(resolveContentHeading({ title, identifier: IDENTIFIER, ...TYPE })).toBe(
                    'Test Edit Content Screen'
                );
            }
        );

        it("falls back to the content type's variable when it has no name", () => {
            expect(
                resolveContentHeading({
                    title: IDENTIFIER,
                    identifier: IDENTIFIER,
                    contentTypeName: null,
                    contentTypeVariable: 'TestEditScreen'
                })
            ).toBe('TestEditScreen');
        });

        it('is empty when nothing names the content', () => {
            expect(resolveContentHeading({ title: '', identifier: IDENTIFIER })).toBe('');
        });
    });

    describe('hasRealTitle', () => {
        it('is true for a title that is not an id', () => {
            expect(hasRealTitle({ title: 'Banner', identifier: IDENTIFIER, inode: INODE })).toBe(
                true
            );
        });

        it('is false for the identifier, the inode or nothing', () => {
            expect(hasRealTitle({ title: IDENTIFIER, identifier: IDENTIFIER })).toBe(false);
            expect(hasRealTitle({ title: INODE, inode: INODE })).toBe(false);
            expect(hasRealTitle({ title: '' })).toBe(false);
        });
    });
});
