# Git-backed modules

A git-backed module is a module whose description, versions and artefacts live in a git
repository that the store reads and never writes. The store serves it as a `jnt:forgeModule`
node with `jnt:forgeModuleVersion` children, through a read-only external data provider
(the `external-provider` module of Jahia), so the storefront, the administration, the GraphQL
API and the catalogue JSON treat it as any other module. ADR 0001 records why.

This document is the contract: the files the repository must hold, the node mapping, the
registration, the refresh, the download path and the cache.
[`store-data-guide.md`](store-data-guide.md) walks a maintainer through the same contract, task
by task, and [`examples/server-availability-manager/`](examples/server-availability-manager/)
holds the store data of one real module, written to this contract.

## The repository contract

The store reads one branch of the repository, the store branch: the branch that the
registration of the module names, else the branch that the module configuration names, else the
default branch of the repository. Everything the
store knows of the module is on that branch. Tags, other branches and the history play no part.

The data and the prose are apart. One JSON file, `store.json`, holds every value the store
reads as data: the fields of the module, its versions, its tabs and its translations. Markdown
files hold the prose, and only prose: the description, the content of a tab and the release
notes of a version. `store.json` names each Markdown file by its path, and the store parses no
Markdown file for data.

### `store.json`

The store branch holds a `store.json` at the root of the repository.

```json
{
  "name": "my-module",
  "groupId": "org.example.modules",
  "title": "My Module",
  "description": "store/description.md",
  "license": "Apache-2.0",
  "icon": "store/icon.png",
  "screenshots": ["store/screenshot-1.png"],
  "video": "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
  "author": "Example Inc.",
  "authorUrl": "https://example.com",
  "authorEmail": "modules@example.com",
  "categories": ["Administration"],
  "tags": ["monitoring", "healthcheck"],
  "requiredVersion": "8.2.0.0",
  "dependencies": ["default"],
  "tabs": [
    {"title": "Installation", "file": "store/installation.md"},
    {"title": "License", "file": "store/license.md"}
  ],
  "versions": [
    {
      "version": "1.2.0",
      "artifact": "https://github.com/example/my-module/releases/download/v1.2.0/my-module-1.2.0.jar",
      "sha256": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
      "date": "2026-03-04",
      "tag": "v1.2.0",
      "notes": "store/1.2.0/notes.md"
    },
    {
      "version": "1.1.0",
      "artifact": "https://github.com/example/my-module/releases/download/v1.1.0/my-module-1.1.0.jar",
      "date": "2026-01-15",
      "tag": "v1.1.0",
      "notes": "store/1.1.0/notes.md"
    }
  ],
  "translations": {
    "fr": {"title": "Mon module", "description": "store/description.fr.md"}
  }
}
```

| Field | Mandatory | Meaning |
|---|---|---|
| `name` | yes | The module name, which is the `artifactId` and the node name. A Jahia server identifies a module by this name alone. |
| `groupId` | yes | The Maven `groupId`. One `groupId` per module name across both stores. |
| `title` | yes | The title shown in the store. |
| `description` | no | The path of the Markdown file of the description of the module. |
| `license` | no | The license of the module, as a short name or a URL. |
| `icon` | no | The path of the icon of the module. |
| `screenshots` | no | The paths of the screenshots of the module, in the order the store shows them. |
| `video` | no | The page of the video of the module, on YouTube or on Vimeo. |
| `author`, `authorUrl`, `authorEmail` | no | The author shown in the store. `authorUrl` is an absolute `http` or `https` URL. |
| `categories` | no | The categories of the store the module belongs to, each by the name or the title of the category. |
| `tags` | no | The tags of the module. |
| `requiredVersion` | no | The lowest Jahia version the module runs on, for a version that states none. |
| `dependencies` | no | The Jahia modules the module depends on, for a version that states none. |
| `tabs` | no | The tabs of the page of the module beyond its overview, in the order the page shows them. |
| `versions` | no | The released versions. A module without this field has no version yet. |
| `translations` | no | What a language says in place of the fields of the module, by language. |

The values keep the types of JSON. A text is between quotes, a version number included: `"8.2"`
and never `8.2`. A list is an array, and `disabled` is `true` or `false`. A path names a file of
the repository relative to its root, and never leaves the repository.

The store refuses a `store.json` that holds a field this document does not name, so a misspelt
field is never ignored in silence.

A category is one of the categories the administrator of the store declared: a child of the root
category of the site. The store finds it by its node name or by its title, in any case. A name
that no category of the store carries is left out, and the log of the store names it. The store
resolves the names when it reads the repository, so a category created later needs a refresh.

### A version

One object of `versions` describes one version.

| Field | Mandatory | Meaning |
|---|---|---|
| `version` | yes | The version number. It holds letters, digits, `.`, `_` and `-`, as a Maven version does. |
| `artifact` | yes | The URL of the artefact of the version: absolute, `http` or `https`. The store never guesses it. `{version}` in the URL stands for the version number. |
| `sha256` | for a validation | The SHA-256 of the artefact, as 64 hexadecimal digits. The store refuses to serve an artefact whose content has another one, and the validation rejects a version that states none. |
| `date` | no | The release date, `YYYY-MM-DD`. The date of the tip of the store branch otherwise. |
| `tag` | no | The git tag of the version. The store links it to its page on the git host. |
| `tagUrl` | no | The page of the tag. On GitHub the store derives it from `tag`, as `<repository>/releases/tag/<tag>`; another host names it here. |
| `changelog` | no | The page of the changelog of the version. On GitHub the store derives it from the tags of the version and of the one before it, as `<repository>/compare/<previous>...<tag>`; another host, or another page, names it here. |
| `notes` | no | The path of the Markdown file of the release notes of the version. |
| `disabled` | no | `true` disables the version: the store serves it unpublished, so the public, the catalogue JSON and the download link ignore it, and the editors of the module see it marked as disabled. `false` by default. |
| `requiredVersion` | no | The lowest Jahia version this version runs on. The value of the module otherwise. |
| `dependencies` | no | The Jahia modules this version depends on. The value of the module otherwise. |

The store orders the versions by their number, the newest first, whatever the order of the file.

### A tab

One object of `tabs` describes one tab: `title`, the title of the tab, and `file`, the path of
the Markdown file of its content. Both are mandatory. A tab titled `License` takes the place of
the `license` field on the page. `translations` gives the title of the tab in other languages:

```json
{"title": "Installation", "file": "store/installation.md", "translations": {"fr": {"title": "Mise en place"}}}
```

The content of a tab is the same in every language.

### A translation

`translations` holds one object per language, named as the site names the language: `fr`,
`fr_CH`. The object gives the `title`, the `description` file and the `license` of the module in
that language, each optional. A language that the site has and that the file does not translate,
or a field that a translation leaves out, reads the value of the module.

### The Markdown files

A Markdown file holds prose only. The store serves an SVG file as a download and never as an
image, because an SVG can carry a script, so an image is a PNG, a JPEG, a GIF or a WebP. The
relative links and images of a Markdown file name files of the repository, relative to the file
itself, as a Markdown viewer resolves them:

- A file that the description or a tab shows is served beside the module. Two such files need
  two base names, because the store serves them all from one folder.
- A file of the folder of the release notes of a version is served beside that version, so the
  notes of each version belong in a folder of their own, such as `store/1.2.0/notes.md`.

A bare URL in a Markdown file is a link. A table, a link to a heading of the same file and an
alert of GitHub, such as `> [!NOTE]`, show as GitHub shows them. Raw HTML is shown as text and
never rendered, except a line break, `<br>`, and a named anchor, `<a name="…"></a>`.

### The refusals

The store refuses the repository at registration, and names the cause, when:

- the store branch holds no `store.json`, or the file is not a JSON object;
- a mandatory field is absent, a field has the wrong type, or a field is unknown;
- a version or a tab is named twice, or two tab titles give the same node name;
- an `artifact` is absent or not an absolute `http` or `https` URL;
- `store.json` names a Markdown file that the repository does not hold.

An icon or a screenshot that the repository does not hold is left out, and the log names it.

## The node mapping

The data source serves one module per registration. The root of the provider is the module.

| Path in the provider | Node type | Source |
|---|---|---|
| `/` | `jnt:forgeModule` | `store.json`. |
| `/<version>` | `jnt:forgeModuleVersion` | One per object of `versions`, the disabled ones included. |
| `/<version>/<file>` | `jnt:file` | A file of the folder of the notes of the version, other than its Markdown files. |
| `/icon` | `jnt:folder` | Always present. |
| `/icon/<file>` | `jnt:file` | The file that `icon` names, when it names one. |
| `/screenshots` | `jnt:forgeScreenshotsList` | Always present. |
| `/screenshots/<file>` | `jnt:file` | One per file that `screenshots` names. |
| `/files` | `jnt:folder` | Always present. |
| `/files/<file>` | `jnt:file` | One per file a description or a tab shows, under its base name. |
| `/tabs` | `jnt:forgeTabs` | Always present. |
| `/tabs/<name>` | `jnt:forgeTab` | One per object of `tabs`, named after its title in lowercase, with the title as `jcr:title` and the file rendered to HTML as `content`. |
| `/video` | `jnt:videostreaming` | Present when `video` names one, with the `provider` and the `identifier` read from the URL. |

| Property of `jnt:forgeModule` | Source |
|---|---|
| `jcr:title` | `title`, or the one of the translation of the language. |
| `groupId` | `groupId` |
| `description` | The file that `description` names, or the one of the translation of the language, rendered to HTML. A relative image or link points to the file served under `/files`. |
| `license` | `license`, or the one of the translation of the language. |
| `authorURL`, `authorEmail` | `authorUrl`, `authorEmail` |
| `j:defaultCategory` | The categories of the store that `categories` names. |
| `j:tagList` | `tags` |
| `codeRepository` | The URL of the repository. |
| `published` | `true`. A git-backed module is published by its registration. |
| `status` | The status the store keeps for the module, `community` until one is set. |
| `supportedByJahia`, `reviewedByJahia` | `false`. |

| Property of `jnt:forgeModuleVersion` | Source |
|---|---|
| `versionNumber` | `version` |
| `url` | `artifact` |
| `sha256` | `sha256` |
| `changeLog` | The file that `notes` names, rendered to HTML. A relative link points to the file served beside the version. |
| `references` | `dependencies` of the version, or of the module. |
| `uploadDate` | `date`, or the date of the tip of the store branch. |
| `published` | `true` when the version is not disabled and its validation approves it (`validation.md`), `false` otherwise. |
| `tag`, `tagUrl`, `changelogUrl` | `tag`, and the pages of the tag and of the changelog, named or derived. The storefront links them from the version. |

The node identifiers are the paths inside the provider, so they are stable across restarts and
refreshes. The provider is read-only and nothing overrides what the repository says: the store
attaches no local property and no access control to a git-backed node. What the store keeps
beside a git-backed module lives outside its node: the validation records, as
[`validation.md`](validation.md) states, and the status, on the copy of the module.


A JCR-SQL2 query reaches a git-backed module as it reaches any other: the data source filters
its nodes by the node type, the path and the constraint of the query. It evaluates the
comparisons `=`, `<>` and `LIKE` on a property, on `LOWER()`, `UPPER()` and `LOCALNAME()`,
`CONTAINS()`, and `AND`, `OR` and `NOT`. That covers the text search and the category filter of
the storefront.

## Registration

A registration is a mount point node of type `jnt:gitStoreMountPoint`, a child of `/mounts`,
whose `mountPoint` property references the `modules-repository` folder of the store site. Its
name is `<module name>-mount`, so the module is served at
`/sites/<siteKey>/contents/modules-repository/<module name>`.

| Property | Meaning |
|---|---|
| `j:gitUrl` | The HTTP URL of the repository. |
| `j:branch` | The branch that holds `store.json`, when the registration names one. |
| `j:registeredBy` | The user the module is registered for. The module and its versions read that user as `jcr:createdBy`, which is how the storefront lists a developer's own modules. |
| `j:company` | The company the module is registered for, when it has one ([`companies.md`](companies.md)). |
| `j:companyGroup` | The group of that company the user registered the module for. |

The definition also declares `j:tagPattern`, which nothing reads or writes: an earlier contract
read versions from tags, and Jahia refuses to drop a property from a definition it has deployed.

Three entry points create the node, and each reads the repository first and refuses one that
fails the contract, with the reason:

- A member of a company, from the "My modules" page of the storefront, posts the URL, the branch
  and their group to the action `<company>.registerGitModule.do` on the node of the company, over
  XMLHttpRequest. The action requires the `jahiaForgeManageGitModule` permission on that node,
  which the role of the company gives, and applies the rules of the company
  ([`companies.md`](companies.md)). A member of a company registers there, and is refused on the
  repository.
- A store developer who belongs to no company, from the "My modules" page of the storefront, posts the URL, and the branch
  when the form names one, to the action
  `<modules-repository>.registerGitModule.do` over XMLHttpRequest. The action requires the
  `jahiaForgeUploadModule` permission on the repository, creates the node in a system session,
  because `/mounts` is not the developer's to write, and records the developer in
  `j:registeredBy`. A failure answers `{error}` with HTTP 200, as the upload action does.
- An administrator calls the GraphQL mutation `forge { registerGitModule }`, with the URL as
  `gitUrl` and the branch as the optional `branch`. The mutation requires
  the `siteAdminForgeSettings` permission on the site. `forge { unregisterGitModule }` is an
  administration mutation too, and the query `forge { gitModules }` lists the registrations of
  a site. `forge { refreshGitModule }` is open to the developer who registered the module as
  well, as the next section states.

The "My modules" page marks a git-backed module with a "Git" badge, so a developer tells it
from the modules they uploaded.

### Removal

Three people remove a git-backed module: the developer who registered it, the administrator of
the store (`siteAdminForgeSettings`) and a store administrator (`jahiaForgeModerateModule`). Each
presses "Remove from the store" on the page of the module, which calls the action
`<module>.unregisterGitModule.do` over XMLHttpRequest. An administrator also calls the GraphQL
mutation `forge { unregisterGitModule }`.

The removal takes everything the store keeps for the module: the mount point node, the copy of
the repository in the JCR, and the validations of the module. The repository itself is
untouched, so the module registers again later as a new one. A repository that the store refuses
at registration leaves nothing.

A local module is deleted as a node from the same page, by its owner, the administrator of the
store or a store administrator.

## Refresh

The store keeps its own copy of the store data of the repository, and a page of the store reads
that copy only. A registration and a refresh are the only calls to the repository: no page, no
restart of the store, no interval and no webhook makes one. A page calls no artefact either.

A refresh reads the store branch again and replaces the reading as a whole, or keeps the previous
reading and reports the cause when the repository cannot be read or fails the contract. A
registration and a refresh validate every version the store never validated, as `validation.md`
states, and again every version that changed since its validation. A version reaches the public
once approved. Two entry points trigger a refresh:

- The developer who registered the module, a member who holds the role of its company, or who
  manages the store, presses "Refresh" on the page of the module in the storefront. The button
  calls the action `<module>.refreshGitModule.do` over XMLHttpRequest, which carries the CSRF
  token of the page. The action passes a caller who holds `jahiaForgeManageGitModule` on the node
  of the company of the module. It passes the developer who registered the module with
  `jahiaForgeUploadModule`, and a caller who holds `siteAdminForgeSettings` or
  `jahiaForgeModerateModule` on the site. On the node of a version,
  `<version>.refreshGitModule.do`, it also validates that version again in full. It answers
  `{module, versions, notValidated}` on success, where `notValidated` names the versions the store
  could not validate, and `{error}` with HTTP 200 on a failure, as the registration does.
- A process outside the store, such as the release workflow of the repository, calls the GraphQL
  mutation `forge { refreshGitModule }` with the credentials of the developer who registered the
  module, or of an administrator. The CSRF guard of Jahia refuses an action called without the
  token of a page, and GraphQL is outside that guard.

  ```bash
  curl --fail --user "$STORE_USER:$STORE_PASSWORD" \
    --header "Origin: https://store.example.com" --header "Content-Type: application/json" \
    --data '{"query":"mutation { forge { refreshGitModule(siteKey: \"store\", name: \"my-module\") } }"}' \
    "https://store.example.com/modules/graphql"
  ```

  The mutation answers `true`, `false` when the module is not a git-backed module, and an error
  that names the cause when the repository cannot be read.

## The status

The status of a module belongs to the store, and no field of `store.json` sets it. The node of a
git-backed module is read-only, so the store keeps the status on the node that holds its copy of
the module, in the property `status`, and serves it as the status of the module. The action
`setGitModuleStatus`, on the node of the module, sets it to one of the module statuses of the
store, `contents/module-statuses`. Its caller is one of those who refresh the module. A refresh
keeps the status.

## Downloads

The store answers for every archive it lists, so every download of a git-backed module goes
through the store. The storefront and the catalogue JSON that Jahia servers read both build the
download URL of a version from the module coordinates, on the Maven proxy of the site:
`/modules/mavenproxy/<siteKey>/<groupId as path>/<name>/<version>/<name>-<version>.jar`. Neither
gives the `artifact` address of `store.json` to a visitor or to a Jahia server.

The proxy resolves these coordinates, group id included, to the version node of the site. When
that node holds a `url` and an external provider serves the module, the proxy serves the archive
that the integrity check kept in the JCR for the `sha256` the version states, with no call to
its host. When the store keeps none, the proxy fetches the artefact from that URL without
credentials, reads it whole, computes its SHA-256 and serves it only when the two are equal: an
artefact that changed since the release answers `502 Bad Gateway`, and the log of the store names
the two values. A version that states no `sha256` answers `404`, and so does a version that is
not public, except to the developer who registered the module and to who manages the store. For
any other module the proxy streams from the Maven repository of the site, as before. A Jahia
server therefore needs no change to install a git-backed module.

A version reaches the public only with a `sha256`, through the integrity check of the validation
(`validation.md`):

- A version that states no `sha256` is rejected.
- A version whose artefact has another SHA-256 than the stated one is rejected.
- A validation holds for the version as it was validated. The store keeps a fingerprint of what
  the repository states for a version: its entry of `store.json`, `sha256` included, its notes and
  the files beside them. A refresh that brings another fingerprint takes the version out of the
  public until it is approved again. With the same `sha256`, the checks of the archive that
  passed are kept, and only a store administrator approves the version again. With another
  `sha256`, the store rejects a version whose integrity check passed, because an archive cannot
  change once checked, and runs every check again on a version whose integrity check never
  passed. Disabling a version does not change its fingerprint.

## The configuration and the cache

The configuration of the module, `org.jahia.modules.forge.git.cfg`, names the store branch
of the registrations that name none (`branch`, empty for the default branch of each
repository) and the directory a fetch works in
(`cacheDir`, under the Jahia data directory by default).

The store keeps its copy of a module in the JCR, as one node of the site in the default
workspace, of the type `jnt:forgeGitCopy` and named `<groupId>.<module>`: under
`<site>/companies/<company>/modules` for a module registered for a company, and under
`<site>/contents/git-store-data` otherwise. The node holds one archive of the files that the
module uses, with the URL of the repository, the branch, a revision and the status of the module.
Its children of the type `jnt:forgeGitArtefact` hold the archive the store checked for each
version. The JCR is the same on every node of a cluster, so the copy is too.

A registration or a refresh fetches the tip of the store branch, shallow, into a folder of its
own under `cacheDir`, reads the module, writes the copy to the JCR once the module passes the
contract, and removes the folder. Nothing of a repository stays on the disk of the store. A
refresh that fails keeps the previous copy.

Each node reads the module from the copy on the first request after a start, and keeps the
reading in memory. Every five seconds at most, a request compares the revision of the copy with
the one of the reading, and reads the copy again when another node refreshed the module.
