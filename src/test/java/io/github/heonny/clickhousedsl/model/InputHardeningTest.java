package io.github.heonny.clickhousedsl.model;

import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.literal;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.param;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.renderValidatedQuery;
import static io.github.heonny.clickhousedsl.api.ClickHouseDsl.select;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class InputHardeningTest {

    @ParameterizedTest
    @ValueSource(strings = {"", ".", "..", "a.", "a..", "a.b.", ".a", "a..b"})
    void rejectsIdentifiersWithEmptyParts(String value) {
        assertThatThrownBy(() -> Identifier.of(value))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Unsafe identifier: " + value);
    }

    @Test
    void keepsAcceptingQualifiedIdentifiers() {
        assertThat(Identifier.of("a").sql()).isEqualTo("`a`");
        assertThat(Identifier.of("db.events.id").sql()).isEqualTo("`db`.`events`.`id`");
    }

    @Test
    void renderedQueryIsUnaffectedByChangesToTheSourceList() {
        List<Object> source = new ArrayList<>(Arrays.asList("alice", null));
        RenderedQuery query = new RenderedQuery("SELECT ?, ?", source);

        source.set(0, "mallory");
        source.add("extra");

        assertThat(query.parameters()).containsExactly("alice", null);
        assertThat(query.debugSql()).isEqualTo("SELECT 'alice', NULL");
    }

    @Test
    void renderedQueryParametersStayUnmodifiable() {
        RenderedQuery query = new RenderedQuery("SELECT ?", new ArrayList<>(List.of("alice")));

        assertThatThrownBy(() -> query.parameters().add("extra"))
            .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void maskedDebugSqlHidesEveryParameterIncludingNull() {
        RenderedQuery query = new RenderedQuery(
            "SELECT ?, ?, ?, ?",
            Arrays.asList("alice@example.com", 42, true, null)
        );

        assertThat(query.maskedDebugSql()).isEqualTo("SELECT ***, ***, ***, ***");
    }

    @Test
    void maskedDebugSqlNeverStringifiesParameters() {
        Object parameter = new Object() {
            @Override
            public String toString() {
                throw new AssertionError("masked output must not read parameter values");
            }
        };

        assertThat(new RenderedQuery("SELECT ?", List.of(parameter)).maskedDebugSql()).isEqualTo("SELECT ***");
    }

    @Test
    void maskedDebugSqlKeepsInlineLiteralsOfRenderedQueries() {
        Table events = Table.of("events").as("e");
        Column<String> status = events.column("status", String.class);
        Column<String> email = events.column("email", String.class);
        RenderedQuery query = renderValidatedQuery(
            select(status)
                .from(events)
                .where(status.eq(literal("it's ?", String.class)).and(email.eq(param("alice@example.com", String.class))))
                .build()
        );

        assertThat(query.maskedDebugSql())
            .isEqualTo(query.sql().replace("`email` = ?", "`email` = ***"))
            .contains("'it''s ?'", "`email` = ***")
            .doesNotContain("alice");
        assertThat(query.debugSql()).contains("`email` = 'alice@example.com'");
    }

    @Test
    void maskedDebugSqlRejectsParameterCountMismatchLikeDebugSql() {
        assertThatThrownBy(() -> new RenderedQuery("SELECT ?, ?", List.of("alice")).maskedDebugSql())
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Not enough parameters to render debug SQL");
        assertThatThrownBy(() -> new RenderedQuery("SELECT 1", List.of("alice")).maskedDebugSql())
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Too many parameters to render debug SQL");
    }
}
