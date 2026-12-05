import {DocumentNode} from 'graphql';
import {createSite, createUser, deleteSite, deleteUser, grantRoles, publishAndWaitJobEnding} from '@jahia/cypress';

/**
 * Module pages and the module list in the live store front-end show each change at once.
 *
 * The pages may be kept between visits, so every test below first shows a page to a visitor and
 * then checks what the same visitor sees on the same address after a change. Each sequence stays
 * inside one `it`, so it cannot run alone against a page nobody has seen yet.
 *
 * Who is who:
 *   - the owner is a store developer and creates the module in live, the way the store
 *     front-end writes;
 *   - the two viewers are plain accounts with no role, and the guest is not logged in. They
 *     cannot edit the module, so what they see is the page the store keeps for them.
 *
 * Usernames must not be substrings of one another, or the `not.contain` checks would fail
 * for the wrong reason.
 */

const createForgeModuleInWorkspace: DocumentNode =
    require('graphql-tag/loader!../fixtures/graphql/mutation/createForgeModuleInWorkspace.graphql');
const setPropertyInWorkspace: DocumentNode =
    require('graphql-tag/loader!../fixtures/graphql/mutation/setPropertyInWorkspace.graphql');
const addNodeInWorkspace: DocumentNode =
    require('graphql-tag/loader!../fixtures/graphql/mutation/addNodeInWorkspace.graphql');

describe('Module pages and the module list show each change at once', () => {
    const siteKey = 'pageFreshness';
    const sitePath = `/sites/${siteKey}`;
    const repositoryPath = `${sitePath}/contents/modules-repository`;

    const OWNER = 'cacheowner';
    const OWNER_PWD = 'Cacheowner#1234';
    const ownerCreds = {username: OWNER, password: OWNER_PWD};
    const VIEWER_A = 'viewerann';
    const VIEWER_A_PWD = 'Viewerann#1234';
    const VIEWER_B = 'viewerben';
    const VIEWER_B_PWD = 'Viewerben#1234';

    const MODULE = 'tidewater';
    const MODULE_TITLE = 'Tidewater Sync';
    const FIRST_TEXT = 'Keeps two folders in step.';
    const SAVED_TEXT = 'Mirrors folders across sites.';

    const NEW_MODULE = 'lantern-gauge';
    const NEW_MODULE_TITLE = 'Lantern Gauge';
    const NEW_MODULE_TERM = 'lantern';

    const SEARCH_TERM = 'harbourlight';

    const homeLive = `/cms/render/live/en${sitePath}/home.html`;
    const searchLive = (term: string) => `${homeLive}?src_terms=${term}&src_sites=${siteKey}`;
    const detailLive = `/cms/render/live/en${repositoryPath}/${MODULE}.html`;

    const islandBundle = '/modules/jahia-store-template/dist/client/components/forge/ModuleEditor.client.tsx.js';

    /** Write one property in LIVE as the owner. */
    const setLiveProperty = (path: string, name: string, value: string) =>
        cy
            .apolloClient(ownerCreds, {log: true, setCurrentApolloClient: false})
            .apollo({
                mutation: setPropertyInWorkspace,
                variables: {workspace: 'LIVE', pathOrId: path, name, value, language: 'en'}
            });

    /** Create a published module in LIVE as the owner. */
    const createPublishedModule = (name: string, title: string) => {
        cy.apolloClient(ownerCreds, {log: true, setCurrentApolloClient: false})
            .apollo({
                mutation: createForgeModuleInWorkspace,
                variables: {workspace: 'LIVE', parentPath: repositoryPath, name, title}
            });
        setLiveProperty(`${repositoryPath}/${name}`, 'published', 'true');
    };

    /** Add a published version below the module in LIVE as the owner. */
    const addPublishedVersion = (version: string) =>
        cy
            .apolloClient(ownerCreds, {log: true, setCurrentApolloClient: false})
            .apollo({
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

    const browseAs = (user: string, password: string) => {
        cy.logout();
        cy.login(user, password);
    };

    const browseAsGuest = () => {
        cy.logout();
    };

    /** The description block of the module page (first block of the Overview panel). */
    const description = () => cy.get('[data-detail-panel="overview"] > div', {timeout: 20000}).first();

    /** Open the Versions popup once its island is ready. */
    const openVersionsPopup = () => {
        cy.get('[data-versions-open][data-versions-ready="true"]', {timeout: 20000}).click();
        cy.get('[data-versions-dialog][open]', {timeout: 20000}).should('be.visible');
    };

    /** Click the editor's Save and wait for the page reload it starts (see 17-authoring). */
    const saveAndWaitReload = () => {
        cy.window().then(w => {
            (w as unknown as {__preSave?: boolean}).__preSave = true;
        });
        cy.get('[data-editor-save]').click();
        cy.window({timeout: 20000}).should(w => {
            expect((w as unknown as {__preSave?: boolean}).__preSave).to.be.undefined;
        });
    };

    /** The `value` attribute of every header search box, as the server wrote it. */
    const serverSearchValues = (html: string): string[] => {
        const $page = Cypress.$('<div></div>').append(Cypress.$.parseHTML(html));
        return $page.find('header input[name="src_terms"]').toArray()
            .map(input => input.getAttribute('value') ?? '');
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
            serverName: 'pagefreshness.local',
            locale: 'en'
        });
        createUser(OWNER, OWNER_PWD);
        grantRoles(sitePath, ['store-developer'], OWNER, 'USER');
        createUser(VIEWER_A, VIEWER_A_PWD);
        createUser(VIEWER_B, VIEWER_B_PWD);

        // The pages and the modules-repository must exist in live before the owner writes there.
        publishAndWaitJobEnding(sitePath, ['en']);

        createPublishedModule(MODULE, MODULE_TITLE);
        setLiveProperty(`${repositoryPath}/${MODULE}`, 'description', `<p>${FIRST_TEXT}</p>`);
        addPublishedVersion('1.0.0');
    });

    after(() => {
        cy.login();
        deleteSite(siteKey);
        deleteUser(OWNER);
        deleteUser(VIEWER_A);
        deleteUser(VIEWER_B);
    });

    it('shows the description the owner saves on the module page at once, to the owner and to every visitor', function () {
        skipWithoutStoreTemplate(this);

        // The guest and a viewer see the first description.
        browseAsGuest();
        cy.visit(detailLive);
        description().should('contain.text', FIRST_TEXT);
        browseAs(VIEWER_A, VIEWER_A_PWD);
        cy.visit(detailLive);
        description().should('contain.text', FIRST_TEXT);

        // The owner edits the description in the editor and saves: the page reloads with it.
        browseAs(OWNER, OWNER_PWD);
        cy.visit(detailLive);
        cy.get('[data-editor-ready]', {timeout: 20000});
        cy.contains('button', /edit module/i).click();
        cy.get('[aria-label="Module fields"]', {timeout: 20000}).contains('[role="tab"]', /^Description$/).click();
        cy.get('[data-ckeditor-state="ready"]', {timeout: 30000}).should('exist');
        cy.get('.ck-editor__editable', {timeout: 10000}).as('editable').should('be.visible');
        cy.get('@editable').click().type('{ctrl+a}{del}');
        cy.get('@editable').type(SAVED_TEXT);
        saveAndWaitReload();
        description().should('contain.text', SAVED_TEXT).and('not.contain.text', FIRST_TEXT);

        // The next visit of the viewer and of the guest shows the saved description.
        browseAs(VIEWER_A, VIEWER_A_PWD);
        cy.visit(detailLive);
        description().should('contain.text', SAVED_TEXT).and('not.contain.text', FIRST_TEXT);
        browseAsGuest();
        cy.visit(detailLive);
        description().should('contain.text', SAVED_TEXT).and('not.contain.text', FIRST_TEXT);
    });

    it('shows a version the owner adds on the module page at once', function () {
        skipWithoutStoreTemplate(this);

        browseAs(VIEWER_A, VIEWER_A_PWD);
        cy.visit(detailLive);
        openVersionsPopup();
        cy.get('[data-versions-dialog][open]').within(() => {
            cy.contains('[data-forge-version]', '1.0.0').should('be.visible');
            cy.contains('[data-forge-version]', '2.0.0').should('not.exist');
        });

        addPublishedVersion('2.0.0');

        cy.visit(detailLive);
        openVersionsPopup();
        cy.get('[data-versions-dialog][open]').within(() => {
            cy.contains('[data-forge-version]', '2.0.0').should('be.visible');
            cy.contains('[data-forge-version]', '1.0.0').should('be.visible');
        });
    });

    it('shows each visitor their own name and controls on a module page', function () {
        skipWithoutStoreTemplate(this);

        // The owner sees their name and the editor.
        browseAs(OWNER, OWNER_PWD);
        cy.visit(detailLive);
        cy.get('[data-account-name]', {timeout: 20000}).should('contain', OWNER);
        cy.contains('button', /edit module/i).should('be.visible');

        // A viewer on the same address sees their own name and no editor.
        browseAs(VIEWER_A, VIEWER_A_PWD);
        cy.visit(detailLive);
        cy.get('[data-account-name]', {timeout: 20000})
            .should('contain', VIEWER_A)
            .and('not.contain', OWNER);
        cy.contains('h1', MODULE_TITLE).should('be.visible');
        cy.contains('button', /edit module/i).should('not.exist');

        // A second viewer with the same rights sees their own name.
        browseAs(VIEWER_B, VIEWER_B_PWD);
        cy.visit(detailLive);
        cy.get('[data-account-name]', {timeout: 20000})
            .should('contain', VIEWER_B)
            .and('not.contain', VIEWER_A);

        // And the first viewer still sees their own name, not the last visitor's.
        browseAs(VIEWER_A, VIEWER_A_PWD);
        cy.visit(detailLive);
        cy.get('[data-account-name]', {timeout: 20000})
            .should('contain', VIEWER_A)
            .and('not.contain', VIEWER_B);
    });

    it('lists a module published after the list was shown, in the full list and in a search', function () {
        skipWithoutStoreTemplate(this);

        browseAsGuest();
        cy.visit(homeLive);
        cy.get('[data-forge-list]', {timeout: 20000});
        cy.contains('[data-forge-card]', MODULE_TITLE).should('be.visible');
        cy.contains('[data-forge-card]', NEW_MODULE_TITLE).should('not.exist');
        cy.visit(searchLive(NEW_MODULE_TERM));
        cy.get('[data-forge-list]', {timeout: 20000});
        cy.contains('[data-forge-card]', NEW_MODULE_TITLE).should('not.exist');

        createPublishedModule(NEW_MODULE, NEW_MODULE_TITLE);

        cy.visit(homeLive);
        cy.get('[data-forge-list]', {timeout: 20000});
        cy.contains('[data-forge-card]', NEW_MODULE_TITLE).should('be.visible');
        cy.contains('[data-forge-card]', MODULE_TITLE).should('be.visible');
        cy.visit(searchLive(NEW_MODULE_TERM));
        cy.get('[data-forge-list]', {timeout: 20000});
        cy.contains('[data-forge-card]', NEW_MODULE_TITLE).should('be.visible');
        cy.contains('[data-forge-card]', MODULE_TITLE).should('not.exist');
    });

    it('starts the header search box empty on a module page, also after a search', function () {
        skipWithoutStoreTemplate(this);

        browseAsGuest();

        // On the list, the search box shows the term that was searched.
        cy.visit(searchLive(SEARCH_TERM));
        cy.get('header [role="search"] input[name="src_terms"]:visible', {timeout: 20000})
            .should('have.value', SEARCH_TERM);

        // The server writes an empty search box on a module page, whatever its address carries.
        cy.request(`${detailLive}?src_terms=${SEARCH_TERM}&src_sites=${siteKey}`).then(res => {
            const values = serverSearchValues(res.body as string);
            expect(values, 'header search boxes on the module page').to.have.length.greaterThan(0);
            values.forEach(value => expect(value, 'search box value').to.equal(''));
        });
        cy.request(detailLive).then(res => {
            const values = serverSearchValues(res.body as string);
            expect(values, 'header search boxes on the module page').to.have.length.greaterThan(0);
            values.forEach(value => expect(value, 'search box value').to.equal(''));
        });

        // In the browser, the module page visited after the search shows an empty search box.
        cy.visit(detailLive);
        cy.contains('h1', MODULE_TITLE, {timeout: 20000}).should('be.visible');
        cy.get('header [role="search"] input[name="src_terms"]:visible').should('have.value', '');
    });
});
