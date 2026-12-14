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
  the companies of the user ([git-backed-modules.md](git-backed-modules.md)). A git-backed module
  answers to this rule only, not to the group ids.

## API

`query { forge { companies(siteKey) { id name groupIds groups gitUrlPrefixes } } }` lists the
companies. `mutation { forge { saveCompany(siteKey, id, name, groupIds, groups, gitUrlPrefixes) } }`
creates a company, or updates the one of the given `id`. `mutation { forge { deleteCompany(siteKey,
id) } }` removes one. The three need the permission `siteAdminForgeSettings` on the site.
