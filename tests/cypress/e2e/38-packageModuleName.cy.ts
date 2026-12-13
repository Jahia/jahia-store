import {DocumentNode} from 'graphql';
import {createSite, deleteSite, createUser, deleteUser, grantRoles, publishAndWaitJobEnding} from '@jahia/cypress';

/**
 * A package upload must not let an inner module's name choose where its node is written (SEC-1012).
 *
 * A package jar lists its modules under `<package>/<package>-<version>/modulesList`, one node per inner jar,
 * named after the inner jar's `Bundle-SymbolicName`. The action used that name as a relative path, so a
 * crafted name created the node anywhere the uploader's session could write: here, three levels up and
 * then down into ANOTHER package's modules list, which tampers with a package somebody else owns. The upload
 * now refuses a package whose inner names are not OSGi symbolic names, before it writes any node.
 *
 * The fixtures are built with a deterministic zip writer: each package jar holds a MANIFEST.MF with the
 * Jahia-Package-* headers and one inner jar whose manifest only sets the bundle headers.
 *   assets/cy-package-1.0.0.jar         inner Bundle-SymbolicName: cy-packaged-module
 *   assets/cy-package-escape-1.0.0.jar  inner Bundle-SymbolicName:
 *                                       ../../../cy-package/cy-package-1.0.0/modulesList/sec1012-injected
 *
 * The uploads run as a store developer from the live store front-end, as in 24-uploadOwnerAcl, so the
 * nodes are read back in LIVE.
 */
const getNodePropertyInWorkspace: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getNodePropertyInWorkspace.graphql');

describe('A package upload keeps its inner modules inside the package (SEC-1012)', () => {
    const siteKey = 'packageModuleNameSite';
    const sitePath = `/sites/${siteKey}`;
    const packagesPath = `${sitePath}/contents/modules-repository/packages`;
    const controlListPath = `${packagesPath}/cy-package/cy-package-1.0.0/modulesList`;
    const DEV = 'pkgdev';
    const DEV_PWD = 'Pkgdev#1234';

    /** The primary type of `path` in LIVE, or null when the node does not exist. */
    const liveType = (path: string) =>
        cy
            .apollo({
                query: getNodePropertyInWorkspace,
                variables: {workspace: 'LIVE', path, name: 'jcr:primaryType', language: null},
                fetchPolicy: 'no-cache',
                errorPolicy: 'all'
            })
            .then((res: { data?: { jcr?: { nodeByPath?: { properties?: { value: string }[] } } } }) =>
                res?.data?.jcr?.nodeByPath?.properties?.[0]?.value ?? null);

    /** Uploads `asset` from the live store front-end as the store developer, and yields the response body. */
    const upload = (asset: string) => {
        cy.login(DEV, DEV_PWD);
        cy.visit(`/cms/render/live/en/sites/${siteKey}/home/my-modules.html`);
        cy.get('[data-upload-ready="true"]', {timeout: 20000}).should('exist');
        cy.intercept('POST', /createEntryFromJar\.do/).as('upload');
        cy.get('input[type="file"][name="file"]').selectFile(asset, {force: true});
        cy.get('[data-upload-ready] button[type="submit"]').click();
        return cy.wait('@upload', {timeout: 60000}).then(interception => JSON.stringify(interception.response?.body ?? ''));
    };

    before(function () {
        // Needs the JS island bundle, as in 11-moduleUpload: the XHR submit carries the CSRF token.
        cy.request({
            url: '/modules/jahia-store-template/dist/client/components/forge/ModuleEditor.client.tsx.js',
            failOnStatusCode: false
        }).then(res => {
            if (res.status !== 200) {
                this.skip();
            }
        });
        cy.login();
        try {
            deleteSite(siteKey);
        } catch {
            // Ignore — first run.
        }

        createSite(siteKey, {
            languages: 'en',
            templateSet: 'jahia-store-template',
            serverName: 'packagemodulename.local',
            locale: 'en'
        });
        createUser(DEV, DEV_PWD);
        grantRoles(sitePath, ['store-developer'], DEV, 'USER');
        publishAndWaitJobEnding(sitePath, ['en']);
        // The package the escape aims at: a legitimate one, already in the store.
        upload('assets/cy-package-1.0.0.jar');
        cy.login();
    });

    after(() => {
        cy.login();
        deleteSite(siteKey);
        deleteUser(DEV);
    });

    it('control: lists a plainly named inner module under the package version', () => {
        liveType(`${packagesPath}/cy-package`).should('equal', 'jnt:forgePackage');
        liveType(`${packagesPath}/cy-package/cy-package-1.0.0`).should('equal', 'jnt:forgePackageVersion');
        liveType(`${controlListPath}/cy-packaged-module`).should('equal', 'jnt:forgePackageModule');
    });

    it('refuses a package whose inner module name leaves its modules list, and writes nothing', () => {
        upload('assets/cy-package-escape-1.0.0.jar').then(body => {
            expect(body, 'the action answers with an error').to.contain('error');
        });
        cy.login();

        liveType(`${controlListPath}/sec1012-injected`).should('equal', null);
        liveType(`${packagesPath}/cy-package-escape`).should('equal', null);
        // The other package is untouched: its own module is still the only entry the test knows of.
        liveType(`${controlListPath}/cy-packaged-module`).should('equal', 'jnt:forgePackageModule');
    });
});
