package io.dataease.testutil;

import io.dataease.i18n.Translator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.springframework.context.MessageSource;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.test.util.ReflectionTestUtils;

/** Standalone policy unit tests must not depend on another test initializing i18n. */
public abstract class MessageSourceTestSupport {
    private MessageSource previousMessages;

    @BeforeEach
    void initializeTestMessages() {
        previousMessages=(MessageSource) ReflectionTestUtils.getField(Translator.class,"messageSource");
        new Translator().setMessageSource(new StaticMessageSource());
    }

    @AfterEach
    void restoreTestMessages() {
        new Translator().setMessageSource(previousMessages);
    }
}
