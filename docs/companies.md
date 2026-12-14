# Companies

A company names who may bring modules to a store, and from where. An administrator of the store
settings manages the companies in jContent, under **Site settings > Store administration >
Companies**.

## What a company holds

| Field | Meaning |
| --- | --- |
| Name | The name of the company. |
| Group ids | The Maven group ids a member may upload modules of. A group id also allows the ones under it: `org.example` allows `org.example.modules`. |
| Groups | The Jahia groups whose members belong to the company, chosen among the groups of the site and of the server. |
| Git URL prefixes | Where a member may read git repositories from, such as `https://github.com/Jahia`. A prefix ends at a path boundary, so this one does not allow `https://github.com/JahiaOther`. |

## Where it is kept

Each company is a node of type `jnt:forgeCompany` under `<site>/companies`, a node of type
`jnt:forgeCompanies`. Its properties are `companyName`, `groupIds`, `groups` and `gitUrlPrefixes`.
Each group of the company holds the role `reader` on the node of the company. Saving the company
grants the role to a group that joined, and revokes it from a group that left.

## The folder of a company

Each company has a folder, `<site>/companies/<company>/modules`, created with the company. It
holds every data the store keeps of the git-backed modules registered for the company, one node
per module, named `<groupId>.<module>` so the group id scopes the module: the copy of the repository, the archive of each validated version, and the validation
records of its versions, under `<groupId>.<module>/validations`. The store reads the records in the live
workspace too, so that workspace holds the same path with the records only. The mount point of a
registration stays under `/mounts`, where Jahia keeps every mount point, and holds the git address
and the name of the company. Each group of the company holds the role `editor` on
the folder, and saving the company keeps the folder in step with its groups.

The form that registers a git repository lists the groups of the user that a company names, as
`<group> — <company>`. The group chosen names the company, and the data of the module goes to the
folder of that company. A user with one such group needs no choice. The module itself stays at
`<site>/contents/modules-repository/<module>`, so its page and its download address do not change.
A registration records its company and its group, which `forge { gitModules }` returns.

A company whose folder holds the data of a module cannot be removed: remove the module from the
store first. An uploaded module has no company folder yet.

## The rules

A store with no company sets no rule. Once a store has a company:

- A user who manages the store is bound by no rule: `root`, and a user with the permission
  `siteAdminForgeSettings` or `jahiaForgeModerateModule` on the site.
- Any other user is bound by the companies they belong to, and a user who belongs to none brings
  nothing.
- **Group id.** The validation of a version of an uploaded module rejects it when no company of the
  user who requests it allows the group id of the module. The reason names the company and the
  group id, and the version leaves the public as an invalidated version does
  ([validation.md](validation.md)).
- **Git URL.** The registration of a git repository is refused when its URL is under no prefix of
  the company of the group the user registers it for ([git-backed-modules.md](git-backed-modules.md)). A git-backed module
  answers to this rule only, not to the group ids.

## API

`query { forge { companies(siteKey) { id name groupIds groups gitUrlPrefixes } } }` lists the
companies. `mutation { forge { saveCompany(siteKey, id, name, groupIds, groups, gitUrlPrefixes) } }`
creates a company, or updates the one of the given `id`. `query { forge { myCompanyGroups(siteKey)
{ group companyId companyName } } }` lists the groups of the caller that a company names, for any
logged-in user. `mutation { forge { deleteCompany(siteKey,
id) } }` removes one. The three need the permission `siteAdminForgeSettings` on the site.
