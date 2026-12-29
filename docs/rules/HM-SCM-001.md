# HM-SCM-001: Commit message without a type

**Severity:** WARNING · **Default:** off, turn it on with `-Dhygiene.validateCommits=true` · **Validator:** `ConventionalCommitValidator`

A recent commit subject isn't a [Conventional Commit](https://www.conventionalcommits.org/en/v1.0.0/). A merge commit, or the `Revert "..."` message git writes, is fine.

## Why it matters

`fix: ...` and `feat: ...` say at a glance what a commit does, and tools can build a changelog from them. A free-form subject says neither.

## Reported

Commit messages:

```text
update stuff
```

### Type not in the list

Commit messages:

```text
wip: half done
```

## Not reported

Commit messages:

```text
feat: add JSON output
fix(parser): handle empty input
```

### Breaking change

Commit messages:

```text
feat!: drop the old option
```

### Two scopes

Commit messages:

```text
fix(github,windows): handle CRLF in annotations
```

### Merge commit

Commit messages:

```text
Merge pull request #12 from someone/fix
```

### Revert commit

Commit messages:

```text
Revert "feat: add JSON output"
```

## Fix

Rewrite the subject with `git commit --amend` for the last commit, or `git rebase -i` for an older one. Accepted types: `feat`, `fix`, `docs`, `style`, `refactor`, `perf`, `test`, `build`, `ci`, `chore`, `revert`.

## Configuration

`-Dhygiene.validateCommits=true` turns this check on and sets how many recent commits it reads. Silence the rule in `hygiene.json`:

```json
{
  "disabledRules": ["HM-SCM-001"]
}
```

Or lower its severity:

```json
{
  "severityOverrides": { "HM-SCM-001": "INFO" }
}
```
