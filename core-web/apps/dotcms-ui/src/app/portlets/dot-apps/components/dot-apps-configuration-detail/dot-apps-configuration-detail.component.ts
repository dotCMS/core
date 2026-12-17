import { Component, OnInit, inject, ChangeDetectionStrategy } from '@angular/core';
import { ActivatedRoute } from '@angular/router';

import { ButtonModule } from 'primeng/button';

import { map, take } from 'rxjs/operators';

import { DotAppsService, DotRouterService } from '@dotcms/data-access';
import { DotApp, DotAppsSaveData, DotAppsSecret } from '@dotcms/dotcms-models';
import { DotKeyValueComponent, DotMessagePipe } from '@dotcms/ui';

import { DotAppsConfigurationDetailFormComponent } from './components/dot-apps-configuration-detail-form/dot-apps-configuration-detail-form.component';
import { DotAppsConfigurationHeaderComponent } from './components/dot-apps-configuration-header/dot-apps-configuration-header.component';

import { DotKeyValue } from '../../../../shared/models/dot-key-value-ng/dot-key-value-ng.model';

const CONTENT_ANALYTICS_APP = 'dotContentAnalytics-config';
const GENERATE_READ_TOKEN = 'generateReadToken';
const READ_TOKEN = 'bearerToken';
const KEEP_SECRET = '*****';

@Component({
    selector: 'dot-apps-configuration-detail',
    templateUrl: './dot-apps-configuration-detail.component.html',
    styleUrls: ['./dot-apps-configuration-detail.component.scss'],
    changeDetection: ChangeDetectionStrategy.Eager,
    imports: [
        ButtonModule,
        DotKeyValueComponent,
        DotAppsConfigurationHeaderComponent,
        DotAppsConfigurationDetailFormComponent,
        DotMessagePipe
    ]
})
export class DotAppsConfigurationDetailComponent implements OnInit {
    private route = inject(ActivatedRoute);
    private dotRouterService = inject(DotRouterService);
    private dotAppsService = inject(DotAppsService);

    apps: DotApp;

    dynamicVariables: DotKeyValue[] = [];
    formData: { [key: string]: string };
    formFields: DotAppsSecret[];
    formValid = false;
    protected readTokenAction?: DotAppsSecret;

    ngOnInit() {
        this.route.data
            .pipe(
                map((x) => x?.data),
                take(1)
            )
            .subscribe((app: DotApp) => {
                this.apps = app;
                const secrets = app.sites?.[0]?.secrets ?? [];
                const fields = this.getSecrets(secrets);
                this.readTokenAction =
                    app.key === CONTENT_ANALYTICS_APP
                        ? fields.find(({ name }) => name === GENERATE_READ_TOKEN)
                        : undefined;
                this.formFields = this.readTokenAction
                    ? fields.filter(
                          ({ name }) => name !== GENERATE_READ_TOKEN && name !== READ_TOKEN
                      )
                    : fields;
                this.dynamicVariables = this.transformSecretsToKeyValue(
                    this.getSecrets(secrets, true)
                );
            });
    }

    /**
     * Saves the secrets configuration data of the app
     *
     * @memberof DotAppsConfigurationDetailComponent
     */
    onSubmit(): void {
        this.save(this.getTransformedFormData());
    }

    protected onGenerateReadToken(): void {
        if (!this.formValid || !this.readTokenAction) {
            return;
        }

        const params = this.getTransformedFormData();
        params[GENERATE_READ_TOKEN] = { hidden: false, value: 'true' };
        this.save(params);
    }

    private save(params: DotAppsSaveData): void {
        const siteId = this.apps.sites?.[0]?.id;
        if (!siteId) {
            return;
        }

        this.dotAppsService
            .saveSiteConfiguration(this.apps.key, siteId, params)
            .pipe(take(1))
            .subscribe(() => {
                this.goToApps(this.apps.key);
            });
    }

    /**
     * Redirects to app configuration listing page
     *
     * @param string key
     * @memberof DotAppsConfigurationDetailComponent
     */
    goToApps(key: string): void {
        this.dotRouterService.goToAppsConfiguration(key);
    }

    /**
     *
     *
     * @param {DotKeyValue[]} variable
     * @memberof DotAppsConfigurationDetailComponent
     */
    updateVariables(variables: DotKeyValue[]): void {
        this.dynamicVariables = [...variables];
    }

    private getTransformedFormData(): DotAppsSaveData {
        const params: DotAppsSaveData = {};
        for (const key of Object.keys(this.formData)) {
            params[key] = {
                hidden: this.formFields.filter((item) => item.name === key)[0].hidden,
                value: this.formData[key].toString()
            };
        }

        this.dynamicVariables.forEach((item: DotKeyValue) => {
            params[item.key] = {
                hidden: item.hidden || false,
                value: item.value.toString()
            };
        });

        if (this.readTokenAction) {
            // App saves replace fields; the mask keeps any existing server-managed token.
            params[READ_TOKEN] = { hidden: true, value: KEEP_SECRET };
        }

        return params;
    }

    private getSecrets(secrets: DotAppsSecret[], includeDinamicFields = false): DotAppsSecret[] {
        return secrets.filter((secret: DotAppsSecret) => secret.dynamic === includeDinamicFields);
    }

    private transformSecretsToKeyValue(secrets: DotAppsSecret[]): DotKeyValue[] {
        return secrets.map(({ name, hidden, value }: DotAppsSecret) => {
            return { key: name, hidden: hidden, value: value };
        });
    }
}
