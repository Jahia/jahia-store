import {DocumentNode} from 'graphql';
import {createSite, deleteSite, publishAndWaitJobEnding} from '@jahia/cypress';

/**
 * Verify that the JCR node types declared in jahia-store's definitions.cnd
 * are actually registered after the module is started. If the CND failed to
 * load (e.g. malformed definition, missing dependency) the bundle may still
 * be ACTIVE but its types will be silently missing — which is why this is a
 * distinct test from the bundle-state smoke check.
 */
describe('Forge node types registered', () => {
    const getNodeTypeByName: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getNodeTypeByName.graphql');

    before(() => {
        cy.login();
    });

    const primaryTypes = [
        'jnt:forgeModule',
        'jnt:forgePackage',
        'jnt:forgeModuleVersion',
        'jnt:forgePackageVersion',
        'jnt:forgeModulesList',
        'jnt:forgeMyModulesList',
        'jnt:forgeScreenshotsList',
        'jnt:forgeSettings',
        'jnt:review',
        'jnt:reviews',
        'jnt:addReview',
        'jnt:forgeModuleStatusList',
        'jnt:forgeModuleStatus'
    ];

    primaryTypes.forEach(typeName => {
        it(`registers primary type ${typeName}`, () => {
            cy.apollo({query: getNodeTypeByName, variables: {name: typeName}})
                .its('data.jcr.nodeTypeByName')
                .should((nt: { name: string; mixin: boolean }) => {
                    expect(nt, `node type ${typeName} should exist`).to.not.be.null;
                    expect(nt.name).to.equal(typeName);
                    expect(nt.mixin).to.equal(false);
                });
        });
    });

    const mixinTypes = ['jmix:forge', 'jmix:forgeElement', 'jmix:reviews', 'jmix:reportedReview'];

    mixinTypes.forEach(typeName => {
        it(`registers mixin type ${typeName}`, () => {
            cy.apollo({query: getNodeTypeByName, variables: {name: typeName}})
                .its('data.jcr.nodeTypeByName')
                .should((nt: { name: string; mixin: boolean }) => {
                    expect(nt, `mixin ${typeName} should exist`).to.not.be.null;
                    expect(nt.name).to.equal(typeName);
                    expect(nt.mixin).to.equal(true);
                });
        });
    });
});

describe('Module statuses of a store', () => {
    const getModuleStatuses: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getModuleStatuses.graphql');
    const getStatusFieldChoices: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getStatusFieldChoices.graphql');
    const getCreatableTypes: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getCreatableTypes.graphql');
    const getStatusFormFields: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getStatusFormFields.graphql');
    const deleteNodeInWorkspace: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/deleteNodeInWorkspace.graphql');
    const siteKey = 'statusstore';
    const listPath = `/sites/${siteKey}/contents/module-statuses`;
    const statuses = ['supported', 'community-reviewed', 'community', 'labs', 'legacy'];

    type Status = {name: string; displayName: string; summary: {value: string} | null; definition: {value: string} | null};
    type Field = {name: string; valueConstraints: {value: {string: string}; displayValue: string}[]};

    const statusesIn = (workspace: string, language: string): Cypress.Chainable<Status[]> =>
        cy.apollo({query: getModuleStatuses, variables: {listPath, workspace, language}}).its('data.jcr.nodeByPath.children.nodes');
    const expectLiveStatusesWithTexts = (language: string) =>
        statusesIn('LIVE', language).should((nodes: Status[]) => {
            expect(nodes.map(n => n.name)).to.deep.equal(statuses);
            nodes.forEach(n => {
                expect(n.summary?.value, `the summary of ${n.name}`).to.not.be.empty;
                expect(n.definition?.value, `the definition of ${n.name}`).to.not.be.empty;
            });
        });

    before(function () {
        cy.request({url: '/modules/jahia-store-template/dist/client/components/forge/ModuleEditor.client.tsx.js', failOnStatusCode: false}).then(res => {
            if (res.status !== 200) {
                cy.log('jahia-store-template JS module not deployed — skipping the status suite');
                this.skip();
            }
        });
        cy.login();
        try {
            deleteSite(siteKey);
        } catch {
            // ignore
        }

        // The import of the template set seeds the statuses of a new store.
        createSite(siteKey, {languages: 'en,fr', templateSet: 'jahia-store-template', serverName: 'statusstore.local', locale: 'en'});
        publishAndWaitJobEnding(`/sites/${siteKey}`, ['en', 'fr']);
    });

    after(() => {
        deleteSite(siteKey);
    });

    ['en', 'fr'].forEach(language => {
        it(`gives a new store one live status per value, with its texts in ${language}`, () => {
            expectLiveStatusesWithTexts(language);
        });
    });

    it('gives a new store French texts of its own, not the English ones', () => {
        const texts = (language: string) => statusesIn('LIVE', language)
            .then((nodes: Status[]) => nodes.flatMap(n => [n.summary.value, n.definition.value]));
        texts('en').then(en => {
            texts('fr').should(fr => expect(fr.filter((text, i) => text === en[i])).to.be.empty);
        });
    });

    it('links each English short definition of a new store to the section of its status', () => {
        // The tooltips of the storefront turn href="#status-<name>" into a link to the Module statuses page.
        statusesIn('LIVE', 'en').should((nodes: Status[]) => nodes.forEach(n => {
            const hrefs = [...n.summary.value.matchAll(/href="([^"]*)"/g)].map(m => m[1]);
            expect(hrefs, `the links of the summary of ${n.name}`).to.deep.equal([`#status-${n.name}`]);
        }));
    });

    it('lets an editor write the short definition and the definition of a status as rich text', () => {
        cy.apollo({query: getStatusFormFields, variables: {path: `${listPath}/supported`, language: 'en'}})
            .its('data.forms.editForm.sections')
            .should(sections => {
                const fields: {name: string; selectorType: string}[] = sections.flatMap(s => s.fieldSets).flatMap(fs => fs.fields);
                const selector = (name: string) => fields.find(f => f.name === name)?.selectorType;
                expect(selector('summary'), 'the selector of summary').to.equal('RichText');
                expect(selector('definition'), 'the selector of definition').to.equal('RichText');
            });
    });

    it('offers the status list in the contents folder of the store, and a status only in that list', () => {
        type Group = {name: string; children: {name: string}[]};
        const offered = (path: string): Cypress.Chainable<string[]> =>
            cy.apollo({query: getCreatableTypes, variables: {path}}).its('data.forms.contentTypesAsTree')
                .then((groups: Group[]) => groups.flatMap(g => [g.name, ...g.children.map(c => c.name)]));
        offered(`/sites/${siteKey}/contents`).should((types: string[]) => {
            expect(types).to.include('jnt:forgeModuleStatusList');
            expect(types).to.not.include('jnt:forgeModuleStatus');
        });
        offered(listPath).should((types: string[]) => expect(types).to.deep.equal(['jnt:forgeModuleStatus']));
    });

    it('offers the statuses of the store, labeled by their titles, in the status field of a new module', () => {
        cy.apollo({query: getStatusFieldChoices, variables: {parentPath: `/sites/${siteKey}/contents/modules-repository`, language: 'en'}})
            .its('data.forms.createForm.sections')
            .should(sections => {
                const fields: Field[] = sections.flatMap(s => s.fieldSets).flatMap(fs => fs.fields);
                const status = fields.find(f => f.name === 'status' || f.name.endsWith('_status'));
                expect(status.valueConstraints.map(c => c.value.string)).to.deep.equal(statuses);
                expect(status.valueConstraints.map(c => c.displayValue))
                    .to.deep.equal(['Supported', 'Community (reviewed)', 'Community', 'Labs', 'Legacy']);
            });
    });

    // The patch of jahia-store-template that runs when the template set starts, as on an upgrade. These cases change
    // the list of the store, so they run last.
    describe('when the template set starts', () => {
        const runPatch = (): Cypress.Chainable<string> =>
            cy.executeGroovy('groovy/runModuleStatusPatch.groovy', {})
                .then(result => (typeof result === 'string' ? result : JSON.stringify(result)));

        it('gives a store with no status list the live statuses, with their texts in each language, and no list to another site', () => {
            ['LIVE', 'EDIT'].forEach(workspace =>
                cy.apollo({mutation: deleteNodeInWorkspace, variables: {workspace, pathOrId: listPath}}));
            // A failed delete still yields from cy.apollo, so check that the list is gone before the patch runs.
            ['EDIT', 'LIVE'].forEach(workspace =>
                cy.apollo({query: getModuleStatuses, variables: {listPath, workspace, language: 'en'}})
                    .its('data.jcr.nodeByPath').should('not.exist'));
            runPatch().should('equal', 'RAN');
            ['en', 'fr'].forEach(expectLiveStatusesWithTexts);
            cy.apollo({query: getModuleStatuses, variables: {listPath: '/sites/systemsite/contents/module-statuses', workspace: 'EDIT', language: 'en'}})
                .its('data.jcr.nodeByPath').should('not.exist');
        });

        it('leaves the status list of a store as it is, and publishes none of it', () => {
            cy.apollo({mutation: deleteNodeInWorkspace, variables: {workspace: 'EDIT', pathOrId: `${listPath}/legacy`}});
            runPatch().should('equal', 'RAN');
            statusesIn('EDIT', 'en').should((nodes: Status[]) =>
                expect(nodes.map(n => n.name)).to.deep.equal(statuses.filter(s => s !== 'legacy')));
            statusesIn('LIVE', 'en').should((nodes: Status[]) => expect(nodes.map(n => n.name)).to.deep.equal(statuses));
        });
    });
});
