import {DocumentNode} from 'graphql';
import {createSite, createUser, deleteSite, deleteUser, grantRoles, publishAndWaitJobEnding} from '@jahia/cypress';

/**
 * A module page shows each richtext field up to 64 KiB and each version changelog up to 16 KiB, and the
 * owner's editors refuse to save a longer value (SEC-863).
 *
 * The page sanitizes its richtext on each render, at about 2 s per MB, and a request with a fresh `ec`
 * parameter skips the page cache. So the owner of a module could make every such request cost seconds
 * by storing long values. With 20 versions per page (spec 41), these limits bound one page to 4 fields
 * and 20 changelogs, 576 KiB at most.
 *
 * Each paragraph carries its number, so the test can tell the last paragraph shown and a cut paragraph
 * apart. All paragraphs of one kind have the same length.
 *
 * Who is who: the owner is a store developer who creates the module in live, the way the store
 * front-end writes. The visitor is the guest. Root only reads the stored values back.
 */

const createForgeModuleInWorkspace: DocumentNode =
    require('graphql-tag/loader!../fixtures/graphql/mutation/createForgeModuleInWorkspace.graphql');
const setPropertyInWorkspace: DocumentNode =
    require('graphql-tag/loader!../fixtures/graphql/mutation/setPropertyInWorkspace.graphql');
const addNodeInWorkspace: DocumentNode =
    require('graphql-tag/loader!../fixtures/graphql/mutation/addNodeInWorkspace.graphql');
const getNodePropertyInWorkspace: DocumentNode =
    require('graphql-tag/loader!../fixtures/graphql/query/getNodePropertyInWorkspace.graphql');

describe('Richtext on a module page is shown and saved up to its maximum length (SEC-863)', () => {
    const siteKey = 'richtextLimits';
    const sitePath = `/sites/${siteKey}`;
    const repositoryPath = `${sitePath}/contents/modules-repository`;

    const OWNER = 'limitsowner';
    const OWNER_PWD = `Rl-${Cypress._.random(1e9)}-pw`;
    const ownerCreds = {username: OWNER, password: OWNER_PWD};

    const MODULE = 'long-notes';
    const MODULE_TITLE = 'Long Notes';
    const modulePath = `${repositoryPath}/${MODULE}`;
    const LONG_VERSION = '3.0.101';
    const SHORT_VERSION = '3.0.102';
    const versionPath = (version: string) => `${modulePath}/${MODULE}-${version}`;
    const detailLive = `/cms/render/live/en${modulePath}.html`;
    const islandBundle = '/modules/jahia-store-template/dist/client/components/forge/ModuleEditor.client.tsx.js';

    /** Longest field and changelog a page shows and an editor saves, in characters. */
    const MAX_FIELD_LENGTH = 64 * 1024;
    const MAX_CHANGELOG_LENGTH = 16 * 1024;

    const label = (prefix: string, n: number) => `${prefix} ${`0000${n}`.slice(-5)}`;
    const NOTE_TEXT = 'fixed one thing in this release, written as plain text.';
    const note = (n: number) => `<p>${label('Change', n)}: ${NOTE_TEXT}</p>`;
    const SETUP_TEXT = 'setup notes for this module, written as plain text.';
    const setup = (n: number) => `<p>${label('Setup', n)}: ${SETUP_TEXT}</p>`;
    /** The paragraphs 1..count of one kind, as one HTML string. */
    const paragraphs = (make: (n: number) => string, count: number) =>
        Array.from({length: count}, (_, i) => make(i + 1)).join('');
    /** The number of paragraphs whose HTML is at least `length` characters. */
    const countFor = (make: (n: number) => string, length: number) => Math.ceil(length / make(1).length);

    const LONG_CHANGELOG_COUNT = countFor(note, 40 * 1024);
    const SHORT_CHANGELOG_COUNT = 20;
    const SHORT_DESCRIPTION = '<p>A module with long notes.</p>';

    const asOwner = () => cy.apolloClient(ownerCreds, {log: false, setCurrentApolloClient: false});

    const setLiveProperty = (path: string, name: string, value: string) =>
        asOwner().apollo({
            mutation: setPropertyInWorkspace,
            variables: {workspace: 'LIVE', pathOrId: path, name, value, language: 'en'}
        });

    const addPublishedVersion = (version: string, changeLog: string) =>
        asOwner().apollo({
            mutation: addNodeInWorkspace,
            variables: {
                workspace: 'LIVE',
                parentPath: modulePath,
                name: `${MODULE}-${version}`,
                primaryNodeType: 'jnt:forgeModuleVersion',
                properties: [
                    {name: 'versionNumber', value: version},
                    {name: 'published', value: 'true'}
                ]
            }
        }).then(() => setLiveProperty(versionPath(version), 'changeLog', changeLog));

    /** The value root reads back in live. */
    const storedValue = (path: string, name: string) =>
        cy.apollo({
            query: getNodePropertyInWorkspace,
            variables: {workspace: 'LIVE', path, name, language: 'en'},
            fetchPolicy: 'no-cache'
        }).then(res => res.data.jcr.nodeByPath.properties[0]?.value ?? '');

    /** The text of the paragraphs with this prefix inside the element, in order. */
    const shownParagraphs = ($scope: JQuery, prefix: string) =>
        $scope.find('p').toArray()
            .map(p => (p.textContent ?? '').trim())
            .filter(text => text.startsWith(`${prefix} `));

    const versionCard = (version: string) =>
        cy.contains('[data-versions-dialog][open] [data-forge-version]', version, {timeout: 20000});

    const openVersionsPopup = () => {
        cy.get('[data-versions-open][data-versions-ready="true"]', {timeout: 20000}).click();
        cy.get('[data-versions-dialog][open]', {timeout: 20000}).should('be.visible');
    };

    /**
     * Put this HTML into the ready CKEditor found under the scope, as if typed. The editor fires the same
     * change event as for typing. No visibility check: an editor holding a long value is taller than the
     * Versions popup, so its centre is out of view there.
     */
    const setEditorData = (scope: string, html: string) => {
        cy.get(`${scope} [data-ckeditor-state="ready"] .ck-editor__editable`, {timeout: 30000})
            .should('have.length', 1)
            .then($editable => {
                const editable = $editable[0] as HTMLElement & {ckeditorInstance: {setData: (data: string) => void}};
                editable.ckeditorInstance.setData(html);
            });
    };

    /** Run the action, then wait until it reloaded the page. */
    const andWaitReload = (action: () => void) => {
        cy.window().then(w => {
            (w as unknown as {__beforeSave?: boolean}).__beforeSave = true;
        });
        action();
        cy.window({timeout: 30000}).should(w => {
            expect((w as unknown as {__beforeSave?: boolean}).__beforeSave).to.be.undefined;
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
            serverName: 'richtextlimits.local',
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
        setLiveProperty(modulePath, 'published', 'true');
        setLiveProperty(modulePath, 'description', SHORT_DESCRIPTION);
        addPublishedVersion(LONG_VERSION, paragraphs(note, LONG_CHANGELOG_COUNT));
        addPublishedVersion(SHORT_VERSION, paragraphs(note, SHORT_CHANGELOG_COUNT));
    });

    after(() => {
        cy.login();
        deleteSite(siteKey);
        deleteUser(OWNER);
    });

    it('shows a visitor each changelog up to 16 KiB, ending on a whole paragraph', function () {
        skipWithoutStoreTemplate(this);
        cy.logout();
        cy.visit(detailLive);
        openVersionsPopup();

        // A changelog that fits is shown whole.
        versionCard(SHORT_VERSION).should($card => {
            const shown = shownParagraphs($card, 'Change');
            expect(shown, 'short changelog').to.have.length(SHORT_CHANGELOG_COUNT);
            expect(shown[SHORT_CHANGELOG_COUNT - 1]).to.equal(`${label('Change', SHORT_CHANGELOG_COUNT)}: ${NOTE_TEXT}`);
        });

        // A longer one is shown up to 16 KiB: the whole paragraphs that fit, and nothing after them.
        const fitting = Math.floor(MAX_CHANGELOG_LENGTH / note(1).length);
        expect(LONG_CHANGELOG_COUNT, 'stored paragraphs').to.be.greaterThan(2 * fitting);
        versionCard(LONG_VERSION).should($card => {
            const shown = shownParagraphs($card, 'Change');
            expect(shown, 'long changelog').to.have.length(fitting);
            expect(shown[fitting - 1]).to.equal(`${label('Change', fitting)}: ${NOTE_TEXT}`);
            expect($card.text()).not.to.contain(label('Change', fitting + 1));
        });
    });

    it('refuses to save a description longer than 64 KiB, and saves one that fits', function () {
        skipWithoutStoreTemplate(this);
        const tooLong = paragraphs(setup, countFor(setup, MAX_FIELD_LENGTH + 4096));
        const fitsCount = Math.floor((MAX_FIELD_LENGTH - 4096) / setup(1).length);
        const fits = paragraphs(setup, fitsCount);

        cy.login(OWNER, OWNER_PWD);
        cy.visit(detailLive);
        cy.get('[data-editor-ready]', {timeout: 20000});
        cy.contains('button', /edit module/i).click();
        cy.get('[aria-label="Module fields"]', {timeout: 10000}).contains('[role="tab"]', /^Description$/).click();
        setEditorData('#panel-description', tooLong);
        // Save from another tab: the refusal brings back the tab of the field to shorten.
        cy.get('[aria-label="Module fields"]').contains('[role="tab"]', /^General$/).click();
        cy.get('[data-editor-save]').click();

        // The message takes the focus, so it is in view even below a long field.
        cy.get('[data-editor-too-long]', {timeout: 20000})
            .should('be.visible').and('have.focus').and('contain.text', String(MAX_FIELD_LENGTH));
        cy.get('[aria-label="Module fields"] [role="tab"][aria-selected="true"]').should('contain.text', 'Description');
        cy.get('#panel-description').should('be.visible');
        storedValue(modulePath, 'description').should('equal', SHORT_DESCRIPTION);

        // Positive control: a description under the maximum is saved.
        setEditorData('#panel-description', fits);
        andWaitReload(() => cy.get('[data-editor-save]').click());
        storedValue(modulePath, 'description').should('contain', label('Setup', fitsCount));
    });

    it('refuses to save a changelog longer than 16 KiB, and saves one that fits', function () {
        skipWithoutStoreTemplate(this);
        const scope = '[data-changelog-scope="version"]';
        const tooLong = paragraphs(note, countFor(note, MAX_CHANGELOG_LENGTH + 2048));
        const fitsCount = Math.floor((MAX_CHANGELOG_LENGTH - 2048) / note(1).length);
        const fits = paragraphs(note, fitsCount);
        const stored = paragraphs(note, SHORT_CHANGELOG_COUNT);

        cy.login(OWNER, OWNER_PWD);
        cy.visit(detailLive);
        openVersionsPopup();
        versionCard(SHORT_VERSION).find(`${scope}[data-changelog-ready="true"]`, {timeout: 20000})
            .contains('button', /edit changelog/i).click();
        setEditorData(scope, tooLong);
        versionCard(SHORT_VERSION).find(scope).contains('button', /^Save$/).click();

        // A save that went through would reload the page and close the popup.
        // The message takes the focus, so it is in view above a long changelog.
        cy.get('[data-versions-dialog][open] [data-changelog-too-long]', {timeout: 20000})
            .should('be.visible').and('have.focus').and('contain.text', String(MAX_CHANGELOG_LENGTH));
        versionCard(SHORT_VERSION).find('[data-changelog-too-long]').should('exist');
        storedValue(versionPath(SHORT_VERSION), 'changeLog').should('equal', stored);

        // Positive control: a changelog under the maximum is saved.
        setEditorData(scope, fits);
        andWaitReload(() => versionCard(SHORT_VERSION).find(scope).contains('button', /^Save$/).click());
        storedValue(versionPath(SHORT_VERSION), 'changeLog').should('contain', label('Change', fitsCount));
    });
});
