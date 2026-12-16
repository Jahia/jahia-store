import {DocumentNode} from 'graphql';
import gql from 'graphql-tag';
import {addUserToGroup, createGroup, createSite, createUser, deleteSite, deleteUser, getNodeByPath, grantRoles, publishAndWaitJobEnding, setNodeProperty} from '@jahia/cypress';
import {GitModule, GitRepositoryInJahia, gitModulesOf, publishArtefact, storeBranchSetting, storeFiles, unregisterGitModule} from '../support/gitStore';
import {MyModulesPage} from '../page-object/MyModulesPage';
import {ModulePage} from '../page-object/ModulePage';
import {ValidationDashboardPage} from '../page-object/ValidationDashboardPage';
import {answerCheck, validationOf} from '../support/validation';

/**
 * The companies of a store (docs/companies.md): an administrator of the store settings names a
 * company, the group ids it allows, the Jahia groups that belong to it and the prefixes of the
 * git URLs it reads from. A member brings only what the company allows.
 *
 * Requires the JS build of jahia-store-template.
 */
describe('The companies of a store', () => {
    const siteKey = 'companies';
    const repo = `/sites/${siteKey}/contents/modules-repository`;
    const group = 'cy-company-developers';
    const secret = 'Cy-company-1234!';
    const member = {username: 'companydev', password: secret};
    const outsider = {username: 'companyout', password: secret};
    const repository = new GitRepositoryInJahia(siteKey, 'cy-company-module');
    const prefix = `${GitRepositoryInJahia.internalUrl()}/files/live/sites/${siteKey}/files/git`;
    const islandBundle = '/modules/jahia-store-template/dist/client/components/forge/GitRefreshButton.client.tsx.js';
    let storeBranchBefore = '';

    const createForgeModule: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/createForgeModule.graphql');
    const addNodeWithProps: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/addNodeWithProperties.graphql');
    const requestValidation: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/forgeRequestValidation.graphql');

    const companiesQuery = gql`
        query ($siteKey: String!) {
            forge {
                companies(siteKey: $siteKey) {
                    id
                    name
                    groupIds
                    groups
                    gitUrlPrefixes
                }
            }
        }
    `;
    const aclQuery = gql`
        query ($path: String!, $workspace: Workspace = EDIT) {
            jcr(workspace: $workspace) {
                nodeByPath(path: $path) {
                    primaryNodeType {
                        name
                    }
                    acl {
                        aclEntries {
                            principal {
                                name
                            }
                            role {
                                name
                            }
                            aclEntryType
                            inherited
                        }
                    }
                }
            }
        }
    `;

    const gitModule: GitModule = {
        name: 'cy-company-module',
        groupId: 'org.cypress.company.modules',
        title: 'Cypress Company Module',
        description: 'A module of a company.',
        versions: [{number: '1.0.0', artifact: 'https://downloads.example.com/cy-company-module-1.0.0.jar', date: '2026-01-15', notes: 'First release.'}]
    };
    const companyArchive = 'cy company artefact\n';
    const companyArchiveSha256 = '4f8fae82caf8f8fa076c75623a0461539c981b4c918a0b890ebdf02498807ab8';

    /** A module of a repository the company reads from, which states a group id the company does not allow. */
    const foreignGitModule: GitModule = {...gitModule, versions: [...gitModule.versions], name: 'cy-foreign-module', groupId: 'com.elsewhere.modules', title: 'Cypress Foreign Module'};
    const foreignRepository = new GitRepositoryInJahia(siteKey, 'cy-foreign-module');

    /** A module of the member with one version, as an upload leaves it, with the group id given. */
    const uploadedModule = (name: string, groupId: string) => {
        cy.apollo({mutation: createForgeModule, variables: {parentPath: repo, name, title: name}});
        setNodeProperty(`${repo}/${name}`, 'groupId', groupId, 'en');
        cy.apollo({
            mutation: addNodeWithProps,
            variables: {
                parentPath: `${repo}/${name}`,
                name: `${name}-1.0.0`,
                primaryNodeType: 'jnt:forgeModuleVersion',
                properties: [{name: 'versionNumber', value: '1.0.0'}, {name: 'published', value: 'false'}]
            }
        });
        grantRoles(`${repo}/${name}`, ['owner'], member.username, 'USER');
    };

    const input = (id: string) => cy.get(`[data-company-form] input#${id}, [data-company-form] #${id} input`).first();
    const addValue = (id: string, value: string) => {
        input(id).clear().type(value);
        cy.get(`[data-company-add="${id}"]`).click();
        cy.get(`[data-company-form] [data-company-value="${value}"]`).should('exist');
    };

    before(function () {
        cy.request({url: islandBundle, failOnStatusCode: false}).then(res => {
            if (res.status !== 200) {
                cy.log('jahia-store-template JS module not deployed — skipping companies spec');
                this.skip();
            }
        });
        cy.login();
        unregisterGitModule(siteKey, gitModule.name);
        unregisterGitModule(siteKey, foreignGitModule.name);
        storeBranchSetting.read().then(branch => {
            storeBranchBefore = branch;
        });
        storeBranchSetting.write('');
        try {
            deleteSite(siteKey);
        } catch {
            // Ignore — first run.
        }

        createSite(siteKey, {languages: 'en', templateSet: 'jahia-store-template', serverName: 'companies.local', locale: 'en'});
        for (const user of [member, outsider]) {
            createUser(user.username, user.password, []);
        }

        // The member holds no role of the store: the role of the company is all they need for its git modules.
        grantRoles(`/sites/${siteKey}`, ['store-developer'], outsider.username, 'USER');

        createGroup(group, false, siteKey);
        addUserToGroup(member.username, group, siteKey);
        uploadedModule('allowed-module', 'org.cypress.company.modules');
        uploadedModule('foreign-module', 'com.elsewhere.modules');
        publishAndWaitJobEnding(`/sites/${siteKey}`, ['en']);
        // A second version states the SHA-256 of an archive this Jahia serves, so the store checks and keeps it.
        const hosted = publishArtefact(siteKey, 'cy-company-module-1.1.0.jar', companyArchive);
        gitModule.versions.unshift({number: '1.1.0', artifact: hosted, sha256: companyArchiveSha256, date: '2026-02-15', notes: 'Second release.'});
        repository.publish(storeFiles(gitModule));
        foreignRepository.publish(storeFiles(foreignGitModule));
    });

    after(() => {
        cy.login();
        unregisterGitModule(siteKey, gitModule.name);
        unregisterGitModule(siteKey, foreignGitModule.name);
        deleteSite(siteKey);
        deleteUser(member.username);
        deleteUser(outsider.username);
        storeBranchSetting.write(storeBranchBefore);
    });

    it('with no company, the store sets no rule: a version of any group id is validated', () => {
        cy.apolloClient(member, {log: false, setCurrentApolloClient: false})
            .apollo({mutation: requestValidation, variables: {siteKey, moduleName: 'foreign-module', version: '1.0.0'}})
            .its('data.forge.requestValidation.status').should('not.eq', 'rejected');
    });

    it('an administrator creates a company from the site settings: its node holds the values, and its group gets access to it', () => {
        cy.login();
        cy.visit(`/jahia/administration/${siteKey}/storeCompanies`);
        cy.get('[data-store-companies]', {timeout: 60000}).should('contain.text', 'No company yet');
        cy.get('[data-company-new]').click();
        input('company-name').type('Cypress Company');
        addValue('company-groupIds', 'org.cypress.company');
        input('company-groups').type('cy-company');
        cy.get('[data-company-search-groups]').click();
        cy.get(`[data-company-group="${group}"]`, {timeout: 20000}).click();
        cy.get(`[data-company-form] [data-company-value="${group}"]`).should('exist');
        addValue('company-gitUrlPrefixes', 'https://git.example.org/cypress');
        cy.get('[data-company-save]').click();
        cy.get('[data-company-status="success"]', {timeout: 20000}).should('contain.text', 'Cypress Company');
        cy.get('[data-company="cypress-company"]')
            .should('contain.text', 'org.cypress.company')
            .and('contain.text', group)
            .and('contain.text', 'https://git.example.org/cypress');

        cy.apollo({query: aclQuery, variables: {path: `/sites/${siteKey}/companies/cypress-company`}, fetchPolicy: 'no-cache'}).then(result => {
            const node = result.data.jcr.nodeByPath;
            expect(node.primaryNodeType.name).to.eq('jnt:forgeCompany');
            const direct = node.acl.aclEntries.filter((e: {inherited: boolean}) => !e.inherited);
            expect(direct.map((e: {principal: {name: string}; role: {name: string}; aclEntryType: string}) => `${e.aclEntryType} ${e.role.name} ${e.principal.name}`))
                .to.deep.eq([`GRANT store-module-manager ${group}`]);
        });
        // The live workspace holds the company too: the pages of the store act on its node there.
        getNodeByPath(`/sites/${siteKey}/companies/cypress-company`, ['companyName'], 'en', [], 'LIVE', {fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath.properties.0.value').should('eq', 'Cypress Company');
        // The folder of the company, which holds the data of its modules: its group holds the same role there.
        cy.apollo({query: aclQuery, variables: {path: `/sites/${siteKey}/companies/cypress-company/modules`}, fetchPolicy: 'no-cache'}).then(result => {
            const node = result.data.jcr.nodeByPath;
            expect(node.primaryNodeType.name).to.eq('jnt:forgeGitCopyFolder');
            const direct = node.acl.aclEntries.filter((e: {inherited: boolean}) => !e.inherited);
            expect(direct.map((e: {principal: {name: string}; role: {name: string}; aclEntryType: string}) => `${e.aclEntryType} ${e.role.name} ${e.principal.name}`))
                .to.deep.eq([`GRANT store-module-manager ${group}`]);
        });
    });

    it('the administrator updates the company from the same page', () => {
        cy.login();
        cy.visit(`/jahia/administration/${siteKey}/storeCompanies`);
        cy.get('[data-company="cypress-company"] [data-company-edit]', {timeout: 60000}).click();
        cy.get('[data-company-form="cypress-company"]').should('exist');
        addValue('company-gitUrlPrefixes', prefix);
        cy.get('[data-company-save]').click();
        cy.get('[data-company-status="success"]', {timeout: 20000}).should('exist');
        cy.apollo({query: companiesQuery, variables: {siteKey}, fetchPolicy: 'no-cache'})
            .its('data.forge.companies.0')
            .should(company => {
                expect(company.name).to.eq('Cypress Company');
                expect(company.groupIds).to.deep.eq(['org.cypress.company']);
                expect(company.groups).to.deep.eq([group]);
                expect(company.gitUrlPrefixes).to.deep.eq(['https://git.example.org/cypress', prefix]);
            });
    });

    it('a company that states an invalid value is refused with the reason', () => {
        cy.login();
        const save = gql`mutation ($siteKey: String!, $id: String, $name: String!, $groupIds: [String], $groups: [String]) {
            forge { saveCompany(siteKey: $siteKey, id: $id, name: $name, groupIds: $groupIds, groups: $groups, gitUrlPrefixes: []) { id } }
        }`;
        const cases: {variables: Record<string, unknown>; message: string}[] = [
            {variables: {name: 'Cypress Company', groupIds: ['org.other'], groups: []}, message: 'A company is already named Cypress Company'},
            {variables: {name: 'Another Company', groupIds: ['org..x'], groups: []}, message: 'org..x'},
            {variables: {name: 'Another Company', groupIds: ['org.other'], groups: ['cy-no-such-group']}, message: 'No such group: cy-no-such-group'},
            {variables: {name: ' ', groupIds: ['org.other'], groups: []}, message: 'name'}
        ];
        for (const {variables, message} of cases) {
            cy.apollo({mutation: save, variables: {siteKey, ...variables}, errorPolicy: 'all'}).then(result => {
                expect(result.errors?.[0]?.message, JSON.stringify(variables)).to.contain(message);
            });
        }

        cy.apollo({query: companiesQuery, variables: {siteKey}, fetchPolicy: 'no-cache'}).its('data.forge.companies').should('have.length', 1);
    });

    it('the group ids of a company do not bind an uploaded module', () => {
        const asMember = () => cy.apolloClient(member, {log: false, setCurrentApolloClient: false});
        for (const moduleName of ['allowed-module', 'foreign-module']) {
            asMember()
                .apollo({mutation: requestValidation, variables: {siteKey, moduleName, version: '1.0.0'}})
                .its('data.forge.requestValidation.status').should('not.eq', 'rejected');
        }
    });

    it('a user of no company registers no repository, and a member registers one under a prefix of the company only', () => {
        cy.login(outsider.username, outsider.password);
        MyModulesPage.visit(siteKey).registerRepositoryRefused(repository.url(), 'belongs to no company of the store');
        cy.logout();

        cy.login(member.username, member.password);
        MyModulesPage.visit(siteKey).registerRepositoryRefused('https://git.elsewhere.example/cy-company-module.git', 'The company Cypress Company does not allow the repository');
        // The member has one group that a company names: the form shows the company, and no choice.
        MyModulesPage.visit(siteKey);
        cy.get('[data-git-register-ready="true"] [data-git-company="cypress-company"]', {timeout: 20000}).should('contain.text', 'Cypress Company');
        cy.get('[data-git-register-ready="true"] select[name="companyGroup"]').should('not.exist');
        // The registration is an action on the node of the company.
        cy.intercept('POST', '**/companies/cypress-company.registerGitModule.do').as('registerOnCompany');
        MyModulesPage.visit(siteKey).registerRepository(repository.url());
        cy.get('@registerOnCompany').its('response.statusCode').should('eq', 200);
        cy.login();
        gitModulesOf(siteKey).should(modules => {
            const registered = (modules as unknown as {name: string; company: string; companyGroup: string}[]).find(m => m.name === gitModule.name);
            expect(registered, 'the registration').to.not.be.undefined;
            expect(registered.company).to.eq('cypress-company');
            expect(registered.companyGroup).to.eq(group);
        });
        // The data of the module is in the folder of the company, and nowhere else.
        getNodeByPath(`/sites/${siteKey}/companies/cypress-company/modules/${gitModule.groupId}.${gitModule.name}`, ['gitUrl'], 'en', [], 'EDIT', {fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath.properties.0.value').should('eq', repository.url());
        getNodeByPath(`/sites/${siteKey}/contents/git-store-data/${gitModule.groupId}.${gitModule.name}`, [], 'en', [], 'EDIT', {errorPolicy: 'all', fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath').should('not.exist');
        // So are the validation records of its versions, in both workspaces.
        for (const workspace of ['EDIT', 'LIVE'] as const) {
            getNodeByPath(`/sites/${siteKey}/companies/cypress-company/modules/${gitModule.groupId}.${gitModule.name}/validations/1.0.0`, ['moduleName'], 'en', [], workspace, {fetchPolicy: 'no-cache'})
                .its('data.jcr.nodeByPath.properties.0.value').should('eq', gitModule.name);
        }

        getNodeByPath(`/sites/${siteKey}/contents/validations/${gitModule.name}`, [], 'en', [], 'EDIT', {errorPolicy: 'all', fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath').should('not.exist');
        // The archive the store checked for 1.1.0 is kept there too.
        getNodeByPath(`/sites/${siteKey}/companies/cypress-company/modules/${gitModule.groupId}.${gitModule.name}/1.1.0`, ['sha256'], 'en', [], 'EDIT', {fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath.properties.0.value').should('eq', companyArchiveSha256);
        getNodeByPath(`/sites/${siteKey}/contents/git-store-data/${gitModule.groupId}.${gitModule.name}/1.1.0`, [], 'en', [], 'EDIT', {errorPolicy: 'all', fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath').should('not.exist');
        // The owner still reads the validation of the version on the page of the module: the
        // version states no SHA-256, so the integrity step rejects it.
        cy.login(member.username, member.password);
        ModulePage.visit(siteKey, gitModule.name).openVersions().version('1.0.0').expectValidation('rejected');
    });

    it('the versions of a git module that states a group id the company does not allow are invalidated', () => {
        const folder = `/sites/${siteKey}/companies/cypress-company/modules`;
        // The module registered above states a group id of the company: no company reason on its version.
        cy.login();
        getNodeByPath(`${folder}/${gitModule.groupId}.${gitModule.name}/validations/1.0.0`, ['reason'], 'en', [], 'EDIT', {fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath.properties').should(props => {
                expect((props as {value: string}[]).map(p => p.value).join('')).to.not.contain('does not allow the group id');
            });

        cy.login(member.username, member.password);
        MyModulesPage.visit(siteKey).registerRepository(foreignRepository.url());
        cy.login();
        getNodeByPath(`${folder}/${foreignGitModule.groupId}.${foreignGitModule.name}/validations/1.0.0`, ['status', 'reason'], 'en', [], 'EDIT', {fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath.properties').should(props => {
                const values = Object.fromEntries((props as {name: string; value: string}[]).map(p => [p.name, p.value]));
                expect(values.status).to.eq('rejected');
                expect(values.reason).to.contain('The company Cypress Company does not allow the group id com.elsewhere.modules');
            });
        // The rule of the company holds: an answer to a check does not lift the rejection.
        answerCheck({siteKey, moduleName: foreignGitModule.name, version: '1.0.0', check: 'code-review', answer: 'approved: looks fine'});
        validationOf(siteKey, foreignGitModule.name, '1.0.0').should(record => {
            expect(record.status).to.eq('rejected');
            expect(record.reason).to.contain('does not allow the group id');
        });
        // The member holds the role of the company and no role of the store: they remove their module themselves.
        cy.login(member.username, member.password);
        ModulePage.visit(siteKey, foreignGitModule.name).removeFromStore();
        cy.login();
        gitModulesOf(siteKey).should(modules => {
            expect(modules.map(m => m.name)).to.not.include(foreignGitModule.name);
        });
        getNodeByPath(`${folder}/${foreignGitModule.groupId}.${foreignGitModule.name}`, [], 'en', [], 'EDIT', {errorPolicy: 'all', fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath').should('not.exist');
    });

    it('a member of the company refreshes a module of the company, on the node of the module', () => {
        cy.login(member.username, member.password);
        cy.intercept('POST', `**/modules-repository/${gitModule.name}.refreshGitModule.do`).as('refreshModule');
        ModulePage.visit(siteKey, gitModule.name).refreshFromGit();
        cy.get('@refreshModule').then(interception => {
            const call = interception as unknown as {response: {statusCode: number; body: {module?: string; error?: string}}};
            expect(call.response.statusCode).to.eq(200);
            expect(call.response.body.error, 'the action answers no error').to.be.undefined;
            expect(call.response.body.module).to.eq(gitModule.name);
        });
    });

    it('the role of a company writes nothing in its folder: the rules, the records and the archives are the store\'s', () => {
        const folder = `/sites/${siteKey}/companies/cypress-company`;
        const record = `${folder}/modules/${gitModule.groupId}.${gitModule.name}/validations/1.0.0`;
        cy.login();
        cy.apollo({
            query: gql`query { jcr { nodeByPath(path: "/roles/store-module-manager") { property(name: "j:permissionNames") { values } } } }`,
            fetchPolicy: 'no-cache'
        }).its('data.jcr.nodeByPath.property.values').should(values => {
            expect((values as unknown as string[]).filter(name => name.startsWith('jcr:write'))).to.deep.eq([]);
        });
        // A member approves no version and changes no rule of the company by a write of the JCR.
        cy.login(member.username, member.password);
        cy.apolloClient(member);
        const write = gql`mutation ($path: String!, $name: String!, $value: String!) {
            jcr { mutateNode(pathOrId: $path) { mutateProperty(name: $name) { setValue(value: $value) } } }
        }`;
        for (const variables of [{path: record, name: 'status', value: 'approved'}, {path: folder, name: 'companyName', value: 'Taken over'}]) {
            cy.apollo({mutation: write, variables, errorPolicy: 'all'}).then(result => {
                expect(result.errors, `the write of ${variables.name}`).to.not.be.undefined;
            });
        }

        cy.login();
        cy.apolloClient();
        validationOf(siteKey, gitModule.name, '1.0.0').its('status').should('eq', 'rejected');
        cy.apollo({query: companiesQuery, variables: {siteKey}, fetchPolicy: 'no-cache'})
            .its('data.forge.companies.0.name').should('eq', 'Cypress Company');
    });

    it('the refresh of a version is an action on the node of the version', () => {
        cy.login();
        cy.intercept('POST', '**/*.refreshGitModule.do').as('refreshVersion');
        ValidationDashboardPage.visit(siteKey).record(gitModule.name, '1.0.0').refresh();
        cy.get('@refreshVersion').then(interception => {
            const call = interception as unknown as {request: {url: string}; response: {statusCode: number; body: {module?: string; error?: string}}};
            expect(call.request.url).to.match(new RegExp(`/modules-repository/${gitModule.name}/[^/]*1[.-]0[.-]0[^/]*\\.refreshGitModule\\.do$`));
            expect(call.response.statusCode).to.eq(200);
            expect(call.response.body.error, 'the action answers no error').to.be.undefined;
            expect(call.response.body.module).to.eq(gitModule.name);
        });
    });

    it('a company whose folder holds the data of a module is not removed', () => {
        cy.login();
        cy.apollo({
            mutation: gql`mutation ($siteKey: String!) { forge { deleteCompany(siteKey: $siteKey, id: "cypress-company") } }`,
            variables: {siteKey},
            errorPolicy: 'all'
        }).then(result => {
            expect(result.errors?.[0]?.message).to.contain('remove these modules from the store first');
        });
        unregisterGitModule(siteKey, gitModule.name);
        for (const workspace of ['EDIT', 'LIVE'] as const) {
            getNodeByPath(`/sites/${siteKey}/companies/cypress-company/modules/${gitModule.groupId}.${gitModule.name}`, [], 'en', [], workspace, {errorPolicy: 'all', fetchPolicy: 'no-cache'})
                .its('data.jcr.nodeByPath').should('not.exist');
        }
    });

    it('a group that leaves the company loses its role on the company and on its folder', () => {
        cy.login();
        cy.apollo({
            mutation: gql`mutation ($siteKey: String!) {
                forge { saveCompany(siteKey: $siteKey, id: "cypress-company", name: "Cypress Company", groupIds: ["org.example.company"], groups: [], gitUrlPrefixes: []) { id } }
            }`,
            variables: {siteKey}
        });
        for (const workspace of ['EDIT', 'LIVE'] as const) {
            for (const path of [`/sites/${siteKey}/companies/cypress-company`, `/sites/${siteKey}/companies/cypress-company/modules`]) {
                cy.apollo({query: aclQuery, variables: {path, workspace}, fetchPolicy: 'no-cache'})
                    .its('data.jcr.nodeByPath.acl.aclEntries').should(entries => {
                        const direct = (entries as {inherited: boolean; principal: {name: string}}[]).filter(e => !e.inherited).map(e => e.principal.name);
                        expect(direct, `${workspace} ${path}`).to.not.include(group);
                    });
            }
        }
    });

    it('the administrator removes the company, and its node goes', () => {
        cy.login();
        cy.visit(`/jahia/administration/${siteKey}/storeCompanies`);
        cy.on('window:confirm', () => true);
        cy.get('[data-company="cypress-company"] [data-company-delete]', {timeout: 60000}).click();
        cy.get('[data-company-status="success"]', {timeout: 20000}).should('exist');
        cy.get('[data-company="cypress-company"]').should('not.exist');
        cy.apollo({query: companiesQuery, variables: {siteKey}, fetchPolicy: 'no-cache'}).its('data.forge.companies').should('have.length', 0);
    });
});
