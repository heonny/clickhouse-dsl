package io.github.heonny.clickhousedsl.validate;

import io.github.heonny.clickhousedsl.model.Expression;

/** Two expression objects defined under one alias name, without their alias wrappers. */
record AliasRedefinition(
    String name,
    Expression<?> first,
    ValidationClause firstClause,
    Expression<?> second,
    ValidationClause secondClause
) {
}
