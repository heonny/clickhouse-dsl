package io.github.heonny.clickhousedsl.servertest.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Marks a test that states correct behavior the DSL does not have yet.
 *
 * <p>The test still runs. It is reported as skipped while it fails with the recorded error, and it
 * breaks the build once it passes or fails for another reason. Fixing the defect therefore requires
 * removing the marker.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@ExtendWith(KnownDefectExtension.class)
public @interface KnownDefect {

    /** Marks a defect that the server does not reject, such as wrong rows or a DSL exception. */
    int NO_SERVER_ERROR = 0;

    /** ClickHouse error code, or {@link #NO_SERVER_ERROR}. */
    int code() default NO_SERVER_ERROR;

    /** Text that the recorded failure message contains. */
    String message();

    /** What the DSL does wrong. */
    String reason();
}
