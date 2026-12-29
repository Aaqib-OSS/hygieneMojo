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
feat: add export
fix(parser): handle empty input
```

### Breaking change

Commit messages:

```text
feat!: drop Java 8
```

### Two scopes

Commit messages:

```text
fix(github,windows): handle CRLF
```

### Merge commit

Commit messages:

```text
Merge pull request #12 from someone/branch
```

### Revert commit

Commit messages:

```text
Revert "feat: add export"
```

## Fix

Rewrite the message: `git commit --amend` for the last commit, or `git rebase -i` for older ones.

## Configuration

`-Dhygiene.commitCount=10` sets how many commits are checked. The default is 10.
