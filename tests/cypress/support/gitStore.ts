import {DocumentNode} from 'graphql';
import {addNode, publishAndWaitJobEnding} from '@jahia/cypress';

/**
 * A module as a git repository holds it (docs/git-backed-modules.md of jahia-store): the fields
 * of store.json, the description, the tabs and the versions. `storeFiles` renders it to the files
 * of the repository, so a spec describes a module and never writes JSON nor Markdown.
 */
export interface GitModuleVersion {
    number: string
    artifact: string
    sha256?: string
    date?: string
    tag?: string
    tagUrl?: string
    changelog?: string
    disabled?: boolean
    /** The release notes, in Markdown. */
    notes?: string
}

export interface GitModule {
    name: string
    groupId: string
    title: string
    /** The description, in Markdown; a relative link names a file of the `store` folder. */
    description: string
    license?: string
    /** A file of the tests folder, served as the icon. */
    iconFile?: string
    /** The page of the video, on YouTube or on Vimeo. */
    video?: string
    /** The categories of the store, each by its name or its title. */
    categories?: string[]
    tags?: string[]
    /** The tabs of the page, by title, each with its Markdown content. */
    tabs?: Record<string, string>
    versions: GitModuleVersion[]
}

type RepositoryFiles = Record<string, string | {file: string}>;

const fileNameOf = (title: string): string => title.toLowerCase().replace(/[^a-z0-9]+/g, '-');

/** The files of the repository of a module, to the contract of the store. */
export function storeFiles(module: GitModule): RepositoryFiles {
    const files: RepositoryFiles = {};
    const tabs = Object.keys(module.tabs || {});
    // JSON.stringify leaves an undefined field out, so an optional field the module lacks is absent.
    files['store.json'] =
        JSON.stringify(
            {
                name: module.name,
                groupId: module.groupId,
                title: module.title,
                description: 'store/description.md',
                license: module.license,
                icon: module.iconFile ? 'store/icon.png' : undefined,
                video: module.video,
                categories: module.categories,
                tags: module.tags,
                tabs: tabs.length ? tabs.map(title => ({title, file: `store/${fileNameOf(title)}.md`})) : undefined,
                versions: module.versions.map(v => ({
                    version: v.number,
                    artifact: v.artifact,
                    sha256: v.sha256,
                    date: v.date,
                    tag: v.tag,
                    tagUrl: v.tagUrl,
                    changelog: v.changelog,
                    disabled: v.disabled ? true : undefined,
                    notes: v.notes ? `store/${v.number}/notes.md` : undefined
                }))
            },
            null,
            2
        ) + '\n';
    files['store/description.md'] = `${module.description}\n`;
    if (module.iconFile) {
        files['store/icon.png'] = {file: module.iconFile};
    }

    for (const title of tabs) {
        files[`store/${fileNameOf(title)}.md`] = `${module.tabs[title]}\n`;
    }

    for (const version of module.versions) {
        if (version.notes) {
            files[`store/${version.number}/notes.md`] = `${version.notes}\n`;
        }
    }

    return files;
}

const deleteNodeDoc: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/deleteNode.graphql');
const unregisterDoc: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/forgeUnregisterGitModule.graphql');
const gitModulesDoc: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/forgeGitModules.graphql');

/**
 * A git repository served by Jahia itself, under the files of the site, which the store fetches
 * through the file servlet of the live workspace. The URL the store is given is the one Jahia
 * reaches itself with, inside its container: `JAHIA_INTERNAL_URL`, `http://localhost:8080` by
 * default.
 */
export class GitRepositoryInJahia {
    private readonly folder: string;

    constructor(private readonly siteKey: string, private readonly name: string) {
        this.folder = `/sites/${siteKey}/files/git/${name}.git`;
    }

    /** The URL the store registers: the one Jahia reaches itself with. */
    url(): string {
        return `${GitRepositoryInJahia.internalUrl()}/files/live${this.folder}`;
    }

    /** The URL of the same repository from the browser of the test. */
    externalUrl(): string {
        return `/files/live${this.folder}`;
    }

    static internalUrl(): string {
        return Cypress.env('JAHIA_INTERNAL_URL') || 'http://localhost:8080';
    }

    /**
     * Replace the content of the repository with these files, as one commit, and publish it.
     *
     * @param branches the files of each other branch than `main`, by its name
     */
    publish(files: RepositoryFiles, message = 'store data', branches: Record<string, RepositoryFiles> = {}): void {
        cy.log(`repository ${this.name}: ${Object.keys(files).length} files`);
        cy.apollo({mutation: deleteNodeDoc, variables: {path: this.folder}, errorPolicy: 'all'});
        cy.task<string[]>('buildGitRepository', {name: this.name, files, message, branches}).then(paths => {
            const folders = new Set<string>();
            for (const p of paths) {
                const parts = p.split('/');
                for (let i = 1; i < parts.length; i++) {
                    folders.add(parts.slice(0, i).join('/'));
                }
            }

            this.folderNode(`/sites/${this.siteKey}/files`, 'git');
            this.folderNode(`/sites/${this.siteKey}/files/git`, `${this.name}.git`);
            for (const folder of Array.from(folders).sort()) {
                const slash = folder.lastIndexOf('/');
                this.folderNode(`${this.folder}${slash < 0 ? '' : '/' + folder.slice(0, slash)}`, folder.slice(slash + 1));
            }

            for (const p of paths) {
                const slash = p.lastIndexOf('/');
                const parent = slash < 0 ? this.folder : `${this.folder}/${p.slice(0, slash)}`;
                this.uploadFile(`cypress/fixtures/git/${this.name}/${p}`, parent, p.slice(slash + 1));
            }
        });
        publishAndWaitJobEnding(`/sites/${this.siteKey}/files/git`, ['en']);
    }

    /**
     * Upload a file of the tests folder as a jnt:file, through the upload mutation of the library.
     * The `uploadFile` helper of the library reads a fixture, and the fixtures folder is the one of
     * the library, so the generated files are read by their path from the tests folder instead.
     */
    private uploadFile(path: string, parentPathOrId: string, name: string): void {
        cy.readFile(path, 'binary').then((content: string) => {
            const blob = Cypress.Blob.binaryStringToBlob(content, 'application/octet-stream');
            const file = new File([blob], name, {type: blob.type});
            cy.apollo({
                mutationFile: 'graphql/jcr/mutation/uploadFile.graphql',
                variables: {parentPathOrId, name, mimeType: 'application/octet-stream', file}
            });
        });
    }

    /** A folder that may exist already: the add fails quietly then. */
    private folderNode(parent: string, name: string): void {
        addNode({parentPathOrId: parent, name, primaryNodeType: 'jnt:folder'}, {errorPolicy: 'all'});
    }
}

/**
 * An archive that Jahia itself serves from the files of the site, as another host would: the
 * store fetches it through the file servlet of the live workspace. Returns the URL a version
 * states for it, the one Jahia reaches itself with.
 */
export function publishArtefact(siteKey: string, name: string, content: string): string {
    const folder = `/sites/${siteKey}/files/artefacts`;
    addNode({parentPathOrId: `/sites/${siteKey}/files`, name: 'artefacts', primaryNodeType: 'jnt:folder'}, {errorPolicy: 'all'});
    const file = new File([new Blob([content], {type: 'application/java-archive'})], name, {type: 'application/java-archive'});
    cy.apollo({
        mutationFile: 'graphql/jcr/mutation/uploadFile.graphql',
        variables: {parentPathOrId: folder, name, mimeType: 'application/java-archive', file}
    });
    publishAndWaitJobEnding(folder, ['en']);
    return `${GitRepositoryInJahia.internalUrl()}/files/live${folder}/${name}`;
}

/** The address the store serves a version at: its Maven proxy, whatever host holds the archive. */
export function proxyUrl(siteKey: string, module: {name: string; groupId: string}, version: string): string {
    return `/modules/mavenproxy/${siteKey}/${module.groupId.split('.').join('/')}/${module.name}/${version}/${module.name}-${version}.jar`;
}

const getBranchDoc: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/query/getGitStoreBranch.graphql');
const setBranchDoc: DocumentNode = require('graphql-tag/loader!../fixtures/graphql/mutation/setGitStoreBranch.graphql');

/**
 * The store branch of the module configuration, which every registered repository is read from:
 * empty for the default branch of each repository. A spec pins it and puts it back.
 */
export const storeBranchSetting = {
    read(): Cypress.Chainable<string> {
        return cy
            .apollo({query: getBranchDoc, fetchPolicy: 'no-cache'})
            .then(result => cy.wrap((result.data?.admin?.jahia?.configuration?.value as string) || '', {log: false}));
    },
    write(branch: string): void {
        cy.apollo({mutation: setBranchDoc, variables: {branch}});
    }
};

/** The registrations of the store of a site, as the administration GraphQL lists them. */
export function gitModulesOf(siteKey: string): Cypress.Chainable<{name: string; gitUrl: string; mountStatus: string}[]> {
    return cy.apollo({query: gitModulesDoc, variables: {siteKey}, fetchPolicy: 'no-cache'}).its('data.forge.gitModules');
}

/** Remove a registration, as an administrator does; nothing happens when there is none. */
export function unregisterGitModule(siteKey: string, name: string): void {
    cy.apollo({mutation: unregisterDoc, variables: {siteKey, name}, errorPolicy: 'all'});
}
