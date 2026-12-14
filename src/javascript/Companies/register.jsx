import {registry} from '@jahia/ui-extender';
import React from 'react';
import Companies from './Companies';

function CompaniesRoute(props) {
    const siteKey =
        (props.match && props.match.params && props.match.params.siteKey) ||
        window.contextJsParameters.siteKey;

    if (!siteKey) {
        return <div>No site selected.</div>;
    }

    return <Companies siteKey={siteKey}/>;
}

export default () => {
    registry.add('adminRoute', 'storeCompanies', {
        icon: window.jahia.moonstone.toIconComponent('Group'),
        targets: ['administration-sites-forgeAdministration:40'],
        requiredPermission: 'siteAdminForgeSettings',
        label: 'jahia-store:companies.menu_entry',
        isSelectable: true,
        render: () => React.createElement(CompaniesRoute)
    });
};
