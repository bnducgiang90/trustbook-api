package org.klkt.klktaccouting.exception;

import java.lang.annotation.*;

/** Marks a controller whose database rule errors are answered with {message, code, errors}. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface VoucherRuleErrors {
}
