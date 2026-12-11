# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.20.0]

### Added
- **`{{path}}` placeholders in string action parameters**: a string literal parameter such as `action('send_email', {'subject': 'Alerta {{customer.name}}'})` now gets each `{{path}}` replaced with the value at that path in the event.
  - Keys are matched like property references: exact key first, then ignoring case.
  - A missing path, a `null` value or a path through a non-map value becomes an empty string. The missing path is logged at `DEBUG`.
  - Numbers are written as JavaScript prints them (`10`, `10.5`, `1e-7`). Lists and maps are written as JSON. ruleflow-ts 0.11.0 gives the same output.
  - One single pass: placeholders inside inserted values are not replaced again.
- **HTML escaping for the `send_email` body**: values inserted into the `content` parameter of `send_email` are HTML-escaped (`& < > " '`). The text written in the rule, and every other parameter (`to`, `subject`, other actions), is not escaped.

### Changed
- A string literal parameter that contains a valid `{{path}}` placeholder now gets it replaced. Before, the text was sent as written, so an existing rule that sends a literal `{{...}}` will change.
- In those parameters only, `\'` and `''` are read as an apostrophe (`'it''s {{customer.name}}'` gives `it's Ana`). A string literal without a valid placeholder gives exactly the same output as 0.19.3, apostrophes included.

## [0.19.1]

### Fixed
- **`= null` / `<> null` comparisons always failed with a type-mismatch error**: `ValueContextEvaluator` returned the parser's `null` token instead of a real Java `null` for the `null` literal, so `ComparatorContextEvaluator`'s existing null-handling branch was never reached. Any comparator against the `null` literal (e.g. `field <> null`, `field = null`) threw `TypeComparisonException` ("different dataTypes") whenever the left side had a real value, regardless of the actual value or operator, always resulting in a warning and the rule not matching.
  - Note this is unrelated to the `IS NULL` / `IS NOT NULL` construct (`NullCheckContextEvaluator`), which already handled missing properties gracefully and is unaffected by this fix.

## [0.19.0]

### Added
- **Async pre-resolution of custom functions**: slow custom functions (e.g. `screening`) can now be resolved ahead of evaluation instead of synchronously during it.
  - `Workflow.extractFunctionCalls(payload, lists)` returns every custom-function call site with its arguments already resolved against the payload, each carrying a canonical key (`PendingFunctionCall`).
  - `Workflow.evaluate(payload, lists, functions, resolvedFunctions)` injects a `key -> result` map; when a call's key is present, the pre-resolved result is used and the function is never invoked.
  - `RuleflowFunctionKey.of(functionName, resolvedArgs)` produces the deterministic, serializable key shared by both sides.
  - Fully backward compatible: existing `evaluate(...)` overloads and behavior are unchanged; a missing key falls back to invoking the function as before.

## [0.11.0]

### Added
- **New `evalInList` function**: Added a new function to evaluate predicates over list elements
  - Syntax: `evalInList('listName', predicate)`
  - Returns `true` if any element in the list matches the predicate, `false` otherwise
  - Example: `evalInList('blacklist', elem.field1 = 'test')`
  
- **New `elem` keyword**: Added a reserved keyword for referencing the current list element within `evalInList` predicates
  - Use `elem` to reference the current list item being evaluated
  - Use `elem.field1` to access properties of the current list item
  - Supports nested properties: `elem.field1.field2`
  - Example: `evalInList('users', elem.status = 'active' AND elem.score > 100)`

### Technical Details
- Added `EvalInListContextEvaluator` to handle the evaluation logic
- Implemented `ScopedVisitor` to provide scoped context for `elem` resolution within predicates
- Updated grammar (`RuleFlowLanguage.g4`) to support `evalInList` expression and `elem` keyword
- Added comprehensive test coverage with 17 test cases covering various scenarios:
  - Basic matching and non-matching cases
  - Nested property access
  - Comparison operators (equals, not equals, greater than, less than, etc.)
  - Logical operators (AND, OR)
  - String operations (contains)
  - Numeric comparisons
  - Edge cases (empty lists, missing lists)
  - Parent context access within predicates

### Changed
- Updated `ValidPropertyContextEvaluator` to handle `K_ELEM` tokens in property paths
- Modified visitor dispatch to properly handle `PropertyContext` and `ValidPropertyContext` in scoped contexts

## [0.10.2] - Previous Release
- Existing functionality

