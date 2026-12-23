# Guide

이 문서는 README보다 한 단계 더 깊게 이 프로젝트를 이해하고 싶을 때 참고하는 안내서입니다.

## Sample Catalog

복잡한 샘플은 [`../src/test/java/io/github/heonny/clickhousedsl/samples`](../src/test/java/io/github/heonny/clickhousedsl/samples) 아래를 카탈로그처럼 관리합니다.

의도는 두 가지입니다.

1. README의 대표 예제는 짧고 선명하게 유지합니다.
2. 실제 복잡도에 가까운 조회와 집계 케이스는 샘플 테스트로 축적합니다.

샘플 작성 원칙은 아래와 같습니다.

- 회사 쿼리에서는 구조만 차용하고 이름은 모두 중립화합니다.
- 절대 경로, 사내 스키마, 내부 서비스명은 넣지 않습니다.
- 동일 SQL 렌더링 또는 동일한 논리 구조를 테스트로 고정합니다.

### basic

- `SampleAggregationQueriesTest`
  - 집계 + alias + 함수 중첩
- `DynamicQuerySamplesTest`
  - 조건 유무에 따라 달라지는 동적 조회

### advanced

- `WithUnionSamplesTest`
  - CTE + `UNION ALL`
- `WindowFunctionSamplesTest`
  - window function
- `AggregateStateSamplesTest`
  - state merge 계열
- `ExplainSamplesTest`
  - `EXPLAIN PLAN` 렌더링과 raw explain 분석

### realworld

- `RefinedCompanyStyleSamplesTest`
  - 실무 쿼리 구조를 정제한 공개용 샘플

## Usage Patterns

README에는 Quick Start만 남기고, 실제 사용 패턴 예시는 이 문서로 모읍니다.

### Execution Boundary

기본 원칙은 단순합니다.

1. DSL에서 `Query`를 만든다.
2. `validateOrThrow(...)` 또는 `renderValidated*` 경로로 검증하고 렌더링한다.
3. 실행은 기존 `PreparedStatement`, `JdbcTemplate`, MyBatis, 또는 사내 실행 계층에 맡긴다.

JDBC 예시는 아래와 같습니다.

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

`JdbcTemplate`은 결국 같은 `RenderedQuery`를 넘기면 됩니다.

```java
RenderedQuery rendered = renderValidatedQuery(query);

jdbcTemplate.query(
    rendered.sql(),
    rendered.parameters().toArray(),
    rowMapper
);
```

MyBatis도 같은 아이디어입니다. DSL은 `RenderedQuery`까지만 만들고, 기존 mapper/provider 계층이 `sql()`과 `parameters()`를 소비합니다.

렌더링한 SQL을 직접 실행한다면 위 예시처럼 `prepareStatement` 뒤에 `statement.setEscapeProcessing(false)`를 호출하세요. clickhouse-jdbc 0.9.9는 문자열 값 안의 `{fn ...}`를 JDBC escape로 해석해 값을 바꿉니다. 0.11.3에서는 바뀌지 않습니다. 라이브러리의 JDBC 실행기는 이 설정을 직접 적용합니다.

### Exact Numbers

ClickHouse는 SQL에 적힌 큰 수를 `Float64`로 읽습니다. 그래서 `param(...)`과 `literal(...)`은 이 과정에서 값이 달라질 수 있는 `BigDecimal`과 `BigInteger`를 거부합니다. 소수 자리 없이 표현한 64비트 범위의 정수는 받습니다. 그 밖의 수는 유효 숫자가 15자리 이하이고 `Float64`로 바꿔도 값이 그대로일 때 받습니다. `0.1`과 `1000.00`은 받고, `1E+23`과 `12345678901234567.00`은 거부합니다. 거부되는 수는 아래 메서드로 타입을 지정합니다.

| Java | SQL |
|------|-----|
| `decimal(value, 38, 2)` | `CAST(? AS Decimal(38, 2))` |
| `int256(value)` | `CAST(? AS Int256)` |
| `uint256(value)` | `CAST(? AS UInt256)` |

`decimal(...)`에는 비교할 컬럼의 precision과 scale을 넘깁니다. 이 값에는 ClickHouse의 Decimal 산술 규칙이 적용되어, 나눗셈 결과는 왼쪽 값의 scale로 잘립니다. scale이 서로 다른 나머지 연산은 서버가 틀린 값을 반환하므로 피합니다.

받는 수도 `Decimal` 컬럼과는 `Float64`로 비교됩니다. 컬럼의 자릿수가 `Float64`의 정밀도를 넘으면 `=`가 다른 값을 같다고 하거나 같은 값을 다르다고 할 수 있으므로, 이때도 `decimal(...)`을 사용합니다. `Int128`과 `UInt256` 컬럼에는 이 문제가 없습니다.

| 컬럼과 저장된 값 | 비교하는 값 | `=`의 결과 |
|---|---|---|
| `Decimal(38, 0)`, `100000000000000000001` | `BigInteger.TEN.pow(20)` | 일치 |
| `Decimal(38, 10)`, `123456789012345` | `new BigDecimal("123456789012345.000")` | 불일치 |
| `Decimal(38, 18)`, `598.39` | `new BigDecimal("598.39")` | 불일치 |

`Column<BigDecimal> amount`와 거부된 `BigDecimal value`가 있을 때 고르는 방법은 두 가지입니다.

- **모든 자릿수가 필요할 때:** `amount.eq(decimal(value, 38, 2))`로 정확한 값을 넘깁니다.
- **반올림해도 되고 정수부가 15자리 이하일 때:** `amount.gt(value.round(new MathContext(15)))`로 자릿수를 줄입니다. 정수부가 더 길면 반올림한 값도 거부될 수 있으므로 `decimal(...)`을 사용합니다.

### Dynamic Filters

null-safe 조건 조합이 필요하면 `allOf(...)`, `anyOf(...)`, `whereIfPresent(...)`를 함께 쓰는 편이 좋습니다.

```java
Query query = select(sessionId, country, duration)
    .from(sessions)
    .whereIfPresent(allOf(
        appId.eq(param(7L, Long.class)),
        duration.gt(param(1000L, Long.class)),
        countryCode != null ? country.eq(param(countryCode, String.class)) : null
    ))
    .orderBy(duration.desc(), sessionId.asc())
    .limit(20)
    .build();
```

`allOf(...)`와 `anyOf(...)`는 `null`을 건너뛰고, 최종적으로 남는 조건이 없으면 `null`을 반환합니다.

### Debug And Pretty Rendering

파라미터를 치환한 SQL 문자열을 두 가지로 볼 수 있습니다.

```java
String debugSql = rendered.debugSql();
String logSql = rendered.maskedDebugSql();
```

`debugSql()`에는 파라미터 값이 그대로 들어가므로 로컬 디버깅에만 사용합니다. 로그에는 모든 파라미터 값을 `***`로 가리는 `maskedDebugSql()`을 남깁니다. `literal(...)`로 넣은 값은 가려지지 않으므로 민감한 값은 `param(...)`으로 넘겨야 합니다.

두 문자열은 실행용이 아닙니다. 실제 실행은 계속 `rendered.sql()` + `rendered.parameters()` 경로를 사용해야 합니다.

가독성이 중요한 로그나 테스트 snapshot에서는 pretty render를 opt-in으로 사용할 수 있습니다.

```java
import io.github.heonny.clickhousedsl.render.RenderOptions;

String prettySql = render(query, RenderOptions.pretty());
```

이 옵션은 출력 포맷만 바꾸며, 실행 경로는 여전히 compact SQL + ordered parameters 입니다.

### Aliases

`as(...)`로 만든 식은 어느 절에서 쓰든 그 자리에 `식 AS alias`로 렌더링됩니다. 비교, 산술, 논리 연산의 피연산자에는 괄호가 붙습니다. 같은 식을 여러 번 정의해도 ClickHouse는 하나로 취급하므로, 같은 객체를 `SELECT`와 `WHERE`에 함께 쓸 수 있습니다. 아래에서 `amount`는 `price.as("amount")`입니다.

| Java | SQL |
|------|-----|
| `select(amount)` | ``SELECT `o`.`price` AS `amount` `` |
| `where(amount.gt(20))` | ``WHERE (`o`.`price` AS `amount`) > ?`` |
| `where(ref("amount", Integer.class).gt(20))` | ``WHERE `amount` > ?`` |

- alias는 정의한 자리와 관계없이 같은 `SELECT` 전체에서 `ref(...)`로 읽을 수 있습니다. CTE와 UNION 분기는 각자의 alias를 가지며, 바깥 쿼리는 CTE의 alias를 CTE의 컬럼으로 읽습니다. 단, `ARRAY JOIN` 안에서만 정의한 alias는 JOIN 조건에서 읽을 수 없습니다.
- 한 `SELECT`에서 한 이름에는 하나의 식만 붙입니다. 서로 다른 식을 붙이면 서버가 Code 179로 거부합니다.
- alias가 컬럼과 이름이 같으면 `ref(...)`는 alias를 읽습니다. 서버 설정 `prefer_column_name_to_alias`를 켜면 컬럼을 읽습니다. 항상 컬럼이 필요하면 `table.column(...)`을 사용합니다.
- `ARRAY JOIN` 항목에 붙인 alias는 배열의 원소를 가리킵니다. 원소는 `ref(...)`로 읽습니다. 같은 `as(...)` 객체를 다른 절에 쓰면 원소가 아니라 배열 전체를 뜻합니다. 이 이름은 다른 식에 다시 붙이지 않습니다. 서버가 거부하지 않고, `ref(...)`가 원소 대신 그 식을 읽습니다.
- 집계 함수의 alias는 `WHERE`와 `PREWHERE`에서 쓸 수 없습니다. `HAVING`에서 사용합니다. 윈도 함수의 alias는 `HAVING`에서도 쓸 수 없으므로, CTE에서 계산한 뒤 바깥 쿼리에서 거릅니다.

## Validation Philosophy

기본 원칙은 단순합니다. compile-time으로 최대한 잡되, 그 범위를 과장하지 않습니다.

현재 DSL과 analyzer가 집중하는 범위는 아래와 같습니다.

- DSL 단계 순서 제약
- join key 타입 mismatch의 많은 경우
- aggregate / group-by 일부 가드
- `ARRAY JOIN` 입력 타입 검증
- `UNION` 컬럼 수와 타입 위치 검증
- aggregate와 window misuse 검증

semantic analyzer가 주로 맡는 부분은 아래와 같습니다.

- 복잡한 aggregate legality
- alias scope
- ClickHouse 함수 타입 규칙의 나머지
- 더 깊은 semantic edge case

## Security

외부 입력은 `param(...)`으로만 넘기고, SQL 텍스트가 되는 인자에는 개발자가 정한 상수를 사용합니다. 외부 입력에는 요청 파라미터뿐 아니라 사용자가 바꿀 수 있는 설정값이나 DB에 저장된 값도 포함됩니다.

| 인자 | SQL에 반영되는 방식 | 넘길 수 있는 값 |
|------|---------------------|-----------------|
| `param(...)`의 값 | placeholder `?`로 바인딩 | 외부 입력 |
| `literal(...)`의 값 | SQL에 직접 삽입, 문자열은 이스케이프 | 개발자가 정한 상수 |
| `function(...)`, `aggregateFunction(...)`의 이름 | 이름 형식을 검증한 뒤 SQL에 직접 삽입 | 개발자가 정한 상수 |
| 테이블, 컬럼, alias, setting 이름 | 식별자 형식을 검증한 뒤 백틱으로 감싸 삽입 | 개발자가 정한 상수 |

- `column.eq(value)`처럼 값을 바로 받는 비교 메서드도 내부에서 `param(...)`을 사용합니다.
- `literal(...)`은 문자열, 문자, 불리언, 정수형과 실수형, `BigDecimal`, `BigInteger`, `Year`, `LocalDate`, `LocalDateTime`과 이 값들의 `List`, `Set`을 받습니다. 그 밖의 타입은 `IllegalArgumentException`으로 거부합니다. `List`와 `Set`은 배열로 렌더링합니다. `LocalDateTime`은 `toDateTime64('2026-04-01 11:00:00.5', 9)`처럼 소수 초까지 렌더링하며, ClickHouse는 이 값을 세션 시간대로 읽습니다. `param(...)`도 같은 형태를 사용하므로 두 방식이 같은 행을 고릅니다.
- 함수 이름은 `[A-Za-z_][A-Za-z0-9_]*` 패턴만 허용합니다.
- 이름 검증은 형식만 확인합니다. 해당 테이블이나 함수를 사용해도 되는지는 판단하지 않으므로, 외부 입력으로 이름을 골라야 한다면 아래 예시처럼 미리 정한 상수에 매핑해 주세요.
- `ClickHouseDsl`은 raw SQL 조각을 받는 메서드를 제공하지 않습니다. 다만 `Expression`을 직접 구현하면 `render(...)`가 반환한 문자열이 검증 없이 SQL에 들어가므로, 외부 입력은 `RenderContext.addParameter(...)`로 바인딩해야 합니다.
- `new RenderedQuery(sql, parameters)`는 신뢰된 입력 경로입니다. SQL 문자열을 검사하지 않고 그대로 실행 계층에 넘기므로, `sql`에는 개발자가 정한 문자열만 넣고 외부 입력은 `parameters`로 전달해야 합니다. 시각은 `toDateTime64(?, 9)`와 문자열로 전달합니다. JDBC 실행기는 `LocalDateTime`과 `Timestamp` 파라미터를 거부합니다.
- semantic validation은 쿼리 구조를 검사합니다. `renderValidatedQuery(...)`를 사용하더라도 위 기준은 그대로 지켜야 합니다.

아래 예시에서 `requestedCountry`와 `requestedSort`는 외부 입력입니다. 국가 값은 `param(...)`으로 바인딩하고, 정렬 기준은 미리 정한 컬럼 중에서 고릅니다. 반올림 자릿수처럼 코드에 고정된 값에만 `literal(...)`을 사용합니다.

```java
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.*;

import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Sort;
import io.github.heonny.clickhousedsl.model.Table;

Table sessions = Table.of("user_sessions").as("s");
var sessionId = sessions.column("session_id", String.class);
var country = sessions.column("country", String.class);
var duration = sessions.column("duration_ms", Long.class);

Sort sort = switch (requestedSort) {
    case "session" -> sessionId.asc();
    case "duration" -> duration.desc();
    default -> throw new IllegalArgumentException("Unsupported sort key");
};

Query query = select(
        sessionId,
        function("round", Double.class,
            divide(duration, literal(1000, Integer.class)),
            literal(1, Integer.class)
        ).as("duration_seconds")
    )
    .from(sessions)
    .where(country.eq(param(requestedCountry, String.class)))
    .orderBy(sort)
    .build();

RenderedQuery rendered = renderValidatedQuery(query);
```

취약점을 발견하면 공개 이슈 대신 [`../SECURITY.md`](../SECURITY.md)의 경로로 알려 주세요.

## Upgrading From 0.1.6

0.1.6에서 0.2.0으로 올릴 때 쿼리 결과나 코드가 달라지는 항목입니다. 필요한 부분부터 확인해 주세요.

- [결과가 달라지는 쿼리](#결과가-달라지는-쿼리): 코드가 그대로여도 고르는 행이나 값이 바뀔 수 있습니다.
- [고쳐야 하는 코드](#고쳐야-하는-코드): 예외가 발생하거나 컴파일되지 않을 수 있습니다.
- [문자열만 달라지는 출력](#문자열만-달라지는-출력): SQL이나 `debugSql()`을 문자열로 비교하는 테스트에만 영향을 줍니다.
- [알아 둘 서버 동작](#알아-둘-서버-동작): 0.1.6과 같지만 결과를 오해하기 쉬운 ClickHouse의 동작입니다.

### 결과가 달라지는 쿼리

**`union()`은 항상 중복을 제거합니다.** 서버의 `union_default_mode`가 `ALL`이면 0.1.6에서는 중복 행이 남았습니다. 중복 행이 필요하면 `unionAll()`로 바꿉니다.

| | 0.1.6 | 0.2.0 |
|---|---|---|
| `a.union(b)`의 SQL | `A UNION B` | `A UNION DISTINCT B` |
| 중복 행을 유지하는 코드 | `a.union(b)`와 `union_default_mode=ALL` | `a.unionAll(b)` |

**`SETTINGS`는 UNION의 모든 분기에 적용됩니다.** 0.1.6에서는 첫 쿼리의 설정이 첫 `SELECT`에만 적용됐습니다. 이제 `unionAll(...)`에 넘기는 쿼리에는 설정을 둘 수 없고, 렌더링할 때 예외가 발생합니다.

| | 0.1.6 | 0.2.0 |
|---|---|---|
| 첫 쿼리에 둔 설정의 SQL | `A SETTINGS ... UNION ALL B` | `A UNION ALL B SETTINGS ...` |
| 전체에 설정을 거는 코드 | `select(x).from(a).unionAll(select(x).from(b).settings(maxThreads(4)).build())` | `select(x).from(a).settings(maxThreads(4)).unionAll(select(x).from(b).build())` |

**CTE와 UNION 분기 안의 `WITH`와 `UNION`도 렌더링됩니다.** 0.1.6에서는 안쪽 쿼리의 `WITH`와 `UNION`이 SQL에서 빠졌습니다.

| | 0.1.6 | 0.2.0 |
|---|---|---|
| `with("ids", a.unionAll(b))` | `WITH ids AS (A)` | `WITH ids AS (A UNION ALL B)` |
| `a.unionAll(b.union(c))` | `A UNION ALL B` | `A UNION ALL (B UNION DISTINCT C)` |

**산술식과 비교식은 Java 코드의 묶음을 유지합니다.** 0.1.6의 결과에 맞춰 순서를 바꿔 둔 식이 있다면 원래 의도대로 되돌립니다.

| Java | 0.1.6 | 0.2.0 |
|---|---|---|
| `divide(a, divide(b, c))` | `a / b / c` | `(a / (b / c))` |
| `flag.eq(a.eq(b))` | `flag = a = b` | `flag = (a = b)` |
| `.on(a.eq(b), c.eq(d))` | `ON a = b = c = d` | `ON a = b = (c = d)` |

**연산에 넣은 alias는 `as(...)`를 부른 식만 가리킵니다.** 0.1.6에서는 alias에 괄호가 없어, 서버가 같은 괄호 안에서 alias 앞에 있는 식 전체에 이름을 붙였습니다. 그래서 첫 번째가 아닌 피연산자나 조건에 alias를 붙인 쿼리는 이름의 뜻이나 고르는 행이 달라집니다. 연산 전체에 이름을 붙이려면 바깥에서 `as(...)`를 부릅니다.

| Java | 0.1.6 | 0.2.0 |
|---|---|---|
| `divide(a, b.as("n"))` | `a / b AS n`, `n`은 나눗셈 결과 | `(a / (b AS n))`, `n`은 `b` |
| `a.eq(b.as("n"))` | `a = b AS n`, `n`은 비교 결과 | `a = (b AS n)`, `n`은 `b` |
| `allOf(p, v.as("n").gt(15))` | `(p AND v AS n > 15)`, `p AND v`의 결과를 15와 비교 | `(p AND (v AS n) > 15)`, `v`를 15와 비교 |
| `anyOf(p, q.as("x"))` | `(p OR q AS x)`, `x`는 `p OR q` | `(p OR (q AS x))`, `x`는 `q` |

나눗셈 결과에 이름을 붙이려면 `divide(a, b.as("n"))`를 `divide(a, b).as("n")`으로 바꿉니다.

**날짜 리터럴은 따옴표로 감쌉니다.** 0.1.6에서는 날짜가 뺄셈식으로 계산됐습니다. 이를 피하려고 문자열로 바꿔 넘기던 코드는 날짜 타입을 그대로 넘겨도 됩니다.

| | 0.1.6 | 0.2.0 |
|---|---|---|
| `literal(LocalDate.of(2026, 4, 1), LocalDate.class)`의 SQL | `2026-04-01` | `'2026-04-01'` |
| 날짜를 넘기는 코드 | `literal("2026-04-01", String.class)` | `literal(LocalDate.of(2026, 4, 1), LocalDate.class)` |

**`LocalDateTime`과 `Timestamp`는 적힌 시각 그대로 세션 시간대로 읽습니다.** 세션 시간대를 정하지 않았다면 서버 시간대입니다. 0.1.6의 `param(LocalDateTime)`은 JVM 시간대를 기준으로 변환했으므로, JVM과 서버의 시간대가 다르면 고르는 행이 달라집니다. 시간대 차이를 보정하던 코드는 제거합니다.

| Java | 0.1.6 | 0.2.0 |
|---|---|---|
| `param(LocalDateTime)` | `?`, JVM 시간대로 변환 | `toDateTime64(?, 9)` |
| `literal(LocalDateTime)` | 따옴표가 없어 서버가 거부 | `toDateTime64('2026-04-01 11:00:00.5', 9)` |
| `param(Timestamp)` | `?`, 컬럼의 시간대로 읽고 컬럼 정밀도로 자름 | `toDateTime64(?, 9)`, 소수 초까지 비교 |

컬럼에 시간대가 지정되어 있어도 값은 세션 시간대로 읽습니다. 예를 들어 서버 시간대가 UTC이고 컬럼 `at`이 `DateTime('Asia/Seoul')`이면, `LocalDateTime` 11:00은 서울 시각 20:00에 저장된 행과 일치합니다. 서울 시각 11:00의 행을 찾으려면 아래 두 방법 중 하나를 사용합니다.

| 방법 | 코드 |
|---|---|
| 순간으로 바꿔 비교 | `table.column("at", Instant.class).eq(value.atZone(ZoneId.of("Asia/Seoul")).toInstant())` |
| 쿼리의 세션 시간대를 지정 | `settings(Setting.of("session_timezone", "Asia/Seoul"))` |

`session_timezone`은 쿼리에 있는 다른 시각에도 적용됩니다.

서머타임으로 건너뛴 시각은 Java가 아니라 서버의 규칙으로 해석됩니다. 뉴욕 시간대의 `2026-03-08 02:30`은 0.1.6에서 07:30 UTC였고 이제 06:30 UTC입니다. `java.sql.Time`의 밀리초도 이제 유지됩니다.

**문자열 리터럴은 Java 값 그대로 서버에 전달됩니다.** 넘기기 전에 직접 이스케이프하던 코드는 제거합니다.

| | 0.1.6 | 0.2.0 |
|---|---|---|
| 문자열을 넘기는 코드 | `literal(escape(text), String.class)` | `literal(text, String.class)` |

**`ExplainAnalyzer`는 실행 계획의 단계 이름만 읽습니다.** 0.1.6에서는 출력 어디에든 `join`이나 `filter`가 있으면 해당 단계가 있다고 판단했습니다. 이제 각 줄의 시작만 읽으므로 테이블과 컬럼 이름, `ARRAY JOIN`은 세지 않습니다. `PREWHERE`가 있으면 필터도 있는 것으로 보고, `ReadFromMergeTree`는 저장소 읽기로 봅니다.

| 실행 계획의 줄 | 0.1.6 | 0.2.0 |
|---|---|---|
| `ArrayJoin (ARRAY JOIN)` | join 있음 | join 없음 |
| `ReadFromMergeTree (default.join_log)` | join 있음, 저장소 읽기 없음 | join 없음, 저장소 읽기 있음 |

### 고쳐야 하는 코드

**`union(...)`과 `unionAll(...)` 뒤에는 `with`, `settings`, `union`, `unionAll`, `build`만 부를 수 있습니다.** 다른 절은 첫 `SELECT`에만 적용되므로 `IllegalStateException`이 발생합니다. `whereIfPresent(null)`처럼 조건이 없는 호출도 같습니다. 첫 `SELECT`에 적용할 절은 UNION보다 먼저 부르고, 합친 결과를 정렬하거나 제한하려면 UNION을 CTE로 감쌉니다.

| | 0.1.6 | 0.2.0 |
|---|---|---|
| 첫 `SELECT`만 제한 | `select(x).from(a).unionAll(b).limit(10)` | `select(x).from(a).limit(10).unionAll(b)` |
| 합친 결과를 제한 | 지원하지 않음 | `select(y).with(with("rows", union)).from(rows).limit(10)` |

**검증이 CTE와 UNION 분기에도 적용됩니다.** `renderValidated*`와 `validateOrThrow(...)`는 안쪽 쿼리의 오류도 보고하고, 아래 코드를 새로 사용합니다.

| 코드 | 거부하는 쿼리 | 고치는 방법 |
|---|---|---|
| `NESTED_AGGREGATE` | `sum(count())`처럼 집계 안에 집계가 있는 쿼리 | 안쪽 집계를 CTE에서 계산합니다 |
| `CTE_SETTING_NOT_APPLIED` | CTE에 `max_memory_usage` 같은 자원 제한을 둔 쿼리 | 가장 바깥 쿼리의 `settings(...)`로 옮깁니다 |
| `ALIAS_REDEFINED` | 한 `SELECT`에서 한 이름에 서로 다른 식을 붙인 쿼리 | 식마다 다른 alias를 사용합니다 |
| `UNION_BRANCH_SETTINGS_NOT_ALLOWED` | UNION에 넘긴 쿼리에 `SETTINGS`가 있는 쿼리 | 첫 쿼리의 `settings(...)`로 옮깁니다 |
| `SAMPLE_RATIO_OUT_OF_RANGE`, `LIMIT_OUT_OF_RANGE` | `new Query(...)`로 만든, 범위를 벗어난 `SAMPLE`이나 `LIMIT` | `SAMPLE`은 0보다 크고 1 이하, `LIMIT`은 1 이상으로 지정합니다 |
| `EXPRESSION_TOO_DEEP`, `QUERY_NESTING_TOO_DEEP`, `QUERY_TOO_LARGE` | 1,000단계를 넘는 식, 100단계를 넘는 중첩 쿼리, 노드 1,000,000개를 넘는 쿼리 | 조건을 `allOf(...)`나 `anyOf(...)`로 한 번에 묶습니다 |

`GROUP BY` 없는 `HAVING`은 이제 통과하므로 `HAVING_REQUIRES_GROUP_BY`는 더 이상 보고되지 않습니다. 이 코드를 기다리는 분기는 제거합니다.

**`JdbcRenderedQueryExecutor`는 직접 만든 `RenderedQuery`의 파라미터도 검사합니다.** `param(...)`이 받지 않는 타입이면 실행하기 전에 `IllegalArgumentException`이 발생합니다. `LocalDateTime`과 `Timestamp`도 거부하므로 SQL에 `toDateTime64(?, 9)`를 쓰고 문자열을 넘깁니다.

| 0.1.6 | 0.2.0 |
|---|---|
| `new RenderedQuery("SELECT ... WHERE status = ?", List.of(Status.ACTIVE))` | `new RenderedQuery("SELECT ... WHERE status = ?", List.of(Status.ACTIVE.name()))` |

**`literal(...)`과 `param(...)`은 정해진 타입만 받습니다.** 다른 타입을 넘기면 식을 만들 때 `IllegalArgumentException`이 발생합니다.

| 메서드 | 받는 타입 |
|---|---|
| `literal(...)` | `null`, 문자열, 문자, 불리언, 정수형과 실수형, `BigDecimal`, `BigInteger`, `Year`, `LocalDate`, `LocalDateTime`, 이 값들의 `List`와 `Set` |
| `param(...)` | `null`, 문자열, 불리언, 정수형과 실수형, `BigDecimal`, `BigInteger`, `UUID`, `Year`, `LocalDate`, `LocalTime`, `LocalDateTime`, `Instant`, `OffsetDateTime`, `ZonedDateTime`, `Duration`, `java.sql`의 `Date`, `Time`, `Timestamp`, `Inet4Address`, `Inet6Address`, 이 값들의 `List`, `Set`, 배열. `char[]`는 제외 |

목록과 배열은 100단계까지 중첩할 수 있고 원소는 모두 합해 1,000,000개까지입니다. 같은 목록을 여러 번 담으면 담은 횟수만큼 셉니다. `byte[]`와 `int[]` 같은 primitive 배열의 원소는 세지 않고, 같은 배열을 다시 담을 때만 셉니다. `LocalDateTime`이나 `Timestamp`가 든 목록에는 다른 타입을 섞을 수 없습니다.

enum은 이름을, 문자는 문자열을 넘깁니다. `Setting.of(...)`의 값은 문자열, 불리언, 숫자만 받습니다. `BinaryArithmeticExpression`의 연산자는 `+`, `-`, `*`, `/`, `%`만 받고, 테이블과 컬럼 이름은 점으로 끝날 수 없습니다.

| | 0.1.6 | 0.2.0 |
|---|---|---|
| enum | `param(Status.ACTIVE, Status.class)` | `param(Status.ACTIVE.name(), String.class)` |
| 문자 | `param('x', Character.class)` | `param("x", String.class)` |

**서버에 그대로 전달할 수 없는 값은 거부합니다.** 아래 값은 `IllegalArgumentException`이 발생합니다. 숫자를 거부하는 기준과 고르는 방법은 [Exact Numbers](#exact-numbers)에 있습니다.

| 거부하는 값 | 0.1.6 | 0.2.0 |
|---|---|---|
| 유효 숫자가 15자리를 넘는 `BigDecimal`. 소수 자리 없이 표현한 64비트 정수는 제외 | `amount.eq(new BigDecimal("12345678901234567.89"))` | `amount.eq(decimal(new BigDecimal("12345678901234567.89"), 38, 2))` |
| 위와 같음, 반올림해도 될 때 | `amount.gt(new BigDecimal("1234567890123.4567"))` | `amount.gt(new BigDecimal("1234567890123.4567").round(new MathContext(15)))` |
| `Float64`가 정확히 담지 못하는 64비트 밖의 `BigDecimal` | `amount.gt(new BigDecimal("1E+23"))` | `amount.gt(decimal(new BigDecimal("1E+23"), 38, 0))` |
| 64비트를 벗어나고 유효 숫자가 15자리를 넘거나 `Float64`가 정확히 담지 못하는 `BigInteger` | `total.eq(new BigInteger("18446744073709551617"))` | `total.eq(int256(new BigInteger("18446744073709551617")))` |
| `1677-09-21`부터 `2262-04-11`까지를 벗어난 `Instant`, `OffsetDateTime`, `ZonedDateTime` | 다른 시각으로 전달됨 | 범위 안의 값을 넘깁니다 |
| `1900-01-01`부터 `2299-12-31`까지를 벗어난 `LocalDateTime`, `Timestamp` | 다른 시각으로 전달될 수 있음 | 범위 안의 값을 넘깁니다. `2262-04-11` 뒤의 시각은 소수 초를 8자리까지만 씁니다 |
| 연도가 0부터 9999까지를 벗어난 `LocalDate`, `java.sql.Date` | 받음 | 범위 안의 값을 넘깁니다 |
| 짝이 맞지 않는 surrogate가 있는 문자열 | 다른 문자로 전달됨 | 올바른 유니코드 문자열을 넘깁니다 |

**파라미터가 있는 집계 함수는 `FunctionExpression.parametricAggregate(...)`로 만듭니다.** 함수 이름에는 영문자, 숫자, 밑줄만 쓸 수 있습니다.

| 0.1.6 | 0.2.0 |
|---|---|
| `aggregateFunction("quantile(0.95)", Double.class, duration)` | `FunctionExpression.parametricAggregate("quantile", List.of(0.95), Double.class, duration)` |

**실행기는 SQL에 적힌 JDBC escape 문법을 해석하지 않습니다.** 직접 만든 `RenderedQuery`를 `JdbcRenderedQueryExecutor`로 실행할 때 `{fn ...}`, `{d ...}`, `{ts ...}`가 있으면 서버가 Code 62로 거부합니다. ClickHouse 문법으로 바꿉니다.

| 0.1.6 | 0.2.0 |
|---|---|
| `new RenderedQuery("SELECT {fn upper(name)} FROM users", List.of())` | `new RenderedQuery("SELECT upper(name) FROM users", List.of())` |
| `{d '2026-04-01'}` | `toDate('2026-04-01')` |
| `{ts '2026-04-01 11:00:00'}` | `toDateTime('2026-04-01 11:00:00')` |

**로그에는 `maskedDebugSql()`을 사용합니다.** `debugSql()`은 파라미터 값을 그대로 보여 줍니다.

| 0.1.6 | 0.2.0 |
|---|---|
| `log.info(rendered.debugSql())` | `log.info(rendered.maskedDebugSql())` |

### 문자열만 달라지는 출력

렌더링한 SQL은 아래와 같이 달라집니다. `FINAL`, `SAMPLE`, `rowNumber(...)`, `as(...).as(...)` 항목의 0.1.6 SQL은 서버에서 실행되지 않던 형태입니다.

| Java | 0.1.6 | 0.2.0 |
|---|---|---|
| `Table.of("t").as("a").finalTable()` | `t FINAL AS a` | `t AS a FINAL` |
| JOIN이나 `ARRAY JOIN`이 있는 쿼리의 `sample(0.5)` | `FROM t JOIN ... SAMPLE ?` | `FROM t SAMPLE ? JOIN ...` |
| `rowNumber(...)` | `rowNumber() OVER (...)` | `row_number() OVER (...)` |
| 식의 첫 번째 자리에 있는 `v.as("n").gt(10)` | `v AS n > ?` | `(v AS n) > ?` |
| `v.as("a").as("b")` | `v AS a AS b` | `v AS b` |
| 조건이 3개 이상인 `allOf(...)`, `anyOf(...)` | `((a AND b) AND c)` | `(a AND b AND c)` |
| `divide(a, b)` | `a / b` | `(a / b)` |

`debugSql()`은 실행기가 서버에 보내는 값과 같은 형태로 파라미터를 보여 줍니다. 이 문자열을 비교하는 테스트의 기대값은 아래와 같이 바꿉니다.

| 파라미터 | 0.1.6 | 0.2.0 |
|---|---|---|
| `LocalDateTime`, `Timestamp` | `'2026-04-01 11:00:00'` | `toDateTime64('2026-04-01 11:00:00', 9)` |
| `Instant`, `OffsetDateTime`, `ZonedDateTime` | `'2026-04-01T11:00:00Z'` | `fromUnixTimestamp64Nano(1775041200000000000)` |
| `LocalTime` | `'11:00'` | `'11:00:00'` |
| `Duration` | `'PT1H30M'` | `'1:30:00.000000000'` |
| `List.of("x", "y")` | `'[x, y]'` | `['x', 'y']` |
| `new int[] {1, 2}` | `'[I@...'` | `[1, 2]` |
| `new byte[] {1, 2}` | `'[B@...'` | `unhex('0102')` |

### 알아 둘 서버 동작

**먼 미래의 날짜는 `LocalDateTime` 값과 합치면 2262년으로 바뀔 수 있습니다.** `LocalDateTime` 값은 소수 9자리의 `DateTime64`이고, 이 타입은 `2262-04-11`까지만 표현합니다. `greatest`, `if`, `UNION ALL`처럼 컬럼과 값을 한 타입으로 합치는 식에서는 `DateTime64(3)` 컬럼의 `2299-12-31`이 오류 없이 `2262-04-11`이 됩니다. "만료 없음"을 먼 미래 날짜로 저장한다면, 값을 컬럼의 정밀도에 맞춰 `toDateTime64(..., 3)`으로 넘깁니다. `=`, `<`, `>` 같은 비교는 영향을 받지 않습니다.

```java
import java.time.LocalDateTime;

var openEnded = function("greatest", LocalDateTime.class,
    expiresAt,
    function("toDateTime64", LocalDateTime.class, param("2026-04-01 11:00:00", String.class), literal(3, Integer.class))
);
```

**`Date`와 `Date32` 컬럼의 `IN`은 값의 시각을 버리고 비교합니다.** `2026-01-01T15:00`이 든 목록으로 `in`을 부르면 `2026-01-01` 행과 일치합니다. `=`와 `has`는 일치하지 않습니다. 날짜로 비교하려면 목록에 `LocalDate`를 담습니다.

**자릿수가 많은 `Decimal` 컬럼은 평범한 수와의 `=`가 정확하지 않습니다.** 예시와 해결 방법은 [Exact Numbers](#exact-numbers)에 있습니다.

## Development

```bash
./gradlew test
./gradlew check
```

## Real Project Check

이 라이브러리는 결국 실제 프로젝트에 붙여서 검증해야 합니다.

권장 순서는 아래와 같습니다.

1. 기존 실서비스나 배치 프로젝트에서 대표 ClickHouse 쿼리 3~5개를 고릅니다.
2. 같은 쿼리를 `clickhouse-dsl`로 다시 작성합니다.
3. 렌더링 SQL이 기존 SQL과 논리적으로 같은지 비교합니다.
4. 실제 ClickHouse에서 결과 row set과 성능 특성을 비교합니다.
5. 차이가 나면 DSL, renderer, analyzer 중 어느 쪽이 원인인지 찾아 수정합니다.
