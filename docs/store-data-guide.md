# Keep the store data of a module in its git repository

This guide is for the maintainer of a module. It shows how to describe the module for a Jahia
Store inside the repository of the module, and how to publish a version there.
[`git-backed-modules.md`](git-backed-modules.md) is the contract, with every field and every
rule, and [`examples/server-availability-manager/`](examples/server-availability-manager/) is
the store data of one real module.

## What the store reads

The store reads one branch of the repository, the store branch. You name it when you register
the repository. When you name none, the store reads the branch that its administrator set for
every module, or the default branch of the repository.

On that branch the store reads two kinds of files:

- `store.json`, at the root of the repository, holds the data: the name of the module, its
  versions, its tabs, its categories.
- Markdown files hold the prose: the description, the content of each tab and the release notes
  of each version. `store.json` names each of them.

The store never writes to the repository, and nobody edits the module in the store. To change
what the store shows, change the repository, then refresh the module.

## The layout

`store.json` is the one file whose place is fixed. Every other file is where `store.json` says
it is. This layout keeps the store data in one folder, and the rest of this guide uses it:

```text
store.json
store/
  description.md          the description of the module
  icon.png
  screenshot-1.png
  installation.md         the content of a tab
  1.2.0/
    notes.md              the release notes of 1.2.0
    new-dialog.png        an image the notes show
  1.1.0/
    notes.md
```

## Describe the module

Start with the three mandatory fields, and add the description:

```json
{
  "name": "my-module",
  "groupId": "org.example.modules",
  "title": "My Module",
  "description": "store/description.md"
}
```

- `name` is the `artifactId` of the module, and `groupId` its Maven `groupId`. Take both from
  the `pom.xml`.
- `title` is what the store shows.
- `description` is the path of a Markdown file. Write the description there as you write a
  README, and leave the title of the module out, because the page shows it already.

An image or a link in a Markdown file is relative to that file. `store/description.md` shows
`store/overview.png` as `![Overview](overview.png)`.

Every value is JSON. Put a text between quotes, a version number included: `"8.2"` and never
`8.2`. The store refuses a field it does not know, so it tells you when a field is misspelt.

### The author and the license

```json
"author": "Example Inc.",
"authorUrl": "https://example.com",
"authorEmail": "modules@example.com",
"license": "Apache-2.0"
```

For a license that needs its full text, add a tab titled `License`. The tab then takes the place
of the `license` field on the page.

### The icon, the screenshots and the video

```json
"icon": "store/icon.png",
"screenshots": ["store/screenshot-1.png", "store/screenshot-2.png"],
"video": "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
```

The store shows the screenshots in the order of the list. The video is the address of its page
on YouTube or on Vimeo, as the browser shows it.

### The categories and the tags

```json
"categories": ["Administration"],
"tags": ["monitoring", "healthcheck"]
```

A category is one of the categories of the store, which its administrator declares. Name it by
its title, as the filter of the storefront shows it. The store leaves out a name it does not
know and writes it in its log, so check the filter of the storefront after the first refresh. A
tag is free text.

### What Jahia needs

```json
"requiredVersion": "8.2.0.0",
"dependencies": ["default", "graphql-dxm-provider"]
```

`requiredVersion` is the lowest Jahia version the module runs on, and `dependencies` the Jahia
modules it depends on. Both apply to every version that states no value of its own.

## Add tabs to the page

The page of the module shows the description first. Each tab adds a section after it, in the
order of the list:

```json
"tabs": [
  {"title": "Installation", "file": "store/installation.md"},
  {"title": "License", "file": "store/license.md"}
]
```

## Publish a version

A version is one object of `versions`:

```json
"versions": [
  {
    "version": "1.2.0",
    "artifact": "https://github.com/example/my-module/releases/download/v1.2.0/my-module-1.2.0.jar",
    "sha256": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
    "date": "2026-03-04",
    "tag": "v1.2.0",
    "notes": "store/1.2.0/notes.md"
  }
]
```

- `version` and `artifact` are mandatory. `artifact` is the address the store downloads the
  artefact from, so it must answer without credentials. A release asset of the repository or a
  public Maven repository both work. Nobody else gets this address: a visitor and a Jahia server
  download the artefact from the store, which fetches it for them.
- `sha256` is what makes the store trust that artefact. The store validates a version only when
  it states the SHA-256 of its artefact and the artefact has it, and it refuses to serve an
  artefact whose content changed since. Compute it from the file you released:

  ```bash
  shasum -a 256 my-module-1.2.0.jar
  ```

- `date` is the release date. Without it the store shows the date of the last commit of the
  store branch, which moves at each push, so state it.
- `tag` is the git tag of the version. On GitHub the store links the version to the page of the
  tag and to the changes since the version before it. On another host, give the two pages as
  `tagUrl` and `changelog`.
- `notes` is the path of the Markdown file of the release notes. Give each version a folder of
  its own: the store serves the other files of that folder beside the version, which is how the
  notes show an image.

A version that needs another Jahia version or other dependencies than the module states them
itself, as `requiredVersion` and `dependencies`.

The order of the list does not matter: the store shows the newest version first.

### The steps of a release

1. Release the artefact, so that its address answers.
2. Write `store/<version>/notes.md`.
3. Add the object of the version to `versions`, with its `sha256`.
4. Push to the store branch.
5. Refresh the module in the store.

A version the store sees for the first time goes through the validation of the store before the
public sees it. [`validation.md`](validation.md) states the checks.

The validation rejects a version that states no `sha256`, and one whose artefact has another
SHA-256. An artefact cannot change once the store checked it: when you change the `sha256` of a
version whose artefact passed the check, the store rejects the version. Release the new artefact
under a new version number.

### Prepare or withdraw a version

`"disabled": true` keeps a version away from the public: the store shows it to you and to the
other editors of the module, marked as disabled, and leaves it out of the catalogue that Jahia
servers read. Use it to prepare a version before its release, or to withdraw one that has a
defect. Remove the field, or set it to `false`, to publish the version.

## Translate the module

`translations` holds the title, the description and the license of the module in other
languages. Each field is optional, and a language reads the value of the module for what it does
not translate:

```json
"translations": {
  "fr": {"title": "Mon module", "description": "store/description.fr.md"}
}
```

A tab translates its title the same way. Its content is the same in every language:

```json
{"title": "Installation", "file": "store/installation.md", "translations": {"fr": {"title": "Mise en place"}}}
```

Name a language as the store names it: `fr`, `de`, `fr_CH`.

## Check, register and refresh

Before a push, check that the file is valid JSON:

```bash
jq . store.json
```

The first time, register the repository: on the "My modules" page of the storefront, paste the
HTTPS address of the repository, name the branch that holds `store.json` when it is not the
default one, and press "Register repository". The store reads the
repository at once. When it refuses the repository, it names the file, the field and the cause:
correct the repository, push, and register again.

After each later push, refresh the module: press "Refresh from git" on the page of the module, or call
the store from the release workflow of the repository:

```bash
curl --fail --user "$STORE_USER:$STORE_PASSWORD" \
  --header "Origin: https://store.example.com" --header "Content-Type: application/json" \
  --data '{"query":"mutation { forge { refreshGitModule(siteKey: \"store\", name: \"my-module\") } }"}' \
  "https://store.example.com/modules/graphql"
```

The store keeps its own copy of what it read, and shows that copy until the next refresh: a page
of the store never calls your repository or your artefact. A refresh that fails leaves the page of
the module as it was, and tells you the cause. Any change of a version takes it out of the
store until a store administrator approves it again. The checks of the archive run again only when
its `sha256` changes.

## What the repository does not decide

Some of what the page shows belongs to the store, and no field of `store.json` sets it:

- the status of the module, which the store sets: `community` until the developer who registered
  the module or an administrator of the store chooses another, with the "supported by Jahia" and
  "reviewed by Jahia" marks;
- the validation of each version, which the administrators of the store answer;
- the removal of the module from the store, which you or an administrator ask for on the page of
  the module. It leaves the repository untouched.

## When the store refuses the repository

| The store says | Correct it this way |
|---|---|
| The repository holds no `store.json` on the branch … | Push `store.json` to the root of the store branch. Check the branch that the registration names. |
| `store.json` is not valid JSON | Run `jq . store.json`: it names the line. A comma after the last item of a list is the usual cause. |
| `store.json` holds a field the store does not know | Correct the spelling of the field, or remove it. |
| `store.json` lacks the mandatory field … | Add the field. A version needs `version` and `artifact`, a tab `title` and `file`. |
| … must be a text between quotes | Put the value between quotes, a version number included. |
| … must be a relative path inside the repository | Name the file from the root of the repository, without a leading `/` and without `..`. |
| … names …, which the repository does not hold | Add the Markdown file, or correct its path. |
| `store.json` names the version … twice | Keep one object per version number. |
