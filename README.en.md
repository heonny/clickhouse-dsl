<p align="center">
  <img src="./docs/assets/logo.svg" alt="clickhouse-dsl logo" width="320" />
</p>

<p align="center">
  <a href="./README.md">한국어 README</a>
</p>

<p align="center">
  <img src="https://codecov.io/gh/heonny/clickhouse-dsl/graph/badge.svg" alt="coverage" />
  <img src="https://github.com/heonny/clickhouse-dsl/actions/workflows/ci.yml/badge.svg?branch=main" alt="tests" />
  <a href="https://mvnrepository.com/artifact/io.github.heonny/clickhouse-dsl"><img src="https://badges.mvnrepository.com/badge/io.github.heonny/clickhouse-dsl/badge.svg?label=MvnRepository" alt="MvnRepository" /></a>
  <img src="https://img.shields.io/badge/java-17%2B-007396" alt="Java 17+" />
  <img src="https://img.shields.io/badge/license-Apache--2.0-informational" alt="license" />
</p>

<h1 align="center">Fluent Queries for ClickHouse</h1>

<p align="center">
  Java 17+ typed Query DSL for building safer, more readable ClickHouse queries.
  <br />
  Build structured queries in Java, validate them early, and render clean SQL strings without falling back to fragile string concatenation.
</p>

<p align="center">
  <a href="./docs/guide.md"><strong>Documentation</strong></a>
  ·
  <a href="./src/test/java/io/github/heonny/clickhousedsl/samples"><strong>Examples</strong></a>
  ·
  <a href="https://mvnrepository.com/artifact/io.github.heonny/clickhouse-dsl"><strong>Maven Repository</strong></a>
  ·
  <a href="https://github.com/heonny/clickhouse-dsl"><strong>GitHub</strong></a>
</p>

```xml
<dependency>
    <groupId>io.github.heonny</groupId>
    <artifactId>clickhouse-dsl</artifactId>
    <version>0.2.0</version>
</dependency>
```

Upgrading from 0.1.6 changes the results of some queries. Read the [upgrade guide](./docs/guide.md#upgrading-from-016) first. The guide is written in Korean.

`clickhouse-dsl` is a typed Query DSL for building ClickHouse queries more safely and readably from Java code.

The released artifact targets `Java 17+` as its minimum runtime baseline.

This project is intentionally focused on assembling, validating, and rendering SQL strings from Java. It is not trying to become a full ORM or a transport-heavy execution framework.

- Express ClickHouse-oriented syntax naturally in Java code.
- Push as many mistakes as possible into compile-time guardrails.
- Use semantic validation for rules that Java's type system cannot enforce cleanly.
- Keep the model POJO-friendly, immutable, and lightweight.
- Render with placeholders to reduce SQL injection risk compared with raw string assembly.

## Getting Started

You can use the released artifact directly from Maven Central.

Gradle:

```gradle
dependencies {
    implementation("io.github.heonny:clickhouse-dsl:0.2.0")
}
```

Maven:

```xml
<dependency>
    <groupId>io.github.heonny</groupId>
    <artifactId>clickhouse-dsl</artifactId>
    <version>0.2.0</version>
</dependency>
```

To verify the project locally:

```bash
./gradlew test
./gradlew check
```

The core usage pattern is simple:

- the DSL builds, validates, and renders a `Query`
- your existing execution layer still executes `RenderedQuery`

The most direct JDBC example looks like this:

```java
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.*;

import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Table;
import java.sql.Connection;
import java.sql.PreparedStatement;

Table users = Table.of("analytics.users").as("u");
var userName = users.column("name", String.class);
var appId = users.column("app_id", Long.class);

Query query = select(userName, count())
    .from(users)
    .where(appId.eq(param(7L, Long.class)))
    .groupBy(userName)
    .build();

RenderedQuery rendered = renderValidatedQuery(query);

try (Connection connection = dataSource.getConnection();
     PreparedStatement statement = connection.prepareStatement(rendered.sql())) {
    statement.setEscapeProcessing(false);
    for (int index = 0; index < rendered.parameters().size(); index++) {
        statement.setObject(index + 1, rendered.parameters().get(index));
    }
    statement.executeQuery();
}
```

With `JdbcTemplate`, you pass the same `RenderedQuery` through:

```java
RenderedQuery rendered = renderValidatedQuery(query);

jdbcTemplate.query(
    rendered.sql(),
    rendered.parameters().toArray(),
    rowMapper
);
```

The MyBatis story is the same in shorter form: render in the DSL layer, then hand `sql()` plus `parameters()` to your existing mapper/provider boundary.

When you execute the SQL yourself, call `statement.setEscapeProcessing(false)` after `prepareStatement`. The reason is in [`docs/guide.md`](./docs/guide.md#execution-boundary).

Examples beyond Quick Start, including execution patterns, dynamic filters, and debug/pretty rendering, live in [`docs/guide.md`](./docs/guide.md).

- [`docs/guide.md`](./docs/guide.md)
- [`docs/branding.md`](./docs/branding.md)
- [`docs/VERSIONING.md`](./docs/VERSIONING.md)
- [`docs/RELEASE.md`](./docs/RELEASE.md)

Recommended reading order:

1. `Quick Example` below
2. [`ReadmeExampleTest.java`](./src/test/java/io/github/heonny/clickhousedsl/api/ReadmeExampleTest.java)
3. [`docs/guide.md`](./docs/guide.md)
4. `samples/basic`
5. `samples/advanced`
6. `samples/realworld`

## Current Scope

Supported today:

- `SELECT`
- `FROM`
- `WHERE`
- `PREWHERE`
- `JOIN`
- `GROUP BY`
- `HAVING`
- `ORDER BY`
- `LIMIT`
- `SETTINGS`
- `ARRAY JOIN`
- `SAMPLE`
- `WITH`
- `UNION` / `UNION ALL`
- window functions such as `rowNumber` and `sum(...).over(...)`
- aggregate state helpers such as `sumState` and `sumMerge`
- `EXPLAIN` query model plus raw explain text analysis
- execution metrics POJOs

Still intentionally incomplete:

- broader official execution integration such as an expanded `RenderedQuery`-based executor layer or a `JdbcTemplate` wrapper
- server-side explain fetching
- benchmark runner
- broader function type coverage
- detailed window frame syntax

Near-term roadmap note: if an official execution layer is added, the default expectation is to treat it as a `MINOR` release candidate and land it under `0.2.0`, not a patch release.

## Safe Usage

For production code, prefer this flow:

1. Build a `Query` with the DSL.
2. Call `validateOrThrow(query)` or use a `renderValidated*` path.
3. Pass the rendered SQL and ordered parameters to your existing execution layer.

Execution examples, dynamic filter helpers, `debugSql()`, `maskedDebugSql()`, and `RenderOptions.pretty()` are documented in [`docs/guide.md`](./docs/guide.md).

Avoid:

- calling `render(query)` on user-influenced queries and skipping validation
- passing external input to `literal(...)` or to function, table, column, alias, or setting names
- ignoring `ValidationResult`
- adding the same setting twice

Also note that the DSL protects its own internal state, but it does not deep-copy values passed through `param(...)`. For concurrent use, prefer immutable values or ensure those objects are not being mutated by the caller.

The center of this library is `typed DSL + validation + SQL rendering`. In practice, execution is still best handled by tools you already use, such as `JdbcTemplate`, MyBatis, or your own internal execution boundary.

## Why Not JPA / JdbcTemplate / MyBatis

| Approach | Strength | Limitation |
|--------|------|------|
| JPA / Criteria | Familiar for entity-centric CRUD | Weak fit for ClickHouse-heavy analytics queries and specialized functions |
| JdbcTemplate + string SQL | Direct and fast | No compile-time guardrails, dynamic branching degrades quickly |
| MyBatis XML / `@NativeQuery` | Explicit SQL feels familiar | Complex dynamic queries become noisy and structurally hard to validate |
| `clickhouse-dsl` | Keeps ClickHouse syntax while improving guardrails, snapshots, and composability | Execution is still best delegated to existing tools such as `JdbcTemplate` |

What matters most here:

- `Compile-time safety`: move as many query mistakes as possible earlier.
- `Testability`: lock both the DSL object and the rendered SQL with snapshot-style checks.
- `Dynamic query flexibility`: compose conditions in POJOs instead of fragile string branches.

## Quick Example

This query counts events from adult users per user tag and ranks the tags within each country by event count. An event from a user with several tags counts once per tag, and tags with a single event are left out.

```java
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.*;

import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Table;

Table users = Table.of("analytics.users").as("u").finalTable();
Table events = Table.of("analytics.events").as("e");

var userId = users.column("id", Long.class);
var country = users.column("country", String.class);
var age = users.column("age", Integer.class);
var tags = users.arrayColumn("tags", String.class);
var eventUserId = events.column("user_id", Long.class);
var duration = events.column("duration_ms", Long.class);

var tag = ref("tag", String.class);
var eventCount = ref("event_count", Long.class);
var tagRank = ref("tag_rank", Long.class);

Query query = select(
        country,
        tag,
        count().as("event_count"),
        sum(duration).as("total_duration_ms"),
        rowNumber(window().partitionBy(country).orderBy(eventCount.desc(), tag.asc())).as("tag_rank")
    )
    .from(users)
    .innerJoin(events).on(userId, eventUserId)
    .arrayJoin(tags.as("tag"))
    .where(age.gte(18))
    .groupBy(country, tag)
    .having(eventCount.gt(1L))
    .orderBy(country.asc(), tagRank.asc())
    .limit(100)
    .settings(maxThreads(4), maxMemoryUsage(268_435_456L), useUncompressedCache(true))
    .build();

RenderedQuery rendered = renderValidatedQuery(query);
```

`render(query, RenderOptions.pretty())` prints the SQL below. `rendered.sql()` returns the same SQL on one line.

```sql
SELECT
  `u`.`country`,
  `tag`,
  count() AS `event_count`,
  sum(`e`.`duration_ms`) AS `total_duration_ms`,
  row_number() OVER (PARTITION BY `u`.`country` ORDER BY `event_count` DESC, `tag` ASC) AS `tag_rank`
FROM `analytics`.`users` AS `u` FINAL
INNER JOIN `analytics`.`events` AS `e` ON `u`.`id` = `e`.`user_id`
ARRAY JOIN
  `u`.`tags` AS `tag`
WHERE `u`.`age` >= ?
GROUP BY
  `u`.`country`,
  `tag`
HAVING `event_count` > ?
ORDER BY
  `u`.`country` ASC,
  `tag_rank` ASC
LIMIT ?
SETTINGS
  `max_threads` = ?,
  `max_memory_usage` = ?,
  `use_uncompressed_cache` = ?
```

Each `?` binds the next value of `rendered.parameters()`, which is `[18, 1, 100, 4, 268435456, 1]`.

Dynamic filter helpers, debug/pretty rendering, and more execution examples are documented in [`docs/guide.md`](./docs/guide.md).

## More Examples

For `WITH`, `UNION`, window functions, aggregate state workflows, `EXPLAIN`, and more realistic query shapes, use [`docs/guide.md`](./docs/guide.md) together with the sample tests under `samples/*`.

## Security

Pass external input only through `param(...)`, and use developer-defined constants for every argument that becomes SQL text. External input includes request parameters as well as user-editable configuration and values stored in a database.

| Argument | How it reaches the SQL | What you may pass |
|--------|------|------|
| Value of `param(...)` | Bound through a `?` placeholder | External input |
| Value of `literal(...)` | Inserted directly into the SQL, with strings escaped | Developer-defined constants |
| Name in `function(...)` and `aggregateFunction(...)` | Inserted directly into the SQL after a name format check | Developer-defined constants |
| Table, column, alias, and setting names | Inserted in backticks after an identifier format check | Developer-defined constants |

- Comparison methods that take a value directly, such as `column.eq(value)`, use `param(...)` internally.
- `literal(...)` accepts strings, characters, booleans, integer and floating-point types, `BigDecimal`, `BigInteger`, `Year`, `LocalDate`, `LocalDateTime`, and a `List` or `Set` of those values. It rejects any other type with `IllegalArgumentException`. For a `BigDecimal` with more than 15 significant digits or an integer beyond 64 bits, give the type with `decimal(...)`, `int256(...)`, or `uint256(...)`. The exact rule is in [`docs/guide.md`](./docs/guide.md#exact-numbers).
- Function names must match `[A-Za-z_][A-Za-z0-9_]*`.
- Name checks cover the format only. They do not decide whether a table or function may be used, so if external input has to select a name, map it to predefined constants.
- `ClickHouseDsl` has no method that accepts a raw SQL fragment. If you implement `Expression` yourself, however, the string returned by `render(...)` enters the SQL unchecked, so bind external input with `RenderContext.addParameter(...)`.
- `new RenderedQuery(sql, parameters)` is a trusted path. The SQL string goes to the execution layer unchecked, so build `sql` only from developer-defined text and pass external input through `parameters`.

For an example that selects a sort column from external input, see [`docs/guide.md`](./docs/guide.md#security). If you find a vulnerability, report it through the channel in [`SECURITY.md`](./SECURITY.md) instead of a public issue.

## AI Guides

If you want an AI agent to use this repository predictably, start here.

- [`skills/clickhouse-dsl/SKILL.md`](./skills/clickhouse-dsl/SKILL.md)
- [`docs/ai/CODEX.md`](./docs/ai/CODEX.md)
- [`docs/ai/CLAUDE.md`](./docs/ai/CLAUDE.md)
