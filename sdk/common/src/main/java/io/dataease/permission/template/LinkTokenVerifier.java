package io.dataease.permission.template;

import io.dataease.permission.model.LinkIdentity;

public interface LinkTokenVerifier {
    LinkIdentity verify(String token);
    void checkRequestPath(String uri, String method);
    default void checkStaticResource(LinkIdentity identity, String uri) { }
}
