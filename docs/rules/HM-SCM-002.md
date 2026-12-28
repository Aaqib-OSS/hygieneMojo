# HM-SCM-002: Docs or style commit that changes the code

**Severity:** WARNING · **Default:** only in the goal `compare`, run it with `mvn compile hygiene:compare` · **Validator:** `CompareMojo`

Every commit of the branch has the type `docs` or `style`, but the compiled code isn't the same as before.

## Why it matters

Nobody reads 60 files with new comments as carefully as a bug fix. A change of the code in there is easy to miss, also in the changelog later.

## Reported

The branch has one commit, `docs: explain the limits`. It changes the comment and the number:

```diff
-    /** The most files at once. */
+    /** The most files at once, because of the memory. */
-    static final int LIMIT = 100;
+    static final int LIMIT = 1000;
```

```text
[WARNING] [HM-SCM-002 CompareMojo] Every commit since main is docs or style, but the compiled code of com.example.Upload changed
```

## Not reported

- Comments, formatting, imports and names of local variables. The compiled code is the same with them.
- Methods and fields in another order.
- A branch with another commit, for example of the type `fix` or `refactor`.
- Changes that aren't committed yet.

## How to fix it

If the change of the code is a mistake, undo it. If you want it, give the commit the type that fits, for example `fix`, or put it into a pull request of its own.

## Good to know

The goal has to see all commits of the branch. In a clone with only the last ones, which is the default of `actions/checkout`, it compares the code but doesn't look at the types.

[Compare the compiled code](../compare.md) explains the goal.

## Accept a finding or turn the rule off

To accept one finding until a date, add a [waiver](../existing-projects.md#waivers) with `"ruleId": "HM-SCM-002"`. To turn the rule off, use `-Dhygiene.disabledRules=HM-SCM-002` or `<disabledRules>` in the [pom](../configuration.md).
