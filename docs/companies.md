# Companies

A company names who may bring modules to a store, and from where. An administrator of the store
settings manages the companies in jContent, under **Site settings > Store administration >
Companies**.

## What a company holds

| Field | Meaning |
| --- | --- |
| Name | The name of the company. |
| Group ids | The Maven group ids of the git-backed modules a member may register. A group id also allows the ones under it: `org.example` allows `org.example.modules`. |
| Groups | The Jahia groups whose members belong to the company, chosen among the groups of the site and of the server. |
| Git URL prefixes | Where a member may read git repositories from, such as `https://github.com/Jahia`. A prefix ends at a path boundary, so this one does not allow `https://github.com/JahiaOther`. |

## Where it is kept

Each company is a node of type `jnt:forgeCompany` under `<site>/companies`, a node of type
`jnt:forgeCompanies`. Its properties are `companyName`, `groupIds`, `groups` and `gitUrlPrefixes`.
Each group of the company holds the role `store-module-manager` on the node of the company. Saving the company
grants the role to a group that joined, and revokes it from a group that left.

## The folder of a company

Each company has a folder, `<site>/companies/<company>/modules`, created with the company. It
holds every data the store keeps of the git-backed modules registered for the company, one node
per module, named `<groupId>.<module>` so the group id scopes the module: the copy of the repository, the archive of each validated version, and the validation
records of its versions, under `<groupId>.<module>/validations`. The store reads the records in the live
workspace too, so that workspace holds the same path with the records only. The mount point of a
registration stays under `/mounts`, where Jahia keeps every mount point, and holds the git address
and the name of the company. Each group of the company holds the role `store-module-manager` on
the folder, and saving the company keeps the folder in step with its groups.

The form that registers a git repository lists the groups of the user that a company names, as
`<group> — <company>`. The group chosen names the company, and the data of the module goes to the
folder of that company. A user with one such group needs no choice. The module itself stays at
`<site>/contents/modules-repository/<module>`, so its page and its download address do not change.
A registration records its company and its group, which `forge { gitModules }` returns.

A company whose folder holds the data of a module cannot be removed: remove the module from the
store first. An uploaded module has no company folder yet.

## The role of a company

The role `store-module-manager` is what a group of a company holds on the node of the company and
on its folder. It gives the read of these nodes in both workspaces, and the permission
`jahiaForgeManageGitModule`: to register a git repository for the company, to refresh its modules
and their versions, to set their status and to remove them. It gives no write of the JCR: the
folder holds the rules of the company, the validation records and the archives that the store
trusts, and the store writes them itself, in the actions that check the permission.

## Who writes the data of the store

The store alone writes the folders that hold what it trusts: `<site>/companies`,
`<site>/contents/git-store-data` and `<site>/contents/validations`. The role `store-developer`
writes the live workspace of the whole site, so the store denies that role on these three
folders to each user and group that holds it, in both workspaces, as it does on the folder of the
security advisories. It applies the denial when it creates a folder, when the module starts, and
when the roles of the site change. A store administrator and a site administrator keep their
write there. A store administrator
holds the same permission on the whole store. A user needs no other role of the store to register
a repository for their company and to refresh it.

## Where each action runs

Each action runs on the node it changes, and checks the caller against that node: the permission
`jahiaForgeManageGitModule` on the node of the company for a registration there and for the refresh
of a module of the company, by whoever holds it; the developer who registered a module and who
manages the store refresh it too.

| Action | Node | What it does |
| --- | --- | --- |
| `registerGitModule` | The company, `<site>/companies/<company>` | Registers a git repository for the company: the form of a member posts there, with the group chosen. |
| `registerGitModule` | `<site>/contents/modules-repository` | The same, for a user who belongs to no company. A member of a company is refused there. |
| `refreshGitModule` | The module, `modules-repository/<module>` | Reads the repository again. |
| `refreshGitModule` | A version, `modules-repository/<module>/<version>` | Reads the repository again and validates that version again in full, which downloads its archive again. |

A company is written to the live workspace too, with its groups on its node and on its folder,
because the pages of the store run there.

## The rules

A store with no company sets no rule. Once a store has a company:

- A user who manages the store is bound by no rule: `root`, and a user with the permission
  `siteAdminForgeSettings` or `jahiaForgeModerateModule` on the site.
- Any other user is bound by the companies they belong to, and a user who belongs to none brings
  nothing.
- **Group id.** The rule is for a git-backed module, and it is on the module, whoever asks: the
  validation of a version rejects it when the company whose folder holds the data of the module
  does not allow the group id the module states in its `store.json`. The reason names the company
  and the group id, and the version leaves the public as an invalidated version does
  ([validation.md](validation.md)). An uploaded module answers to no company rule.
- **Git URL.** The registration of a git repository is refused when its URL is under no prefix of
  the company of the group the user registers it for ([git-backed-modules.md](git-backed-modules.md)).

## API

`query { forge { companies(siteKey) { id name groupIds groups gitUrlPrefixes } } }` lists the
companies. `mutation { forge { saveCompany(siteKey, id, name, groupIds, groups, gitUrlPrefixes) } }`
creates a company, or updates the one of the given `id`. `query { forge { myCompanyGroups(siteKey)
{ group companyId companyName } } }` lists the groups of the caller that a company names, for any
logged-in user. `mutation { forge { deleteCompany(siteKey,
id) } }` removes one. `companies`, `saveCompany` and `deleteCompany` need the permission
`siteAdminForgeSettings` on the site.
