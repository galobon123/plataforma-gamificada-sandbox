# Test bundles for `java21-pmd`

The `java21-pmd` image (`images/java21-pmd`) analyses the `*.java` files of a student project, mounted read-only, and
reports "overloaded classes". `images/java21-pmd/tests/pmd.sh` runs it over these bundles. A bundle is a plain directory
that is mounted as `/input`; none of them carries configuration the tool could use.

| Bundle | Content | Expected result |
|---|---|---|
| `clean` | One small, valid class | No findings |
| `god-class` | `Report`: 14 methods, 147 lines in its body, high complexity, low cohesion, reads `java.awt.Rectangle` fields | `GodClass` always; `TooManyMethods` above `--max-methods` 13 or below; `ExcessiveClassLength` when `--max-class-lines` is below 147 |
| `god-class-suppressed` | The same class twice, one with `@SuppressWarnings("PMD")` and one with `// NOPMD`, plus hostile `ruleset.xml`, `.pmd/ruleset.xml` and `pmd.properties` that try to switch the tool off | Still flagged: every finding comes back as a `suppressedviolation`, and the student files change nothing |
