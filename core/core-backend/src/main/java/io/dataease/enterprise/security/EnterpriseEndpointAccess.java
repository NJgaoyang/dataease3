package io.dataease.enterprise.security;

import java.lang.annotation.*;

/**
 * Explicit access declaration for enterprise HTTP handlers.
 * Marking a controller opts it into fail-closed endpoint classification.
 * SESSION still requires a verified enterprise identity and service scope checks.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface EnterpriseEndpointAccess {
    Mode value() default Mode.UNCLASSIFIED;

    enum Mode { UNCLASSIFIED, SESSION, READ, MANAGE, AUTH, EXPORT }
}
