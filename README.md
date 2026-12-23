<p align="center">
  <img src="./docs/assets/logo.svg" alt="clickhouse-dsl logo" width="320" />
</p>

<p align="center">
  <a href="./README.en.md">English README</a>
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
  문자열 조립 대신 구조화된 DSL과 validation으로 쿼리를 만들고, 최종적으로 안전한 SQL 문자열로 렌더링합니다.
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

0.1.6에서 올린다면 쿼리 결과가 달라지는 항목이 있으니 [업그레이드 안내](./docs/guide.md#upgrading-from-016)를 먼저 확인해 주세요.

`clickhouse-dsl`은 ClickHouse 쿼리를 Java 코드에서 더 안전하고 읽기 좋게 만들기 위한 typed Query DSL입니다.

현재 산출물은 `Java 17+`를 최소 실행 기준으로 합니다.

이 프로젝트는 직접 DB 실행까지 책임지는 프레임워크보다는, Java 코드에서 쿼리를 조립하고 검증한 뒤 안전한 SQL 문자열로 렌더링하는 데 집중합니다.

- ClickHouse 특화 문법을 Java 코드에서 자연스럽게 표현합니다.
- 가능한 범위의 실수를 compile-time guardrail로 끌어올립니다.
- 타입 시스템만으로 막기 어려운 규칙은 semantic analyzer로 검증합니다.
- POJO 중심, immutable 지향, 경량 구조를 유지합니다.
- placeholder 기반 렌더링으로 문자열 조립보다 덜 위험한 기본값을 제공합니다.

## Getting Started

현재는 Maven Central release 배포 기준으로 바로 사용할 수 있습니다.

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

로컬에서 먼저 상태를 확인하려면 아래 명령으로 충분합니다.

```bash
./gradlew test
./gradlew check
```

가장 먼저 기억할 사용 패턴은 아래 한 줄입니다.

- DSL은 `Query`를 만들고 검증/렌더링까지 담당합니다.
- 실제 실행은 `PreparedStatement`, `JdbcTemplate`, MyBatis 같은 기존 계층이 담당합니다.

가장 단순한 JDBC 실행 예제는 아래와 같습니다.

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

`JdbcTemplate`을 쓴다면 결국 같은 `RenderedQuery`를 넘기면 됩니다.

```java
RenderedQuery rendered = renderValidatedQuery(query);

jdbcTemplate.query(
    rendered.sql(),
    rendered.parameters().toArray(),
    rowMapper
);
```

MyBatis를 쓰는 경우에도 아이디어는 같습니다. DSL에서 `RenderedQuery`를 만들고, 기존 mapper/provider 계층에서 `sql()`과 `parameters()`를 소비하면 됩니다.

직접 실행할 때는 `prepareStatement` 뒤에 `statement.setEscapeProcessing(false)`를 호출하세요. 이유는 [`docs/guide.md`](./docs/guide.md#execution-boundary)에 있습니다.

Quick Start 외의 실행 패턴, dynamic filter helper, debug/pretty render 예시는 [`docs/guide.md`](./docs/guide.md)로 분리했습니다.

- [`docs/guide.md`](./docs/guide.md)
- [`docs/branding.md`](./docs/branding.md)
- [`docs/VERSIONING.md`](./docs/VERSIONING.md)
- [`docs/RELEASE.md`](./docs/RELEASE.md)

처음 보신다면 아래 순서로 읽는 것을 권장합니다.

1. 이 README의 `Quick Example`
2. [`ReadmeExampleTest.java`](./src/test/java/io/github/heonny/clickhousedsl/api/ReadmeExampleTest.java)
3. [`docs/guide.md`](./docs/guide.md)
4. `samples/basic`
5. `samples/advanced`
6. `samples/realworld`

## Current Scope

현재 지원하는 범위는 아래와 같습니다.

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
- window function (`rowNumber`, `sum(...).over(...)`)
- aggregate state helper (`sumState`, `sumMerge`)
- `EXPLAIN` query model과 raw explain text analyzer
- execution metrics POJO (`maxMemoryUsageBytes`, `usedThreads`)

아직 의도적으로 남겨둔 범위도 있습니다.

- 더 넓은 공식 execution integration (`RenderedQuery` 기반 executor 확장, `JdbcTemplate` 래퍼 등)
- 서버 연동 explain fetch
- benchmark runner
- 함수 타입 시스템의 전체 커버리지
- window frame 세부 문법

## Safe Usage

운영 코드에서는 아래 흐름을 권장합니다.

1. DSL로 `Query`를 만듭니다.
2. `validateOrThrow(query)` 또는 `renderValidated*` 경로를 사용합니다.
3. 렌더링된 SQL과 파라미터를 기존 실행 계층으로 넘깁니다.

실행 예제, dynamic filter helper, `debugSql()`, `maskedDebugSql()`, `RenderOptions.pretty()` 예시는 [`docs/guide.md`](./docs/guide.md)에서 모아 설명합니다.

반대로 아래 패턴은 피하는 편이 좋습니다.

- 외부 입력이 섞인 query를 `render(query)`만 호출하고 바로 실행하는 패턴
- 외부 입력을 `literal(...)`이나 함수, 테이블, 컬럼, alias, setting 이름에 넘기는 패턴
- `ValidationResult`를 무시하는 패턴
- 같은 setting 이름을 여러 번 넣는 패턴

추가로, DSL 객체의 내부 상태는 안정적으로 다루되 `param(...)`에 넘기는 값 자체까지 깊은 복사를 하지는 않습니다. 동시 사용이 필요한 값은 immutable 객체를 넘기거나 호출자 쪽에서 변경되지 않도록 다루는 편을 권장합니다.

현재 이 라이브러리의 중심 기능은 실행기보다 `typed DSL + validation + SQL rendering`입니다. 실제 실행은 `JdbcTemplate`, MyBatis, 또는 기존 사내 실행 계층에 맡기는 편을 권장합니다.

## Why Not JPA / JdbcTemplate / MyBatis

비슷한 선택지와 비교하면 이런 차이가 있습니다.

| Approach | 장점 | 한계 |
|--------|------|------|
| JPA / Criteria | 엔티티 중심 CRUD에는 익숙합니다 | ClickHouse 문법 충실도가 낮고 분석 쿼리 표현이 어색합니다 |
| JdbcTemplate + string SQL | 가장 직접적이고 빠릅니다 | 컴파일 안정성이 없고 동적 조건이 늘수록 문자열 조립이 빠르게 무너집니다 |
| MyBatis XML / `@NativeQuery` | SQL 자체는 명시적이라 익숙합니다 | 복잡한 동적 쿼리는 XML과 문자열 분기가 빠르게 지저분해집니다 |
| `clickhouse-dsl` | ClickHouse 문법을 유지하면서 guardrail, 테스트, 동적 조합성을 함께 챙길 수 있습니다 | 실행은 기존 도구와 조합해서 쓰는 편이 더 자연스럽습니다 |

특히 아래 세 가지를 중요하게 봅니다.

- `컴파일 안정성`: 가능한 범위의 실수를 컴파일 단계로 끌어올립니다.
- `테스트 용이성`: DSL 객체와 렌더링 SQL을 함께 고정할 수 있습니다.
- `동적쿼리 유연성`: 조건 조합이 복잡해질수록 문자열보다 POJO 조립이 훨씬 안정적입니다.

## Quick Example

성인 사용자의 이벤트를 사용자 태그별로 세고, 국가 안에서 이벤트가 많은 태그부터 순위를 매깁니다. 태그가 여러 개인 사용자의 이벤트는 태그마다 한 번씩 집계되고, 이벤트가 1건뿐인 태그는 제외됩니다.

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

`render(query, RenderOptions.pretty())`로 출력한 SQL은 아래와 같습니다. `rendered.sql()`은 같은 SQL을 한 줄로 반환합니다.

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

`?`에는 `rendered.parameters()`의 값 `[18, 1, 100, 4, 268435456, 1]`이 순서대로 바인딩됩니다.

dynamic filter helper, debug/pretty render, 추가 실행 예시는 [`docs/guide.md`](./docs/guide.md)에서 이어서 볼 수 있습니다.

## More Examples

`WITH`, `UNION`, window function, aggregate state, `EXPLAIN`, 실전형 샘플은 README보다 [`docs/guide.md`](./docs/guide.md)와 `samples/*` 테스트에서 보는 편이 더 좋습니다.

대표적으로 아래를 참고하시면 됩니다.

- [`src/test/java/io/github/heonny/clickhousedsl/samples/basic`](./src/test/java/io/github/heonny/clickhousedsl/samples/basic)
- [`src/test/java/io/github/heonny/clickhousedsl/samples/advanced`](./src/test/java/io/github/heonny/clickhousedsl/samples/advanced)
- [`src/test/java/io/github/heonny/clickhousedsl/samples/realworld`](./src/test/java/io/github/heonny/clickhousedsl/samples/realworld)

## Security

외부 입력은 `param(...)`으로만 넘기고, SQL 텍스트가 되는 인자에는 개발자가 정한 상수를 사용합니다. 외부 입력에는 요청 파라미터뿐 아니라 사용자가 바꿀 수 있는 설정값이나 DB에 저장된 값도 포함됩니다.

| 인자 | SQL에 반영되는 방식 | 넘길 수 있는 값 |
|------|---------------------|-----------------|
| `param(...)`의 값 | placeholder `?`로 바인딩 | 외부 입력 |
| `literal(...)`의 값 | SQL에 직접 삽입, 문자열은 이스케이프 | 개발자가 정한 상수 |
| `function(...)`, `aggregateFunction(...)`의 이름 | 이름 형식을 검증한 뒤 SQL에 직접 삽입 | 개발자가 정한 상수 |
| 테이블, 컬럼, alias, setting 이름 | 식별자 형식을 검증한 뒤 백틱으로 감싸 삽입 | 개발자가 정한 상수 |

- `column.eq(value)`처럼 값을 바로 받는 비교 메서드도 내부에서 `param(...)`을 사용합니다.
- `literal(...)`은 문자열, 문자, 불리언, 정수형과 실수형, `BigDecimal`, `BigInteger`, `Year`, `LocalDate`, `LocalDateTime`과 이 값들의 `List`, `Set`을 받습니다. 유효 숫자가 15자리를 넘는 `BigDecimal`이나 64비트를 벗어난 정수는 `decimal(...)`, `int256(...)`, `uint256(...)`으로 타입을 지정합니다. 자세한 기준은 [`docs/guide.md`](./docs/guide.md#exact-numbers)에 있습니다. 그 밖의 타입은 `IllegalArgumentException`으로 거부합니다.
- 함수 이름은 `[A-Za-z_][A-Za-z0-9_]*` 패턴만 허용합니다.
- 이름 검증은 형식만 확인합니다. 해당 테이블이나 함수를 사용해도 되는지는 판단하지 않으므로, 외부 입력으로 이름을 골라야 한다면 미리 정한 상수에 매핑해 주세요.
- `ClickHouseDsl`은 raw SQL 조각을 받는 메서드를 제공하지 않습니다. 다만 `Expression`을 직접 구현하면 `render(...)`가 반환한 문자열이 검증 없이 SQL에 들어가므로, 외부 입력은 `RenderContext.addParameter(...)`로 바인딩해야 합니다.
- `new RenderedQuery(sql, parameters)`는 신뢰된 입력 경로입니다. SQL 문자열을 검사하지 않고 그대로 실행 계층에 넘기므로, `sql`에는 개발자가 정한 문자열만 넣고 외부 입력은 `parameters`로 전달해야 합니다.

외부 입력으로 정렬 컬럼을 고르는 예시는 [`docs/guide.md`](./docs/guide.md#security)에 있습니다. 취약점을 발견하면 공개 이슈 대신 [`SECURITY.md`](./SECURITY.md)의 경로로 알려 주세요.

## Development

```bash
./gradlew test
./gradlew check
```

실전 적용 전 검증 순서와 릴리즈 절차는 아래 문서를 참고해 주세요.

- [`docs/guide.md`](./docs/guide.md)
- [`docs/VERSIONING.md`](./docs/VERSIONING.md)
- [`docs/RELEASE.md`](./docs/RELEASE.md)

## AI Guides

AI가 이 저장소를 일관된 방식으로 사용하도록 안내하는 문서입니다.

- [`skills/clickhouse-dsl/SKILL.md`](./skills/clickhouse-dsl/SKILL.md)
- [`docs/ai/CODEX.md`](./docs/ai/CODEX.md)
- [`docs/ai/CLAUDE.md`](./docs/ai/CLAUDE.md)
