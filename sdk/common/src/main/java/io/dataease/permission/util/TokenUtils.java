package io.dataease.permission.util;

import io.dataease.permission.template.LinkTokenVerifier;
import io.dataease.utils.CommonBeanFactory;

public final class TokenUtils {
    private TokenUtils() {}
    public static LinkTokenVerifier linkVerifier() {
        LinkTokenVerifier verifier = CommonBeanFactory.getBean(LinkTokenVerifier.class);
        if (verifier == null) throw new IllegalStateException("Share token verifier unavailable");
        return verifier;
    }
}
