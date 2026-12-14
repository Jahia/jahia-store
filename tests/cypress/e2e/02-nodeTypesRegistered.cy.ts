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
    const siteKey = 'statusstore';
    const listPath = `/sites/${siteKey}/contents/module-statuses`;
    const statuses = ['community', 'community-reviewed', 'labs', 'supported', 'legacy'];

    type Status = {name: string; displayName: string; summary: {value: string} | null; definition: {value: string} | null};
    type Field = {name: string; valueConstraints: {value: {string: string}; displayValue: string}[]};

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
            cy.apollo({query: getModuleStatuses, variables: {listPath, workspace: 'LIVE', language}})
                .its('data.jcr.nodeByPath.children.nodes')
                .should((nodes: Status[]) => {
                    expect(nodes.map(n => n.name)).to.deep.equal(statuses);
                    nodes.forEach(n => {
                        expect(n.summary?.value, `the summary of ${n.name}`).to.not.be.empty;
                        expect(n.definition?.value, `the definition of ${n.name}`).to.not.be.empty;
                    });
                });
        });
    });

    it('gives a new store French texts of its own, not the English ones', () => {
        const summaries = (language: string) => cy.apollo({query: getModuleStatuses, variables: {listPath, workspace: 'LIVE', language}})
            .its('data.jcr.nodeByPath.children.nodes')
            .then((nodes: Status[]) => nodes.flatMap(n => [n.summary.value, n.definition.value]));
        summaries('en').then(en => {
            summaries('fr').should(fr => expect(fr.filter((summary, i) => summary === en[i])).to.be.empty);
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
                    .to.deep.equal(['Community', 'Community (reviewed)', 'Labs', 'Supported', 'Legacy']);
            });
    });
});
