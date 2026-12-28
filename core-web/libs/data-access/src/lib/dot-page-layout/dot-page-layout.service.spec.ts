/* eslint-disable @typescript-eslint/no-explicit-any */

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { mockDotLayout } from '@dotcms/utils-testing';

import { DotPageLayoutService } from './dot-page-layout.service';

import { DotSessionStorageService } from '../dot-session-storage/dot-session-storage.service';

describe('DotPageLayoutService', () => {
    let dotPageLayoutService: DotPageLayoutService;
    let httpMock: HttpTestingController;

    beforeEach(() => {
        TestBed.configureTestingModule({
            providers: [
                provideHttpClient(),
                provideHttpClientTesting(),
                DotPageLayoutService,
                DotSessionStorageService
            ]
        });
        dotPageLayoutService = TestBed.inject(DotPageLayoutService);
        httpMock = TestBed.inject(HttpTestingController);
    });

    it('should post data and return an entity', () => {
        const mockResponse = {
            entity: [
                Object.assign({}, mockDotLayout(), {
                    iDate: 1495670226000,
                    identifier: '1234-id-7890-entifier',
                    modDate: 1495670226000
                })
            ]
        };

        dotPageLayoutService
            .save('test38923-82393842-23823', mockDotLayout())
            .subscribe((result: any) => {
                expect(result.params).toEqual(mockResponse.entity);
            });

        const req = httpMock.expectOne(
            '/api/v1/page/test38923-82393842-23823/layout?variantName=DEFAULT'
        );
        expect(req.request.method).toBe('POST');
        expect(req.request.body).toEqual(mockDotLayout());
        req.flush(mockResponse);
    });

    it('should post data and return an entity with variantName', () => {
        const mockResponse = {
            entity: [
                Object.assign({}, mockDotLayout(), {
                    iDate: 1495670226000,
                    identifier: '1234-id-7890-entifier',
                    modDate: 1495670226000
                })
            ]
        };

        sessionStorage.setItem('variantName', 'variantTesting');

        dotPageLayoutService
            .save('test38923-82393842-23823', mockDotLayout())
            .subscribe((result: any) => {
                expect(result.params).toEqual(mockResponse.entity);
            });

        const req = httpMock.expectOne(
            '/api/v1/page/test38923-82393842-23823/layout?variantName=variantTesting'
        );
        expect(req.request.method).toBe('POST');
        expect(req.request.body).toEqual(mockDotLayout());
        req.flush(mockResponse);
    });

    it('should send the scope and the loaded template version with the layout', () => {
        sessionStorage.removeItem('variantName');
        const change = {
            layout: mockDotLayout(),
            themeId: '1',
            scope: 'TEMPLATE',
            templateInode: 'loaded'
        } as const;

        dotPageLayoutService.save('page', change).subscribe();

        const req = httpMock.expectOne('/api/v1/page/page/layout?variantName=DEFAULT');
        expect(req.request.body).toEqual(expect.objectContaining(change));
        req.flush({ entity: {} });
    });

    it('should get the template a layout refers to', () => {
        sessionStorage.setItem('variantName', 'variantTesting');
        const reference = { templateTitle: 'Landing page', pageCount: 12 };
        let result: unknown;

        dotPageLayoutService.getReference('page').subscribe((value) => (result = value));

        const req = httpMock.expectOne(
            '/api/v1/page/page/layout/reference?variantName=variantTesting'
        );
        expect(req.request.method).toBe('GET');
        req.flush({ entity: reference });
        expect(result).toEqual(reference);
    });

    afterEach(() => {
        httpMock.verify();
    });

    it('should set the template of a page, in the variant being edited', () => {
        let isDone = false;
        vi.spyOn(TestBed.inject(DotSessionStorageService), 'getVariationId').mockReturnValue(
            'summer'
        );

        dotPageLayoutService
            .setTemplate({ identifier: 'page', inode: 'page-inode' }, 'template')
            .subscribe(() => (isDone = true));

        const req = httpMock.expectOne(
            '/api/v1/workflow/actions/default/fire/EDIT?variantName=summer&inode=page-inode&indexPolicy=WAIT_FOR'
        );
        expect(req.request.method).toBe('PUT');
        expect(req.request.body).toEqual({
            contentlet: { identifier: 'page', inode: 'page-inode', template: 'template' }
        });
        req.flush({ entity: {} });
        expect(isDone).toBe(true);
    });

    it('should find templates by title', () => {
        let found: unknown;

        dotPageLayoutService.findTemplates('a & b').subscribe((templates) => (found = templates));

        const req = httpMock.expectOne(({ url }) => url === '/api/v1/templates');
        expect(req.request.params.get('filter')).toBe('a & b');
        expect(req.request.params.get('per_page')).toBe('100');
        req.flush({ entity: [{ identifier: 'template' }] });
        expect(found).toEqual([{ identifier: 'template' }]);
    });
});
