<a href="https://www.jahia.com/">
    <img src="https://www.jahia.com/modules/jahiacom-templates/images/jahia-3x.png" alt="Jahia logo" title="Jahia" align="right" height="60" />
</a>

Private App store
======================

The **Private App Store** ("Forge") backend — a Jahia 8.2 Java/OSGi module
providing the JCR content model, the GraphQL admin API, the Jahia Actions for
authoring (module upload, reviews, …), background jobs, a Maven proxy, the
`moduleList.json` feed and the `securityUpdates.json` feed.

Its website and in-site administration UI are provided by the sibling
**[`jahia-store-template`](../store-template)** JavaScript module.

## Unpublished content

A module, a package and each of their versions have a `published` flag. They are often readable in
the live workspace before they are published, so the module applies the flag itself, with one rule
on every path that serves store content: a module, package or version is public only when it and
everything above it are published (a published version of an unpublished module is not public).

- **Module and package pages**: a draft answers 404, like a page that does not exist. Its owner and
  administrators (write access) still see it.
- **`/files`**: the artifact attached to a draft version, or to any version of an unpublished module,
  answers 404 to anyone who cannot edit the draft.
- **`/modules/mavenproxy`**: an artifact or `maven-metadata.xml` of an unpublished module or version
  of the catalogue answers 404 to anyone who cannot edit it. Maven coordinates that the catalogue
  does not list are served as before.
- **Feeds** (`moduleList.json`, the RSS feed `feed.xml`, `securityUpdates.json`): list published
  content only, for every caller, owners included.
- `moduleList.json` and `securityUpdates.json` are opened to anonymous callers only at a site's
  `contents/modules-repository` folder, and `securityUpdates.json` answers 404 on any other folder.

## Security updates feed

`/contents/modules-repository.securityUpdates.json` tells Jahia instances which updates fix security
issues. It sits next to `moduleList.json`, which it does not change.

- **Advisories** (`advisories`): a store or site administrator creates a *Security advisory* in the
  site's `contents/security-advisories` folder in jContent, and publishes it in Jahia.
  - The feed reads advisories from the live workspace: it lists every advisory published in Jahia. An
    edit changes nothing until you publish the advisory again. To withdraw an advisory, unpublish it.
  - To keep a draft out of the feed, mark it **Work in progress**. Jahia does not publish it, not even
    when you publish the whole folder or site. Remove the mark when it is ready, then publish it.
  - Publishing needs Jahia's `publish` permission. Since 5.2.0 the `store-administrator` role includes
    it, so store administrators publish advisories themselves. **This widens the role: a store
    administrator can now publish any content of the store site that they can edit.**
  - Store developers cannot create, change or delete anything in the advisories folder, in the edit
    or the live workspace. The module puts a DENY of the `store-developer` role on the folder for each
    user and group that has this role on the site. Store developers keep their write access in the rest
    of the site. Store and site administrators keep their rights in the folder.
  - The module updates this lock when it starts, when the store's role administration grants or revokes
    `store-developer`, when the ACL of the site changes by other means, and when the folder is created.
  - An advisory written directly in the live workspace instead of being published from edit is
    ignored, and the module logs a warning. Jahia marks such content (`jmix:liveProperties`,
    `j:originWS=live`) and keeps the mark when the advisory is published again. To list it again,
    delete the advisory, publish the deletion, and create and publish a new one.
  - `advisoryId`: `JSA-YYYY-NNNN`, a CVE or a GHSA identifier.
  - `cves`: the vulnerabilities the advisory covers, as CVE identifiers or Jahia vulnerability identifiers
    `JSA-YYYY-NNNN.NNNN` (for example `JSA-2026-0036.1066`). A module version's `securityReferences` accept
    the same identifiers.
  - `severity`: `low`, `medium`, `high` or `critical`.
  - `fixedIn`: one value per fixed component and maintained line, written
    `[groupId:]component@version`. The component is a Store module name, or `jahia-core` for the
    platform. Examples: `graphql-dxm-provider@3.10.0`, `org.jahia.modules:graphql-dxm-provider@2.24.0`,
    `jahia-core@8.2.3.7`. The version follows the rule of the security-updates client: a number, then
    optionally one of `.` `-` `_` `+` followed by a letter or digit, then letters, digits and those
    separators (`2.24.0`, `1.0.0-SNAPSHOT`, `3.0.0+build`, `2_1`; not `3a` or `3-`), at most 64
    characters and at most 9 digits per leading number, with no `..`.
  - `introducedIn` (optional): the first version of a component that has the problem, in the same
    format, at most one value per component. Versions below it are not affected, so clients do not
    report them. The feed adds it to that component's fix as `introducedVersion`. Each value must name
    a component listed in `fixedIn`; it may omit the groupId, but when it gives one it must be the
    groupId of that component's `fixedIn` values. Example: `graphql-dxm-provider@2.0.0`, for a flaw
    that exists from 2.0.0 and is fixed in 2.24.0 and 3.10.0: a client that runs 1.4.0 is not affected.
  - jContent refuses a malformed `introducedIn` value. It cannot check the other rules, so the feed
    ignores a value that breaks them: a value naming a component that is not in `fixedIn`, a value
    with another groupId (or with a groupId when `fixedIn` gives none), and every value of a component
    that has more than one. The component is then served without `introducedVersion`, so clients
    report every version below its fixes, and the module logs a warning with the advisory path and
    the reason. The feed is still served.
  - Optional: `cvss`, `cves`, `advisoryUrl`, `publishedDate`, `summary`, `introducedIn`.
- **Flagged versions** (`flaggedVersions`): a module owner can mark a version as containing
  security fixes (`securityFix`, with an optional `securitySeverity`, `securityReferences` and
  `securityNote`). Published versions of published modules only, as in `moduleList.json`. Clients must
  show them as reported by the module owner, not as Jahia advisories.
  - Only the owner of the module or a store administrator can set, change or remove these properties.
    The owner is the user who holds the `owner` role on the module node, which the upload grants to the
    developer who created the module. A developer who only uploaded a version of someone else's module,
    or who only holds `store-developer`, is refused, although `store-developer` writes everywhere else
    in the site. A store administrator is a user who has `jahiaForgeModerateModule` on the module (the
    `store-administrator` role). Jahia publication and imports keep the values they copy.
  - Each accepted change records who made it and when, for audit, in two hidden properties of the
    version: `securityFlaggedBy` (the writer's username) and `securityFlaggedDate`. Nobody chooses these
    values: the module sets them to the writer's username and the current time. The feed does not
    include them: it says nothing about who set a flag. A flagged version without `securityFlaggedBy` is
    not listed, and the module logs a warning with its path.

```json
{"schemaVersion": 1,
 "advisories": [{"id": "JSA-2026-0011", "title": "...", "severity": "high", "cvss": 7.5,
                 "cves": ["CVE-2026-1234"], "url": "https://...", "published": "2026-11-03",
                 "summary": "...",
                 "fixes": [{"component": "graphql-dxm-provider", "groupId": "org.jahia.modules",
                            "fixedVersions": ["3.10.0", "2.24.0"], "introducedVersion": "2.0.0"},
                           {"component": "jahia-core", "fixedVersions": ["8.2.3.7"]}]}],
 "flaggedVersions": [{"groupId": "org.jahia.community", "name": "my-module", "version": "1.4.2",
                      "severity": "medium", "references": ["GHSA-..."], "note": "..."}]}
```

`introducedVersion` is present only when the advisory has an `introducedIn` value for that component;
without it, clients treat every version below a fixed version as affected. The field is optional and
additive: `schemaVersion` stays 1 and older clients ignore it.

The view is not cached. When the repository cannot be read, or when a published advisory is not
valid (for example a malformed `fixedIn` value; an invalid `introducedIn` value is ignored instead, see
above), it answers `503` with `{"error": "security feed unavailable"}` rather than a partial or empty
feed, which would tell every client that nothing needs fixing.

## Build & test

```bash
mvn clean install                 # build the OSGi bundle (Java 11)
cd tests && npx cypress run        # end-to-end suite (Jahia on localhost:8080)
```

The `tests/` harness (`@jahia/cypress`) provisions Jahia + Nexus, installs the
`javascript-modules-engine`, this module's JAR, and the `jahia-store-template` `.tgz`.

## Manage a store at git level

A module can live in its own git repository instead of being uploaded: the store reads a
`store.json` and the Markdown files it names from one branch of the repository, and serves them
as a read-only module, with its versions, its icon, its screenshots, its video and its tabs.
[`docs/store-data-guide.md`](docs/store-data-guide.md) shows a maintainer how to add the store
data to a repository and how to release a version,
[`docs/git-backed-modules.md`](docs/git-backed-modules.md) is the contract of the repository,
and [`docs/examples/server-availability-manager/`](docs/examples/server-availability-manager/)
holds the store data of one real module written to it. A version reaches the public once the
store validated it, as [`docs/validation.md`](docs/validation.md) states.

Every call below goes to `<store>/modules/graphql` with an `Origin` header naming the store. A
registration and a removal take the credentials of an administrator of the store settings. A
refresh also takes the ones of the developer who registered the module. A store developer and a
member of a company register from the "My modules" page of the storefront, and find the other
actions on the page of the module.

### From a company to a public version

A company links Jahia groups to the Maven group ids and the git addresses their members may
bring. A member pushes the store data of a module to the repository of that module, then
registers the repository. The store creates the nodes below, and validates each version before
a visitor sees it. [`docs/companies.md`](docs/companies.md) states the rules.

```mermaid
flowchart TD
    admin["Administrator of the store settings"] -->|creates| company

    subgraph who["Who may bring a module"]
        company["Company<br/>jnt:forgeCompany<br/>&lt;site&gt;/companies/&lt;company&gt;"]
        company -->|names| groups["Jahia groups"]
        company -->|allows| groupIds["Maven group ids"]
        company -->|allows| prefixes["Git URL prefixes"]
        groups -->|hold the role store-module-manager on the company| users["Users, members of a group"]
    end

    users -->|"1. push store.json, the Markdown files and the notes"| repository["Git repository of the module<br/>one repository per module, one branch read"]
    users -->|"2. register the repository for their company"| register{"Is the address under a prefix of the company?"}
    prefixes -.-> register
    register -->|no| refused["Registration refused"]
    register -->|yes| fetch["The store reads the branch"]
    repository -.-> fetch

    subgraph nodes["What the store creates"]
        mount["Mount point<br/>jnt:gitStoreMountPoint<br/>/mounts"]
        copy["Copy of the repository<br/>jnt:forgeGitCopy<br/>&lt;site&gt;/companies/&lt;company&gt;/modules/&lt;groupId&gt;.&lt;module&gt;"]
        module["Module, read-only<br/>jnt:forgeModule<br/>&lt;site&gt;/contents/modules-repository/&lt;module&gt;"]
        versions["One node per version<br/>jnt:forgeModuleVersion"]
        records["One validation record per version<br/>jnt:forgeValidation<br/>&lt;copy&gt;/validations/&lt;version&gt;"]
        jars["Archive of each checked version<br/>jnt:forgeGitArtefact<br/>&lt;copy&gt;/&lt;version&gt;"]
        mount --> module
        copy --> module
        module --> versions
        versions --> records
        records --> jars
    end

    fetch --> mount
    fetch --> copy
    groupIds -.->|"a version of another group id is rejected"| records
```

The validation record gives a version its status. A version is public once its record is
approved, unless its `store.json` disables it. [`docs/validation.md`](docs/validation.md) states
the checks.

```mermaid
stateDiagram-v2
    [*] --> Pending: the version is registered or refreshed
    Pending --> Review: the checks ran, one waits for an administrator
    Pending --> Rejected: a check or a rule rejects
    Review --> Approved: every check is approved
    Review --> Rejected: a check rejects, or an administrator invalidates
    Approved --> Review: a refresh changes the notes or the data of the version
    Approved --> Rejected: an administrator invalidates, or the archive changes
    Rejected --> Review: the cause is fixed and the version is validated again
    Approved --> [*]: public, a visitor downloads it from the store

    note right of Rejected
        Rules that reject whatever the checks say:
        the group id is not one of the company,
        the SHA-256 is missing or is not the one of the archive,
        the archive changed after its check.
    end note
```

### Add a module

Push the store data to the repository, then register its URL. The store reads the repository
at once, refuses one that fails the contract with the reason, and requests the validation of
every version it declares. [Registration](docs/git-backed-modules.md#registration) states the
permissions and the mount point the store creates.

```bash
curl --fail --user "$STORE_USER:$STORE_PASSWORD" \
  --header "Origin: https://store.example.com" --header "Content-Type: application/json" \
  --data '{"query":"mutation { forge { registerGitModule(siteKey: \"store\", gitUrl: \"https://github.com/acme/my-module.git\") { name } } }"}' \
  "https://store.example.com/modules/graphql"
```

### Refresh an existing module

The store keeps its own copy of the repository and serves it until a refresh, with no call to the repository: after a release
that adds a version, or any other change of `store.json` or of a file it names, call the refresh, from the release
workflow of the repository for instance. A version the store never saw is validated on the
way. [Refresh](docs/git-backed-modules.md#refresh) states who may call it and what it answers.

```bash
curl --fail --user "$STORE_USER:$STORE_PASSWORD" \
  --header "Origin: https://store.example.com" --header "Content-Type: application/json" \
  --data '{"query":"mutation { forge { refreshGitModule(siteKey: \"store\", name: \"my-module\") } }"}' \
  "https://store.example.com/modules/graphql"
```

### Trigger the verification of a version

A verification runs every check of the store on the version again and replaces its record:
the owner of the module and an administrator may ask for it, on the page of the version or from
outside. The answer carries the status of the version and of each check, which the page of the
version shows as a chain of steps. [The entry points](docs/validation.md#the-entry-points)
state the whole API, the dashboard where an administrator answers a check that waits for a
human, and the invalidation of a version.

```bash
curl --fail --user "$STORE_USER:$STORE_PASSWORD" \
  --header "Origin: https://store.example.com" --header "Content-Type: application/json" \
  --data '{"query":"mutation { forge { requestValidation(siteKey: \"store\", moduleName: \"my-module\", version: \"1.2.0\") { status checks { key label status comments } } } }"}' \
  "https://store.example.com/modules/graphql"
```

## Documentation

- **[AGENTS.md](./AGENTS.md)** — component model (OSGi DS vs blueprint), the
  Actions-vs-GraphQL permission wall, the JCR content model, build/test, and
  SonarQube setup. **Start here before modifying this module.**
- **[docs/git-backed-modules.md](docs/git-backed-modules.md)** — the contract of a module
  read from a git repository: the files, the node mapping, the registration, the refresh, the
  downloads and the cache.
- **[docs/validation.md](docs/validation.md)** — the validation of a version before it reaches
  the public: the checks, the record, the gate, the API, the storefront and the dashboard.
- **[docs/adr/](docs/adr/README.md)** — the architecture decisions.

## Open-Source

This is an Open-Source module, you can find more details about Open-Source @ Jahia [in this repository](https://github.com/Jahia/open-source).