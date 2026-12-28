package it;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** No class file has this annotation, only the processor sees it. */
@Retention(RetentionPolicy.SOURCE)
public @interface Named {
    String value();
}
