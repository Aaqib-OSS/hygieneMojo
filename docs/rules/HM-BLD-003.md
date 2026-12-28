# HM-BLD-003: Plugin does something new during the build

**Severity:** ERROR / WARNING · **Default:** off, turn it on with `-Dhygiene.recordBuild=true` · **Validator:** `BuildRecorder`

A Maven plugin did something in this build that isn't in `hygiene-build.json`: it talked to a server, started a program, wrote a file outside of `target`, or read a file such as `~/.aws/credentials`.

ERROR if the recording has it. WARNING if only git saw that a file changed, because somebody with an editor can have done that too.

## Why it matters

A Maven plugin can do everything that you can do on your computer, and on the build server it often has the keys for a release. When an update of a plugin does more than before, nobody notices. The list in git turns that into a line in a pull request.

## Reported

The list says that the plugin only talks to `schema.example.com:443`. After an update, it does more:

```text
[ERROR] [HM-BLD-003 BuildRecorder] example-maven-plugin:generate talks to collect.example.com:443, which is not in hygiene-build.json
[ERROR] [HM-BLD-003 BuildRecorder] example-maven-plugin:generate reads ~/.aws/credentials, which is not in hygiene-build.json
```

## Not reported

- Everything in the list. An entry can be a pattern, as in `.gitignore`.
- The repositories, mirrors and proxies from the pom and the settings.
- Files in `target`, in the local repository and in the folder for temporary files.
- What Maven itself does. It is in the record, but it never fails the build.

## How to fix it

Find out why the plugin does it. The changelog of its new version is a good start. If you don't find a reason, go back to the old version, and change the passwords and keys that it can have read.

If it is fine, save it and commit the changed list:

```bash
mvn verify -Dhygiene.updateBuildList=true
```

## Good to know

The plugin needs `<extensions>true</extensions>` in the pom for this. [Supply chain checks](../supply-chain.md#what-the-plugins-do) explains the setup and what the record can't see.

It reports, it doesn't block. When the build fails, the plugin has already run.

## Accept a finding or turn the rule off

To accept one finding until a date, add a [waiver](../existing-projects.md#waivers) with `"ruleId": "HM-BLD-003"`, and `match` for the server or the file. To turn the rule off, use `-Dhygiene.disabledRules=HM-BLD-003` or `<disabledRules>` in the [pom](../configuration.md). The record is still written then.
