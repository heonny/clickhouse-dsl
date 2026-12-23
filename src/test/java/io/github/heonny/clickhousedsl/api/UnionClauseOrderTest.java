package io.github.heonny.clickhousedsl.api;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.maxThreads;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.render;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.github.heonny.clickhousedsl.api.ClickHouseDsl.GroupedQueryStep;
import io.github.heonny.clickhousedsl.api.ClickHouseDsl.QueryStep;
import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.Table;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class UnionClauseOrderTest {

    private static final Table A = Table.of("a");
    private static final Table B = Table.of("b");
    private static final Column<Long> ID = A.column("id", Long.class);
    private static final Query BRANCH = select(B.column("id", Long.class)).from(B).build();

    static Stream<Arguments> clausesOfFirstSelect() {
        return Stream.of(
            clause("from", query -> query.from(B)),
            clause("where", query -> query.where(ID.eq(1L))),
            clause("whereIfPresent", query -> query.whereIfPresent(null)),
            clause("prewhere", query -> query.prewhere(ID.eq(1L))),
            clause("prewhereIfPresent", query -> query.prewhereIfPresent(null)),
            clause("innerJoin", query -> query.innerJoin(B)),
            clause("leftJoin", query -> query.leftJoin(B)),
            clause("arrayJoin", query -> query.arrayJoin(ID)),
            clause("sample", query -> query.sample(0.5)),
            clause("groupBy", query -> query.groupBy(ID)),
            clause("having", query -> query.having(ID.eq(1L))),
            clause("havingIfPresent", query -> query.havingIfPresent(null)),
            clause("orderBy", query -> query.orderBy(ID.asc())),
            clause("limit", query -> query.limit(1))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("clausesOfFirstSelect")
    void rejectsClauseAfterUnionAndLeavesQueryUnchanged(String method, Consumer<GroupedQueryStep> clause) {
        for (boolean distinct : new boolean[] {true, false}) {
            GroupedQueryStep query = select(ID).from(A).groupBy();
            QueryStep union = distinct ? query.union(BRANCH) : query.unionAll(BRANCH);
            String before = render(union.build());

            assertThatIllegalStateException().isThrownBy(() -> clause.accept(query))
                .withMessageStartingWith(method + "(...) after union")
                .withMessageContaining("before the UNION")
                .withMessageContaining("CTE");
            assertThat(render(union.build())).isEqualTo(before);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("clausesOfFirstSelect")
    void acceptsClauseBeforeUnion(String method, Consumer<GroupedQueryStep> clause) {
        clause.accept(select(ID).from(A).groupBy());
    }

    @Test
    void acceptsClausesThatCoverTheWholeUnion() {
        Query query = select(ID).from(A).orderBy(ID.asc()).limit(1).union(BRANCH)
            .with(with("b", BRANCH)).settings(maxThreads(1)).unionAll(BRANCH).build();

        assertThat(render(query)).isEqualTo(
            "WITH `b` AS (SELECT `b`.`id` FROM `b`) SELECT `a`.`id` FROM `a` ORDER BY `a`.`id` ASC LIMIT ?"
                + " UNION DISTINCT SELECT `b`.`id` FROM `b` UNION ALL SELECT `b`.`id` FROM `b` SETTINGS `max_threads` = ?"
        );
    }

    private static Arguments clause(String method, Consumer<GroupedQueryStep> call) {
        return Arguments.of(method, call);
    }
}
