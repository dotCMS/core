import { DotContainerMap } from '@dotcms/dotcms-models';
import { DotCMSLayout } from '@dotcms/types';

export interface LayoutProps {
    containersMap: DotContainerMap;
    layout: DotCMSLayout | undefined;
    template: {
        identifier: string | undefined;
        themeId: string | undefined;
        anonymous?: boolean;
    };
    pageId: string | undefined;
}
