package io.github.heonny.clickhousedsl.explain;

import io.github.heonny.clickhousedsl.model.RenderedQuery;
import io.github.heonny.clickhousedsl.render.ClickHouseRenderer;

/**
 * Renderer for {@link ExplainQuery}.
 */
public final class ExplainRenderer {

    private final ClickHouseRenderer queryRenderer = new ClickHouseRenderer();

    /**
     * Renders an explain wrapper to SQL plus parameters without validating the wrapped query.
     *
     * @param explainQuery explain request
     * @return rendered explain query
     */
    public RenderedQuery render(ExplainQuery explainQuery) {
        return prefix(explainQuery, queryRenderer.render(explainQuery.query()));
    }

    /**
     * Validates the wrapped query before rendering the explain request.
     *
     * @param explainQuery explain request
     * @return rendered explain query
     * @throws io.github.heonny.clickhousedsl.validate.QueryValidationException when semantic validation fails
     */
    public RenderedQuery renderValidated(ExplainQuery explainQuery) {
        return prefix(explainQuery, queryRenderer.renderValidated(explainQuery.query()));
    }

    private static RenderedQuery prefix(ExplainQuery explainQuery, RenderedQuery renderedQuery) {
        return new RenderedQuery(
            "EXPLAIN " + explainQuery.type().sql() + " " + renderedQuery.sql(),
            renderedQuery.parameters()
        );
    }
}
