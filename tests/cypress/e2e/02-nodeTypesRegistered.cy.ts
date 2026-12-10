import {DocumentNode} from 'graphql';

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
        'jnt:addReview'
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

    const mixinTypes = ['jmix:forge', 'jmix:forgeElement', 'jmix:forgeStatusInfo', 'jmix:reviews', 'jmix:reportedReview'];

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

describe('Module status categories', () => {
    const getModuleStatuses: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getModuleStatuses.graphql');
    const getStatusFieldChoices: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getStatusFieldChoices.graphql');
    const statuses = ['community', 'community-reviewed', 'labs', 'supported', 'legacy'];

    type Status = {name: string; displayName: string; summary: {value: string} | null; definition: {value: string} | null};
    type Field = {name: string; valueConstraints: {value: {string: string}; displayValue: string}[]};

    before(() => {
        cy.login();
    });

    ['EDIT', 'LIVE'].forEach(workspace => {
        it(`creates one subcategory per status, with its texts, in the ${workspace} workspace`, () => {
            cy.apollo({query: getModuleStatuses, variables: {workspace, language: 'en'}})
                .its('data.jcr.nodeByPath.children.nodes')
                .should((nodes: Status[]) => {
                    expect(nodes.map(n => n.name)).to.deep.equal(statuses);
                    const reviewed = nodes.find(n => n.name === 'community-reviewed');
                    expect(reviewed.displayName).to.equal('Community (reviewed)');
                    expect(reviewed.summary.value).to.contain('scanned for security vulnerabilities');
                    expect(reviewed.definition.value).to.contain('open issues on its GitHub repository');
                });
        });
    });

    it('translates the texts of each status in French', () => {
        cy.apollo({query: getModuleStatuses, variables: {workspace: 'LIVE', language: 'fr'}})
            .its('data.jcr.nodeByPath.children.nodes')
            .should((nodes: Status[]) => {
                const supported = nodes.find(n => n.name === 'supported');
                expect(supported.summary.value).to.contain('Supporté officiellement par Jahia');
            });
    });

    it('offers the status subcategories in the jContent status field, labeled by their titles', () => {
        cy.apollo({query: getStatusFieldChoices, variables: {parentPath: '/sites/systemsite', language: 'en'}})
            .its('data.forms.createForm.sections')
            .should(sections => {
                const fields: Field[] = sections.flatMap(s => s.fieldSets).flatMap(fs => fs.fields);
                const status = fields.find(f => f.name === 'status' || f.name.endsWith('_status'));
                expect(status, 'the status field').to.not.be.undefined;
                expect(status.valueConstraints.map(c => c.value.string)).to.deep.equal(statuses);
                expect(status.valueConstraints.map(c => c.displayValue)).to.include('Community (reviewed)');
            });
    });
});
