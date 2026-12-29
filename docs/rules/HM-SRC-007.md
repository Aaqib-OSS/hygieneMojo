# HM-SRC-007: Look-alike letters in a name

**Severity:** WARNING · **Default:** on · **Validator:** `LookAlikeLetterValidator`

A name in Java code has Latin letters and also Cyrillic or Greek ones that look the same.

## Why it matters

For the compiler, `isAdmin` with a Latin `A` and `isAdmin` with a Cyrillic one are two different names. In a review they look the same, so a change can use the wrong one and nobody sees it. This is a known attack ([Trojan Source](https://trojansource.codes/), [CVE-2021-42694](https://nvd.nist.gov/vuln/detail/CVE-2021-42694)).

## Reported

`src/main/java/shop/Login.java`:

<pre><code>package shop;

class Login {
    boolean isAdmin;
    boolean is&#x0410;dmin;
}
</code></pre>

The second name has `U+0410`, a Cyrillic letter.

## Not reported

`src/main/java/shop/Login.java`:

<pre><code>package shop;

class Login {
    // &#x0410;dmin in a comment
    String title = "&#x0410;dmin";
    double &#x0394;x;
    String get&#x0418;&#x043C;&#x044F;() { return title; }
}
</code></pre>

Comments and texts can be in any language. `U+0394` doesn't look like a Latin letter. The Russian word in the last name has letters that nobody takes for Latin ones, so everybody can see it.

## How to fix it

Type the name again with a Latin keyboard. The finding shows which letter is the wrong one. If you didn't write the name yourself, find out who did, and look at every place that uses it.

## Good to know

This also happens by mistake, when somebody switches between two keyboard layouts.

A name that has only Cyrillic or only Greek letters is not reported, even if it looks like a Latin word. Only `.java` files are checked.

## Accept a finding or turn the rule off

To accept one finding until a date, add a [waiver](../existing-projects.md#waivers) with `"ruleId": "HM-SRC-007"`. To turn the rule off, use `-Dhygiene.disabledRules=HM-SRC-007` or `<disabledRules>` in the [pom](../configuration.md).
