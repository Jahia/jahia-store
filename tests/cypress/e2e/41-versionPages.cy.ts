import {DocumentNode} from 'graphql';
import {createSite, createUser, deleteSite, deleteUser, grantRoles, publishAndWaitJobEnding} from '@jahia/cypress';

/**
 * The Versions popup of a module page shows the versions 20 at a time (SEC-857).
 *
 * The popup rendered every version of the module, up to 200, each through its own Jahia render. A
 * guest who adds a fresh `ec` parameter to each request bypasses the page cache, so each request paid
 * for all of them: about 3 s for a module with 200 versions. The popup now renders one page of 20
 * versions, newest first, and links to the older and newer pages. The `versions` parameter selects the
 * page, and it is part of the page's cache key.
 *
 * The module has 25 published versions, 2.0.101 to 2.0.125, so the second page holds the 5 oldest.
 * All version numbers have the same length, so `cy.contains` cannot match one inside another.
 *
 * Who is who: the owner is a store developer who creates the module in live, the way the store
 * front-end writes. The visitor is the guest, who is not logged in.
 */

const createForgeModuleInWorkspace: DocumentNode =
    require('graphql-tag/loader!../fixtures/graphql/mutation/createForgeModuleInWorkspace.graphql');
const setPropertyInWorkspace: DocumentNode =
    require('graphql-tag/loader!../fixtures/graphql/mutation/setPropertyInWorkspace.graphql');
const addNodeInWorkspace: DocumentNode =
    require('graphql-tag/loader!../fixtures/graphql/mutation/addNodeInWorkspace.graphql');

describe('The Versions popup of a module page shows the versions 20 at a time (SEC-857)', () => {
    const siteKey = 'versionPages';
    const sitePath = `/sites/${siteKey}`;
    const repositoryPath = `${sitePath}/contents/modules-repository`;

    const OWNER = 'pagedowner';
    const OWNER_PWD = `Vp-${Cypress._.random(1e9)}-pw`;
    const ownerCreds = {username: OWNER, password: OWNER_PWD};

    const MODULE = 'paged-releases';
    const MODULE_TITLE = 'Paged Releases';
    const VERSIONS = Array.from({length: 25}, (_, i) => `2.0.${101 + i}`);
    const NEWEST_FIRST = [...VERSIONS].reverse();
    const FIRST_PAGE = NEWEST_FIRST.slice(0, 20);
    const SECOND_PAGE = NEWEST_FIRST.slice(20);

    const detailLive = `/cms/render/live/en${repositoryPath}/${MODULE}.html`;
    const islandBundle = '/modules/jahia-store-template/dist/client/components/forge/VersionsDialog.client.tsx.js';

    const asOwner = () => cy.apolloClient(ownerCreds, {log: false, setCurrentApolloClient: false});

    const setLiveProperty = (path: string, name: string, value: string) =>
        asOwner().apollo({
            mutation: setPropertyInWorkspace,
            variables: {workspace: 'LIVE', pathOrId: path, name, value, language: 'en'}
        });

    const addPublishedVersion = (version: string) =>
        asOwner().apollo({
            mutation: addNodeInWorkspace,
            variables: {
                workspace: 'LIVE',
                parentPath: `${repositoryPath}/${MODULE}`,
                name: `${MODULE}-${version}`,
                primaryNodeType: 'jnt:forgeModuleVersion',
                properties: [
                    {name: 'versionNumber', value: version},
                    {name: 'published', value: 'true'}
                ]
            }
        });

    const dialog = () => cy.get('[data-versions-dialog]');

    /** Open the Versions popup once its island is ready. */
    const openVersionsPopup = () => {
        cy.get('[data-versions-open][data-versions-ready="true"]', {timeout: 20000}).click();
        cy.get('[data-versions-dialog][open]', {timeout: 20000}).should('be.visible');
    };

    /** The open popup lists exactly these versions, in this order. */
    const expectListed = (versions: string[]) => {
        cy.get('[data-versions-dialog][open] [data-forge-version]', {timeout: 20000})
            .should('have.length', versions.length);
        versions.forEach((version, index) => {
            cy.get('[data-versions-dialog][open] [data-forge-version]').eq(index).should('contain.text', version);
        });
    };

    const skipWithoutStoreTemplate = (ctx: Mocha.Context) => {
        cy.request({url: islandBundle, failOnStatusCode: false}).then(res => {
            if (res.status !== 200) {
                cy.log('jahia-store-template JS module not deployed — skipping');
                ctx.skip();
            }
        });
    };

    before(() => {
        cy.login();
        try {
            deleteSite(siteKey);
        } catch {
            // Ignore — first run.
        }

        createSite(siteKey, {
            languages: 'en',
            templateSet: 'jahia-store-template',
            serverName: 'versionpages.local',
            locale: 'en'
        });
        createUser(OWNER, OWNER_PWD);
        grantRoles(sitePath, ['store-developer'], OWNER, 'USER');
        // The pages and the modules-repository must exist in live before the owner writes there.
        publishAndWaitJobEnding(sitePath, ['en']);

        asOwner().apollo({
            mutation: createForgeModuleInWorkspace,
            variables: {workspace: 'LIVE', parentPath: repositoryPath, name: MODULE, title: MODULE_TITLE}
        });
        setLiveProperty(`${repositoryPath}/${MODULE}`, 'published', 'true');
        VERSIONS.forEach(addPublishedVersion);
    });

    after(() => {
        cy.login();
        deleteSite(siteKey);
        deleteUser(OWNER);
    });

    it('shows a visitor the 20 newest versions, and the 5 older ones on the next page', function () {
        skipWithoutStoreTemplate(this);
        cy.logout();

        cy.visit(detailLive);
        cy.get('[data-versions-open]').should('contain.text', '25');
        dialog().should('not.have.attr', 'open');
        openVersionsPopup();
        expectListed(FIRST_PAGE);
        cy.get('[data-versions-dialog][open] [data-versions-newer]').should('not.exist');

        cy.get('[data-versions-dialog][open] [data-versions-older]').click();
        cy.location('search').should('equal', '?versions=2');
        // The popup opens by itself on the page the visitor asked for.
        cy.get('[data-versions-dialog][open]', {timeout: 20000}).should('be.visible');
        expectListed(SECOND_PAGE);
        cy.get('[data-versions-dialog][open] [data-versions-older]').should('not.exist');

        cy.get('[data-versions-dialog][open] [data-versions-newer]').click();
        cy.location('search').should('equal', '?versions=1');
        expectListed(FIRST_PAGE);
    });

    it('shows the first page on the plain address after a visitor saw the second page', function () {
        skipWithoutStoreTemplate(this);
        cy.logout();

        // Seen first, so the second page may be kept in the cache.
        cy.visit(`${detailLive}?versions=2`);
        expectListed(SECOND_PAGE);

        cy.visit(detailLive);
        dialog().should('not.have.attr', 'open');
        openVersionsPopup();
        expectListed(FIRST_PAGE);
    });

    it('shows the nearest page for a page number out of range or not a number', function () {
        skipWithoutStoreTemplate(this);
        cy.logout();

        cy.visit(`${detailLive}?versions=999999`);
        expectListed(SECOND_PAGE);

        cy.visit(`${detailLive}?versions=abc`);
        expectListed(FIRST_PAGE);
    });

    it('lets the owner reach the oldest version and its controls', function () {
        skipWithoutStoreTemplate(this);
        cy.logout();
        cy.login(OWNER, OWNER_PWD);

        cy.visit(`${detailLive}?versions=2`);
        expectListed(SECOND_PAGE);
        cy.contains('[data-versions-dialog][open] [data-forge-version]', VERSIONS[0])
            .find('[data-publish-scope="version"]')
            .should('exist');
        cy.get('[data-versions-dialog][open] [data-add-version]').should('exist');
    });
});
