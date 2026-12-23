# Autolinks for Condation CMS 9.0.1

Build with Java 25 and `mvn clean verify`. The module archive is
`target/autolinks-module-bin.zip`.

## Tests

`mvn test` runs the unit tests. `mvn clean verify` also runs the HTTP tests
through Maven Failsafe after packaging. The Condation `cms-test-server`
extension starts a site from `src/test/resources/cms-it` in a fresh directory
under `target/` using dynamically assigned local ports. The server loads the
module from the built ZIP. Test reports are in `target/failsafe-reports/`.

## Article frontmatter

Define keywords on the article that should receive links.

```yaml
autolinks:
  keywords: ["Slow Living", "Entschleunigung"]
  priority: 50
  targetEnabled: true
  disabled: false
```

Set `disabled: true` to skip automatic links in this article's body.
Set `targetEnabled: false` to omit this article's frontmatter keywords from
the index. Explicit mappings in the site configuration remain independent.

## Site configuration

All settings in `config/autolinks.yaml` are optional. The example uses the
default limits and adds exclusions for headings and selected HTML subtrees.

```yaml
caseSensitive: false
wholeWordsOnly: true
useTaxonomies: true
useTaxonomyValues: false
linkFrequency: 2
totalLinkCount: 10
countExistingLinks: false
additionalExcludeTags: [h1, h2, h3]
excludeSelectors: ["nav", ".product-box", "aside .promo"]
replacements:
  - link: /slow-living
    keywords: ["Slow Living"]
    priority: 100
```

- `linkFrequency` limits links per destination and `totalLinkCount` limits links
  per processed HTML fragment. Zero disables automatic links.
- With `countExistingLinks: true`, existing anchors anywhere in the fragment
  consume both budgets before insertion. Empty and fragment-only links are skipped.
  Destination comparisons ignore fragments and trailing slashes on local paths.
  Relative and absolute URLs are compared separately.
- By default, `a`, `script`, `style`, `code` and `pre` are excluded.
  `excludeTags` replaces that list. Existing anchors always remain excluded.
  `additionalExcludeTags` extends the list. An element with `data-no-autolinks`
  and all of its descendants are also skipped.

## Matching and updates

For duplicate keywords the highest priority wins. Defaults are 100 for YAML,
50 for articles, 20 for taxonomies and 10 for taxonomy values. Ties use that
source order, then ascending URL. New or changed conflicts produce a warning.
`KeywordLinkProcessor.conflicts()` returns candidate URLs with the winner first.
Overlapping phrases prefer the longest match, with earlier matches winning ties.
Insertion follows document order and never spans multiple text nodes.

The module loads the index on activation. Every 15 seconds it checks the YAML
and processes pending CMS events. It also checks the repository every five
minutes. Invalid updates leave the last valid index active. A changed index
triggers CMS content cache invalidation after startup.
