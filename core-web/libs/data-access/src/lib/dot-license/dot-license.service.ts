import { Observable, Subject, BehaviorSubject, of } from 'rxjs';

import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';

import { map, take, tap } from 'rxjs/operators';

import { ResponseView } from '@dotcms/dotcms-js';
import { DotLicense } from '@dotcms/dotcms-models';

export interface DotUnlicensedPortletData {
    icon: string;
    titleKey: string;
    url: string;
}

const enterprisePorlets: DotUnlicensedPortletData[] = [
    {
        icon: 'sliders-h',
        titleKey: 'com.dotcms.repackage.javax.portlet.title.rules',
        url: '/rules'
    },
    {
        icon: 'send',
        titleKey: 'com.dotcms.repackage.javax.portlet.title.publishing-queue',
        url: '/c/publishing-queue'
    },
    {
        icon: 'search',
        titleKey: 'com.dotcms.repackage.javax.portlet.title.site-search',
        url: '/c/site-search'
    },
    {
        icon: 'user',
        titleKey: 'com.dotcms.repackage.javax.portlet.title.personas',
        url: '/c/c_Personas'
    },
    {
        icon: 'history',
        titleKey: 'com.dotcms.repackage.javax.portlet.title.time-machine',
        url: '/c/time-machine'
    },
    {
        icon: 'sitemap',
        titleKey: 'com.dotcms.repackage.javax.portlet.title.workflow-schemes',
        url: '/c/workflow-schemes'
    },
    {
        icon: 'search',
        titleKey: 'com.dotcms.repackage.javax.portlet.title.es-search',
        url: '/c/es-search'
    },
    {
        icon: 'list',
        titleKey: 'com.dotcms.repackage.javax.portlet.title.forms',
        url: '/forms'
    },
    {
        icon: 'th-large',
        titleKey: 'com.dotcms.repackage.javax.portlet.title.apps',
        url: '/apps'
    },
    {
        icon: 'code',
        titleKey: 'com.dotcms.repackage.javax.portlet.title.velocity',
        url: '/c/velocity_playground'
    },
    {
        icon: 'bolt',
        titleKey: 'com.dotcms.repackage.javax.portlet.title.dotai',
        url: '/c/dotai'
    }
];

/**
 * Handle license information of current logged in user
 * @export
 * @class DotLicenseService
 */
/** License level of a Professional license (see the server's `LicenseLevel`). */
const PROFESSIONAL_LEVEL = 300;

/** License level of a Platform license. */
const PLATFORM_LEVEL = 500;

@Injectable()
export class DotLicenseService {
    private readonly http = inject(HttpClient);

    unlicenseData: Subject<DotUnlicensedPortletData> = new BehaviorSubject({
        icon: '',
        titleKey: '',
        url: ''
    });
    private licenseURL = '/api/v1/appconfiguration';

    private license?: DotLicense;
    /**
     * Gets if current user has an enterprise license
     *
     * @returns Observable<boolean>
     * @memberof DotLicenseService
     */
    isEnterprise(): Observable<boolean> {
        return this.getLicense().pipe(map((license) => license['level'] >= 200));
    }

    /**
     * The license level (100 Community … 500 Platform).
     *
     * @returns the level
     */
    getLevel(): Observable<number> {
        return this.getLicense().pipe(map((license) => license['level']));
    }

    /**
     * Whether the license is Professional (level 300) or above.
     *
     * @returns `true` from Professional up
     */
    isProfessional(): Observable<boolean> {
        return this.getLevel().pipe(map((level) => level >= PROFESSIONAL_LEVEL));
    }

    /**
     * Whether the license is Platform (level 500).
     *
     * @returns `true` for Platform
     */
    isPlatform(): Observable<boolean> {
        return this.getLevel().pipe(map((level) => level >= PLATFORM_LEVEL));
    }

    /**
     * Verifies if an url is an enterprise portlet and user has enterprise
     *
     * @param string url
     * @returns Observable<boolean>
     * @memberof DotLicenseService
     */
    canAccessEnterprisePortlet(url: string): Observable<boolean> {
        return this.isEnterprise().pipe(
            take(1),
            map((isEnterpriseUser: boolean) => {
                const urlMatch = this.checksIfEnterpriseUrl(url);

                return urlMatch ? urlMatch && isEnterpriseUser : true;
            })
        );
    }

    private checksIfEnterpriseUrl(url: string): boolean {
        const urlMatch = enterprisePorlets.filter((item) => {
            return url.indexOf(item.url) === 0;
        });
        if (urlMatch.length) {
            this.unlicenseData.next(urlMatch[0]);
        }

        return !!urlMatch.length;
    }

    private getLicense(): Observable<DotLicense> {
        if (this.license) return of(this.license);

        return this.http.get<ResponseView>(this.licenseURL).pipe(
            map((x) => x?.entity?.config?.license),
            tap((license) => {
                this.setLicense(license);
            })
        );
    }

    /**
     * Update cached license
     *
     * @memberof DotLicenseService
     */
    updateLicense(): void {
        this.http
            .get<ResponseView>(this.licenseURL)
            .pipe(map((x) => x?.entity?.config?.license))
            .subscribe((license) => {
                this.setLicense(license);
            });
    }

    /**
     * Set cached license
     *
     * @param {DotLicense} license
     * @memberof DotLicenseService
     */
    setLicense(license: DotLicense): void {
        this.license = { ...license };
    }
}
