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
                    expect(reviewed.summary.value).to.contain('safe to use in production');
                    expect(reviewed.definition.value).to.contain('passes the Jahia security scan');
                });
        });
    });

    it('translates the texts of each status in French', () => {
        cy.apollo({query: getModuleStatuses, variables: {workspace: 'LIVE', language: 'fr'}})
            .its('data.jcr.nodeByPath')
            .should((root: {displayName: string; children: {nodes: Status[]}}) => {
                expect(root.displayName).to.equal('Statuts des modules');
                const nodes = root.children.nodes;
                expect(nodes.map(n => n.name)).to.deep.equal(statuses);
                nodes.forEach(n => {
                    expect(n.displayName, `the French title of ${n.name}`).to.not.equal(n.name);
                    expect(n.summary?.value, `the French summary of ${n.name}`).to.not.be.empty;
                    expect(n.definition?.value, `the French definition of ${n.name}`).to.not.be.empty;
                });
                const supported = nodes.find(n => n.name === 'supported');
                expect(supported.summary.value).to.contain('Supporté officiellement par Jahia');
                expect(supported.definition.value).to.contain('l\'équipe support de Jahia vous aide');
            });
    });

    describe('in the jContent status field', () => {
        const setPropertyInWorkspace: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/setPropertyInWorkspace.graphql');
        const setFrenchReviewedTitle = (value: string) =>
            cy.apollo({
                mutation: setPropertyInWorkspace,
                variables: {workspace: 'EDIT', pathOrId: '/sites/systemsite/categories/module-statuses/community-reviewed', name: 'jcr:title', value, language: 'fr'}
            });
        const english = ['Community', 'Community (reviewed)', 'Labs', 'Supported', 'Legacy'];
        // The patch seeds the English titles in French too, so one French title differs here. German has no title.
        const labels: Record<string, string[]> = {
            en: english,
            fr: ['Community', 'Communauté (revue)', 'Labs', 'Supported', 'Legacy'],
            de: english
        };

        before(() => setFrenchReviewedTitle('Communauté (revue)'));
        after(() => setFrenchReviewedTitle('Community (reviewed)'));

        Object.keys(labels).forEach(language => {
            it(`offers the status subcategories, labeled by their titles in ${language}`, () => {
                cy.apollo({query: getStatusFieldChoices, variables: {parentPath: '/sites/systemsite', language}})
                    .its('data.forms.createForm.sections')
                    .should(sections => {
                        const fields: Field[] = sections.flatMap(s => s.fieldSets).flatMap(fs => fs.fields);
                        const status = fields.find(f => f.name === 'status' || f.name.endsWith('_status'));
                        expect(status, 'the status field').to.not.be.undefined;
                        expect(status.valueConstraints.map(c => c.value.string)).to.deep.equal(statuses);
                        expect(status.valueConstraints.map(c => c.displayValue)).to.deep.equal(labels[language]);
                    });
            });
        });
    });

    describe('when the patch runs again', () => {
        const setPropertyInWorkspace: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/setPropertyInWorkspace.graphql');
        const deleteNodeInWorkspace: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/deleteNodeInWorkspace.graphql');
        const root = '/sites/systemsite/categories/module-statuses';

        const setCommunityTitle = (value: string) =>
            cy.apollo({
                mutation: setPropertyInWorkspace,
                variables: {workspace: 'EDIT', pathOrId: `${root}/community`, name: 'jcr:title', value, language: 'en'}
            });
        const titles = (workspace: string): Cypress.Chainable<Status[]> =>
            cy.apollo({query: getModuleStatuses, variables: {workspace, language: 'en'}}).its('data.jcr.nodeByPath.children.nodes');

        before(() => {
            setCommunityTitle('Community (edited)');
            ['EDIT', 'LIVE'].forEach(workspace =>
                cy.apollo({mutation: deleteNodeInWorkspace, variables: {workspace, pathOrId: `${root}/legacy`}}));
            // A failed delete still yields from cy.apollo, so check that the status is gone before the patch runs.
            ['EDIT', 'LIVE'].forEach(workspace =>
                titles(workspace).should((nodes: Status[]) => expect(nodes.map(n => n.name)).to.not.include('legacy')));
            cy.executeGroovy('groovy/runModuleStatusPatch.groovy', {}).then(result => {
                expect(typeof result === 'string' ? result : JSON.stringify(result)).to.equal('RAN');
            });
        });

        after(() => {
            setCommunityTitle('Community');
        });

        // A category auto-publishes (jmix:autoPublish), so the edit is live too.
        it('keeps the title that an administrator edited', () => {
            ['EDIT', 'LIVE'].forEach(workspace => {
                titles(workspace).should((nodes: Status[]) => {
                    expect(nodes.find(n => n.name === 'community').displayName).to.equal('Community (edited)');
                });
            });
        });

        it('creates and publishes the status that an administrator deleted', () => {
            ['EDIT', 'LIVE'].forEach(workspace => {
                titles(workspace).should((nodes: Status[]) => {
                    expect(nodes.map(n => n.name)).to.deep.equal(statuses);
                    const legacy = nodes.find(n => n.name === 'legacy');
                    expect(legacy.displayName).to.equal('Legacy');
                    expect(legacy.definition.value).to.contain('Its source repository is archived');
                });
            });
        });
    });
});
