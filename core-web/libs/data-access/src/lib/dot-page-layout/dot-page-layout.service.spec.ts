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

    it('should get what each scope would affect', () => {
        sessionStorage.setItem('variantName', 'variantTesting');
        const scope = { templateTitle: 'Landing page', pageCount: 12 };
        let result: unknown;

        dotPageLayoutService.getScope('page').subscribe((value) => (result = value));

        const req = httpMock.expectOne('/api/v1/page/page/layout/scope?variantName=variantTesting');
        expect(req.request.method).toBe('GET');
        req.flush({ entity: scope });
        expect(result).toEqual(scope);
    });

    it('should get how much content a delete affects', () => {
        sessionStorage.removeItem('variantName');
        const request = {
            scope: 'TEMPLATE',
            containers: [{ identifier: 'container', uuid: '1' }]
        } as const;
        let result: unknown;

        dotPageLayoutService.getImpact('page', request).subscribe((value) => (result = value));

        const req = httpMock.expectOne('/api/v1/page/page/layout/impact?variantName=DEFAULT');
        expect(req.request.method).toBe('POST');
        expect(req.request.body).toEqual(request);
        req.flush({ entity: { pages: 3, contents: 7 } });
        expect(result).toEqual({ pages: 3, contents: 7 });
    });

    afterEach(() => {
        httpMock.verify();
    });
});
