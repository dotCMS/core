import { Component, OnInit, inject, ChangeDetectionStrategy } from '@angular/core';
import { RouterOutlet } from '@angular/router';

import { CardModule } from 'primeng/card';

import { map, take } from 'rxjs/operators';

import { DotLoginUserSystemInformation } from '@dotcms/dotcms-models';

import { DotLoginPageStateService } from '../shared/services/dot-login-page-state.service';

@Component({
    selector: 'dot-login-page-component',
    styleUrls: ['./dot-login-page.component.scss'],
    templateUrl: 'dot-login-page.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    imports: [RouterOutlet, CardModule]
})
/**
 * The login component allows set the background image and background color.
 */
export class DotLoginPageComponent implements OnInit {
    loginPageStateService = inject(DotLoginPageStateService);

    ngOnInit(): void {
        this.loginPageStateService
            .get()
            .pipe(
                take(1),
                map((x) => x?.entity)
            )
            .subscribe((dotLoginUserSystemInformation: DotLoginUserSystemInformation) => {
                // On the root element, not on body: the app stylesheet gives html an opaque
                // background, and a body background would stop at the body box and leave the
                // rest of a scrolled login page white.
                const rootStyle = document.documentElement.style;
                rootStyle.backgroundColor = dotLoginUserSystemInformation.backgroundColor || '';
                rootStyle.backgroundImage = dotLoginUserSystemInformation.backgroundPicture
                    ? `url('${dotLoginUserSystemInformation.backgroundPicture}')`
                    : '';
                rootStyle.backgroundPosition = 'top center';
                rootStyle.backgroundRepeat = 'no-repeat';
                rootStyle.backgroundSize = 'cover';
            });
    }
}
