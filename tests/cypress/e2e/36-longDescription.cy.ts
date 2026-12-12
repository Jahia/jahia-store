import {DocumentNode} from 'graphql';
import {createSite, deleteSite, publishAndWaitJobEnding} from '@jahia/cypress';

/**
 * A module page with a very long description (well over 64 KiB of ordinary paragraphs) answers in
 * normal time and shows the description up to the maximum length, 64 KiB, ending on a whole paragraph
 * (SEC-863).
 *
 * Each paragraph carries its number, so the test can tell the first one, the last one and a
 * paragraph cut in the middle apart. The page is read in live as a guest, the way the store
 * front-end serves it.
 */

const createForgeModuleInWorkspace: DocumentNode =
    require('graphql-tag/loader!../fixtures/graphql/mutation/createForgeModuleInWorkspace.graphql');
const setPropertyInWorkspace: DocumentNode =
    require('graphql-tag/loader!../fixtures/graphql/mutation/setPropertyInWorkspace.graphql');

describe('A module page with a very long description', () => {
    const siteKey = 'longDescription';
    const sitePath = `/sites/${siteKey}`;
    const repositoryPath = `${sitePath}/contents/modules-repository`;
    const MODULE = 'handbook';
    const MODULE_TITLE = 'Handbook Module';
    const detailLive = `/cms/render/live/en${repositoryPath}/${MODULE}.html`;

    /** Longest richtext field a page shows, in characters. */
    const MAX_SHOWN_LENGTH = 64 * 1024;
    /** Size of the stored description, comfortably above the maximum. */
    const STORED_MIN_LENGTH = 300 * 1024;
    /** A page that takes longer than this to answer is not normal. */
    const NORMAL_RESPONSE_MS = 10000;

    const PARAGRAPH_TEXT = 'setup notes for this module, written as plain text.';
    const paragraphLabel = (n: number) => `Paragraph ${`0000${n}`.slice(-5)}`;
    const paragraph = (n: number) => `<p>${paragraphLabel(n)}: ${PARAGRAPH_TEXT}</p>`;
    const PARAGRAPH_COUNT = Math.ceil(STORED_MIN_LENGTH / paragraph(1).length) + 1;
    const longDescription = Array.from({length: PARAGRAPH_COUNT}, (_, i) => paragraph(i + 1)).join('');
    const escapeRegExp = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    const WHOLE_PARAGRAPH = new RegExp(`^Paragraph \\d{5}: ${escapeRegExp(PARAGRAPH_TEXT)}$`);

    const islandBundle = '/modules/jahia-store-template/dist/client/components/forge/ModuleEditor.client.tsx.js';

    const setLiveProperty = (name: string, value: string) =>
        cy.apollo({
            mutation: setPropertyInWorkspace,
            variables: {workspace: 'LIVE', pathOrId: `${repositoryPath}/${MODULE}`, name, value, language: 'en'}
        });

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
            serverName: 'longdescription.local',
            locale: 'en'
        });
        publishAndWaitJobEnding(sitePath, ['en']);

        cy.apollo({
            mutation: createForgeModuleInWorkspace,
            variables: {workspace: 'LIVE', parentPath: repositoryPath, name: MODULE, title: MODULE_TITLE}
        });
        setLiveProperty('published', 'true');
        setLiveProperty('description', longDescription);
    });

    after(() => {
        cy.login();
        deleteSite(siteKey);
    });

    it('answers in normal time and shows the description up to the maximum length, ending on a whole paragraph', function () {
        cy.request({url: islandBundle, failOnStatusCode: false}).then(res => {
            if (res.status !== 200) {
                cy.log('jahia-store-template JS module not deployed — skipping');
                this.skip();
            }
        });
        expect(longDescription.length, 'stored description length').to.be.greaterThan(STORED_MIN_LENGTH);

        cy.logout();

        cy.request({url: detailLive, timeout: 60000}).then(res => {
            expect(res.status).to.equal(200);
            expect(res.duration, 'response time (ms)').to.be.lessThan(NORMAL_RESPONSE_MS);
        });

        cy.visit(detailLive);
        cy.contains('h1', MODULE_TITLE, {timeout: 20000}).should('be.visible');
        cy.get('[data-detail-panel="overview"] > div', {timeout: 20000}).first().should($description => {
            const text = $description.text();
            const paragraphs = $description.find('p').toArray()
                .map(p => (p.textContent ?? '').trim())
                .filter(t => t.length > 0);

            // The beginning of the description is shown, as typed.
            expect(paragraphs[0], 'first paragraph').to.equal(`${paragraphLabel(1)}: ${PARAGRAPH_TEXT}`);
            // Every paragraph has the same length, so the whole paragraphs that fit are shown, no fewer.
            expect(paragraphs.length, 'paragraphs shown').to.equal(Math.floor(MAX_SHOWN_LENGTH / paragraph(1).length));

            // It ends on a whole paragraph, and no markup shows as text.
            expect(paragraphs[paragraphs.length - 1], 'last paragraph shown').to.match(WHOLE_PARAGRAPH);
            expect(text, 'description text').not.to.contain('<');
            expect(text, 'description text').not.to.contain('>');

            // It stops at the maximum length.
            expect(text.length, 'description text length').to.be.at.most(MAX_SHOWN_LENGTH);
            expect(text, 'description text').not.to.contain(paragraphLabel(PARAGRAPH_COUNT));
        });
    });
});
