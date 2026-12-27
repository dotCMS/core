import { measurePageHeight, RemotePageHeight } from './page-height';

const SCREEN = 900;

/** A page whose content is as tall as `content` says for the height of its frame. */
const pageOf = (content: (frame: number) => number) => {
    const iframe = document.createElement('iframe');
    iframe.style.height = '123px';

    const height = () => content(parseInt(iframe.style.height, 10));
    const contentDocument = {
        documentElement: { getBoundingClientRect: () => ({ height: height() }) },
        body: {
            get scrollHeight() {
                return height();
            }
        }
    };
    Object.defineProperty(iframe, 'contentDocument', { value: contentDocument });

    return iframe;
};

describe('measurePageHeight', () => {
    it.each([
        { page: 'taller than a screen', content: () => 3220.4, height: 3221 },
        { page: 'shorter than a screen', content: () => 300, height: 0 },
        {
            page: 'with a section as tall as the screen, which has no end',
            content: (frame: number) => 2000 + frame,
            height: 0
        },
        {
            page: 'that grows a little with the frame',
            content: (frame: number) => 2000 + frame * 0.1,
            height: 2090
        }
    ])('should give $height for a page $page', ({ content, height }) => {
        expect(measurePageHeight(pageOf(content), SCREEN)).toBe(height);
    });

    it('should leave the frame as it was', () => {
        const iframe = pageOf(() => 3000);

        measurePageHeight(iframe, SCREEN);

        expect(iframe.style.height).toBe('123px');
    });

    it('should give nothing for a page the editor cannot read', () => {
        expect(measurePageHeight(document.createElement('iframe'), SCREEN)).toBe(0);
    });
});

describe('RemotePageHeight', () => {
    it('should start at the end of the last container and add what the page still scrolls', () => {
        const page = new RemotePageHeight();

        expect(page.read(2000, SCREEN)).toBe(2000);
        expect(page.scrolled(400, 2000)).toBe(2400);
        expect(page.read(2000, 2400)).toBe(2400);
    });

    it('should follow containers that get taller or shorter, with what comes after them', () => {
        const page = new RemotePageHeight();
        page.read(2000, 2000);
        page.scrolled(400, 2000);

        expect(page.read(2500, 2400)).toBe(2900);
        expect(page.read(1000, 2900)).toBe(1400);
    });

    it('should give up on a page that grows with every taller frame', () => {
        const page = new RemotePageHeight();

        expect(page.read(2900, 900)).toBe(2900);
        expect(page.read(4900, 2900)).toBe(4900);
        expect(page.read(6900, 4900)).toBe(0);
    });

    it('should not give up when images load late and make it grow once', () => {
        const page = new RemotePageHeight();
        page.read(2000, 900);

        expect(page.read(2800, 2000)).toBe(2800);
        expect(page.read(2800, 2800)).toBe(2800);
    });
});
