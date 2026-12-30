# Reports and CI

## Reports and GitHub Code Scanning

Every run writes two reports to `target/`:

| File | Format | Use |
|------|--------|-----|
| `hygiene-report.json` | plain JSON | scripts, dashboards, archiving |
| `hygiene-report.sarif` | [SARIF 2.1.0](https://docs.oasis-open.org/sarif/sarif/v2.1.0/sarif-v2.1.0.html) | GitHub Code Scanning, IDE SARIF viewers |

Upload the SARIF file and findings appear as pull-request annotations and under **Security → Code scanning**:

```yaml
permissions:
  contents: read
  security-events: write

steps:
  - uses: actions/checkout@v7
  - uses: actions/setup-java@v6
    with:
      java-version: 21
      distribution: temurin
  - run: mvn -B verify -Dhygiene.failOnError=false
  - uses: github/codeql-action/upload-sarif@v4
    if: always()
    with:
      sarif_file: target/hygiene-report.sarif
      category: hygiene-mojo
```

File paths in the SARIF report are relative to the directory Maven was started from, so run Maven from the repository root. In a multi-module build, the SARIF file there has the findings of all modules, so it is the only one you need to upload.

## GitHub Action

The action runs the checks without a change in your `pom.xml`. It is in 0.9.0 and newer:

```yaml
name: Hygiene

on: [ push, pull_request ]

permissions:
  contents: read
  security-events: write

jobs:
  hygiene:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v7
      - uses: HygieneLabs/hygieneMojo@v0.9.0
        with:
          code-scanning: true
          arguments: |
            -Dhygiene.profile=STRICT
            -Dhygiene.validateLicenses=true
```

| Input | Default | Meaning |
|-------|---------|---------|
| `version` | the version of the action | version of the plugin |
| `arguments` | | more arguments for Maven, one per line, for example a [setting](configuration.md) |
| `working-directory` | `.` | directory of the `pom.xml`. Code Scanning only finds the files when it is the root of the repository |
| `code-scanning` | `false` | upload the findings, which needs the permission `security-events: write` |

The output `sarif-file` has the path of the report, for a later step.

It needs Java 17 or newer and Maven, which GitHub's own runners have. Settings from the `<configuration>` of the plugin in your `pom.xml` are used too. Maven runs code from the project, so don't use the action with `pull_request_target`.

## Job summary

GitHub Actions can show the findings as a table on the page of the job, so nobody has to open the build log:

```bash
mvn verify -Dhygiene.githubStepSummary=true
```

With the action, add `-Dhygiene.githubStepSummary=true` to `arguments`. The table has up to 100 findings of the whole build, and it never changes whether the build passes. It is in 0.9.0 and newer.

## GitLab CI

The `hygiene-maven-plugin` must be declared in your project's `pom.xml`, as shown in the [Quick start](https://github.com/HygieneLabs/hygieneMojo#quick-start). This job runs `mvn verify`; it does not add the plugin to your project. Without the POM declaration, the `check` goal will not run and the report files will not be generated.

Add this job to `.gitlab-ci.yml` (see the [GitLab CI/CD YAML reference](https://docs.gitlab.com/ci/yaml/)). It runs in merge request pipelines, compares the branch with `main`, and retains both reports even when HygieneMojo fails the job. The container image provides Java 21, Maven 3.9.16 and Git.

```yaml
hygiene:
  stage: test
  image: maven:3.9.16-eclipse-temurin-21
  variables:
    GIT_DEPTH: "0"
  rules:
    - if: '$CI_PIPELINE_SOURCE == "merge_request_event"'
  script:
    - git fetch --no-tags origin '+refs/heads/main:refs/remotes/origin/main'
    - mvn -B verify -Dhygiene.baseline=true -Dhygiene.baselineBranch=main
  artifacts:
    when: always
    expire_in: 1 week
    paths:
      - target/hygiene-report.json
      - target/hygiene-report.sarif
```

`GIT_DEPTH: "0"` disables shallow cloning so the history is available. The explicit fetch makes `origin/main` available as the baseline even though a merge request pipeline checks out the source branch. `artifacts: when: always` keeps the reports when the check returns a non-zero exit code.

## Badge for your README

![checked with HygieneMojo](images/badge.svg)

If your project uses HygieneMojo, copy this line into its README:

```markdown
[![checked with HygieneMojo](https://hygienelabs.github.io/hygieneMojo/images/badge.svg)](https://hygienelabs.github.io/hygieneMojo/)
```

The badge says that the project uses the plugin. It doesn't change with the result of the last build.

## Pull request checks

Two checks compare your branch with `baselineBranch`. Both are off by default.

```bash
mvn verify -Dhygiene.scanCommitHistory=true -Dhygiene.checkMigrations=true
```

- **`scanCommitHistory`** finds secrets that one commit added and a later one removed. They are gone from the files, but anyone can still read them in the history. Replace the credential and squash the commits before you merge.
- **`checkMigrations`** protects [Flyway](https://documentation.red-gate.com/flyway) migrations. Flyway stores a checksum of each `V1__name.sql` it ran, so editing a merged one breaks every database that has it. The check also finds two migrations with the same version, even when the other one was merged after you created your branch. Git doesn't report that as a conflict.

Both need the history. GitHub's checkout action fetches one commit by default, so set `fetch-depth: 0`. If the branch can't be found, you get one INFO finding and the build continues.

## Multi-module builds

Declare the plugin once in the parent POM. Repository-wide checks run once at the reactor root, and model checks run in every module:

| Runs once at the root | Runs per module |
|-----------------------|-----------------|
| file existence, `.gitignore`, secrets, sensitive files, large files, merge conflicts, `System.out`, TODOs, hidden characters, AI agent files, commits, migrations, SBOM | SNAPSHOTs, version ranges, test scope, duplicate dependencies, plugin versions, Java version, licenses, vulnerabilities |

The root is the project Maven was started from. With `-pl` or `-rf` it is usually not part of the build, and a root pom that only lists the modules doesn't run the plugin either. The repository-wide checks don't run then, and the build logs a warning that says why.
