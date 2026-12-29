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
fix(login): accept passwords with spaces
feat: export orders as CSV
```

### Two scopes

Commit messages:

```text
feat(api,web): add login
fix(@acme/ui): handle null
```

### Breaking change and merge commit

Commit messages:

```text
feat!: drop support for Java 11
Merge branch 'main' into feat/login
```

## How to fix it

Write the type first, then the description: `feat: add login`. The accepted types are `feat`, `fix`, `docs`, `style`, `refactor`, `perf`, `test`, `build`, `ci`, `chore` and `revert`. Set your own list with `"allowedCommitTypes": ["feat", "fix"]` in `hygiene.json`, or `-Dhygiene.allowedCommitTypes=feat,fix` on the command line.

## Good to know

The check reads the commits already in your history, `-Dhygiene.commitCount=10` of them by default. It doesn't see the message you're about to write, so a bad subject only shows up on the next build. It reads the history of the repository Maven runs in, so in a shallow clone it sees fewer commits, and outside a git repository it reports nothing. A repository with no commits yet is fine too.

It skips commits a bot wrote, like dependabot, renovate and the GitHub web editor.

## Accept a finding or turn the rule off

To accept one finding, add its fingerprint to the baseline file, `hygiene-baseline.json`. See [Accept a finding](https://github.com/HygieneLabs/hygieneMojo/blob/main/docs/accept.md) for the file format. To turn the rule off, set `"disabledRules": ["HM-SCM-001"]` in `hygiene.json`, or `"severityOverrides": { "HM-SCM-001": "INFO" }` to keep it as a note.
