package io.github.heonny.clickhousedsl.render;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.literal;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.maxThreads;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.useUncompressedCache;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.with;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.heonny.clickhousedsl.model.Column;
import io.github.heonny.clickhousedsl.model.Expression;
import io.github.heonny.clickhousedsl.model.Query;
import io.github.heonny.clickhousedsl.model.RenderContext;
import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.model.Table;
import org.junit.jupiter.api.Test;

class SubqueryRenderingTest {

    private final ClickHouseRenderer renderer = new ClickHouseRenderer();

    @Test
    void rendersUnionInsideCte() {
        Query union = select(id("a")).from(Table.of("a")).where(id("a").eq(1L))
            .unionAll(select(id("b")).from(Table.of("b")).where(id("b").eq(2L)).build())
            .build();
        Query query = select(id("c")).from(Table.of("c")).with(with("c", union)).build();

        assertCompact(
            query,
            "WITH `c` AS (SELECT `a`.`id` FROM `a` WHERE `a`.`id` = ? "
                + "UNION ALL SELECT `b`.`id` FROM `b` WHERE `b`.`id` = ?) SELECT `c`.`id` FROM `c`",
            1L, 2L
        );
        assertPretty(
            query,
            """
            WITH
              `c` AS (
                SELECT
                  `a`.`id`
                FROM `a`
                WHERE `a`.`id` = ?
                UNION ALL
                SELECT
                  `b`.`id`
                FROM `b`
                WHERE `b`.`id` = ?
              )
            SELECT
              `c`.`id`
            FROM `c`""",
            1L, 2L
        );
    }

    @Test
    void rendersNestedWithInsideCte() {
        Query inner = select(id("a")).from(Table.of("a")).where(id("a").eq(1L)).build();
        Query nested = select(id("i")).from(Table.of("i")).with(with("i", inner)).where(id("i").eq(2L)).build();
        Query query = select(id("c")).from(Table.of("c")).with(with("c", nested)).where(id("c").eq(3L)).build();

        assertCompact(
            query,
            "WITH `c` AS (WITH `i` AS (SELECT `a`.`id` FROM `a` WHERE `a`.`id` = ?) "
                + "SELECT `i`.`id` FROM `i` WHERE `i`.`id` = ?) SELECT `c`.`id` FROM `c` WHERE `c`.`id` = ?",
            1L, 2L, 3L
        );
        assertPretty(
            query,
            """
            WITH
              `c` AS (
                WITH
                  `i` AS (
                    SELECT
                      `a`.`id`
                    FROM `a`
                    WHERE `a`.`id` = ?
                  )
                SELECT
                  `i`.`id`
                FROM `i`
                WHERE `i`.`id` = ?
              )
            SELECT
              `c`.`id`
            FROM `c`
            WHERE `c`.`id` = ?""",
            1L, 2L, 3L
        );
    }

    @Test
    void parenthesizesUnionBranchThatHasItsOwnUnion() {
        Query branch = select(id("b")).from(Table.of("b")).where(id("b").eq(2L))
            .union(select(id("c")).from(Table.of("c")).where(id("c").eq(3L)).build())
            .build();
        Query query = select(id("a")).from(Table.of("a")).where(id("a").eq(1L))
            .unionAll(branch)
            .unionAll(select(id("d")).from(Table.of("d")).where(id("d").eq(4L)).build())
            .build();

        assertCompact(
            query,
            "SELECT `a`.`id` FROM `a` WHERE `a`.`id` = ? UNION ALL "
                + "(SELECT `b`.`id` FROM `b` WHERE `b`.`id` = ? UNION DISTINCT SELECT `c`.`id` FROM `c` WHERE `c`.`id` = ?) "
                + "UNION ALL SELECT `d`.`id` FROM `d` WHERE `d`.`id` = ?",
            1L, 2L, 3L, 4L
        );
        assertPretty(
            query,
            """
            SELECT
              `a`.`id`
            FROM `a`
            WHERE `a`.`id` = ?
            UNION ALL
            (
              SELECT
                `b`.`id`
              FROM `b`
              WHERE `b`.`id` = ?
              UNION DISTINCT
              SELECT
                `c`.`id`
              FROM `c`
              WHERE `c`.`id` = ?
            )
            UNION ALL
            SELECT
              `d`.`id`
            FROM `d`
            WHERE `d`.`id` = ?""",
            1L, 2L, 3L, 4L
        );
    }

    @Test
    void parenthesizesUnionBranchThatHasSettings() {
        Query branch = select(id("b")).from(Table.of("b")).limit(5).settings(maxThreads(2)).build();
        Query query = select(id("a")).from(Table.of("a")).unionAll(branch).build();

        assertCompact(
            query,
            "SELECT `a`.`id` FROM `a` UNION ALL (SELECT `b`.`id` FROM `b` LIMIT ? SETTINGS `max_threads` = ?)",
            5, 2
        );
        assertPretty(
            query,
            """
            SELECT
              `a`.`id`
            FROM `a`
            UNION ALL
            (
              SELECT
                `b`.`id`
              FROM `b`
              LIMIT ?
              SETTINGS
                `max_threads` = ?
            )""",
            5, 2
        );
    }

    @Test
    void rendersOuterSettingsAfterTheLastUnionBranch() {
        Query query = select(id("a")).from(Table.of("a")).where(id("a").eq(1L)).limit(2).settings(maxThreads(3))
            .unionAll(select(id("b")).from(Table.of("b")).where(id("b").eq(4L)).limit(5).build())
            .build();

        assertCompact(
            query,
            "SELECT `a`.`id` FROM `a` WHERE `a`.`id` = ? LIMIT ? "
                + "UNION ALL SELECT `b`.`id` FROM `b` WHERE `b`.`id` = ? LIMIT ? SETTINGS `max_threads` = ?",
            1L, 2, 4L, 5, 3
        );
        assertPretty(
            query,
            """
            SELECT
              `a`.`id`
            FROM `a`
            WHERE `a`.`id` = ?
            LIMIT ?
            UNION ALL
            SELECT
              `b`.`id`
            FROM `b`
            WHERE `b`.`id` = ?
            LIMIT ?
            SETTINGS
              `max_threads` = ?""",
            1L, 2, 4L, 5, 3
        );
    }

    @Test
    void separatesOuterSettingsFromBranchSettings() {
        Query branch = select(id("b")).from(Table.of("b")).settings(maxThreads(2)).build();
        Query query = select(id("a")).from(Table.of("a")).settings(maxThreads(3)).unionAll(branch).build();

        assertCompact(
            query,
            "SELECT `a`.`id` FROM `a` UNION ALL SELECT * FROM (SELECT `b`.`id` FROM `b` SETTINGS `max_threads` = ?) "
                + "SETTINGS `max_threads` = ?",
            2, 3
        );
        assertPretty(
            query,
            """
            SELECT
              `a`.`id`
            FROM `a`
            UNION ALL
            SELECT * FROM (
              SELECT
                `b`.`id`
              FROM `b`
              SETTINGS
                `max_threads` = ?
            )
            SETTINGS
              `max_threads` = ?""",
            2, 3
        );
    }

    @Test
    void rendersSettingsAfterParenthesizedLastBranchInsideCteAndBranch() {
        Query tail = select(id("b")).from(Table.of("b")).unionAll(select(id("d")).from(Table.of("d")).build()).build();
        Query nested = select(id("a")).from(Table.of("a")).settings(maxThreads(2))
            .unionAll(select(id("e")).from(Table.of("e")).settings(maxThreads(3)).build())
            .unionAll(tail)
            .build();
        Query query = select(id("c")).from(Table.of("c")).with(with("c", nested)).unionAll(nested).build();

        String chain = "SELECT `a`.`id` FROM `a` UNION ALL (SELECT `e`.`id` FROM `e` SETTINGS `max_threads` = ?) "
            + "UNION ALL SELECT * FROM (SELECT `b`.`id` FROM `b` UNION ALL SELECT `d`.`id` FROM `d`) "
            + "SETTINGS `max_threads` = ?";
        assertCompact(
            query,
            "WITH `c` AS (" + chain + ") SELECT `c`.`id` FROM `c` UNION ALL (" + chain + ")",
            3, 2, 3, 2
        );
        String prettyChain = """
            SELECT
              `a`.`id`
            FROM `a`
            UNION ALL
            (
              SELECT
                `e`.`id`
              FROM `e`
              SETTINGS
                `max_threads` = ?
            )
            UNION ALL
            SELECT * FROM (
              SELECT
                `b`.`id`
              FROM `b`
              UNION ALL
              SELECT
                `d`.`id`
              FROM `d`
            )
            SETTINGS
              `max_threads` = ?
            """;
        assertPretty(
            query,
            "WITH\n  `c` AS (\n" + prettyChain.indent(4) + "  )\nSELECT\n  `c`.`id`\nFROM `c`\nUNION ALL\n(\n"
                + prettyChain.indent(2) + ")",
            3, 2, 3, 2
        );
    }

    @Test
    void keepsSettingsOfUnionInsideCteWithinThatCte() {
        Query union = select(id("a")).from(Table.of("a")).settings(maxThreads(2))
            .unionAll(select(id("b")).from(Table.of("b")).build())
            .build();
        Query query = select(id("c")).from(Table.of("c")).with(with("c", union)).settings(maxThreads(3)).build();

        assertCompact(
            query,
            "WITH `c` AS (SELECT `a`.`id` FROM `a` UNION ALL SELECT `b`.`id` FROM `b` SETTINGS `max_threads` = ?) "
                + "SELECT `c`.`id` FROM `c` SETTINGS `max_threads` = ?",
            2, 3
        );
        assertPretty(
            query,
            """
            WITH
              `c` AS (
                SELECT
                  `a`.`id`
                FROM `a`
                UNION ALL
                SELECT
                  `b`.`id`
                FROM `b`
                SETTINGS
                  `max_threads` = ?
              )
            SELECT
              `c`.`id`
            FROM `c`
            SETTINGS
              `max_threads` = ?""",
            2, 3
        );
    }

    @Test
    void keepsUnionBranchWithOrderByAndLimitUnparenthesized() {
        Query branch = select(id("b")).from(Table.of("b")).orderBy(id("b").desc()).limit(5).build();
        Query query = select(id("a")).from(Table.of("a")).orderBy(id("a").asc()).limit(3).unionAll(branch).build();

        assertCompact(
            query,
            "SELECT `a`.`id` FROM `a` ORDER BY `a`.`id` ASC LIMIT ? "
                + "UNION ALL SELECT `b`.`id` FROM `b` ORDER BY `b`.`id` DESC LIMIT ?",
            3, 5
        );
        assertPretty(
            query,
            """
            SELECT
              `a`.`id`
            FROM `a`
            ORDER BY
              `a`.`id` ASC
            LIMIT ?
            UNION ALL
            SELECT
              `b`.`id`
            FROM `b`
            ORDER BY
              `b`.`id` DESC
            LIMIT ?""",
            3, 5
        );
    }

    @Test
    void rendersWithInsideUnionBranch() {
        Query inner = select(id("b")).from(Table.of("b")).where(id("b").eq(2L)).build();
        Query branch = select(id("i")).from(Table.of("i")).with(with("i", inner)).where(id("i").eq(3L)).build();
        Query query = select(id("a")).from(Table.of("a")).where(id("a").eq(1L)).unionAll(branch).build();

        assertCompact(
            query,
            "SELECT `a`.`id` FROM `a` WHERE `a`.`id` = ? UNION ALL "
                + "WITH `i` AS (SELECT `b`.`id` FROM `b` WHERE `b`.`id` = ?) SELECT `i`.`id` FROM `i` WHERE `i`.`id` = ?",
            1L, 2L, 3L
        );
        assertPretty(
            query,
            """
            SELECT
              `a`.`id`
            FROM `a`
            WHERE `a`.`id` = ?
            UNION ALL
            WITH
              `i` AS (
                SELECT
                  `b`.`id`
                FROM `b`
                WHERE `b`.`id` = ?
              )
            SELECT
              `i`.`id`
            FROM `i`
            WHERE `i`.`id` = ?""",
            1L, 2L, 3L
        );
    }

    @Test
    void bindsParametersInPlaceholderOrderAcrossMixedNesting() {
        Query cteInsideBranch = select(id("b")).from(Table.of("b")).where(id("b").eq(3L)).limit(4).build();
        Query branch = select(id("i")).from(Table.of("i")).with(with("i", cteInsideBranch)).where(id("i").eq(5L))
            .unionAll(select(id("d")).from(Table.of("d")).where(id("d").eq(6L)).limit(7).settings(maxThreads(8)).build())
            .build();
        Query cte = select(id("a")).from(Table.of("a")).where(id("a").eq(1L)).limit(2).unionAll(branch).build();
        Query query = select(id("c")).from(Table.of("c")).with(with("c", cte)).where(id("c").eq(9L)).limit(10)
            .unionAll(select(id("e")).from(Table.of("e")).where(id("e").eq(11L)).build())
            .build();

        // Each value appears next to the clause it belongs to, so a misaligned binding is visible.
        String expected = "WITH `c` AS (SELECT `a`.`id` FROM `a` WHERE `a`.`id` = 1 LIMIT 2 UNION ALL "
            + "(WITH `i` AS (SELECT `b`.`id` FROM `b` WHERE `b`.`id` = 3 LIMIT 4) "
            + "SELECT `i`.`id` FROM `i` WHERE `i`.`id` = 5 UNION ALL "
            + "(SELECT `d`.`id` FROM `d` WHERE `d`.`id` = 6 LIMIT 7 SETTINGS `max_threads` = 8))) "
            + "SELECT `c`.`id` FROM `c` WHERE `c`.`id` = 9 LIMIT 10 UNION ALL "
            + "SELECT `e`.`id` FROM `e` WHERE `e`.`id` = 11";
        RenderedQuery compact = renderer.render(query);
        RenderedQuery pretty = renderer.render(query, RenderOptions.pretty());

        assertThat(compact.debugSql()).isEqualTo(expected);
        assertThat(withoutLayout(pretty.debugSql())).isEqualTo(expected);
        assertThat(pretty.parameters()).isEqualTo(compact.parameters());
    }

    @Test
    void indentsEveryClauseOfSiblingCtesAndNestedBranches() {
        Column<Long> size = Table.of("a").column("size", Long.class);
        Query first = select(id("a"), size).from(Table.of("a"))
            .innerJoin(Table.of("b")).on(id("a"), id("b"))
            .groupBy(id("a"), size)
            .orderBy(id("a").asc(), size.desc())
            .settings(maxThreads(2), useUncompressedCache(true))
            .build();
        Query second = select(id("d")).from(Table.of("d"))
            .unionAll(select(id("e")).from(Table.of("e")).settings(maxThreads(3)).build())
            .build();
        Query query = select(id("x")).from(Table.of("x")).with(with("x", first), with("y", second)).build();

        assertCompact(
            query,
            "WITH `x` AS (SELECT `a`.`id`, `a`.`size` FROM `a` INNER JOIN `b` ON `a`.`id` = `b`.`id` "
                + "GROUP BY `a`.`id`, `a`.`size` ORDER BY `a`.`id` ASC, `a`.`size` DESC "
                + "SETTINGS `max_threads` = ?, `use_uncompressed_cache` = ?), "
                + "`y` AS (SELECT `d`.`id` FROM `d` UNION ALL (SELECT `e`.`id` FROM `e` SETTINGS `max_threads` = ?)) "
                + "SELECT `x`.`id` FROM `x`",
            2, 1, 3
        );
        assertPretty(
            query,
            """
            WITH
              `x` AS (
                SELECT
                  `a`.`id`,
                  `a`.`size`
                FROM `a`
                INNER JOIN `b` ON `a`.`id` = `b`.`id`
                GROUP BY
                  `a`.`id`,
                  `a`.`size`
                ORDER BY
                  `a`.`id` ASC,
                  `a`.`size` DESC
                SETTINGS
                  `max_threads` = ?,
                  `use_uncompressed_cache` = ?
              ),
              `y` AS (
                SELECT
                  `d`.`id`
                FROM `d`
                UNION ALL
                (
                  SELECT
                    `e`.`id`
                  FROM `e`
                  SETTINGS
                    `max_threads` = ?
                )
              )
            SELECT
              `x`.`id`
            FROM `x`""",
            2, 1, 3
        );
    }

    @Test
    void indentsFilteringClausesInsideCte() {
        Table s = Table.of("s");
        Query cte = select(id("s")).from(s).arrayJoin(s.arrayColumn("tags", String.class), s.arrayColumn("codes", Long.class))
            .prewhere(id("s").gt(1L)).where(id("s").lt(9L))
            .groupBy(id("s")).having(id("s").gt(2L)).limit(5)
            .build();
        Query query = select(id("c")).from(Table.of("c")).with(with("c", cte)).build();

        assertPretty(
            query,
            """
            WITH
              `c` AS (
                SELECT
                  `s`.`id`
                FROM `s`
                ARRAY JOIN
                  `s`.`tags`,
                  `s`.`codes`
                PREWHERE `s`.`id` > ?
                WHERE `s`.`id` < ?
                GROUP BY
                  `s`.`id`
                HAVING `s`.`id` > ?
                LIMIT ?
              )
            SELECT
              `c`.`id`
            FROM `c`""",
            1L, 9L, 2L, 5
        );
    }

    @Test
    void prettyIndentationLeavesMultilineLiteralsUntouched() {
        Expression<String> multiline = literal("x\ny", String.class);
        Query cte = select(multiline).from(Table.of("a")).build();
        Query query = select(id("c")).from(Table.of("c")).with(with("c", cte)).build();

        assertThat(renderer.render(query, RenderOptions.pretty()).sql())
            .contains(multiline.render(new RenderContext()));
    }

    private static Column<Long> id(String table) {
        return Table.of(table).column("id", Long.class);
    }

    private void assertCompact(Query query, String sql, Object... parameters) {
        assertRendered(renderer.render(query), sql, parameters);
    }

    private void assertPretty(Query query, String sql, Object... parameters) {
        assertRendered(renderer.render(query, RenderOptions.pretty()), sql, parameters);
    }

    private static void assertRendered(RenderedQuery rendered, String sql, Object... parameters) {
        assertThat(rendered.sql()).isEqualTo(sql);
        assertThat(rendered.parameters()).containsExactly(parameters);
    }

    private static String withoutLayout(String prettySql) {
        return prettySql.replaceAll("\\s+", " ").replace("( ", "(").replace(" )", ")");
    }
}
