import gql from 'graphql-tag';
import {addUserToGroup, createGroup, createSite, createUser, deleteSite, deleteUser, getNodeByPath, grantRoles, publishAndWaitJobEnding} from '@jahia/cypress';
import {GitModule, GitRepositoryInJahia, gitModulesOf, proxyUrl, publishArtefact, storeBranchSetting, storeFiles, unregisterGitModule} from '../support/gitStore';
import {approveVersion, setApprovalRequired, validationOf} from '../support/validation';
import {MyModulesPage} from '../page-object/MyModulesPage';

/**
 * What the role of a company opens, and what it does not (docs/companies.md): a member registers
 * a git repository for their company only, manages the modules of their company only, and
 * writes nothing of what the store keeps there. Two companies, one member each, and a store
 * developer of no company try every way in.
 *
 * Requires the JS build of jahia-store-template.
 */
describe('The companies of a store keep their git modules apart', () => {
    const siteKey = 'companysecurity';
    const islandBundle = '/modules/jahia-store-template/dist/client/components/forge/GitRefreshButton.client.tsx.js';
    // No password lives in the sources: each run makes its own.
    const secret = `Cy-${Cypress._.random(100000000, 999999999)}-sec!A`;
    const alice = {username: 'cysecalice', password: secret};
    const bob = {username: 'cysecbob', password: secret};
    const developer = {username: 'cysecdev', password: secret};
    const groupA = 'cy-sec-group-a';
    const groupB = 'cy-sec-group-b';
    const companyA = 'cy-sec-company-a';
    const companyB = 'cy-sec-company-b';
    const sitePath = `/sites/${siteKey}`;
    const repositoryPath = `${sitePath}/contents/modules-repository`;
    const folderOf = (company: string) => `${sitePath}/companies/${company}/modules`;

    const archive = 'cy security artefact\n';
    const archiveSha256 = '42ca308f695b64fc33aea36fdd6116191c823a1a38fcf7c498df6fb26cbb68de';
    const module = (name: string): GitModule => ({
        name,
        groupId: 'org.cypress.security',
        title: `Cypress ${name}`,
        description: 'A module of a company.',
        versions: [{number: '1.0.0', artifact: '', sha256: archiveSha256, date: '2026-01-15', notes: 'First release.'}]
    });
    const moduleA = module('cy-sec-module-a');
    const moduleB = module('cy-sec-module-b');
    const moduleC = module('cy-sec-module-c');
    const repositoryA = new GitRepositoryInJahia(siteKey, moduleA.name);
    const repositoryB = new GitRepositoryInJahia(siteKey, moduleB.name);
    /** A repository that nobody registers with success: each refused caller names it. */
    const repositoryC = new GitRepositoryInJahia(siteKey, moduleC.name);
    const dataOf = (company: string, m: GitModule) => `${folderOf(company)}/${m.groupId}.${m.name}`;
    let storeBranchBefore = '';

    const saveCompany = gql`mutation ($siteKey: String!, $name: String!, $groups: [String], $prefixes: [String]) {
        forge { saveCompany(siteKey: $siteKey, name: $name, groupIds: ["org.cypress.security"], groups: $groups, gitUrlPrefixes: $prefixes) { id } }
    }`;

    type Answer = {status: number; body: string};

    /**
     * Post an action of the store as the user logged in, from a page of the store: the page gives
     * the XMLHttpRequest that carries its CSRF token, so the action itself answers.
     */
    const post = (path: string, action: string, params: Record<string, string> = {}): Cypress.Chainable<Answer> => {
        MyModulesPage.visit(siteKey);
        return cy.window().then(win => new Cypress.Promise<Answer>(resolve => {
            const data = new win.FormData();
            Object.entries(params).forEach(([name, value]) => data.set(name, value));
            const xhr = new win.XMLHttpRequest();
            xhr.open('POST', `/cms/render/live/en${path}.${action}.do`, true);
            xhr.setRequestHeader('Accept', 'application/json');
            xhr.onload = () => resolve({status: xhr.status, body: xhr.responseText});
            xhr.onerror = () => resolve({status: 0, body: 'network error'});
            xhr.send(data);
        }));
    };

    /** The action refused the caller: an error in its answer, or no answer of an action at all. */
    const expectRefused = (answer: Answer, reason?: string) => {
        const refused = answer.status !== 200 || answer.body.includes('"error"');
        expect(refused, `refused: ${answer.status} ${answer.body.slice(0, 200)}`).to.eq(true);
        if (reason) {
            expect(answer.body).to.contain(reason);
        }
    };

    const exists = (path: string, workspace: 'EDIT' | 'LIVE' = 'EDIT') =>
        getNodeByPath(path, [], 'en', [], workspace, {errorPolicy: 'all', fetchPolicy: 'no-cache'}).its('data.jcr.nodeByPath');

    /** As an administrator: the store holds the two modules, each in its folder, and nothing of the third one. */
    const expectStoreUntouched = () => {
        cy.login();
        gitModulesOf(siteKey).should(modules => {
            const registered = modules as unknown as {name: string; company: string; gitUrl: string}[];
            expect(registered.map(m => `${m.name}@${m.company}`).sort()).to.deep.eq([`${moduleA.name}@${companyA}`, `${moduleB.name}@${companyB}`]);
            expect(registered.find(m => m.name === moduleA.name).gitUrl).to.eq(repositoryA.url());
        });
        for (const folder of [folderOf(companyA), folderOf(companyB), `${sitePath}/contents/git-store-data`]) {
            exists(`${folder}/${moduleC.groupId}.${moduleC.name}`).should('not.exist');
            exists(`${folder}/rogue`).should('not.exist');
        }

        exists(`${repositoryPath}/${moduleC.name}`).should('not.exist');
        // The copy, the archive and the record of each module are the ones the store wrote.
        for (const [company, m, repository] of [[companyA, moduleA, repositoryA], [companyB, moduleB, repositoryB]] as const) {
            getNodeByPath(dataOf(company, m), ['gitUrl'], 'en', [], 'EDIT', {fetchPolicy: 'no-cache'})
                .its('data.jcr.nodeByPath.properties.0.value').should('eq', repository.url());
            getNodeByPath(`${dataOf(company, m)}/1.0.0`, ['sha256'], 'en', [], 'EDIT', {fetchPolicy: 'no-cache'})
                .its('data.jcr.nodeByPath.properties.0.value').should('eq', archiveSha256);
            validationOf(siteKey, m.name, '1.0.0').its('status').should('eq', 'review');
        }
    };

    before(function () {
        cy.request({url: islandBundle, failOnStatusCode: false}).then(res => {
            if (res.status !== 200) {
                cy.log('jahia-store-template JS module not deployed — skipping the company security spec');
                this.skip();
            }
        });
        cy.login();
        cy.apolloClient();
        for (const m of [moduleA, moduleB, moduleC]) {
            unregisterGitModule(siteKey, m.name);
        }

        storeBranchSetting.read().then(branch => {
            storeBranchBefore = branch;
        });
        storeBranchSetting.write('');
        try {
            deleteSite(siteKey);
        } catch {
            // Ignore — first run.
        }

        createSite(siteKey, {languages: 'en', templateSet: 'jahia-store-template', serverName: 'companysecurity.local', locale: 'en'});
        for (const user of [alice, bob, developer]) {
            createUser(user.username, user.password);
        }

        // The members hold no role of the store: the role of their company is all they have.
        grantRoles(sitePath, ['store-developer'], developer.username, 'USER');
        createGroup(groupA, false, siteKey);
        createGroup(groupB, false, siteKey);
        addUserToGroup(alice.username, groupA, siteKey);
        addUserToGroup(bob.username, groupB, siteKey);
        publishAndWaitJobEnding(sitePath, ['en']);

        const hosted = publishArtefact(siteKey, 'cy-sec-module-1.0.0.jar', archive);
        for (const [m, repository] of [[moduleA, repositoryA], [moduleB, repositoryB], [moduleC, repositoryC]] as const) {
            m.versions[0].artifact = hosted;
            repository.publish(storeFiles(m));
        }

        setApprovalRequired(true);
        const prefixes = [GitRepositoryInJahia.internalUrl()];
        cy.apollo({mutation: saveCompany, variables: {siteKey, name: 'Cy Sec Company A', groups: [groupA], prefixes}})
            .its('data.forge.saveCompany.id').should('eq', companyA);
        cy.apollo({mutation: saveCompany, variables: {siteKey, name: 'Cy Sec Company B', groups: [groupB], prefixes}})
            .its('data.forge.saveCompany.id').should('eq', companyB);

        // Each member registers the repository of their company, from the storefront.
        cy.login(alice.username, alice.password);
        MyModulesPage.visit(siteKey).registerRepository(repositoryA.url());
        cy.login(bob.username, bob.password);
        MyModulesPage.visit(siteKey).registerRepository(repositoryB.url());
        expectStoreUntouched();
    });

    after(() => {
        cy.login();
        cy.apolloClient();
        setApprovalRequired(false);
        for (const m of [moduleA, moduleB, moduleC]) {
            unregisterGitModule(siteKey, m.name);
        }

        deleteSite(siteKey);
        for (const user of [alice, bob, developer]) {
            deleteUser(user.username);
        }

        storeBranchSetting.write(storeBranchBefore);
    });

    it('a member registers a repository for another company in vain, whatever the node and the group they name', () => {
        cy.login(alice.username, alice.password);
        // On the node of the other company.
        post(`${sitePath}/companies/${companyB}`, 'registerGitModule', {gitUrl: repositoryC.url()}).then(answer => expectRefused(answer));
        post(`${sitePath}/companies/${companyB}`, 'registerGitModule', {gitUrl: repositoryC.url(), companyGroup: groupB}).then(answer => expectRefused(answer));
        // On their own company, for a group of the other one.
        post(`${sitePath}/companies/${companyA}`, 'registerGitModule', {gitUrl: repositoryC.url(), companyGroup: groupB})
            .then(answer => expectRefused(answer, `belongs to no group ${groupB}`));
        // On the repository of the store, where the module would belong to no company.
        post(repositoryPath, 'registerGitModule', {gitUrl: repositoryC.url()}).then(answer => expectRefused(answer));
        post(repositoryPath, 'registerGitModule', {gitUrl: repositoryC.url(), companyGroup: groupB}).then(answer => expectRefused(answer));
        expectStoreUntouched();
    });

    it('a store developer of no company registers nothing in the folder of a company', () => {
        cy.login(developer.username, developer.password);
        for (const company of [companyA, companyB]) {
            post(`${sitePath}/companies/${company}`, 'registerGitModule', {gitUrl: repositoryC.url()}).then(answer => expectRefused(answer));
            post(`${sitePath}/companies/${company}`, 'registerGitModule', {gitUrl: repositoryC.url(), companyGroup: groupA}).then(answer => expectRefused(answer));
        }

        // Naming the group of a company on the repository of the store gives them no company either.
        post(repositoryPath, 'registerGitModule', {gitUrl: repositoryC.url(), companyGroup: groupA}).then(answer => expectRefused(answer));
        expectStoreUntouched();
    });

    it('a visitor registers nothing', () => {
        cy.logout();
        for (const path of [`${sitePath}/companies/${companyA}`, repositoryPath]) {
            cy.request({method: 'POST', url: `/cms/render/live/en${path}.registerGitModule.do`, form: true, body: {gitUrl: repositoryC.url()}, failOnStatusCode: false})
                .then(response => expectRefused({status: response.status, body: JSON.stringify(response.body)}));
        }

        expectStoreUntouched();
    });

    it('a member of another company and a store developer manage no module of a company', () => {
        for (const intruder of [bob, developer]) {
            cy.login(intruder.username, intruder.password);
            post(`${repositoryPath}/${moduleA.name}`, 'refreshGitModule').then(answer => expectRefused(answer));
            post(`${repositoryPath}/${moduleA.name}`, 'setGitModuleStatus', {status: 'supported'}).then(answer => expectRefused(answer));
            post(`${repositoryPath}/${moduleA.name}`, 'unregisterGitModule').then(answer => expectRefused(answer));
        }

        expectStoreUntouched();
    });

    it('nobody but the store writes the data of a module: no git entry is added, no copy changed, no archive deleted, no record answered', () => {
        const mutation = (document: string) => gql`mutation ($path: String!) { jcr(workspace: EDIT) { ${document} } }`;
        const liveMutation = (document: string) => gql`mutation ($path: String!) { jcr(workspace: LIVE) { ${document} } }`;
        const addEntry = 'addNode(parentPathOrId: $path, name: "rogue", primaryNodeType: "jnt:forgeGitCopy", properties: [{name: "gitUrl", value: "https://rogue.example.com/repo"}]) { uuid }';
        const attempts: {document: string; path: string}[] = [
            // A git entry anywhere: the folder of each company, the folder of the store, the mount points.
            {document: addEntry, path: folderOf(companyA)},
            {document: addEntry, path: folderOf(companyB)},
            {document: addEntry, path: `${sitePath}/contents/git-store-data`},
            {document: 'addNode(parentPathOrId: $path, name: "rogue-mount", primaryNodeType: "jnt:gitStoreMountPoint") { uuid }', path: '/mounts'},
            // The copy of a module, its archive and its record.
            {document: 'mutateNode(pathOrId: $path) { mutateProperty(name: "gitUrl") { setValue(value: "https://rogue.example.com/repo") } }', path: dataOf(companyA, moduleA)},
            {document: 'deleteNode(pathOrId: $path)', path: `${dataOf(companyA, moduleA)}/1.0.0`},
            {document: 'deleteNode(pathOrId: $path)', path: dataOf(companyA, moduleA)},
            {document: 'mutateNode(pathOrId: $path) { mutateProperty(name: "status") { setValue(value: "approved") } }', path: `${dataOf(companyA, moduleA)}/validations/1.0.0`},
            // The rules of the company.
            {document: 'mutateNode(pathOrId: $path) { mutateProperty(name: "gitUrlPrefixes") { setValues(values: ["https://rogue.example.com"]) } }', path: `${sitePath}/companies/${companyA}`}
        ];
        // The member of the company itself is no exception: the store writes for them.
        for (const user of [alice, bob, developer]) {
            for (const {document, path} of attempts) {
                for (const build of [mutation, liveMutation]) {
                    cy.apolloClient(user, {log: false, setCurrentApolloClient: false})
                        .apollo({mutation: build(document), variables: {path}, errorPolicy: 'all'})
                        .then(result => {
                            expect(result.errors, `${user.username} on ${path}: ${document.slice(0, 40)}`).to.not.be.undefined;
                        });
                }
            }
        }

        cy.login();
        exists('/mounts/rogue-mount').should('not.exist');
        getNodeByPath(`${sitePath}/companies/${companyA}`, ['gitUrlPrefixes'], 'en', [], 'EDIT', {fetchPolicy: 'no-cache'})
            .its('data.jcr.nodeByPath.properties.0.values').should('deep.eq', [GitRepositoryInJahia.internalUrl()]);
        expectStoreUntouched();
    });

    it('an archive the store keeps cannot be deleted over WebDAV, and the store still serves it', () => {
        const kept = `${dataOf(companyA, moduleA)}/1.0.0`;
        for (const user of [alice, bob, developer]) {
            for (const workspace of ['default', 'live']) {
                cy.request({method: 'DELETE', url: `/repository/${workspace}${kept}`, auth: {user: user.username, pass: user.password}, failOnStatusCode: false})
                    .its('status').should('be.gte', 400);
            }
        }

        expectStoreUntouched();
        // The host loses the archive: the download of the approved version is the archive the store kept.
        cy.login();
        approveVersion(siteKey, moduleA.name, '1.0.0');
        const hosted = `${sitePath}/files/artefacts/cy-sec-module-1.0.0.jar`;
        for (const workspace of ['EDIT', 'LIVE']) {
            cy.apollo({
                mutation: gql`mutation ($path: String!, $workspace: Workspace!) { jcr(workspace: $workspace) { deleteNode(pathOrId: $path) } }`,
                variables: {path: hosted, workspace}
            });
        }

        cy.logout();
        cy.request(proxyUrl(siteKey, moduleA, '1.0.0')).its('body').should('eq', archive);
    });
});
