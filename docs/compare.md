# Compare the compiled code

A pull request says "only Javadoc" or "only formatting" and touches 60 files. The goal `compare` tells whether that is true. It compiles the changed Java files in the old and in the new version, and names every class that isn't the same:

```bash
mvn compile hygiene:compare
```

```text
[INFO] HygieneMojo: compared 63 Java files with main, 117 classes
[INFO] The compiled code is the same, except for:
[INFO]   org.apache.commons.lang3.ClassUtils: toEncodedName
[INFO] Not compared, because only the Java files of the program are: src/test/java/org/apache/commons/lang3/RandomUtilsTest.java
```

This is a real commit of Commons Lang with the title "Javadoc". 62 of the 63 files need no second look. In the other one, the text of an error message changed too.

It is in 0.9.0 and newer. Without the plugin in your pom, write `io.github.hygienelabs:hygiene-maven-plugin:0.9.0:compare` instead of `hygiene:compare`.

## What it compares with

With the commit where your branch left `main`. Changes that you haven't committed count too. `hygiene.baselineBranch` takes another branch, a tag or a commit, for example the last commit alone:

```bash
mvn compile hygiene:compare -Dhygiene.baselineBranch=HEAD~1
```

## Three answers

| Answer | Meaning |
|--------|---------|
| The same | The classes do the same. Comments, formatting, imports, names of local variables and other things that a program doesn't see can be different |
| Not the same | The class is listed, with the methods and fields that are different. `new` and `removed` are classes that only one version has |
| Can't tell | It says why, for example because the old version doesn't compile. This is never counted as the same |

`only the order of its fields and methods` means that code was moved inside of a class, and nothing else. That is almost always harmless. A few libraries look at the order, for example when they turn an object into JSON.

The details are in `target/hygiene-compare.json`. Both versions of the classes stay in `target/hygiene-compare`, so you can look at them with `javap` or your IDE.

## Commits that say docs or style

If every commit of a branch has the type `docs` or `style`, and the code changed anyway, that is a WARNING: [`HM-SCM-002`](rules/HM-SCM-002.md). With `-Dhygiene.failOnWarning=true` it fails the build.

## In a pull request

```yaml
- uses: actions/checkout@v7
  with:
    fetch-depth: 0
- uses: actions/setup-java@v6
  with:
    java-version: 21
    distribution: temurin
- run: mvn -B compile hygiene:compare -Dhygiene.baselineBranch=origin/${{ github.base_ref }}
```

## Several modules

One run compares all modules of the build, after the last one is compiled. When a library in the same build changes a method, the code that calls it is compared with the old version of the library. So it can be listed even if only a comment changed in its own file.

Run the goal on the command line like above. Bound to a phase in the pom of a parent, it would run before the modules are compiled.

## How it can be sure

- It uses the settings of the `maven-compiler-plugin` in your pom, the annotation processors too. Lombok and MapStruct work.
- The new version has to give the same classes as your build. If it doesn't, the answer is "can't tell". That happens when `target/classes` is old, or when another compiler or a tool such as AspectJ made the classes.
- It reads the class files itself. Whatever it doesn't know counts as different.

## Limits

- "Not the same" doesn't mean wrong. A refactoring changes classes, and the goal can't prove that it is right. The list still shows where to look.
- Only the changed files are compared. When the signature of a method changes, code in other files that calls it can change as well.
- `pom.xml`, resources, tests, `module-info.java` and other languages such as Kotlin aren't compared. The output lists the ones that changed.
- A moved anonymous class gets another number, such as `App$2`, and counts as different.
- Maven has to run on a JDK, with the same version of Java that compiled `target/classes`.
