# HM-SCM-001: Commit message without a type

**Severity:** WARNING · **Default:** off, turn it on with `-Dhygiene.validateCommits=true` · **Validator:** `ConventionalCommitValidator`

One of the last commits doesn't follow [Conventional Commits](https://www.conventionalcommits.org): `type(scope): description`. Merge commits and the messages git writes for `git revert` and for reverting a revert are fine.

## Why it matters

With a common form, tools can write the changelog and find the next version, and people find a change faster.

## Reported

Commit messages:

```text
Fixed the login
```

### Unknown commit type

Commit messages:

```text
update: login page
```

## Not reported

Commit messages:

```text
fix(login): handle expired session
feat: export the report as CSV
```

### Two scopes

Commit messages:

```text
feat(api,web): add the export button
fix(@acme/ui): align the table
```

### Breaking change and merge commit

Commit messages:

```text
feat!: drop support for Java 8
Merge branch 'main' into feature/export
```

## How to fix it

Write the type first: `feat`, `fix`, `docs`, `style`, `refactor`, `perf`, `test`, `build`, `ci`, `chore` or `revert`. A scope in brackets and a `!` for a breaking change are fine.

## Good to know

If you squash on merge, only the squashed message lands, so this mostly matters for a history you keep as is. It reads the last `-Dhygiene.commitCount=10` commits by default.

In the [baseline](https://github.com/HygieneLabs/hygieneMojo/blob/main/docs/baseline.md), each commit gets its own fingerprint, so an old message you accept stays accepted and a new one is still reported. See [Accept a finding](https://github.com/HygieneLabs/hygieneMojo/blob/main/docs/accept.md) for the file format.

To accept a finding, turn the rule off in `hygiene.json` with `"disabledRules": ["HM-SCM-001"]`, or set `"severityOverrides": { "HM-SCM-001": "INFO" }` to keep it as a note.
