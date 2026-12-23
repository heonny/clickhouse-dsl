---
name: clickhouse-dsl
description: Use this skill when writing or reviewing Java code that should build ClickHouse SQL with this repository's typed DSL instead of raw string SQL. Prefer validated rendering, reuse the sample catalog, keep the library focused on DSL plus validation plus SQL rendering, and avoid turning it into a transport-heavy execution framework.
---

# clickhouse-dsl

Use this skill as the onboarding guide for this repository's DSL.

The library's center of gravity is:

1. typed query construction
2. semantic validation
3. SQL string rendering

It is not meant to be a full execution framework or ORM.

## Default path

Prefer this flow:

1. Build a `Query` with the DSL.
2. Call `renderValidatedQuery(query)` or `validateOrThrow(query)`.
3. Pass the resulting SQL and ordered parameters to an existing execution tool such as `JdbcTemplate`.

Example:

```java
Query query = select(userName, count())
    .from(users)
    .groupBy(userName)
    .build();

RenderedQuery rendered = renderValidatedQuery(query);

jdbcTemplate.query(
    rendered.sql(),
    rendered.parameters().toArray(),
    rowMapper
);
```

For logs, use `RenderedQuery.maskedDebugSql()`, which replaces every bound parameter value with `***`. `RenderedQuery.debugSql()` shows the values and is for local debugging only. Do not execute either string.

For readability in logs or tests, `render(query, RenderOptions.pretty())` is available as an opt-in formatting path. The default execution path remains compact SQL plus ordered parameters.

## Prefer

- Prefer DSL nodes over raw SQL strings.
- Prefer `renderValidatedQuery(query)` over `render(query)` for production paths.
- Use `param(...)` for every value that comes from outside the code. Comparison methods such as `column.eq(value)` bind through `param(...)` as well.
- Reuse the same `as(...)` object wherever a query needs that expression. It renders `expression AS alias` at every use, and ClickHouse treats repeated definitions as one. Use `ref(...)` to read an alias by name, and never give one name to two different expressions in the same `SELECT`. An `ARRAY JOIN` alias is the exception: `ref(...)` reads one element, while the `as(...)` object still means the whole array.
- Prefer `where(...)` over `prewhere(...)` for non-key columns of a `finalTable()`, because ClickHouse filters `PREWHERE` before it merges row versions.
- Prefer calling `statement.setEscapeProcessing(false)` when the host application prepares the statement itself, so that the JDBC driver does not rewrite `{fn ...}` inside string values.
- Prefer `toDateTime64(?, 9)` with a text parameter for times in a handwritten `RenderedQuery`. The JDBC executors reject `LocalDateTime` and `Timestamp` there.
- Prefer existing execution infrastructure such as `JdbcTemplate`.
- Prefer reading `docs/guide.md` and sample tests before inventing a new example style.
- Prefer `allOf(...)`, `anyOf(...)`, `whereIfPresent(...)`, `prewhereIfPresent(...)`, and `havingIfPresent(...)` for null-safe dynamic conditions.
- Prefer expanding validation, samples, and docs before expanding transport features.

## Avoid

- Avoid assembling raw SQL strings by hand when the DSL can express the query.
- Avoid calling `render(query)` and skipping validation on user-influenced queries.
- Avoid passing external input to `literal(...)` or to function, table, column, alias, or setting names.
- Avoid duplicate setting names.
- Avoid calling any clause other than `with`, `settings`, `union`, `unionAll`, or `build` after a UNION. To sort or limit the combined rows, wrap the UNION in a CTE.
- Avoid `SETTINGS` on a query passed to `union(...)` or `unionAll(...)`. Declare them on the first query, where they cover every branch.
- Avoid aggregate expressions in `WHERE` or `PREWHERE`.
- Avoid window functions in `WHERE`, `PREWHERE`, `GROUP BY`, or `HAVING`.
- Avoid examples that look like internal company schema or business terms.

## Trust boundary

For each argument, decide whether it is bound or becomes SQL text:

1. Pass external input only through `param(...)`, which binds it to a `?` placeholder.
2. Use `literal(...)` only for developer-defined constants such as precision or timezone. It inserts the value into the SQL and accepts strings, characters, booleans, integer and floating-point types, `BigDecimal`, `BigInteger`, `Year`, `LocalDate`, `LocalDateTime`, and a `List` or `Set` of those values. Other types throw `IllegalArgumentException`. `LocalDateTime` renders as `toDateTime64('...', 9)` with fractional seconds, and ClickHouse reads it in the session time zone. A `BigDecimal` with more than 15 significant digits is rejected unless it is a 64-bit integer with scale 0, and so are most integers beyond 64 bits. Pass `decimal(value, precision, scale)`, `int256(value)`, or `uint256(value)` to keep every digit. If rounding is acceptable and the integer part has at most 15 digits, pass `value.round(new MathContext(15))`.
3. Use developer-defined constants for function, table, column, alias, and setting names. Function names must match `[A-Za-z_][A-Za-z0-9_]*`.
4. If external input has to select a column or sort order, map it to predefined constants as shown in the Security section of `docs/guide.md`.

Do not treat name checks or `renderValidatedQuery(query)` as input sanitization. In a custom `Expression`, bind external input with `RenderContext.addParameter(...)` because the string returned by `render(...)` enters the SQL unchecked. The same holds for `new RenderedQuery(sql, parameters)`: build `sql` only from developer-defined text.

## Aggregate state usage

For aggregate-state tables:

1. Declare state fields with `stateColumn(...)`.
2. Merge them with `countMerge`, `countIfMerge`, `uniqMerge`, or `sumMerge`.
3. Finish with `renderValidatedQuery(query)` and hand the result to the host application's execution layer.

Do not model raw aggregate state values as if they were normal public-facing values.

## Read in this order

Start here when adding or reviewing DSL code:

1. `README.md`
2. `docs/guide.md`
3. `src/test/java/io/github/heonny/clickhousedsl/api/ReadmeExampleTest.java`
4. `src/test/java/io/github/heonny/clickhousedsl/samples/basic`
5. `src/test/java/io/github/heonny/clickhousedsl/samples/advanced`
6. `src/test/java/io/github/heonny/clickhousedsl/samples/realworld`

Reuse guide patterns and sample shapes before inventing a new pattern.

If a README example, guide example, and sample test differ, treat the tested guide/sample shape as the stronger source of truth and update the docs together.

## Output rules for AI agents

- Show DSL code first, then rendered SQL only when it helps.
- If validation fails, surface the relevant `ValidationCode` clearly instead of forcing a workaround.
- Keep public examples sanitized and neutral.
- Preserve the repository position: DSL plus validation plus rendering first, transport second.
